import { ApiError, getJson, requestJson } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { csrf } from "../../shared/session/api";
import type { SessionBoundary } from "../../shared/session/SessionBoundary";
import { emptyDocument, object, parseDocument, type Block, type Document, type SimpleBlock } from "./model";

export type Anchor = { version:string; revision:string; blockId:string|null };
export type Proposal = { requestId:string; anchor:Anchor; message:string; title:string|null; excerpt:string|null; blocks:Block[] };
export type Application = "insert" | "append" | "block" | "document";
export type Connection = "READY" | "DISABLED" | "MODEL_MISSING" | "UNAVAILABLE";
const endpoint=(post:string|null)=>post===null?"/backoffice/news/content-ai/compose":`/backoffice/news/${post}/content-ai`;

function invalid():never { throw new ApiError("invalid-data"); }
function line(value:unknown,limit:number) { return typeof value==="string" && value.length<=limit ? value:invalid(); }
function optional(value:unknown,limit:number) { return value===null?null:line(value,limit); }

export function parseProposal(value:unknown,expected:Anchor,requestId:string):Proposal {
  const data=object(value), proposal=object(data.proposal);
  if(data.requestId!==requestId || data.version!==expected.version || data.revision!==expected.revision || data.blockId!==expected.blockId)
    return invalid();
  const title=optional(proposal.title,120), excerpt=optional(proposal.excerpt,300);
  const {blocks}=parseDocument({...emptyDocument(),blocks:proposal.blocks});
  if (blocks.length>(expected.blockId?1:6) || expected.blockId && (title!==null || excerpt!==null || blocks[0]?.type==="columns"))
    return invalid();
  return {requestId,anchor:expected,message:line(proposal.message,240),title,excerpt,blocks};
}

export function status(post:string,signal:AbortSignal) {
  return getJson(`${endpoint(post)}/status`,value=>{
    const state=object(value).state;
    return state==="READY"||state==="DISABLED"||state==="MODEL_MISSING"||state==="UNAVAILABLE"?state:invalid();
  },signal,4500);
}

async function post<T>(boundary:SessionBoundary,path:string,body:object,parse:(value:unknown)=>T,signal:AbortSignal,timeoutMs:number,expectedStatus=200) {
  const epoch=boundary.epoch;
  const token=await csrf(signal);
  signal.throwIfAborted();
  if(boundary.epoch!==epoch)throw new ApiError("http",403);
  const result=await requestJson(path,parse,signal,{body,csrf:token,method:"POST",expectedStatus},timeoutMs);
  if(boundary.epoch!==epoch)throw new ApiError("http",403);
  return result;
}
export function ask(boundary:SessionBoundary,id:string|null,editorId:string,requestId:string,anchor:Anchor,request:string,
  document:Document,productId:string|null,signal:AbortSignal) {
  return post(boundary,endpoint(id),{editorId,requestId,...anchor,request,document,productId},
    value=>parseProposal(value,anchor,requestId),signal,33000);
}
export function cancel(boundary:SessionBoundary,id:string|null,editorId:string,requestId:string) {
  return post(boundary,`${endpoint(id)}/cancel`,{editorId,requestId},()=>null,AbortSignal.timeout(5000),4500,204);
}
export function sameAnchor(proposal:Anchor,current:Anchor) {
  return proposal.version===current.version && proposal.revision===current.revision
    && (proposal.blockId===null || proposal.blockId===current.blockId);
}
function contains(block:Block,id:string) {
  return block.id===id || block.type==="columns" && block.columns.some(column=>column.some(child=>child.id===id));
}
function replace(document:Document,id:string,block:Block):Block[]|null {
  if (!document.blocks.some(value=>contains(value,id))) return null;
  return document.blocks.map(current=>{
    if(current.id===id)return {...block,id};
    if(current.type==="columns" && block.type!=="columns") {
      const substitute=(column:SimpleBlock[])=>column.map(child=>child.id===id?{...block,id}:child);
      return {...current,columns:[substitute(current.columns[0]),substitute(current.columns[1])]};
    }
    return current;
  });
}

export function applyProposal(document:Document,proposal:Proposal,action:Application,anchor:Anchor):Document|null {
  if(!sameAnchor(proposal.anchor,anchor))return null;
  let blocks:Block[]|null;
  const selected=anchor.blockId;
  const single=proposal.blocks[0];
  if(action==="document") {
    if(proposal.anchor.blockId || !proposal.blocks.length && proposal.title===null && proposal.excerpt===null)return null;
    blocks=proposal.blocks.length?proposal.blocks:document.blocks;
  } else if(action==="block") {
    if(!selected || !single || proposal.blocks.length!==1)return null;
    blocks=replace(document,selected,single);
  } else {
    if(!proposal.blocks.length)return null;
    const rootIndex=selected?document.blocks.findIndex(block=>contains(block,selected)):-1;
    const index=action==="insert" && rootIndex>=0?rootIndex+1:document.blocks.length;
    blocks=[...document.blocks.slice(0,index),...proposal.blocks,...document.blocks.slice(index)];
  }
  if(!blocks || blocks.length>60)return null;
  const flat=blocks.flatMap(block=>block.type==="columns"?[block,...block.columns.flat()]:[block]);
  const ids=flat.map(block=>block.id);
  if(ids.length>80 || ids.some(id=>!isUuid(id)) || new Set(ids).size!==ids.length)return null;
  const next={...document,blocks,
    title:action==="document"?proposal.title??document.title:document.title,
    excerpt:action==="document"?proposal.excerpt??document.excerpt:document.excerpt};
  return new TextEncoder().encode(JSON.stringify(next)).length<128*1024-2000?next:null;
}

export function proposalText(proposal:Proposal) {
  const text=(block:Block):string=>{
    switch(block.type) {
      case "heading":case "quote":return block.text;
      case "paragraph":return block.runs.map(run=>run.text).join("");
      case "list":return block.items.map(item=>`• ${item}`).join("\n");
      case "button":return block.label;
      case "columns":return block.columns.flat().map(text).filter(Boolean).join("\n");
      default:return "";
    }
  };
  return [proposal.title,proposal.excerpt,...proposal.blocks.map(text)].filter(Boolean).join("\n\n")||proposal.message;
}
