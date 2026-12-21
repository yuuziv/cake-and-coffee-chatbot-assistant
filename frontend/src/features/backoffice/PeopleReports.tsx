import { AccountingExport } from "./OwnerTools";
import { isUuid } from "../../shared/lib/uuid";
import { IllustratedBanner } from "./IllustratedBanner";
import { RevenueChart } from "./RevenueChart";
import {useData} from "./hooks";
import { useState } from "react";
import { Link,useSearchParams } from "react-router";
import { useSession } from "../../shared/session/sessionContext";
import { capNames,dateRange,reportData,list,row,rows,stateNames,str,type Authority } from "./api";
import { Action,Dialog,Empty,Field,GridTable,Money,Notice,PageTitle,Panel,Stamp } from "./ui";
export function People({authority}:{authority:Authority}) {
 const [page,setPage]=useState(0);
 const [params,setParams]=useSearchParams();
 const id=params.get("id");
 const search=(params.get("q")??"").slice(0,120);
 const q=useData(`/mvp/staff?page=${page}&size=20`,row);
 const members=q.data?rows(q.data.items):[];
 const visible=members.filter(m=>str(m.display_name).toLocaleLowerCase().includes(search.toLocaleLowerCase()));
 const pages=Math.max(1,Math.ceil(Number(q.data?.totalElements??0)/20));
 function changeParam(name:string,value:string) {
  const next=new URLSearchParams(params);
  if(value)next.set(name,value);else next.delete(name);
  setParams(next,{replace:true});
 }
 return <>
  <PageTitle title="Nhân viên & phân quyền"><p>Quản lý thành viên, quyền công việc và ủy quyền.</p></PageTitle>
  <details className="bo-panel"><summary>Gắn nhân viên</summary><p>Chọn tài khoản đã xác minh.</p><Enroll/></details>
  <div className="bo-filters">
   <label className="bo-field">Tìm trong trang hiện tại<input maxLength={120} value={search}
    onChange={event=>changeParam("q",event.target.value)}/></label>
   <button className="bo-btn" disabled={q.isFetching} onClick={()=>void q.refetch()}>Tải lại</button>
  </div>
  <Notice error={q.error}/>
  {q.isPending?<p role="status">Đang tải nhân viên…</p>:q.data&&!q.error&&<Panel title="Nhân viên cửa hàng">
   {!members.length?<Empty>Trang này chưa có nhân viên.</Empty>:!visible.length?<Empty>Không có tên phù hợp trên trang này.</Empty>:
    <GridTable headers={["Thành viên","Thẩm quyền","Quyền công việc hiệu lực","Trạng thái","Chi tiết"]}>
    {visible.map(m=>{
     const next=new URLSearchParams(params);next.set("id",str(m.user_id));
     return <tr key={str(m.user_id)}><td>{str(m.display_name)}</td>
      <td>{m.owner===true?"Owner":m.manager===true?"Manager":"Staff"}{m.protectedIdentity===true&&<small>Danh tính được bảo vệ</small>}</td>
      <td>{list(m.effectiveCapabilities).map(k=><span className="bo-pill" key={k}>{capNames[k]??k}</span>)}</td>
      <td>{m.active===true?"Đang hoạt động":"Đã thu hồi thành viên"}<small>{str(m.account_status)}</small></td>
      <td><Link className="bo-btn" to={"?"+next}>Chi tiết / quyền</Link></td>
     </tr>;
    })}
    </GridTable>}
   <div className="bo-filters">
    <button className="bo-btn" disabled={page===0} onClick={()=>setPage(page-1)}>Trang trước</button>
    <span>Trang {page+1} / {pages}</span>
    <button className="bo-btn" disabled={page+1>=pages} onClick={()=>setPage(page+1)}>Trang sau</button>
   </div>
  </Panel>}
  {id&&isUuid(id)&&<Dialog key={id} label="Chi tiết và quyền nhân viên" onClose={()=>changeParam("id","")}>
   <Member id={id} authority={authority}/>
  </Dialog>}
 </>;
}
function Enroll(){const [id,setId]=useState("");return <><label className="bo-field">Mã tài khoản đã xác minh<input value={id} onChange={e=>setId(e.target.value)}/></label>{/^[a-f0-9-]{36}$/i.test(id)&&<Action key={id} path={`/mvp/staff/${id}`} label="Thêm nhân viên vào cửa hàng" build={f=>({expectedVersion:"0",active:true,capabilities:Object.fromEntries(Object.keys(capNames).map(k=>[k,false])),reason:str(f.get("reason"))})}><Field label="Lý do được ủy quyền" name="reason" maxLength={240}/><label><input type="checkbox" required/>Tài khoản có thật và đã được xác minh; không tạo tài khoản thay thế.</label></Action>}</>;}
function Member({id,authority}:{id:string;authority:Authority}){const s=useSession(),q=useData(`/mvp/staff/${encodeURIComponent(id)}`,row),history=useData(`/mvp/staff/${encodeURIComponent(id)}/authority-history?size=20`,rows);const m=q.data;return <Panel title={m?`Quyền của ${str(m.display_name)}`:"Chi tiết nhân viên"}><Notice error={q.error}/>{m&&!q.error&&<div className="bo-detail"><p>Thành viên: {m.active===true?"Đang hoạt động":"Đã thu hồi"} · {str(m.account_status)}</p><p>Quyền mặc định: {list(m.defaultPermissions).join(", ")}</p><p>Hiệu lực: {list(m.effectiveCapabilities).map(k=>capNames[k]??k).join(" · ")||"Chưa có quyền công việc"}</p>{id===s.identity?.id||m.protectedIdentity===true?<p className="bo-notice">Không chỉnh quyền công việc của bản thân hoặc danh tính Owner/Manager được bảo vệ.</p>:<Action key={str(m.version)} path={`/mvp/staff/${id}`} method="PUT" label="Lưu quyền công việc" build={f=>({expectedVersion:str(m.version),active:f.get("active")==="on",capabilities:Object.fromEntries(Object.keys(capNames).map(k=>[k,!authority.grantableCapabilities.includes(k)||rows(m.individualGrants).some(g=>g.capability===k&&g.protected===true)&&!authority.owner?m[k]===true:f.get(k)==="on"])),reason:str(f.get("reason"))})}><div className="bo-checks">{Object.entries(capNames).map(([k,v])=><label key={k}><input name={k} type="checkbox" defaultChecked={m[k]===true} disabled={!authority.grantableCapabilities.includes(k)||!authority.owner&&rows(m.individualGrants).some(g=>g.capability===k&&g.protected===true)}/>{v}</label>)}</div><label><input name="active" type="checkbox" defaultChecked={m.active===true}/>Đang làm việc tại cửa hàng</label><Field name="reason" label="Lý do thay đổi (ít nhất 3 ký tự)" maxLength={240}/><label><input type="checkbox" required/>Xác nhận thay đổi theo phạm vi được ủy quyền.</label></Action>}{authority.owner&&id!==s.identity?.id&&m.owner!==true&&<ManagerGrant id={id} data={m.managerAuthority} caps={authority.grantableCapabilities}/>} {id!==s.identity?.id&&m.protectedIdentity!==true&&<Action path={`/mvp/staff/${id}/password-reset`} label="Yêu cầu reset qua mailbox đã xác minh" build={f=>({expectedVersion:str(m.version),reason:str(f.get("reason"))})}><Field label="Lý do hỗ trợ" name="reason" maxLength={240}/><p>Nhân viên sẽ nhận hướng dẫn đặt lại mật khẩu qua email đã xác minh.</p></Action>}</div>}<h3 className="bo-subtitle">Lịch sử thẩm quyền</h3><Notice error={history.error}/>{!history.error&&history.data?.map(h=><div className="bo-flow" key={str(h.id)}><span><Stamp value={h.created_at}/></span><strong>{str(h.kind)}</strong><span>{str(h.reason)}</span></div>)}</Panel>;}
function ManagerGrant({id,data,caps}:{id:string;data:unknown;caps:string[]}){const grant=data==null?null:row(data);const ceiling=grant?list(grant.ceiling):[];return <details><summary>Bổ nhiệm hoặc thu hồi quyền quản lý</summary><Action key={str(grant?.version)} path={`/mvp/managers/${id}`} label="Xác nhận quyền quản lý" build={f=>({expectedVersion:grant?str(grant.version):"0",active:f.get("active")==="on",ceiling:caps.filter(k=>f.get(k)==="on"),validUntil:new Date(str(f.get("validUntil"))).toISOString(),reason:str(f.get("reason"))})}><label><input type="checkbox" name="active" defaultChecked={grant?.active===true}/>Cho phép quản lý cửa hàng</label><div className="bo-checks">{caps.map(k=><label key={k}><input type="checkbox" name={k} defaultChecked={ceiling.includes(k)}/>{capNames[k]??k}</label>)}</div><Field label="Hết hạn ủy quyền (giờ máy của bạn)" name="validUntil" type="datetime-local"/><Field label="Lý do quyết định" name="reason" maxLength={240}/><label><input type="checkbox" required/>Đã kiểm tra người nhận, phạm vi, thời hạn và quyết định.</label></Action></details>;}
const presets = [
  ["today", "Hôm nay"], ["week", "Tuần này"], ["7", "7 ngày"], ["30", "30 ngày"], ["month", "Tháng này"],
] as const;

