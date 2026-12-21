import { useCallback, useEffect, useRef, useState, type DragEvent, type KeyboardEvent } from "react";
import { Link, useBlocker } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ApiError, getJson } from "../../shared/api/http";
import { useSession } from "../../shared/session/sessionContext";
import { useCopilot } from "../copilot/context";
import { applyProposal, type Application, type Proposal } from "./contentAi";
import { ArticleContent, BlockContent, NewsTime } from "./ArticleContent";
import { BlockInspector, ImageField } from "./BlockInspector";
import { adminNews, newsError, newsWrite } from "./adminApi";
import { blockLabels, categories, cloneBlock, documentKey, incompleteBlock, makeBlock, move, parseHistory, parsePost, slugPattern, states, toSlug, type Block, type Document, type Post, type Revision, type SimpleBlock } from "./model";
import "./news-admin.css";

const palette=Object.keys(blockLabels) as Block["type"][];
const sections=[
  {label:"Văn bản",types:palette.slice(0,4)},
  {label:"Media",types:palette.slice(4,6)},
  {label:"Liên kết và món",types:palette.slice(6,8)},
  {label:"Bố cục",types:palette.slice(8)},
];
const canvasKey="application/x-doancnpm-news-block";
const newKey="application/x-doancnpm-news-insert";
const board="/backoffice/news";
type Draft={document:Document;slug:string};
type History={past:Draft[];current:Draft;future:Draft[];revision:number};
type Mode="edit"|"preview"|"live";
const coordinate=(path:string)=>`${board}?bai=${encodeURIComponent(path)}`;
const localInstant=(value:string)=>{
  if (!value) return null;
  const date=new Date(`${value}:00+07:00`);
  return Number.isFinite(date.valueOf()) ? date.toISOString() : null;
};

function nextHistory(previous:History, value:Draft, coalesce:boolean):History {
  return {past:coalesce?previous.past:[...previous.past.slice(-29),previous.current],current:value,future:[],revision:previous.revision+1};
}
function roll(previous:History, direction:"undo"|"redo"):History {
  if(direction==="undo" && previous.past.length) return {
    past:previous.past.slice(0,-1),current:previous.past.at(-1)!,future:[previous.current,...previous.future],revision:previous.revision+1,
  };
  if(direction==="redo" && previous.future.length) return {
    past:[...previous.past,previous.current],current:previous.future[0]!,future:previous.future.slice(1),revision:previous.revision+1,
  };
  return previous;
}
export const editorHistory = { nextHistory, roll };

export function NewsEditor({id,scope,initialMode="edit"}:{id:string;scope:string;initialMode?:Mode}) {
  const query=useQuery({queryKey:["news-cms",scope,id],gcTime:0,retry:false,
    queryFn:({signal})=>getJson(`${adminNews}/${id}`,parsePost,signal)});
  if(query.isPending)return <p role="status">Đang tải bài viết…</p>;
  if(!query.data)return <div role="alert"><p>{newsError(query.error)}</p><button type="button" onClick={()=>void query.refetch()}>Thử lại</button> <Link to={board}>Về bảng tin</Link></div>;
  return <Editor key={id} initial={query.data} scope={scope} initialMode={initialMode}/>;
}

