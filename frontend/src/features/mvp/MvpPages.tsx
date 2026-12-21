import { useState } from "react";
import { Link,useNavigate } from "react-router";
import { ApiError } from "../../shared/api/http";
import { PageTitle } from "../../app/PageTitle";
import { isUuid } from "../../shared/lib/uuid";
import { useMvp } from "./useMvp";
import { MvpAction } from "./MvpAction";
import { parseAdmission } from "../orderRequests/handoff";
import { parseContext,parseStock,errorText } from "./api";
import "./mvp.css";
const note=<label>Ghi chú tùy chọn<input name="reason" minLength={3} maxLength={500}/></label>;
const reference=<label>Chứng từ / dòng tham chiếu duy nhất<input name="reference" maxLength={160} required/></label>;
const parseDocument=(v:unknown)=>{if(!v||typeof v!=="object"||!("id"in v)||!isUuid(v.id))throw new ApiError("invalid-data");return v;};
const parseRows=(v:unknown)=>{if(!Array.isArray(v)||v.some(r=>!r||typeof r!=="object"))throw new ApiError("invalid-data");return v as Record<string,unknown>[];};
function Notice({error}:{error:unknown}){return error?<p role="alert">{errorText(error)}</p>:null;}
export function MvpStockPage(){const context=useMvp("/mvp/context",parseContext),q=useMvp("/mvp/stock",parseStock,!!context.data?.configured&&(context.data.capabilities.stockRead||context.data.capabilities.stockWrite)),history=useMvp("/mvp/stock/movements",parseRows,!!q.data);const[ingredient,setIngredient]=useState("");const selected=q.data?.ingredients.find(i=>i.id===ingredient)??q.data?.ingredients[0];
 return <section className="staff-shell mvp-page"><PageTitle title="Kho nguyên liệu"/><h1>Kho nguyên liệu thực tế</h1><nav><Link to="/staff">Không gian nhân viên</Link>{" · "}<Link to="/staff/work">Đơn và chế biến</Link></nav><p>Số liệu thật trong PostgreSQL; nguyên liệu mới nhập chưa được dùng cho đơn cho đến khi người khác được cấp quyền duyệt QC.</p>
 <Notice error={context.error??q.error}/>{context.isFetching||q.isFetching?<p role="status">Đang tải kho…</p>:null}{context.data&&!context.data.configured&&<p role="alert">Kho chưa sẵn sàng. Liên hệ quản lý cửa hàng.</p>}
 {context.data?.configured&&!context.data.capabilities.stockRead&&!context.data.capabilities.stockWrite&&<p role="alert">Bạn chưa có quyền truy cập kho.</p>}
 {q.data&&<><button onClick={()=>{void q.refetch();void history.refetch();}}>Tải lại kho và lịch sử</button>
 {context.data?.capabilities.stockWrite&&selected&&<section className="mvp-card"><h2>Nhận hàng / tồn mở đầu đã xác nhận</h2><p>Nhập đúng số hàng thực tế và hạn dùng. Mỗi dòng chứng từ dùng một tham chiếu duy nhất. Không phải tồn khả dụng cho đến khi duyệt QC.</p>
 <MvpAction path="/mvp/stock/receive" label="Ghi nhận hàng thực đã nhận" parse={parseDocument} build={f=>({sourceKind:String(f.get("sourceKind")),ingredientId:String(f.get("ingredientId")),unitId:String(f.get("unitId")),quantity:String(f.get("quantity")),expiresAt:new Date(String(f.get("expiresAt"))).toISOString(),reference:String(f.get("reference")),reason:String(f.get("reason")),confirmedPhysical:f.get("confirmedPhysical")==="on"})}>
 <label>Loại xác nhận thực tế<select name="sourceKind" required defaultValue=""><option value="" disabled>Chọn đúng nguồn</option><option value="EXTERNAL_DELIVERY">Nhận hàng giao thực tế</option><option value="OPENING_STOCKTAKE">Kiểm đếm tồn mở đầu thực tế</option></select></label><label>Nguyên liệu<select name="ingredientId" value={selected.id} onChange={e=>setIngredient(e.target.value)}>{q.data.ingredients.map(i=><option key={i.id} value={i.id}>{i.name} · chuẩn {i.unit_code}</option>)}</select></label><label>Đơn vị đã nhận<select name="unitId" key={selected.id} defaultValue={selected.unit_id}>{q.data.units.map(u=><option key={u.id} value={u.id}>{u.code} · {u.name}</option>)}</select></label><p>Nếu dùng đơn vị khác, hãy chọn đơn vị đã có quy đổi.</p><label>Số lượng thực nhận<input name="quantity" inputMode="decimal" pattern="[0-9]+([.][0-9]{1,6})?" required/></label><label>Hạn dùng thực tế<input name="expiresAt" type="datetime-local" required/></label>{reference}{note}<label className="mvp-check"><input name="confirmedPhysical" type="checkbox" required/>Tôi đã kiểm tra và xác nhận số hàng này thực tế có tại quán.</label></MvpAction></section>}
 {!q.data.ingredients.length&&<p>Chưa có nguyên liệu active. Thêm nguyên liệu và đơn vị đo trước khi nhập kho.</p>}
 <h2>Các lô nguyên liệu</h2>{!q.data.lots.length&&<p>Chưa ghi nhận lô nào; không có tồn mặc định.</p>}<div className="mvp-grid">{q.data.lots.map(l=><article className="mvp-card" key={l.id}><h3>{l.name}</h3><dl><dt>Lô</dt><dd>{l.id}</dd><dt>Trên sổ / đang giữ / đã cam kết</dt><dd>{l.on_hand} / {l.held} / {l.committed} {l.unit_code}</dd><dt>Khả dụng đã duyệt QC</dt><dd>{l.available} {l.unit_code}</dd><dt>QC</dt><dd>{l.outcome}</dd><dt>Hạn dùng</dt><dd>{new Date(l.expires_at).toLocaleString("vi-VN")}</dd></dl>
 {context.data?.capabilities.stockWrite&&<details><summary>Kiểm kê thực tế lô này</summary><MvpAction key={`count:${l.id}:${l.version}`} path={`/mvp/stock/lots/${l.id}/count`} label="Xác nhận số đã kiểm đếm" parse={parseDocument} build={f=>({expectedVersion:l.version,unitId:l.unit_id,observedQuantity:String(f.get("observedQuantity")),reference:String(f.get("reference")),reason:String(f.get("reason"))})}><label>Số thực đếm ({l.unit_code})<input name="observedQuantity" inputMode="decimal" pattern="[0-9]+([.][0-9]{1,6})?" required/></label>{reference}{note}<p>Không thể ghi thấp hơn lượng đang giữ cho đơn. Đây là số thực đếm, không phải số cộng thêm.</p></MvpAction></details>}
 {l.canReview&&<details><summary>Duyệt chất lượng bởi người khác</summary><MvpAction key={`qc:${l.id}:${l.version}`} path={`/mvp/stock/lots/${l.id}/qc`} label="Xác nhận QC đạt" parse={parseDocument} build={f=>({expectedVersion:l.version,reference:String(f.get("reference")),reason:String(f.get("reason")),confirmedQuality:f.get("confirmedQuality")==="on"})}>{reference}{note}<label className="mvp-check"><input name="confirmedQuality" type="checkbox" required/>Tôi đã kiểm tra chất lượng thực tế; không phải người nhập lô.</label></MvpAction></details>}</article>)}</div>
 <h2>Lịch sử nhập / kiểm kê / sử dụng gần nhất</h2><Notice error={history.error}/><ol>{history.data?.map((row,i)=><li key={i}>{String(row.created_at)} · {String(row.name)} · {String(row.kind)} {String(row.quantity)} · {String(row.reference)} · {String(row.reason)}</li>)}</ol></>}
 </section>;
}
export function AcceptRequest({id,version,allowed}:{id:string;version:string;allowed:boolean}) {
  const navigate=useNavigate();
  if(!allowed)return null;
  return <MvpAction className="bo-action" submitClassName="bo-btn bo-primary"
    path={`/mvp/requests/${id}/accept`} label="Chấp nhận yêu cầu"
    parse={value=>parseAdmission(value,id)} build={()=>({expectedVersion:version})}
    onDone={order=>navigate(`/staff/work/${order.id}`)}>
    <p>Hệ thống kiểm tra giá, nguyên liệu và công suất trước khi tiếp nhận.</p>
    <label><input type="checkbox" required/>Xác nhận tiếp nhận và giữ nguyên liệu 30 phút. Thanh toán được xác nhận riêng.</label>
  </MvpAction>;
}