export function Reports() {
  const [params]=useSearchParams();
  const period=params.get("period");
  const initial=presets.find(([key])=>key===period)?.[0]??"today";
  return <ReportWorkspace key={initial} initial={initial}/>;
}

function ReportWorkspace({initial}:{initial:string}) {
  const [range, setRange] = useState(() => dateRange(initial));
  const [preset, setPreset] = useState(initial);
  const days = (Date.parse(range.through) - Date.parse(range.from)) / 86400000;
  const valid = /^\d{4}-\d{2}-\d{2}$/.test(range.from) && /^\d{4}-\d{2}-\d{2}$/.test(range.through)
    && Number.isFinite(days) && days >= 0 && days <= 30;

  return <>
    <IllustratedBanner title="Báo cáo & thống kê" image="owner-coffee-still-life.webp">
      <p>Doanh thu theo biên nhận và ngày nghiệp vụ tại Việt Nam.</p>
    </IllustratedBanner>
    <section className="bo-panel bo-filters" aria-label="Kỳ báo cáo">
      {presets.map(([key, label]) => <button key={key} className={`bo-btn ${preset === key ? "bo-primary" : ""}`}
        aria-pressed={preset === key} onClick={() => { setPreset(key); setRange(dateRange(key)); }}>{label}</button>)}
      <label>Từ ngày<input type="date" value={range.from} onChange={event => {
        setPreset("custom");
        setRange({ ...range, from: event.target.value });
      }} /></label>
      <label>Đến ngày<input type="date" value={range.through} onChange={event => {
        setPreset("custom");
        setRange({ ...range, through: event.target.value });
      }} /></label>
    </section>
    {valid && <AccountingExport key={`${range.from}:${range.through}`} from={range.from} through={range.through} />}
    <SandboxReport />
    {valid ? <ReportData key={`${range.from}:${range.through}`} from={range.from} through={range.through} /> :
      <p role="alert" className="bo-notice bo-danger">Chọn ngày hợp lệ, bắt đầu không sau kết thúc và tối đa 31 ngày.</p>}
  </>;
}

