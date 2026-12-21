import { CashPayment } from "./CashPayment";
import "./operational-tables.css";
import { geographicAddress } from "../orderRequests/deliveryInquiryApi";
import { DeliveryMapActions } from "../orderRequests/DeliveryInquiryPages";
import { StaffOrderTable } from "./StaffOrderTable";
import { OrderPaymentDetail } from "./OrderPaymentDetail";
import { ApiError } from "../../shared/api/http";
import { VnpayEmbeddedQr } from "../../shared/ui/VnpayEmbeddedQr";
import { MvpAction } from "../mvp/MvpAction";
import { parseAdmission } from "../orderRequests/handoff";
import { staffWorkspace } from "../staff/staffNavigation";
import {parsePage,parseSummary} from "../catalog/contracts";
import {MvpStockPage} from "../mvp/MvpPages";
import {CafeArt} from "./CafeArt";
import {useData} from "./hooks";
import {useQueryClient} from "@tanstack/react-query";
import { useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { useSession } from "../../shared/session/sessionContext";
import { paymentMethodNames as paymentNames,dateInStore,dateRange,reportData,row,rows,str,stateNames,type Authority,type Row } from "./api";
import { Action,Empty,Field,GridTable,Money,Notice,PageTitle,Panel,Stamp } from "./ui";
export function Inventory({authority,compact=false}:{authority:Authority;compact?:boolean}) {const alerts=useData("/mvp/stock/alerts?size=100",row,!authority.owner);const q=useData(authority.owner?"/backoffice/supervision":"/mvp/stock",row);const data:Row[]=q.data?(authority.owner?rows(q.data.inventory):rows(q.data.lots).map(l=>{const a=alerts.data?rows(alerts.data.items).find(a=>a.ingredient_id===l.ingredient_id&&a.unit_id===l.unit_id):undefined;return {...l,minimum:a?.minimum_quantity,below_minimum:a?.below_minimum,configuration_valid:a?.configuration_valid,thresholdLoaded:!!alerts.data};})):[];return <Panel title="Tồn nguyên liệu" action={compact?<Link to="/backoffice/inventory">Xem kho →</Link>:<button className="bo-btn" onClick={()=>void q.refetch()}>Làm mới kho</button>}><Notice error={q.error}/>{!authority.owner&&<Notice error={alerts.error}/>} {authority.owner&&q.data?.inventoryConfigured===false&&<p className="bo-notice">Chưa cấu hình nguồn kho normal. Không hiển thị số dư giả.</p>}{q.isPending?<p role="status">Đang tải kho…</p>:!q.error&&(!alerts.error||authority.owner)&&<><GridTable headers={["Nguyên liệu","Tồn vật lý","Giữ / cam kết","Khả dụng","Ngưỡng / tình trạng"]}>{data.slice(0,compact?6:500).map((r,i)=><tr key={str(r.id)+i}><td>{str(r.name)}{!authority.owner&&<small>Lô {str(r.id).slice(0,8)} · Hạn <Stamp value={r.expires_at}/></small>}</td><td>{str(r.on_hand)} {str(r.unit??r.unit_code)}</td><td>{str(r.held)} / {str(r.committed)}</td><td>{str(r.available)}</td><td>{r.configuration_valid===false?"Lệch đơn vị — cần kiểm tra":r.minimum==null?(authority.owner?"Chưa cấu hình ngưỡng":r.thresholdLoaded?"Không có ngưỡng trong trang đã tải":"Chưa tải ngưỡng"):`${str(r.minimum)} · ${r.below_minimum===true?"Cần bổ sung":"Đạt ngưỡng khả dụng"}`}</td></tr>)}</GridTable>{!data.length&&<Empty/>}<p className="bo-footnote">Tồn vật lý, lượng giữ và lượng cam kết là các số khác nhau. Không coi tồn vật lý là khả dụng để nhận đơn.</p>{!compact&&!authority.owner&&authority.capabilities.can_stock_write&&<details><summary>Mở nghiệp vụ nhập / QC / kiểm kê hiện có</summary><MvpStockPage/></details>}</>}</Panel>;}
export function Dashboard({authority}:{authority:Authority}){const own=authority.owner;const q=useData(own?"/backoffice/supervision":"/mvp/processing/orders",own?row:(v)=>({orders:rows(v),requests:[]}),own||Object.entries(authority.capabilities).some(([k,v])=>v&&["can_accept","can_cash","can_manage_queue","can_handover","can_prepare"].includes(k)));const data=q.data?rows(q.data.orders):[];return <><PageTitle title={own?"Giám sát cửa hàng":authority.manager?"Tổng quan vận hành":"Không gian làm việc"}/><div className="bo-hero"><div><p>✿ {own?"GÓC NHÌN CHỦ TIỆM":"MỖI NGƯỜI MỘT NHIỆM VỤ"}</p><h2>{own?"Tiệm hôm nay thế nào?":"Một ca làm thật suôn sẻ!"}</h2><p>{own?"Theo dõi đơn, nguyên liệu và đội ngũ. Không thao tác thay nhân viên.":"Theo dõi đơn và công việc được giao."}</p>{authority.pos&&<Link className="bo-btn bo-primary" to="/backoffice/pos">＋ Lên đơn tại quầy</Link>}</div><div className="bo-cup" aria-hidden="true"><CafeArt/></div></div>{own&&<DashboardKpis/>}<div className="bo-ops"><Panel title={own?"Hoạt động cửa hàng":"Đơn đang xử lý"} action={<Link to="/backoffice/orders">Xem đơn →</Link>}><Notice error={q.error}/>{q.isPending&&q.fetchStatus!=="idle"?<p role="status">Đang tải hoạt động…</p>:!q.error&&<>{own&&q.data&&<div className="bo-flow"><strong>Yêu cầu chờ quán xem xét</strong><b>{rows(q.data.requests).length}</b></div>}{own&&["WAITING_PAYMENT","READY_TO_PREPARE","IN_PREPARATION","READY_FOR_PICKUP","COMPLETED","DELIVERY_FAILED"].map(state=><div className="bo-flow" key={state}><span>▧</span><strong>{stateNames[state]}</strong><b>{data.filter(o=>o.state===state).length}</b></div>)}{!own&&data.slice(0,5).map(o=><div className="bo-flow" key={str(o.id)}><Link to={`/backoffice/orders?id=${str(o.id)}`}>{str(o.id).slice(0,8)}</Link><span>{stateNames[str(o.state)]??str(o.state)}</span></div>)}{!data.length&&<Empty/>}<p className="bo-footnote">{own?"Tối đa 200 đơn và 200 yêu cầu; trong danh sách hiện tại.":"Đơn trong phạm vi công việc của bạn."}</p></>}</Panel>{own||authority.capabilities.can_stock_read||authority.capabilities.can_stock_write?<Inventory authority={authority} compact/>:<Panel title="Công việc của bạn"><p>Không có quyền xem số dư kho.</p><Link to="/backoffice/orders">Mở bảng công việc →</Link></Panel>}</div></>;}
const workGroups = [
  { title: "Chờ thanh toán", states: ["WAITING_PAYMENT"] },
  { title: "Chờ phân công / chế biến", states: ["READY_TO_PREPARE"] },
  { title: "Đang chế biến", states: ["IN_PREPARATION"] },
  { title: "Bàn giao / giao hàng", states: ["READY_FOR_PICKUP", "READY_FOR_DELIVERY", "OUT_FOR_DELIVERY"] },
  { title: "Đã hoàn tất", states: ["COMPLETED", "DELIVERED"] },
  { title: "Đã hủy, hết hạn hoặc cần xử lý", states: ["CANCELLED", "EXPIRED", "DELIVERY_FAILED", "DELIVERY_EXCEPTION_PAID"] },
];

const reservationNames: Record<string,string> = {
  HELD: "Đang giữ", CONSUMED: "Đã sử dụng", RELEASED: "Đã giải phóng",
};

function canReadProcessing(authority: Authority, permissions: readonly string[] = []) {
  const c = authority.capabilities;
  return (permissions.includes("ORDER_STORE_READ") && (c.can_accept || c.can_cash || c.can_manage_queue)) || c.can_handover || c.can_prepare;
}

function nextOrderAction(order: Row, authority: Authority) {
  const c = authority.capabilities;
  const mine = order.assignedTo === authority.actorId;
  if (order.state === "WAITING_PAYMENT" && order.intendedPaymentMethod === "CASH_AT_COUNTER" && c.can_cash) return "Xác nhận tiền mặt";
  if (c.can_manage_queue && ["DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID"].includes(str(order.state)) && order.deliveryReviewedAt == null) return "Xem xét sự cố";
  if (order.state === "READY_TO_PREPARE") {
    if (c.can_prepare && (order.assignedTo == null || mine)) return "Bắt đầu pha";
    if (c.can_manage_queue) return "Phân công";
  }
  if (order.state === "IN_PREPARATION" && c.can_prepare && mine) return "Tiếp tục chế biến";
  if (order.state === "READY_FOR_PICKUP" && c.can_handover) return "Bàn giao khách";
  if (order.deliveryAssignedTo === authority.actorId && c.can_deliver && ["READY_FOR_DELIVERY", "OUT_FOR_DELIVERY"].includes(str(order.state))) return "Xử lý giao hàng";
  return "Chi tiết";
}

type OrderWorkspaceProps = { authority: Authority; channel?: "pickup"|"delivery" };

export function Orders(props:OrderWorkspaceProps) {
  const [params]=useSearchParams();
  const filter=params.get("copilot-filter");
  return <OrderWorkspace key={filter??""} {...props} filter={filter}/>;
}

function OrderWorkspace({authority,channel,filter}:OrderWorkspaceProps & {filter:string|null}) {
  const [params] = useSearchParams();
  const id = params.get("id");
  const client = useQueryClient();
  const refresh = () => client.invalidateQueries({ queryKey: ["backoffice"] });
  const permissions = useSession().identity?.permissions ?? [];
  const processing = canReadProcessing(authority, permissions);
  const c = authority.capabilities;
  const q = useData(authority.owner ? "/backoffice/supervision" : "/mvp/processing/orders",
    authority.owner ? row : (value) => ({ orders: rows(value) }), authority.owner || processing);
  const deliveryEnabled = channel!=="pickup" && c.can_deliver === true;
  const delivery = useData("/mvp/delivery/orders", rows, deliveryEnabled);
  const [search, setSearch] = useState("");
  const [state, setState] = useState(filter==="READY_TO_PREPARE"||filter==="IN_PREPARATION"?filter:"");
  const [source, setSource] = useState("");
  const [fulfillment, setFulfillment] = useState(filter==="DELIVERY"?"DELIVERY":"");
  const [day, setDay] = useState("");
  const matchesChannel = (entry: Row) => !channel || (channel==="delivery"
    ? entry.fulfillment==="DELIVERY"
    : entry.fulfillment==="PICKUP" && (entry.intakeSource ?? entry.intake_source ?? "CUSTOMER")==="CUSTOMER");
  const matches = (entry: Row) => matchesChannel(entry) && str(entry.id).toLowerCase().includes(search.trim().toLowerCase())
    && (!day || (Number.isFinite(Date.parse(str(entry.created_at))) && dateInStore(new Date(str(entry.created_at))) === day))
    && (!fulfillment || entry.fulfillment === fulfillment)
    && (!source || (entry.intakeSource ?? entry.intake_source ?? "CUSTOMER") === source);
  const data = [...new Map([...(delivery.data ?? []), ...(q.data ? rows(q.data.orders) : [])]
    .map((entry) => [entry.id, entry])).values()].filter((entry) => matches(entry) && (!state || entry.state === state));
  const loading = ((authority.owner || processing) && q.isPending) || (deliveryEnabled && delivery.isPending);
  if (!channel && staffWorkspace(authority) && !filter) return <>
    <StaffOrderTable orders={data} busy={loading} error={q.error ?? delivery.error} reload={() => void refresh()} />
    {id && <OrderDetail key={id} id={id} authority={authority} deliveryOnly={!processing && c.can_deliver === true} />}
  </>;
  return <>
    <PageTitle title={channel==="pickup"?"Đặt trước":channel==="delivery"?"Đơn giao hàng":authority.owner ? "Giám sát đơn hàng" : "Quản lý đơn hàng"} />
    <div className="bo-filters">
      <label>Tìm mã đơn<input value={search} onChange={(event) => setSearch(event.target.value)} /></label>
      <label>Trạng thái<select value={state} onChange={(event) => setState(event.target.value)}>
        <option value="">Tất cả</option>
        {Object.entries(stateNames).filter(([key]) => workGroups.some((group) => group.states.includes(key)))
          .map(([key, label]) => <option value={key} key={key}>{label}</option>)}
      </select></label>
      {!channel && <label>Nguồn<select value={source} onChange={(event) => setSource(event.target.value)}>
        <option value="">Tất cả</option><option value="CUSTOMER">Khách online</option><option value="TABLE_SERVICE">Phục vụ tại bàn</option><option value="WALK_IN">Tại quầy</option>
      </select></label>}
      {!channel && <label>Cách nhận<select value={fulfillment} onChange={(event) => setFulfillment(event.target.value)}>
        <option value="">Tất cả</option><option value="PICKUP">Nhận tại quầy</option><option value="DELIVERY">Giao hàng</option>
      </select></label>}
      <label>Ngày tạo<input type="date" value={day} onChange={(event) => setDay(event.target.value)} /></label>
      <button className="bo-btn" onClick={() => {
        void refresh();
      }}>Làm mới đơn</button>
    </div>
    <Notice error={q.error} /><Notice error={delivery.error} />
    {id && <OrderDetail key={id} id={id} authority={authority} deliveryOnly={!processing && c.can_deliver === true} />}
    {(!!channel && permissions.includes("ORDER_STORE_READ") && (c.can_accept || c.can_decline)) && (!state || state === "UNADMITTED") && <Requests authority={authority} match={matches} />}
    {loading && <p role="status">Đang tải đơn…</p>}
    {!loading && <Panel title="Danh sách đơn">
        <GridTable headers={["Mã / thời gian", "Món", "Kênh nhận", "Thanh toán", "Tiến trình / nguyên liệu", "Thao tác"]}>
          {data.map((entry) => <tr key={str(entry.id)}>
            <td><strong>{str(entry.id).slice(0,8)}</strong><small><Stamp value={entry.created_at} /></small></td>
            <td>{entry.lines != null && rows(entry.lines).map((line, index) => <div key={index}>{str(line.quantity)} × {str(line.productName ?? line.product_name)}</div>)}{entry.walkIn != null && <small>{str(row(entry.walkIn).note)}</small>}</td>
            <td>{entry.tableSessionId ? `Bàn ${entry.walkIn ? str(row(entry.walkIn).table_label) : ""}`
              : entry.fulfillment==="DELIVERY" ? "Giao hàng"
              : (entry.intakeSource ?? entry.intake_source)==="WALK_IN" ? "Mang đi" : "Đặt trước"}</td>
            <td><Money value={entry.netPayableVnd ?? entry.totalVnd ?? entry.total_vnd} /><small>{paymentNames[str(entry.intendedPaymentMethod)]}</small>{typeof entry.paymentConfirmed === "boolean" && <small>{entry.paymentConfirmed ? "Đã xác nhận" : "Chưa xác nhận"}</small>}</td>
            <td><span className="bo-work-status">{stateNames[str(entry.state)] ?? str(entry.state)}</span>{entry.reservationState != null && <small>{reservationNames[str(entry.reservationState)]}</small>}</td>
            <td><Link className="bo-btn" to={`?id=${str(entry.id)}`}>{nextOrderAction(entry, authority)}</Link></td>
          </tr>)}
        </GridTable>
        {!data.length && <Empty />}
      </Panel>}
  </>;
}

function OrderAge({ value }: { value: unknown }) {
  const [now] = useState(Date.now);
  const minutes = Math.max(0, Math.floor((now - Date.parse(str(value))) / 60_000));
  if (!Number.isFinite(minutes)) return null;
  return <>Đã tạo {minutes < 60 ? `${minutes} phút` : `${Math.floor(minutes / 60)} giờ`} trước</>;
}
function openPosVnpay(value:Row) {
  if (typeof value.url !== "string") throw new ApiError("invalid-data");
  const url = new URL(value.url);
  if (url.origin !== "https://sandbox.vnpayment.vn" || url.pathname !== "/paymentv2/vpcpay.html" ||
      url.username || url.password || url.hash || url.searchParams.has("vnp_BankCode")) throw new ApiError("invalid-data");
  window.location.assign(url.toString());
}
function OrderDetail({id,authority,deliveryOnly}:{id:string;authority:Authority;deliveryOnly:boolean}){const q=useData(`${authority.owner?"/backoffice/supervision/orders/":deliveryOnly?"/mvp/delivery/orders/":"/mvp/processing/orders/"}${encodeURIComponent(id)}`,row);const s=useSession(),o=q.data,c=authority.capabilities;const body={expectedVersion:str(o?.version)};
 const canCancel=c.can_manage_queue&&o?.paymentConfirmed===false&&(
   o.state==="WAITING_PAYMENT"||o.state==="READY_TO_PREPARE"&&(o.intendedPaymentMethod==="CASH_ON_DELIVERY"||o.intakeSource==="TABLE_SERVICE")
 );
 const canReview=c.can_manage_queue&&o&&["DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID"].includes(str(o.state))&&o.deliveryReviewedAt==null;
 return <Panel title={`Chi tiết ${id.slice(0,8)}`} action={<Link to="?">Đóng chi tiết</Link>}><Notice error={q.error}/>{q.isPending?<p role="status">Đang tải chi tiết…</p>:o&&!q.error&&<><div className="bo-detail"><p>Trạng thái: <strong>{stateNames[str(o.state)]??str(o.state)}</strong></p><p>Giá trị: <Money value={o.totalVnd}/></p><p>Nguyên liệu: {reservationNames[str(o.reservationState)]}</p>{o.assignedTo!=null&&<p>Phân công: {str(o.assignedTo)}</p>}{!authority.owner&&o.deliveryAddress!=null&&<DeliveryInformation order={o} assigned={o.deliveryAssignedTo===authority.actorId&&!!c.can_deliver}/>}{o.walkIn!=null&&<p>Khách tại quầy: {str(row(o.walkIn).guest_name)} · {str(row(o.walkIn).service_mode)} · {str(row(o.walkIn).table_label)} · {str(row(o.walkIn).note)}</p>}</div><OrderPaymentDetail order={o}/><GridTable headers={["Món / variant","Số lượng","Thành tiền"]}>{rows(o.lines).map((l,i)=><tr key={i}><td>{str(l.productName)} · {str(l.variantName)}{Array.isArray(l.options)&&rows(l.options).map((option)=><small key={str(option.valueId)}>{str(option.valueName)} × {str(option.quantity)}</small>)}</td><td>{str(l.quantity)}</td><td><Money value={l.lineTotalVnd}/></td></tr>)}</GridTable><details className="journey-card"><summary>Lịch sử cập nhật</summary><ol className="journey-timeline">{rows(o.history).map((h,i)=><li key={i}><Stamp value={h.created_at}/> · {stateNames[str(h.state)]??str(h.state)}</li>)}</ol></details>{!authority.owner&&<div className="bo-action-grid" data-order-version={str(o.version)} key={str(o.version)}>{c.can_accept&&c.can_cash&&o.state==="WAITING_PAYMENT"&&o.intakeSource==="WALK_IN"&&o.intendedPaymentMethod==="VNPAY_SANDBOX"&&<div><VnpayEmbeddedQr key={id} path={`/backoffice/pos/vnpay/${id}/qr`} queryScope="backoffice"/><Action path={`/backoffice/pos/vnpay/${id}`} label="Mở cổng VNPay thử nghiệm" build={()=>({})} onSuccess={openPosVnpay}/><button className="bo-btn" type="button" onClick={()=>void q.refetch()}>Kiểm tra trạng thái thanh toán</button><p className="bo-footnote">Chọn phương thức được VNPay hỗ trợ; QR chỉ hiện nếu cổng cho phép. Không xác nhận tiền mặt thay cho giao dịch này.</p></div>}{c.can_cash&&o.state==="WAITING_PAYMENT"&&o.intendedPaymentMethod==="CASH_AT_COUNTER"&&o.takeaway===true&&
 <CashPayment key={str(o.version)} quotePath={`/mvp/orders/${id}/takeaway-cash-quote`} collectPath={`/mvp/orders/${id}/takeaway-cash`} version={str(o.version)}/>}{c.can_cash&&o.state==="WAITING_PAYMENT"&&o.intendedPaymentMethod==="CASH_AT_COUNTER"&&o.takeaway!==true&&<Action path={`/mvp/orders/${id}/cash`} label="Xác nhận đã nhận đủ tiền mặt" build={f=>({...body,receivedAmountVnd:str(f.get("receivedAmountVnd")),confirmedReceived:f.get("confirmed")==="on"})}><Field label="Số tiền thực nhận (VND)" name="receivedAmountVnd"/><label><input name="confirmed" type="checkbox" required/>Tôi đã thực sự nhận đủ tiền mặt.</label></Action>}{c.can_prepare&&(o.assignedTo==null||o.assignedTo===s.identity?.id)&&o.state==="READY_TO_PREPARE"&&
 <Action path={`/mvp/orders/${id}/start`} label="Bắt đầu pha" build={()=>body}>
   <p>Nguyên liệu được ghi nhận sử dụng khi bắt đầu pha.</p>
 </Action>}{c.can_prepare&&o.assignedTo===s.identity?.id&&o.state==="IN_PREPARATION"&&rows(o.work).filter(w=>w.completed!==true).map(w=><Action key={str(w.line_no)} path={`/mvp/orders/${id}/lines/${str(w.line_no)}/complete`} label={`Hoàn tất dòng ${str(w.line_no)}`} build={()=>({...body,expectedLineVersion:str(w.version)})}><label><input type="checkbox" required/>Món của dòng này đã làm xong thực tế.</label></Action>)}{c.can_prepare&&o.assignedTo===s.identity?.id&&o.state==="IN_PREPARATION"&&rows(o.work).every(w=>w.completed===true)&&<Action path={`/mvp/orders/${id}/ready`} label="Sẵn sàng bàn giao" build={()=>body}/>} {c.can_handover&&o.state==="READY_FOR_PICKUP"&&<Action path={`/mvp/orders/${id}/handover`} label="Đã bàn giao khách" build={()=>({...body,confirmedHandover:true})}><label><input type="checkbox" required/>Tôi đã giao món thực tế.</label></Action>}{c.can_manage_queue&&["READY_TO_PREPARE","IN_PREPARATION"].includes(str(o.state))&&<Assigner id={id} version={str(o.version)}/>}{c.can_manage_queue&&o.fulfillment==="DELIVERY"&&(o.paymentConfirmed!==true||o.intendedPaymentMethod==="VNPAY_SANDBOX")&&["READY_TO_PREPARE","IN_PREPARATION","READY_FOR_DELIVERY","OUT_FOR_DELIVERY"].includes(str(o.state))&&<Action path={`/mvp/orders/${id}/delivery-assign`} label="Xác nhận phân công giao hàng" build={f=>({...body,assigneeId:str(f.get("assigneeId"))})}><Field name="assigneeId" label="Mã nhân viên giao hàng"/><p>Chọn nhân viên có quyền giao hàng.</p><label><input type="checkbox" required/>Đã kiểm tra người được giao và phạm vi cửa hàng.</label></Action>}{c.can_deliver&&o.deliveryAssignedTo===s.identity?.id&&o.state==="OUT_FOR_DELIVERY"&&<Action path={`/mvp/delivery/orders/${id}/failed`} label="Ghi nhận giao hàng không thành công" build={f=>({...body,reason:str(f.get("reason"))})}><label className="bo-field">Chi tiết giao hàng (tùy chọn)<select name="reason" defaultValue=""><option value="">Quán kiểm tra lại</option><option value="CUSTOMER_ABSENT">Không gặp khách</option><option value="CUSTOMER_REFUSED">Khách từ chối</option><option value="ADDRESS_UNREACHABLE">Không tiếp cận được địa chỉ</option><option value="OTHER_REVIEW_REQUIRED">Cần quản lý xem xét</option></select></label><label><input type="checkbox" required/>Xác nhận sự việc thực tế, không coi đây là hoàn tiền.</label></Action>}{c.can_deliver&&o.deliveryAssignedTo===s.identity?.id&&o.state==="READY_FOR_DELIVERY"&&<Action path={`/mvp/delivery/orders/${id}/pickup`} label="Nhận bàn giao để giao hàng" build={()=>({...body,confirmedHandover:true})}><label><input type="checkbox" required/>Tôi đã nhận đủ món thực tế theo phân công.</label></Action>}{c.can_deliver&&o.deliveryAssignedTo===s.identity?.id&&o.state==="OUT_FOR_DELIVERY"&&o.intendedPaymentMethod==="CASH_ON_DELIVERY"&&o.paymentConfirmed!==true&&<Action path={`/mvp/delivery/orders/${id}/cod`} label="Xác nhận đã thu đủ COD" build={f=>({...body,receivedAmountVnd:str(f.get("receivedAmountVnd")),confirmedReceived:true})}><Field name="receivedAmountVnd" label="Số tiền COD thực nhận (VND)"/><label><input type="checkbox" required/>Tôi đã thực sự nhận đủ tiền COD.</label></Action>}{c.can_deliver&&o.deliveryAssignedTo===s.identity?.id&&o.state==="OUT_FOR_DELIVERY"&&o.paymentConfirmed===true&&<Action path={`/mvp/delivery/orders/${id}/delivered`} label="Xác nhận giao hàng hoàn tất" build={()=>({...body,confirmedHandover:true})}><label><input type="checkbox" required/>Đã giao đủ món cho người nhận.</label></Action>}{o.deliveryReviewedAt!=null&&<p>Đã xem xét sự cố · <Stamp value={o.deliveryReviewedAt}/></p>}{canReview&&<Action path={`/mvp/orders/${id}/delivery-review`} label="Ghi nhận đã xem xét sự cố giao hàng" build={f=>({...body,reason:str(f.get("reason"))})}><Field name="reason" label="Ghi chú kết quả xem xét" maxLength={240}/><label><input type="checkbox" required/>Đã kiểm tra sự cố. Thao tác chỉ ghi nhận việc xem xét.</label></Action>}{canCancel&&<Action path={`/mvp/orders/${id}/${o.intakeSource==="TABLE_SERVICE"?"cancel-table-batch":"cancel"}`} label="Hủy đơn chưa thu tiền" build={form=>o.intakeSource==="TABLE_SERVICE"?{...body,reason:str(form.get("reason"))}:body}>{o.intakeSource==="TABLE_SERVICE"&&<Field name="reason" label="Lý do hủy đợt món" maxLength={240}/>}<label><input type="checkbox" required/>Xác nhận hủy; đây không phải hoàn tiền.</label></Action>}</div>}{authority.owner&&<p className="bo-notice">Chế độ giám sát: không có thao tác nhận tiền, phân công, chế biến hay bàn giao.</p>}</>}</Panel>;}
export function Requests({ authority, match = () => true }: { authority: Authority; match?: (request: Row) => boolean }) {
  const q = useData("/mvp/requests", rows, true, 5000);
  const navigate = useNavigate();
  const pending = q.error ? undefined : q.data?.filter((request) => request.state === "UNADMITTED" && match(request));
  return <Panel title="Chờ tiếp nhận" action={<button className="bo-btn" type="button" disabled={q.isFetching} onClick={()=>void q.refetch()}>Làm mới yêu cầu</button>}>
    <Notice error={q.error} />
    {q.isPending && <p role="status">Đang tải yêu cầu…</p>}
    {pending?.length === 0 && <Empty>Chưa có yêu cầu phù hợp.</Empty>}
    {!!pending?.length && <div className="bo-queue-table"><GridTable headers={["Mã / thời gian", "Kênh nhận", "Món / tùy chọn", "Thanh toán / tổng", "Thao tác"]}>{pending.map((request) => <tr key={str(request.id)}>
      <td><strong>{str(request.id).slice(0, 8)}</strong><small><Stamp value={request.created_at} /></small><small><OrderAge value={request.created_at} /></small></td>
      <td>{request.fulfillment === "DELIVERY" ? "Giao hàng" : "Nhận tại quầy"}<small><span className="bo-work-status">Chờ tiếp nhận</span></small></td>
      <td>{Array.isArray(request.lines) && rows(request.lines).map((line, index) => <div key={index}>{str(line.quantity)} × {str(line.productName)} · {str(line.variantName)}</div>)}</td>
      <td><strong><Money value={request.total_vnd} /></strong><small>{paymentNames[str(request.intendedPaymentMethod)]}</small></td>
      <td>
      {authority.capabilities.can_accept && <MvpAction path={`/mvp/requests/${str(request.id)}/accept`} label="Tiếp nhận yêu cầu" submitClassName="bo-btn bo-primary"
        build={() => ({ expectedVersion: str(request.version) })}
        parse={value=>parseAdmission(value,str(request.id))}
        onDone={(order) => navigate(`?id=${order.id}`)}>
        <label><input type="checkbox" required />Đã kiểm tra yêu cầu trước khi tiếp nhận.</label>
      </MvpAction>}
      {authority.capabilities.can_decline && <Link className="bo-btn" to="/staff/order-requests">Mở hộp thư để từ chối</Link>}
    </td></tr>)}</GridTable></div>}
  </Panel>;
}

function DashboardKpis(){const d=dateRange("today"),q=useData(`/mvp/reports?from=${d.from}&through=${d.through}&limit=5`,reportData);if(q.error)return <Notice error={q.error}/>;if(!q.data)return <p role="status">Đang tải KPI trong ngày…</p>;const p=row(q.data.payments),c=row(q.data.acceptedCohortCurrentPosition);return <div className="bo-stats"><Panel title="Doanh thu thực thu hôm nay"><strong><Money value={p.collected_vnd}/></strong><p>Theo biên nhận tiền mặt và COD, giờ Việt Nam.</p></Panel><Panel title="Đơn tiếp nhận hôm nay"><strong>{str(c.accepted)}</strong><p>Cohort tạo trong ngày</p></Panel><Panel title="COD chưa thu"><strong><Money value={c.cod_outstanding_vnd}/></strong><p>Không tính vào doanh thu đã thu</p></Panel></div>;}

function Assigner({id,version}:{id:string;version:string}){const q=useData("/mvp/assignees",rows);return <div><Notice error={q.error}/>{q.data&&<Action path={`/mvp/orders/${id}/assign`} label="Xác nhận phân công" build={f=>({expectedVersion:version,assigneeId:str(f.get("assigneeId"))})}><label className="bo-field">Người chế biến đủ quyền<select name="assigneeId" required defaultValue=""><option value="" disabled>Chọn người được phân công</option>{q.data.map(p=><option value={str(p.id)} key={str(p.id)}>{str(p.display_name)}</option>)}</select></label><label><input type="checkbox" required/>Xác nhận phân công hiện tại, không tự cấp quyền mới.</label></Action>}</div>;}

export function CatalogRead(){const q=useData("/catalog/products?size=100",v=>parsePage(v,parseSummary));return <><PageTitle title="Thực đơn đang bán"/><Notice error={q.error}/>{q.data&&!q.error&&<GridTable headers={["Món","Danh mục","Giá gốc trước tùy chọn"]}>{q.data.items.map(p=><tr key={p.id}><td>{p.name}</td><td>{p.categoryName}</td><td><Money value={p.minimumBasePriceBeforeOptionsVnd}/></td></tr>)}</GridTable>}</>;}


function DeliveryInformation({order,assigned}:{order:ReturnType<typeof row>;assigned:boolean}) {
 const address=row(order.deliveryAddress);
 const destination=geographicAddress(address);
 return <section className="journey-card" aria-label="Thông tin giao hàng">
  <h3>Thông tin giao hàng</h3>
  <p>{str(address.recipient_name)} · {str(address.recipient_phone)}</p>
  <p>{destination}</p>
  {address.note&&typeof address.note==="string"?<p>Ghi chú {address.note}</p>:null}
  {assigned&&order.intendedPaymentMethod==="CASH_ON_DELIVERY"&&order.paymentConfirmed!==true&&<p className="delivery-cod">COD cần thu <strong><Money value={order.totalVnd}/></strong></p>}
  {assigned&&order.intendedPaymentMethod==="VNPAY_SANDBOX"&&order.paymentConfirmed===true&&<p>Đã thanh toán VNPay</p>}
  {assigned&&<DeliveryMapActions destination={destination}/>}
 </section>;
}
