import { useEffect, useRef, useState, type FormEvent } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { getJson } from "../../shared/api/http";
import { ShellIcon } from "../../app/ShellIcon";
import { isUuid } from "../../shared/lib/uuid";
import { useSession } from "../../shared/session/sessionContext";
import { useCopilot, type Prepared } from "../copilot/context";
import { useBoundaryEpoch } from "../backoffice/hooks";
import { PageTitle } from "../backoffice/ui";
import { ArticleContent, newsMediaUrl, NewsTime } from "./ArticleContent";
import { adminNews, newsError, newsWrite } from "./adminApi";
import { categories, emptyDocument, parseIndexRow, parsePage, slugPattern, states, toSlug, type IndexRow } from "./model";
import { NewsEditor, newsEditorHref } from "./NewsEditor";

export function NewsAdminPage() {
  const {identity}=useSession();
  const epoch=useBoundaryEpoch();
  const [params]=useSearchParams();
  const id=params.get("bai");
  const scope=`${identity?.id ?? ""}:${epoch}`;
  if (params.get("copilot")==="compose") return <Staging key={scope} />;
  return id && isUuid(id)
    ? <NewsEditor key={`${scope}:${id}`} id={id} scope={scope} initialMode={params.get("xem")==="live"?"live":"edit"}/>
    : <Index key={scope} scope={scope}/>;
}