function ReportData({ from, through }: { from: string; through: string }) {
  const query = useData(`/mvp/reports?from=${from}&through=${through}&limit=20`, reportData);
  if (query.isPending) return <p role="status">Đang tải báo cáo…</p>;
  if (query.error) return <><Notice error={query.error} /><button className="bo-btn" onClick={() => void query.refetch()}>Tải lại báo cáo</button></>;
  if (!query.data) return <Empty />;

  const data = query.data;
  const payments = row(data.payments);
  const cohort = row(data.acceptedCohortCurrentPosition);
  const daily = rows(data.daily);
  const products = rows(data.topProductsByQuantity);
  const events = rows(data.terminalEventsInPeriod);

  return <>
    <div className="bo-stat-grid">
      <Panel title="Doanh thu đã thu"><strong><Money value={payments.collected_vnd} /></strong><p>Tiền mặt tại quầy và COD có biên nhận</p>
        {typeof payments.discount_vnd==="string"&&payments.discount_vnd!=="0"&&<p>Giảm giá <Money value={payments.discount_vnd}/></p>}
      </Panel>
      <Panel title="Đơn tiếp nhận trong kỳ"><strong>{str(cohort.accepted)}</strong><p>Tạo trong kỳ đã chọn</p></Panel>
      <Panel title="Tiền giao hàng chưa thu"><strong><Money value={cohort.cod_outstanding_vnd} /></strong><p>Khoản còn phải thu của các đơn tạo trong kỳ</p></Panel>
    </div>
    <div className="bo-ops">
      <Panel title="Doanh thu theo ngày">
        <RevenueChart daily={daily} />
        <GridTable headers={["Ngày", "Thu thực tế", "Đơn tiếp nhận"]}>
          {daily.map(day => <tr key={str(day.report_day)}>
            <td>{str(day.report_day)}</td><td><Money value={day.collected_vnd} /></td><td>{str(day.accepted)}</td>
          </tr>)}
        </GridTable>
      </Panel>
      <div>
        <Panel title="Món bán chạy theo số lượng">
          {products.length ? <GridTable headers={["Món", "Số lượng", "Giá trị món trước giảm giá"]}>
            {products.map(product => <tr key={str(product.product_id)}>
              <td>{str(product.product_name)}</td><td>{str(product.quantity)}</td><td><Money value={product.product_revenue_vnd} /></td>
            </tr>)}
          </GridTable> : <Empty>Chưa có món đã thu tiền trong kỳ.</Empty>}
        </Panel>
        <Panel title="Sự kiện hoàn tất và ngoại lệ">
          {events.map(event => <div className="bo-flow" key={str(event.state)}>
            <strong>{stateNames[str(event.state)] ?? str(event.state)}</strong><b>{str(event.count)}</b>
          </div>)}
          {!events.length && <Empty>Chưa có sự kiện kết thúc trong kỳ.</Empty>}
          {typeof cohort.failed_cod_uncollected_vnd === "string" && <div className="bo-flow">
            <strong>Tiền giao hàng chưa thu do giao thất bại <small>Đơn tạo trong kỳ</small></strong>
            <b><Money value={cohort.failed_cod_uncollected_vnd} /></b>
          </div>}
        </Panel>
      </div>
    </div>
  </>;
}


