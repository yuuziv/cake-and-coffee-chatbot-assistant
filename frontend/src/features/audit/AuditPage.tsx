import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ApiError, getJson } from "../../shared/api/http";
import { sessionKey } from "../../shared/session/api";
import { PageTitle } from "../../app/PageTitle";
import { AuditNavigation } from "./AuditNavigation";
import { AuditGate } from "./AuditGate";
import { useAuditScope } from "./auditContext";
import { auditKey, clearAudit } from "./access";
import { auditDomainLabels, isAuditDomain, parseAuditPage, recentAuditDates, validAuditCursor, validAuditRange, type AuditFilter, type AuditReference } from "./contracts";

const projectionNote="Nhật ký chỉ hiển thị các sự kiện được ghi nhận. Xem trạng thái thanh toán và giao nhận tại đơn hàng.";
function referenceText(ref: AuditReference) { return ref.kind==="REDACTED"?"Đã ẩn":ref.value; }
const outcomeLabels={SUCCESS:"Thành công",FAILURE:"Thất bại",DENIED:"Bị từ chối"};
function auditError(error: unknown) {
  if(!(error instanceof ApiError))return "Chưa thể đọc nhật ký.";
  if(error.kind==="invalid-data"||error.kind==="invalid-json")return "Chưa tải được nhật ký. Vui lòng thử lại.";
  if(error.kind==="timeout"||error.kind==="network")return "Kết nối đọc nhật ký bị gián đoạn. Vui lòng thử lại.";
  return error.status===400?"Bộ lọc nhật ký chưa hợp lệ.":error.status===401?"Phiên truy cập cần xác minh lại.":error.status===403?"Bạn chưa có quyền xem nhật ký này.":error.status===426?"Cần kết nối HTTPS an toàn để đọc nhật ký.":"Dịch vụ nhật ký tạm thời chưa sẵn sàng.";
}
export function AuditRoute() {
  const [params]=useSearchParams();
  const initialDomain=params.get("domain");
  const validRoute=[...params.keys()].every(k=>k==="domain")&&params.getAll("domain").length<=1&&(initialDomain===null||isAuditDomain(initialDomain));
  const [selection,setSelection]=useState<{filter:AuditFilter;generation:number}|null>(null);
  const [denied,setDenied]=useState<number|null>(null);
  return <AuditGate>{validRoute?<AuditContent initialDomain={isAuditDomain(initialDomain)?initialDomain:undefined} selection={selection} denied={denied}
    apply={filter=>{setDenied(null);setSelection(old=>({filter,generation:(old?.generation??0)+1}));}}
    onDenied={status=>setDenied(status)} clearDenied={()=>setDenied(null)} />:<p className="admin-gate" role="alert">Đường dẫn nhật ký chưa hợp lệ.</p>}</AuditGate>;
}
function AuditContent({initialDomain,selection,denied,apply,onDenied,clearDenied}:{initialDomain:"SYSTEM"|"BUSINESS"|undefined;selection:{filter:AuditFilter;generation:number}|null;denied:number|null;apply:(filter:AuditFilter)=>void;onDenied:(status:number)=>void;clearDenied:()=>void}) {
  const scope=useAuditScope(),client=useQueryClient();
  const [draft,setDraft]=useState(()=>({...recentAuditDates(),...selection?.filter,domain:selection?.filter.domain??initialDomain??scope.domains[0]!}));
  const [validation,setValidation]=useState("");
  const alert=useRef<HTMLParagraphElement>(null);
  useEffect(()=>{if(validation)alert.current?.focus();},[validation]);
  const canSelect=scope.domains.includes(draft.domain);
  const filter=selection?.filter;
  function submit(event:FormEvent) {
    event.preventDefault();
    if(!canSelect){setValidation("Bạn không được phép đọc phạm vi đã chọn.");return;}
    if(!validAuditRange(draft.from,draft.through)){setValidation("Ngày phải hợp lệ, từ ngày không sau đến ngày và tối đa 31 ngày lịch gồm cả hai đầu.");return;}
    setValidation("");apply(draft);
  }
  return <section className="admin-shell audit-shell">
    <PageTitle title="Nhật ký hệ thống" />
    <header className="admin-shell__header"><div><p className="admin-eyebrow">Nhật ký chỉ đọc</p><h1 data-route-heading tabIndex={-1}>Nhật ký hệ thống</h1><p>Tra cứu theo ngày Việt Nam tối đa 31 ngày mỗi lượt.</p></div><Link className="button button--secondary" to="/">Về trang chủ</Link></header>
    <AuditNavigation />
    <p className="audit-projection-note">{projectionNote}</p>
    <form aria-label="Bộ lọc nhật ký" className="audit-filters" noValidate onSubmit={submit}>
      <label>Phạm vi<select value={canSelect?draft.domain:""} onChange={e=>{if(isAuditDomain(e.target.value))setDraft({...draft,domain:e.target.value});}}><option value="" disabled>Chọn phạm vi được phép</option>{scope.domains.map(d=><option value={d} key={d}>{auditDomainLabels[d]}</option>)}</select></label>
      <label>Từ ngày<input type="date" min="0001-01-01" max="9999-12-31" value={draft.from} onChange={e=>setDraft({...draft,from:e.target.value})} required /></label>
      <label>Đến ngày<input type="date" min="0001-01-01" max="9999-12-31" value={draft.through} onChange={e=>setDraft({...draft,through:e.target.value})} required /></label>
      <button className="button button--primary">Áp dụng bộ lọc</button>
    </form>
    {!canSelect&&(!filter||scope.domains.includes(filter.domain))&&<p role="alert">Bạn không được phép đọc phạm vi đã chọn.</p>}
    {validation&&<p role="alert" ref={alert} tabIndex={-1}>{validation}</p>}
    {!filter?<p role="status">Áp dụng bộ lọc để đọc metadata nhật ký.</p>:!scope.domains.includes(filter.domain)?<p role="alert">Bạn không được phép đọc phạm vi đã chọn.</p>:filter.domain!==draft.domain||filter.from!==draft.from||filter.through!==draft.through?<p role="status">Bộ lọc đã thay đổi. Áp dụng để đọc metadata với cursor mới.</p>:denied!==null?<div role="alert"><p>{auditError(new ApiError("http",denied))}</p><button className="button" onClick={()=>void client.invalidateQueries({queryKey:sessionKey,exact:true}).then(clearDenied)}>Kiểm tra lại phiên</button></div>:<AuditResults key={`${scope.key}/${selection.generation}`} filter={filter} onDenied={onDenied} />}
  </section>;
}
function AuditResults({filter,onDenied}:{filter:AuditFilter;onDenied:(status:number)=>void}) {
  const scope=useAuditScope(),client=useQueryClient();
  const [history,setHistory]=useState(["0"]),[index,setIndex]=useState(0);
  const after=history[index]!;
  const query=useQuery({queryKey:[...auditKey,scope.key,filter.domain,filter.from,filter.through,after],
    queryFn:async({signal})=>{if(!validAuditCursor(after))throw new ApiError("invalid-data");scope.assertCurrent(filter.domain);const params=new URLSearchParams({...filter,after,limit:"50"});const data=await getJson(`/audit/events?${params}`,v=>parseAuditPage(v,filter.domain,after),signal);signal.throwIfAborted();scope.assertCurrent(filter.domain);return data;},
    retry:false,staleTime:0,gcTime:0,refetchOnWindowFocus:false});
  useEffect(()=>{if(query.error instanceof ApiError&&[401,403].includes(query.error.status??0)){onDenied(query.error.status!);clearAudit(client);void client.invalidateQueries({queryKey:sessionKey,exact:true});}},[query.error,onDenied,client]);
  const data=query.data;
  return <div className="audit-results">
    <h2>{auditDomainLabels[filter.domain]}</h2><p>Ngày {filter.from} đến {filter.through} · Việt Nam</p>

    <button className="button button--secondary" disabled={query.isFetching} onClick={()=>void query.refetch()}>Tải lại trang hiện tại</button>
    {query.isFetching||query.isPending?<AuditLoading />:query.isError?<div role="alert"><p>{auditError(query.error)}</p><button className="button" onClick={()=>void query.refetch()}>Thử lại</button></div>:data&&<>
      {!data.items.length?<div className="admin-state"><h3>Không tìm thấy sự kiện</h3></div>:<>
        <div className="audit-table-wrap"><table className="audit-table"><caption>Sự kiện đã ghi nhận</caption><thead><tr>{["ID sự kiện","Thời gian (Việt Nam)","Tài khoản","Hành động","Đối tượng","Mã đối tượng","Kết quả"].map(h=><th scope="col" key={h}>{h}</th>)}</tr></thead><tbody>{data.items.map(e=><tr key={e.id}><td>{e.id}</td><td><EventTime value={e.occurredAt}/></td><td>{referenceText(e.actor)}</td><td>{e.action}</td><td>{e.resourceType}</td><td>{referenceText(e.resource)}</td><td>{outcomeLabels[e.outcome]}</td></tr>)}</tbody></table></div>
        <ol className="audit-mobile-events">{data.items.map(e=><li key={e.id}><h3>Sự kiện {e.id}</h3><dl>{[["Thời gian (Việt Nam)",<EventTime value={e.occurredAt}/>],["Tài khoản",referenceText(e.actor)],["Hành động",e.action],["Đối tượng",e.resourceType],["Mã đối tượng",referenceText(e.resource)],["Kết quả",outcomeLabels[e.outcome]]].map(([label,value])=><div key={String(label)}><dt>{label}</dt><dd>{value}</dd></div>)}</dl></li>)}</ol>
      </>}
      <nav className="admin-pagination" aria-label="Phân trang nhật ký"><button className="button" disabled={index===0} onClick={()=>setIndex(index-1)}>Trước</button><p aria-live="polite">Trang đang xem: {index+1}</p><button className="button" disabled={data.nextAfter===null||index>=99} onClick={()=>{if(data.nextAfter){setHistory(old=>[...old.slice(0,index+1),data.nextAfter!]);setIndex(index+1);}}}>Sau</button></nav>
      {index>=99&&data.nextAfter!==null&&<p role="status">Đã đạt giới hạn 100 bước duyệt. Áp dụng bộ lọc mới để bắt đầu lại.</p>}
    </>}
  </div>;
}
function EventTime({value}:{value:string}) { return <time dateTime={value} title={value}>{new Intl.DateTimeFormat("vi-VN",{timeZone:"Asia/Ho_Chi_Minh",dateStyle:"short",timeStyle:"medium"}).format(new Date(value))}</time>; }

function AuditLoading() { return <div role="status" className="admin-loading"><p>Đang tải metadata nhật ký…</p><div aria-hidden="true"/><div aria-hidden="true"/><div aria-hidden="true"/></div>; }