function Index({scope}:{scope:string}) {
  const {boundary}=useSession();
  const client=useQueryClient();
  const [params,setParams]=useSearchParams();
  const [open,setOpen]=useState(false);
  const [title,setTitle]=useState("");
  const [slug,setSlug]=useState("");
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const pending=useRef<AbortController|null>(null);
  const createId=useRef<string|null>(null);
  const search=params.get("q")??"";
  const state=params.get("trang-thai")??"";
  const category=params.get("loai")??"";
  const sort=params.get("sap-xep")==="published"?"published":"updated";
  const raw=Number(params.get("trang")??1);
  const page=Number.isSafeInteger(raw)&&raw>0&&raw<=10001?raw-1:0;
  const [term,setTerm]=useState(search);
  const query=useQuery({queryKey:["news-cms",scope,"index",search,state,category,sort,page],retry:false,gcTime:0,
    queryFn:({signal})=>getJson(`${adminNews}?${new URLSearchParams({q:search,status:state,category,sort,page:String(page)})}`,parsePage(parseIndexRow),signal)});
  useEffect(()=>{
    const off=boundary.subscribe(()=>pending.current?.abort());
    return ()=>{off();pending.current?.abort();};
  },[boundary]);

  function filter(key:string,value:string) {
    const next=new URLSearchParams(params);
    if(key!=="trang")next.delete("trang");
    if(value)next.set(key,value);else next.delete(key);
    setParams(next);
  }
  async function mutate(run:(signal:AbortSignal)=>Promise<void>) {
    if (pending.current)return;
    const controller=new AbortController();
    pending.current=controller;setError("");setBusy(true);
    try {
      await run(controller.signal);
      if(!controller.signal.aborted)await client.invalidateQueries({queryKey:["news-cms",scope,"index"]});
      void client.invalidateQueries({queryKey:["news"]});
    } catch(failure) { if(!controller.signal.aborted)setError(newsError(failure)); }
    finally {pending.current=null;if(!controller.signal.aborted)setBusy(false);}
  }
  function create(event:FormEvent) {
    event.preventDefault();
    if (!slugPattern.test(slug))return;
    createId.current??=crypto.randomUUID();
    const id=createId.current;
    void mutate(async signal=>{
      await newsWrite(boundary,adminNews,{id,slug,document:{...emptyDocument(),title}},signal,"POST",true);
      setParams({bai:id});
    });
  }
  function command(row:IndexRow,operation:string) {
    if(operation==="archive" && !window.confirm("Lưu trữ bài này và ẩn khỏi bảng tin?"))return;
    if(operation==="unpublish" && !window.confirm("Ẩn bài và hủy lịch xuất bản đang chờ?"))return;
    void mutate(async signal=>{
      const id=crypto.randomUUID();
      const body={expectedVersion:row.version,...(operation==="duplicate"?{id,slug:`${row.slug.slice(0,84).replace(/-$/,"")}-ban-${id.slice(0,8)}`}:{})};
      const result=await newsWrite(boundary,`${adminNews}/${row.id}/${operation}`,body,signal);
      if(operation==="duplicate")setParams({bai:result.id});
    });
  }
  return <section className="news-admin news-index">
    <div className="news-index-title">
      <PageTitle title="Bảng tin cửa hàng"/>
      <button className="news-admin-primary" type="button" aria-expanded={open} onClick={()=>setOpen(!open)}>+ Tạo bài viết</button>
    </div>
    {open && <form className="news-editor-pane news-editor-actions" onSubmit={create}>
      <label>Tiêu đề<input value={title} required maxLength={120} onChange={e=>{
        if(slug===toSlug(title) || !slug)setSlug(toSlug(e.target.value));
        setTitle(e.target.value);createId.current=null;
      }}/></label>
      <label>Đường dẫn<input required value={slug} pattern="[a-z0-9]+(?:-[a-z0-9]+)*" maxLength={100}
        onChange={e=>{setSlug(e.target.value);createId.current=null;}}/></label>
      <button type="submit" disabled={busy}>Tạo bản nháp</button>
    </form>}
    <div className="news-index-filters">
      <form className="news-index-search" role="search" onSubmit={event=>{event.preventDefault();filter("q",term.trim());}}>
        <label>Tìm tiêu đề hoặc đường dẫn<input type="search" maxLength={120} value={term} onChange={e=>setTerm(e.target.value)}/></label>
        <button type="submit">Tìm</button>
      </form>
      <label>Loại bài<select value={category} onChange={e=>filter("loai",e.target.value)}>
        <option value="">Tất cả</option>{Object.entries(categories).map(([value,label])=><option key={value} value={value}>{label}</option>)}
      </select></label>
      <label>Trạng thái<select value={state} onChange={e=>filter("trang-thai",e.target.value)}>
        <option value="">Tất cả</option>{Object.entries(states).map(([value,label])=><option key={value} value={value}>{label}</option>)}
      </select></label>
      <label>Sắp xếp<select value={sort} onChange={e=>filter("sap-xep",e.target.value)}>
        <option value="updated">Cập nhật gần nhất</option><option value="published">Xuất bản gần nhất</option>
      </select></label>
    </div>
    {query.isPending && <p role="status">Đang tải bài viết…</p>}
    {query.error && <div role="alert"><p>{newsError(query.error)}</p><button type="button" onClick={()=>void query.refetch()}>Thử lại</button></div>}
    {error && <div role="alert"><p>{error}</p><button type="button" onClick={()=>void query.refetch()}>Tải lại danh sách</button></div>}
    {query.data?.items.length===0 && <p>{search||state||category?"Không có bài phù hợp.":"Chưa có bài viết. Chọn Tạo bài viết để bắt đầu."}</p>}
    {!!query.data?.items.length && <>
      <div className="news-index-columns news-index-labels" aria-hidden="true">
        <span>Bài viết</span><span>Trạng thái</span><span>Cập nhật</span><span>Thao tác</span>
      </div>
      <ul className="news-admin-list" aria-label="Danh sách bài viết">
        {query.data.items.map(row=><li className="news-index-columns" key={row.id}>
          <div className="news-index-article">
            <div className="news-index-thumbnail" aria-hidden="true">
              {row.cover ? <img src={newsMediaUrl(row.cover.assetId,true)} alt="" loading="lazy"/> : <ShellIcon name="orders"/>}
            </div>
            <div className="news-index-name">
              <span>{categories[row.category]}</span>
              <Link to={newsEditorHref(row.id)}><strong>{row.title || "Bài chưa đặt tên"}</strong></Link>
              <span>{row.slug}</span>
            </div>
          </div>
          <div className="news-index-state">
            <span className="news-index-status" data-status={row.status}>{states[row.status]}</span>
            {row.draftChanged && <small>Có thay đổi nháp</small>}
            {row.pin!==null && <small>Ghim {row.pin}</small>}
          </div>
          <div className="news-index-time">
            <span className="news-index-mobile-label">Cập nhật</span>
            <NewsTime value={row.updatedAt}/>
            {row.scheduledAt && <small>Lên lịch <NewsTime value={row.scheduledAt}/></small>}
          </div>
          <div className="news-index-actions">
            {row.status==="PUBLISHED" && <Link to={`${newsEditorHref(row.id)}&xem=live`}>Xem bản công khai</Link>}
            <button type="button" disabled={busy} onClick={()=>command(row,"duplicate")}>Nhân bản</button>
            {row.status==="PUBLISHED" && <button type="button" disabled={busy} onClick={()=>command(row,"unpublish")}>Ẩn bài</button>}
            {row.status==="ARCHIVED" ? <button type="button" disabled={busy} onClick={()=>command(row,"restore")}>Khôi phục</button> :
              <button type="button" disabled={busy} onClick={()=>command(row,"archive")}>Lưu trữ</button>}
          </div>
        </li>)}
      </ul>
    </>}
    {(page>0 || query.data?.hasNext) && <nav className="news-editor-actions" aria-label="Trang bài viết">
      <button type="button" disabled={!page} onClick={()=>filter("trang",String(page))}>Trang trước</button>
      <span>Trang {page+1}</span>
      <button type="button" disabled={!query.data?.hasNext} onClick={()=>filter("trang",String(page+2))}>Trang sau</button>
    </nav>}
  </section>;
}