function SandboxReport() {
  const [open, setOpen] = useState(false);
  const result = useData("/backoffice/vnpay", row, open);
  const entries = result.data ? rows(result.data.transactions) : [];
  return <Panel title="Đối soát VNPay thử nghiệm" action={<button className="bo-btn" aria-expanded={open}
    onClick={()=>setOpen(value=>!value)}>{open ? "Ẩn giao dịch" : "Xem giao dịch thử nghiệm"}</button>}>
    {open && <>
      <p>Giao dịch thử nghiệm được báo riêng.</p>
      {result.isPending && <p role="status">Đang tải giao dịch…</p>}
      {result.error && <Notice error={result.error} />}
      {!result.error && result.data && (entries.length ? <GridTable headers={["Mã tham chiếu", "Số tiền", "Kết quả", "Đối soát"]}>
        {entries.map((event,index)=>{
          const minor = str(event.amountMinor);
          const amount = /^\d{1,12}$/.test(minor) && BigInt(minor)%100n===0n ? (BigInt(minor)/100n).toString() : "";
          return <tr key={`${str(event.reference)}:${index}`}>
            <td>{str(event.reference)} <small>{str(event.providerTransaction)}</small></td>
            <td>{amount ? <Money value={amount} /> : `${minor} (đơn vị VNPay)`}</td>
            <td>{({PENDING:"Chờ phản hồi",APPLIED:"Đã ghi nhận",DECLINED:"Không thành công",RECONCILIATION:"Cần đối soát"} as Record<string,string>)[str(event.disposition)] ?? "—"}</td>
            <td><Action path={`/backoffice/vnpay/${str(event.orderId)}/reconcile`} label="Truy vấn VNPay"
              build={()=>({})} idempotent={false} onSuccess={()=>void result.refetch()} /></td>
          </tr>;
        })}
      </GridTable> : <Empty>Chưa có giao dịch.</Empty>)}
    </>}
  </Panel>;
}
