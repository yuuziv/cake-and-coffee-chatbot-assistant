import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { object } from "../news/model";

export const routes = ["HOME","NEWS","ARTICLE","COMPOSE","INVENTORY","WORK","ORDERS","TABLES","REPORTS","POS","PRODUCT","CATALOG","INQUIRIES"] as const;
export type Route = (typeof routes)[number];
export type Target = {route:Route;ref:string|null;filter:string};
export type Action = {token:string;target:Target;auto:boolean};
export type Card = {title:string;detail:string;amountVnd:string|null;image:string|null};
export type Current = {conversation:string;revision:number;routes:Route[];history:string[];enabled:boolean};
export type Turn = {conversation:string;revision:number;reply:string;cards:Card[];action:Action|null;write:boolean;source:"RULES"|"AI_LOCAL"|"GROUNDED"};

export const targetLabels:Record<Route,string> = {
  HOME:"Tổng quan", NEWS:"Bảng tin cửa hàng", ARTICLE:"Bài viết", COMPOSE:"Soạn bài mới", INVENTORY:"Kho nguyên liệu",
  WORK:"Đơn hàng", ORDERS:"Đơn hàng", TABLES:"Phục vụ tại bàn", REPORTS:"Báo cáo", POS:"Bán tại quầy",
  PRODUCT:"Chi tiết món", CATALOG:"Thực đơn đang bán",INQUIRIES:"Yêu cầu giao hàng",
};
function invalid():never {throw new ApiError("invalid-data");}
function text(v:unknown,max=600) {return typeof v==="string"&&v.length<=max?v:invalid();}
function uuid(v:unknown){return isUuid(v)?v:invalid();}
function int(v:unknown){return typeof v==="number"&&Number.isSafeInteger(v)&&v>=0?v:invalid();}
function bool(v:unknown){return typeof v==="boolean"?v:invalid();}
function list<T>(v:unknown,max:number,parse:(entry:unknown)=>T){return Array.isArray(v)&&v.length<=max?v.map(parse):invalid();}
function route(v:unknown){return routes.includes(v as Route)?v as Route:invalid();}
function keys(v:unknown,allowed:string[]){
  const row=object(v);
  if(Object.keys(row).length!==allowed.length||!allowed.every(key=>Object.hasOwn(row,key)))return invalid();
  return row;
}

export function parseTarget(v:unknown):Target {
  const o=keys(v,["route","ref","filter"]), key=route(o.route), ref=o.ref===null?null:uuid(o.ref), filter=text(o.filter,25);
  if((key==="ARTICLE"||key==="PRODUCT")&&!ref ||
      ref&&!["ARTICLE","PRODUCT","ORDERS","WORK","TABLES","INQUIRIES"].includes(key) ||
      filter && !(key==="WORK"&&["READY_TO_PREPARE","IN_PREPARATION","DELIVERY"].includes(filter)||
        key==="REPORTS"&&["today","week","month"].includes(filter)))return invalid();
  return {route:key,ref,filter};
}
function parseAction(v:unknown):Action {
  const o=keys(v,["token","target","auto"]);
  return {token:uuid(o.token),target:parseTarget(o.target),auto:bool(o.auto)};
}
function parseCard(v:unknown):Card {
  const o=keys(v,["title","detail","amountVnd","image"]);
  const amount=o.amountVnd===null?null:text(o.amountVnd,30);
  if(amount!==null&&!/^(0|[1-9][0-9]{0,29})$/.test(amount))return invalid();
  const image=o.image===null?null:text(o.image,500);
  // Copilot cards use local catalog art only.
  return {title:text(o.title,200),detail:text(o.detail,360),amountVnd:amount,image:image&&/^\/images\/[a-zA-Z0-9/_.,%-]+$/.test(image)&&!image.includes("..")?image:null};
}
export function parseCurrent(v:unknown):Current {
  const o=keys(v,["conversation","revision","routes","history","enabled"]);
  return {conversation:uuid(o.conversation),revision:int(o.revision),routes:list(o.routes,14,route),history:list(o.history,8,entry=>text(entry)),enabled:bool(o.enabled)};
}
export function parseTurn(v:unknown):Turn {
  const o=keys(v,["conversation","revision","reply","cards","action","write","source"]);
  if(o.source!=="RULES"&&o.source!=="AI_LOCAL"&&o.source!=="GROUNDED")return invalid();
  return {conversation:uuid(o.conversation),revision:int(o.revision),reply:text(o.reply),cards:list(o.cards,8,parseCard),
    action:o.action===null?null:parseAction(o.action),write:bool(o.write),source:o.source};
}
export function targetPath(target:Target) {
  const {route:key,ref,filter}=parseTarget(target);
  switch(key) {
    case "HOME":return "/backoffice";
    case "NEWS":return "/backoffice/news";
    case "ARTICLE":return "/backoffice/news?"+new URLSearchParams({bai:ref!});
    case "COMPOSE":return "/backoffice/news?copilot=compose";
    case "INVENTORY":return "/backoffice/inventory";
    case "WORK":case "ORDERS":{
      const query=new URLSearchParams();
      if(ref)query.set("id",ref);
      if(filter)query.set("copilot-filter",filter);
      return `/backoffice/orders${query.size?`?${query}`:""}`;
    }
    case "TABLES":return "/backoffice/reservations"+(ref?"?"+new URLSearchParams({table:ref}):"");
    case "INQUIRIES":return "/backoffice/delivery-inquiries"+(ref?"?"+new URLSearchParams({id:ref}):"");
    case "REPORTS":return "/backoffice/reports"+(filter?`?period=${filter}`:"");
    case "POS":return "/backoffice/pos";
    case "PRODUCT":return "/backoffice/copilot-menu?"+new URLSearchParams({mon:ref!});
    case "CATALOG":return "/backoffice/copilot-menu";
  }
}
export function needsManualNavigation(pathname:string,search:string){
  return pathname==="/backoffice/pos" || pathname==="/backoffice/reservations"&&new URLSearchParams(search).has("session")
    || /^\/manager\/(?:products|ingredients|categories|measurement-units)\/.+/.test(pathname);
}