function Staging() {
  const copilot=useCopilot();
  const prepared=copilot?.prepared;
  return <section className="news-admin">
    <PageTitle title="Bản soạn tạm"/>
    <Link to="/backoffice/news">Về bảng tin</Link>
    {prepared ? <CreateFromProposal key={prepared.proposal.requestId} prepared={prepared} discard={copilot.discard}/> :
      <p>Chưa có đề xuất. {copilot?.active&&<button type="button" onClick={copilot.show}>Mở Mèo Trợ Lý</button>}</p>}
  </section>;
}

function CreateFromProposal({prepared,discard}:{prepared:Prepared;discard:()=>void}) {
  const {boundary}=useSession();
  const [,setParams]=useSearchParams();
  const [title,setTitle]=useState(prepared.document.title);
  const [slug,setSlug]=useState(toSlug(prepared.document.title));
  const [error,setError]=useState("");
  const [busy,setBusy]=useState(false);
  const pending=useRef<AbortController|null>(null);
  const id=useRef(crypto.randomUUID());
  useEffect(()=>{
    const off=boundary.subscribe(()=>pending.current?.abort());
    return ()=>{off();pending.current?.abort();};
  },[boundary]);
  async function create(event:FormEvent) {
    event.preventDefault();
    if(pending.current||!title.trim()||!slugPattern.test(slug)||!window.confirm("Tạo bản nháp từ đề xuất này?"))return;
    const controller=new AbortController();
    pending.current=controller;setBusy(true);setError("");
    try {
      const post=await newsWrite(boundary,adminNews,{id:id.current,slug,document:{...prepared.document,title:title.trim()}},controller.signal,"POST",true);
      if(controller.signal.aborted)return;
      setParams({bai:post.id});
      discard();
    } catch(failure) {
      if(!controller.signal.aborted)setError(newsError(failure));
    } finally {
      pending.current=null;
      if(!controller.signal.aborted)setBusy(false);
    }
  }
  return <>
    <form className="news-editor-pane news-editor-actions" onSubmit={event=>void create(event)}>
      <label>Tiêu đề<input required maxLength={120} disabled={busy} value={title} onChange={event=>{
        const next=event.target.value;
        if(!slug||slug===toSlug(title))setSlug(toSlug(next));
        setTitle(next);
      }}/></label>
      <label>Đường dẫn<input required maxLength={100} pattern="[a-z0-9]+(?:-[a-z0-9]+)*" disabled={busy}
        value={slug} onChange={event=>setSlug(event.target.value)}/></label>
      <button className="news-admin-primary" type="submit" disabled={busy}>{busy?"Đang tạo…":"Tạo bản nháp"}</button>
    </form>
    {error&&<p role="alert">{error}</p>}
    <ArticleContent document={{...prepared.document,title}} preview/>
  </>;
}