function Editor({initial,scope,initialMode}:{initial:Post;scope:string;initialMode:Mode}) {
  const {boundary}=useSession();
  const client=useQueryClient();
  const [post,setPost]=useState(initial);
  const [history,setHistory]=useState<History>({past:[],current:{document:initial.draft,slug:initial.slug},future:[],revision:0});
  const [selected,setSelected]=useState<string|null>(null);
  const copilot=useCopilot();
  const registerCopilot=copilot?.register;
  const [aiHold,setAiHold]=useState<string|null>(null);
  const [tool,setTool]=useState<"palette"|"inspector"|null>(null);
  const [mode,setMode]=useState<Mode>(initialMode);
  const [width,setWidth]=useState(1200);
  const [busy,setBusy]=useState<"autosave"|"command"|null>(null);
  const [error,setError]=useState("");
  const [conflict,setConflict]=useState(false);
  const [notice,setNotice]=useState("");
  const [schedule,setSchedule]=useState(false);
  const [start,setStart]=useState("");
  const [until,setUntil]=useState("");
  const [pin,setPin]=useState<number|null>(initial.pin);
  const [historyPage,setHistoryPage]=useState<number|null>(null);
  const lastEdit=useRef(0);
  const action=useRef<AbortController|null>(null);
  const focusBlock=useRef<string|null>(null);
  const doc=history.current.document;
  const slug=history.current.slug;
  const dirty=slug!==post.slug || documentKey(doc)!==documentKey(post.draft);
  const archived=post.status==="ARCHIVED";
  const blocked=useBlocker(({currentLocation,nextLocation})=>nextLocation.pathname!=="/login" && (dirty || !!action.current) &&
    (currentLocation.pathname!==nextLocation.pathname || currentLocation.search!==nextLocation.search));
  const historyQuery=useQuery({queryKey:["news-cms",scope,"revisions",post.id,historyPage],gcTime:0,
    enabled:historyPage!==null,retry:false,queryFn:({signal})=>getJson(`${adminNews}/${post.id}/revisions?page=${historyPage??0}`,parseHistory,signal)});
  const selectedRoot=doc.blocks.find(block=>block.id===selected);
  const selectedChild=doc.blocks.flatMap(block=>block.type==="columns"?block.columns.flat():[]).find(block=>block.id===selected);
  const inspector=selectedRoot??selectedChild;
  const aiAnchor={version:post.version,revision:String(history.revision),blockId:inspector?.id??null};
  function applyAi(proposal:Proposal,operation:Application) {
    if(archived || conflict || busy==="command")return false;
    const next=applyProposal(doc,proposal,operation,aiAnchor);
    if(!next)return false;
    change({document:next,slug},false);
    setMode("edit");
    if(!next.blocks.some(block=>block.id===selected || block.type==="columns" && block.columns.flat().some(child=>child.id===selected)))
      setSelected(null);
    return true;
  }

  const applyAiRef=useRef(applyAi);
  useEffect(()=>{applyAiRef.current=applyAi;});
  useEffect(()=>{
    if(archived)return;
    return registerCopilot?.({post:post.id,document:doc,
      anchor:{version:post.version,revision:String(history.revision),blockId:inspector?.id??null},
      selected:inspector??null,canAsk:!busy&&!conflict,dirty:dirty||!!busy,
      apply:(proposal,operation)=>applyAiRef.current(proposal,operation),hold:setAiHold});
  },[archived,registerCopilot,post.id,post.version,history.revision,doc,inspector,busy,conflict,dirty]);

  useEffect(()=>{
    const off=boundary.subscribe(()=>action.current?.abort());
    return ()=>{off();action.current?.abort();};
  },[boundary]);
  useEffect(()=>{
    if(!dirty)return;
    const protect=(event:BeforeUnloadEvent)=>{event.preventDefault();};
    window.addEventListener("beforeunload",protect);
    return ()=>window.removeEventListener("beforeunload",protect);
  },[dirty]);
  useEffect(()=>{
    const id=focusBlock.current;
    if (id) {
      document.getElementById(`news-block-${id}`)?.focus();
      focusBlock.current=null;
    }
  },[doc]);

  const perform=useCallback(async (kind:"autosave"|"command", work:(signal:AbortSignal)=>Promise<void>)=>{
    if(action.current)return;
    const controller=new AbortController();
    action.current=controller;setBusy(kind);setError("");setNotice("");
    try { await work(controller.signal); }
    catch(failure) {
      if(!controller.signal.aborted){
        setError(newsError(failure));
        if(failure instanceof ApiError && failure.status===409)setConflict(true);
      }
    } finally {
      action.current=null;
      if(!controller.signal.aborted)setBusy(null);
    }
  },[]);

  const accept=useCallback((saved:Post,signal:AbortSignal)=>{
    if(signal.aborted)return;
    setPost(saved);
    void client.invalidateQueries({queryKey:["news-cms",scope,"index"]});
    void client.invalidateQueries({queryKey:["news-cms",scope,"revisions",saved.id]});
  },[client,scope]);

  const save=useCallback((version:string,snapshot:boolean,signal:AbortSignal)=>{
    return newsWrite(boundary,`${adminNews}/${post.id}/draft`,{
      expectedVersion:version,slug,document:doc,snapshot,
    },signal,"PUT");
  },[boundary,post.id,slug,doc]);

  useEffect(()=>{
    if(!dirty || busy || error || archived || conflict || aiHold===String(history.revision) || !slugPattern.test(slug))return;
    const timer=window.setTimeout(()=>void perform("autosave",async signal=>{
      accept(await save(post.version,false,signal),signal);
    }),850);
    return ()=>window.clearTimeout(timer);
  },[accept,aiHold,archived,busy,conflict,dirty,error,history.revision,perform,post.version,save,slug]);

  function change(value:Draft,typing=false) {
    if(archived || busy==="command")return;
    const now=Date.now(),coalesce=typing && now-lastEdit.current<450;
    setHistory(previous=>nextHistory(previous,value,coalesce));
    lastEdit.current=typing?now:0;
  }
  function patch(next:Partial<Document>,typing=false) { change({slug,document:{...doc,...next}},typing); }
  function updateBlock(next:Block,typing=true) {
    patch({blocks:doc.blocks.map(block=>{
      if(block.id===next.id)return next;
      if(block.type!=="columns" || next.type==="columns")return block;
      return {...block,columns:[
        block.columns[0].map(child=>child.id===next.id?next:child),
        block.columns[1].map(child=>child.id===next.id?next:child),
      ]};
    })},typing);
  }
  function insert(type:Block["type"],index=doc.blocks.length) {
    if(doc.blocks.length>=60)return;
    const block=makeBlock(type);
    setSelected(block.id);focusBlock.current=block.id;
    patch({blocks:[...doc.blocks.slice(0,index),block,...doc.blocks.slice(index)]});
  }
  function drop(event:DragEvent,index:number) {
    event.preventDefault();
    if (busy==="command" || archived) return;
    const type=event.dataTransfer.getData(newKey) as Block["type"];
    if(palette.includes(type)){insert(type,index);return;}
    const from=doc.blocks.findIndex(block=>block.id===event.dataTransfer.getData(canvasKey));
    if(from>=0)patch({blocks:move(doc.blocks,from,index>from?index-1:index)});
  }
  function moveRoot(from:number,to:number) {patch({blocks:move(doc.blocks,from,to)});}
  function deleteRoot(index:number) {
    if (selected===doc.blocks[index]?.id) setSelected(null);
    const blocks=doc.blocks.filter((_,i)=>i!==index);
    focusBlock.current=blocks[Math.min(index,blocks.length-1)]?.id??null;
    patch({blocks});
  }
  function saveNow() {
    if(archived || conflict || !slugPattern.test(slug))return;
    void perform("command",async signal=>{
      accept(await save(post.version,true,signal),signal);
      setNotice("Đã lưu một bản nháp vào lịch sử.");
    });
  }
  function publish(operation:"publish"|"schedule") {
    if (conflict || archived || !slugPattern.test(slug))return;
    if (!doc.title.trim() || !doc.cover || !doc.cover.decorative && !doc.cover.alt.trim() || !doc.blocks.length) {
      setMode("edit");setSelected(null);setTool("inspector");
      setError("Cần tiêu đề, ảnh bìa có mô tả hoặc được đánh dấu trang trí, và ít nhất một block.");return;
    }
    const incomplete=doc.blocks.map(incompleteBlock).find(Boolean);
    if(incomplete){
      const parent=doc.blocks.find(block=>block.id===incomplete || block.type==="columns" && block.columns.flat().some(child=>child.id===incomplete));
      setMode("edit");setSelected(incomplete);setTool("inspector");
      requestAnimationFrame(()=>document.getElementById(`news-block-${parent?.id}`)?.focus());
      setError("Hoàn thiện block đang chọn trước khi xuất bản.");return;
    }
    if (operation==="schedule" && !localInstant(start)) {setError("Chọn thời gian xuất bản trong tương lai theo giờ Việt Nam.");return;}
    if (until && (!localInstant(until) || operation==="schedule" && localInstant(until)!<=localInstant(start)!)) {
      setError("Thời điểm ẩn bài phải sau thời điểm xuất bản.");return;
    }
    void perform("command",async signal=>{
      const saved=await save(post.version,true,signal);
      accept(saved,signal);
      const revisions=await getJson(`${adminNews}/${post.id}/revisions`,parseHistory,signal);
      const revision=revisions.find(value=>String(value.sequence)===saved.version);
      if(!revision)throw new ApiError("http",409);
      const published=await newsWrite(boundary,`${adminNews}/${post.id}/${operation}`,{
        expectedVersion:saved.version,revisionId:revision.id,until:localInstant(until),
        ...(operation==="schedule"?{at:localInstant(start)}:{}),
      },signal);
      accept(published,signal);
      setSchedule(false);setStart("");setUntil("");
      setNotice(operation==="schedule"?"Đã lên lịch cho bản vừa lưu.":"Bài đã được xuất bản.");
      void client.invalidateQueries({queryKey:["news"]});
    });
  }
  function command(operation:string,props:object={},confirmMessage?:string) {
    if(conflict || confirmMessage && !window.confirm(confirmMessage))return;
    void perform("command",async signal=>{
      const saved=await newsWrite(boundary,`${adminNews}/${post.id}/${operation}`,{expectedVersion:post.version,...props},signal);
      accept(saved,signal);
      if(operation==="restore-revision")setHistory(value=>({past:[],current:{document:saved.draft,slug:saved.slug},future:[],revision:value.revision+1}));
      setPin(saved.pin);setNotice("Đã cập nhật bài viết.");
      void client.invalidateQueries({queryKey:["news"]});
    });
  }
  function reload() {
    if(dirty&&!window.confirm("Tải bản máy chủ và bỏ các thay đổi đang lưu trong tab này?"))return;
    void perform("command",async signal=>{
      const fresh=await getJson(`${adminNews}/${post.id}`,parsePost,signal);
      accept(fresh,signal);setPin(fresh.pin);
      setHistory(value=>({past:[],current:{document:fresh.draft,slug:fresh.slug},future:[],revision:value.revision+1}));
      setConflict(false);
    });
  }
  function keyboard(event:KeyboardEvent) {
    if(!event.ctrlKey && !event.metaKey || archived || busy==="command")return;
    const key=event.key.toLowerCase();
    if(key==="s"){event.preventDefault();saveNow();}
    if(key==="z"){event.preventDefault();setHistory(value=>roll(value,event.shiftKey?"redo":"undo"));}
  }
  function dropSlot(index:number) {return <div className="news-drop-slot" onDragOver={e=>e.preventDefault()} onDrop={e=>drop(e,index)}/>;}
  function renderChild(parent:Extract<Block,{type:"columns"}>,column:0|1,child:SimpleBlock,index:number) {
    function replace(children:SimpleBlock[]) {
      const columns:[SimpleBlock[],SimpleBlock[]]=[...parent.columns];
      columns[column]=children;updateBlock({...parent,columns},false);
    }
    const items=parent.columns[column];
    return <section className="news-editor-child" key={child.id} data-selected={child.id===selected}>
      <div className="news-editor-actions">
        <button type="button" onClick={()=>{setSelected(child.id);setTool("inspector");}}>{blockLabels[child.type]}</button>
        <button type="button" aria-label="Đưa block con lên" disabled={!index} onClick={()=>replace(move(items,index,index-1))}>↑</button>
        <button type="button" aria-label="Đưa block con xuống" disabled={index===items.length-1} onClick={()=>replace(move(items,index,index+1))}>↓</button>
        <button type="button" disabled={items.length>=8} onClick={()=>{
          const copy=cloneBlock(child);
          if(copy.type==="columns")return;
          replace([...items.slice(0,index+1),copy,...items.slice(index+1)]);setSelected(copy.id);
        }}>Nhân đôi</button>
        <button type="button" onClick={()=>replace(items.filter((_,i)=>i!==index))}>Bỏ</button>
      </div>
      <div className="news-document"><BlockContent block={child} preview/></div>
      {child.id===selected && <BlockInspector block={child} update={updateBlock} canvas/>}
    </section>;
  }

  return <section className="news-editor" onKeyDown={keyboard}>
    <header className="news-editor-top">
      <Link to={board}>← Bảng tin cửa hàng</Link>
      <h2>{doc.title || "Bài chưa đặt tên"}</h2>
      <p>{states[post.status]}{post.status==="PUBLISHED" && post.scheduledAt && " · Có bản cập nhật đã lên lịch"}
        {post.scheduledAt && <> · <NewsTime value={post.scheduledAt}/></>}
      </p>
      <p role="status">{busy==="autosave"?"Đang tự lưu…":busy?"Đang cập nhật…":notice || (dirty?"Có thay đổi chưa lưu":"Bản nháp đã lưu")}</p>
      {error && <div role="alert"><p>{error}</p>{conflict
        ? <button type="button" onClick={reload}>Tải bản máy chủ</button>
        : <button type="button" disabled={archived || !!busy} onClick={saveNow}>Thử lưu lại</button>}</div>}
      <div className="news-editor-actions">
        <button type="button" disabled={!!busy || archived || !history.past.length} onClick={()=>setHistory(value=>roll(value,"undo"))}>Hoàn tác</button>
        <button type="button" disabled={!!busy || archived || !history.future.length} onClick={()=>setHistory(value=>roll(value,"redo"))}>Làm lại</button>
        <button type="button" aria-pressed={mode==="edit"} onClick={()=>setMode("edit")}>Chỉnh sửa</button>
        <button type="button" aria-pressed={mode==="preview"} onClick={()=>setMode("preview")}>Xem nháp</button>
        {post.live && <button type="button" aria-pressed={mode==="live"} onClick={()=>setMode("live")}>Bản công khai</button>}
        {!archived && <>
          {copilot?.active&&<button type="button" onClick={copilot.show}>Mèo Trợ Lý</button>}
          <button type="button" disabled={!!busy || conflict} onClick={saveNow}>Lưu nháp</button>
          <button type="button" className="news-admin-primary" disabled={!!busy || conflict} onClick={()=>publish("publish")}>{post.live?"Cập nhật xuất bản":"Xuất bản"}</button>
        </>}
      </div>
      {schedule && !archived && <div className="news-editor-actions">
        <label>Xuất bản (giờ Việt Nam)<input type="datetime-local" value={start} onChange={e=>setStart(e.target.value)}/></label>
        <label>Ẩn bài (tùy chọn)<input type="datetime-local" value={until} onChange={e=>setUntil(e.target.value)}/></label>
        <button type="button" disabled={!!busy||conflict||!start} onClick={()=>publish("schedule")}>Lưu lịch</button>
      </div>}
      <details className="news-secondary"><summary>Thao tác bài viết</summary><div className="news-editor-actions">
        <button type="button" aria-expanded={historyPage!==null} onClick={()=>setHistoryPage(historyPage===null?0:null)}>Lịch sử</button>
        {!archived&&<button type="button" aria-expanded={schedule} disabled={!!busy || conflict} onClick={()=>setSchedule(!schedule)}>Lên lịch</button>}
        {post.scheduledAt && <button type="button" disabled={!!busy || conflict} onClick={()=>command("cancel-schedule")}>Hủy lịch</button>}
        {post.live && <button type="button" disabled={!!busy || conflict} onClick={()=>command("unpublish",{},"Ẩn bài công khai và hủy lịch xuất bản của bài này?")}>Ẩn bài</button>}
        {archived
          ? <button type="button" disabled={!!busy || conflict} onClick={()=>command("restore")}>Khôi phục để chỉnh sửa</button>
          : <button type="button" disabled={!!busy || conflict || dirty} onClick={()=>command("archive",{},"Lưu trữ bài và ẩn khỏi bảng tin công khai?")}>Lưu trữ</button>}
        {post.live && <>
          <label>Vị trí ghim<select value={pin??""} onChange={e=>setPin(e.target.value?Number(e.target.value):null)}>
            <option value="">Không ghim</option><option value="1">1</option><option value="2">2</option><option value="3">3</option>
          </select></label>
          <button type="button" disabled={!!busy || conflict || post.pin===pin} onClick={()=>command("pin",{rank:pin})}>Lưu vị trí ghim</button>
        </>}
      </div></details>
    </header>
    {blocked.state==="blocked" && <div className="news-editor-pane" role="alert">
      <p>Có thay đổi chưa lưu hoặc thao tác đang chạy.</p>
      <button type="button" onClick={()=>blocked.reset()}>Ở lại</button>{" "}
      <button type="button" onClick={()=>blocked.proceed()}>Rời trình chỉnh sửa</button>
    </div>}
    {historyPage!==null && <section className="news-editor-pane">
      <h3>Lịch sử bản lưu</h3>
      {historyQuery.isPending && <p role="status">Đang tải lịch sử…</p>}
      {historyQuery.error && <p role="alert">{newsError(historyQuery.error)}</p>}
      {historyQuery.data?.length===0 && <p>Chưa có bản lưu ở trang này.</p>}
      <ul>{historyQuery.data?.map((revision:Revision)=><li key={revision.id}>
        Bản {revision.sequence} · <NewsTime value={revision.createdAt}/> · {revision.document.title || "Bài chưa đặt tên"}{" "}
        <button type="button" disabled={!!busy || conflict || archived} onClick={()=>command("restore-revision",{revisionId:revision.id},
          "Đưa bản lưu này vào bản nháp hiện tại? Bản công khai vẫn giữ nguyên.")}>Khôi phục vào nháp</button>
      </li>)}</ul>
      <button type="button" disabled={!historyPage} onClick={()=>setHistoryPage(historyPage-1)}>Trang trước</button>{" "}
      <button type="button" disabled={historyQuery.data?.length!==10} onClick={()=>setHistoryPage(historyPage+1)}>Trang sau</button>
    </section>}
    <div className="news-editor-content">
    {mode!=="edit" ? <section className="news-editor-preview">
      <div className="news-editor-actions" role="group" aria-label="Kích thước xem trước">
        {([[1200,"Máy tính"],[768,"Máy tính bảng"],[390,"Điện thoại"]] as const).map(([value,label])=>
          <button key={value} type="button" aria-pressed={width===value} onClick={()=>setWidth(value)}>{label}</button>)}
      </div>
      <div className="news-editor-preview-scroll"><div style={{width}}>
        {mode==="live" ? post.live && <ArticleContent document={post.live} preview {...(post.publishedAt?{publishedAt:post.publishedAt}:{})}/> :
          <ArticleContent document={doc} preview/>}
      </div></div>
    </section> : <fieldset className="news-editor-workspace" disabled={archived || busy==="command"}>
      <legend className="sr-only">Trình chỉnh sửa bài viết</legend>
      <div className="news-editor-mobile-tools">
        <button type="button" aria-expanded={tool==="palette"} onClick={()=>setTool(tool==="palette"?null:"palette")}>Thêm khối</button>
        <button type="button" aria-expanded={tool==="inspector"} onClick={()=>setTool(tool==="inspector"?null:"inspector")}>Thuộc tính</button>
      </div>
      <aside className="news-editor-pane news-palette" data-expanded={tool==="palette"}>
        <h3>Thêm khối</h3>
        {sections.map(section=><div key={section.label}>
          <h4>{section.label}</h4>
          {section.types.map(type=><button key={type} type="button" disabled={doc.blocks.length>=60}
            draggable={!archived} onDragStart={event=>event.dataTransfer.setData(newKey,type)}
            onClick={()=>insert(type)}>{blockLabels[type]}</button>)}
        </div>)}
      </aside>
      <div className="news-editor-pane news-canvas">
        <h3>Nội dung bài</h3>
        {!doc.blocks.length && <p>Chọn một block hoặc kéo từ bảng bên cạnh vào đây.</p>}
        {doc.blocks.map((block,index)=><div key={block.id}>
          {dropSlot(index)}
          <section className="news-editor-block" data-selected={selected===block.id}>
            <div className="news-editor-actions">
              <button type="button" id={`news-block-${block.id}`} aria-pressed={selected===block.id} onClick={()=>{setSelected(block.id);setTool("inspector");}}>{blockLabels[block.type]}</button>
              <button type="button" draggable={!archived} onDragStart={event=>event.dataTransfer.setData(canvasKey,block.id)}
                onClick={()=>{setSelected(block.id);setTool("inspector");}} aria-label="Kéo block để đổi thứ tự">↕</button>
              <button type="button" disabled={!index} aria-label="Đưa block lên" onClick={()=>moveRoot(index,index-1)}>↑</button>
              <button type="button" disabled={index===doc.blocks.length-1} aria-label="Đưa block xuống" onClick={()=>moveRoot(index,index+1)}>↓</button>
              <button type="button" disabled={doc.blocks.length>=60} onClick={()=>{
                const copy=cloneBlock(block);setSelected(copy.id);focusBlock.current=copy.id;
                patch({blocks:[...doc.blocks.slice(0,index+1),copy,...doc.blocks.slice(index+1)]});
              }}>Nhân đôi</button>
              <button type="button" onClick={()=>deleteRoot(index)}>Bỏ block</button>
            </div>
            {block.type==="columns" ? <div className="news-columns" data-ratio={block.attrs.ratio}>
              {([0,1] as const).map(column=><div key={column}>
                <h4>Cột {column+1}</h4>
                {block.columns[column].map((child,i)=>renderChild(block,column,child,i))}
                <label>Thêm trong cột<select value="" disabled={block.columns[column].length>=8} onChange={event=>{
                  if(!event.target.value)return;
                  const child=makeBlock(event.target.value as SimpleBlock["type"]);
                  if(child.type==="columns")return;
                  const columns:[SimpleBlock[],SimpleBlock[]]=[...block.columns];columns[column]=[...columns[column],child];
                  updateBlock({...block,columns},false);setSelected(child.id);
                }}><option value="">Chọn block</option>{(["heading","paragraph","image","product","button"] as const).map(type=><option key={type} value={type}>{blockLabels[type]}</option>)}</select></label>
              </div>)}
            </div> : <div className="news-document"><BlockContent block={block} preview/></div>}
            {selected===block.id && <BlockInspector block={block} update={updateBlock} canvas/>}
          </section>
          <label className="news-insert">Chèn phía dưới<select value="" disabled={doc.blocks.length>=60} onChange={event=>{if(event.target.value)insert(event.target.value as Block["type"],index+1);}}>
            <option value="">Chọn block</option>{palette.map(type=><option key={type} value={type}>{blockLabels[type]}</option>)}
          </select></label>
        </div>)}
        {dropSlot(doc.blocks.length)}
      </div>
      <aside className="news-editor-pane news-inspector" data-expanded={tool==="inspector"}>
        <h3>{inspector?blockLabels[inspector.type]:"Thông tin bài viết"}</h3>
        {inspector ? <>
          <button type="button" onClick={()=>setSelected(null)}>Thông tin bài viết</button>
          <BlockInspector key={inspector.id} block={inspector} update={updateBlock}/>
        </> : <>
          <label>Tiêu đề<input maxLength={120} value={doc.title} onChange={e=>{
            const title=e.target.value;
            change({document:{...doc,title},slug:!post.slugLocked && (slug===toSlug(doc.title) || !slug)?toSlug(title):slug},true);
          }}/></label>
          <label>Tóm tắt<textarea rows={3} maxLength={300} value={doc.excerpt} onChange={e=>patch({excerpt:e.target.value},true)}/></label>
          <label>Loại bài<select value={doc.category} onChange={e=>patch({category:e.target.value as Document["category"]})}>
            {Object.entries(categories).map(([key,label])=><option key={key} value={key}>{label}</option>)}
          </select></label>
          <label>Slug<input maxLength={100} readOnly={post.slugLocked} value={slug} onChange={e=>change({document:doc,slug:e.target.value},true)}/></label>
          {!slugPattern.test(slug) && <p>Slug chỉ gồm chữ thường, số và dấu gạch nối.</p>}
          <ImageField label="Ảnh bìa" value={doc.cover} onChange={cover=>patch({cover})}/>
        </>}
      </aside>
    </fieldset>}
    </div>
  </section>;
}

export const newsEditorHref = coordinate;
