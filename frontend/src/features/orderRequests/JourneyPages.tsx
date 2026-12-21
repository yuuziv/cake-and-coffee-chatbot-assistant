import { useCart } from "../cart/cartContext";
import { AddressBook } from "../customer/AddressesPage";
import { useAddresses } from "../customer/useAddresses";
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, Navigate, useLocation, useParams } from "react-router";
import { getJson } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { TextField } from "../../shared/ui/TextField";
import { formatVnd } from "../../shared/lib/vnd";
import { useSession } from "../../shared/session/sessionContext";
import { Action, Dialog, GridTable, Stamp } from "../backoffice/ui";
import { useBoundaryEpoch } from "../backoffice/hooks";
import { Frame, Paper, Title } from "../cozyV2/Art";
import { CustomerAccountLayout } from "../cozyV2/CustomerAccountNav";
import { CustomerGate } from "../cozyV2/CustomerGate";
import { ShoppingSteps } from "../cozyV2/ShoppingSteps";
import { CustomerSkeleton } from "../cozyV2/CustomerRedesignAside";
import { geographicAddress, type Inquiry } from "./deliveryInquiryApi";
import { CancelAcceptedRequest, RequestTrackingCard } from "./RequestPages";
import { isJourneyKind, journeyHref, journeyLabels, parseJourney, parseJourneys } from "./journeyApi";
import "./journey.css";

const tabs=[["all","Tất cả"],["active","Đang xử lý"],["action","Cần xác nhận"],["complete","Đã hoàn tất"],["closed","Đã hủy / hết hạn"]] as const;
const terminal=new Set(["COMPLETED","DELIVERED","CANCELLED","CUSTOMER_CANCELLED","STORE_DECLINED","DECLINED","EXPIRED","DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID"]);
function Layout({detail=false,children}:{detail?:boolean;children:React.ReactNode}){
 const {state}=useLocation();
 return <Frame page={7}><Title text={detail?"Theo dõi đơn":"Đơn hàng của tôi"}/>
  {!detail && state?.missingReceipt===true && <p role="status">Chưa xác nhận được yêu cầu.</p>}
  <CustomerGate>
  {detail
   ? <Paper className="customer-redesign customer-journey"><ShoppingSteps current="tracking"/>{children}</Paper>
   : <CustomerAccountLayout><Paper className="customer-redesign customer-journey">{children}</Paper></CustomerAccountLayout>}
 </CustomerGate></Frame>;
}
export function JourneyListPage(){return <Layout><List/></Layout>;}
function List() {
  const session = useSession();
  const epoch = useBoundaryEpoch();
  const [page, setPage] = useState(0);
  const [tab, setTab] = useState<(typeof tabs)[number][0]>("all");
  const [search, setSearch] = useState("");
  const params = new URLSearchParams({ page: String(page), category: tab, search });
  const query = useQuery({
    queryKey: ["journeys", session.identity?.id, epoch, params.toString()],
    enabled: !!session.identity,
    queryFn: ({ signal }) => getJson(`/customer/journeys?${params}`, parseJourneys, signal),
    retry: false,
    gcTime: 0,
  });
  const items = query.data?.items;

  return <>
    <div className="journey-list-tools">
      <nav className="journey-filters" aria-label="Trạng thái đơn">
        {tabs.map(([key, label]) => (
          <button key={key} type="button" aria-pressed={tab === key} onClick={() => {
            setPage(0);
            setTab(key);
          }}>{label}</button>
        ))}
      </nav>
      <div className="journey-search">
        <TextField label="Tìm theo mã hoặc tên món" type="search" value={search} maxLength={120}
          onChange={event => {
            setPage(0);
            setSearch(event.target.value);
          }} />
      </div>
    </div>
    {query.isPending && <CustomerSkeleton label="Đang tải đơn…" />}
    {query.error && <div className="journey-card journey-list-message" role="alert">
      <p>Chưa tải được danh sách đơn.</p>
      <button type="button" onClick={() => void query.refetch()}>Thử lại</button>
    </div>}
    {items?.length === 0 && <p className="journey-card journey-list-message" role="status">
      {search.trim() || tab !== "all" ? "Chưa có đơn phù hợp." : "Bạn chưa có đơn hàng nào."}
    </p>}
    {!!items?.length && <JourneyTable items={items} />}
    {query.data && query.data.totalPages > 1 && (
      <nav className="cr-actions cr-pagination" aria-label="Phân trang đơn">
        <button type="button" disabled={page === 0} onClick={() => setPage(page - 1)}>Trang trước</button>
        <span>Trang {page + 1} / {query.data.totalPages}</span>
        <button type="button" disabled={page + 1 >= query.data.totalPages} onClick={() => setPage(page + 1)}>Trang sau</button>
      </nav>
    )}
  </>;
}

function journeyTone(state: string) {
  switch (state) {
    case "QUOTED": case "NEEDS_ADDRESS": case "WAITING_PAYMENT":
      return "warn";
    case "COMPLETED": case "DELIVERED":
      return "complete";
    case "CANCELLED": case "CUSTOMER_CANCELLED": case "STORE_DECLINED": case "DECLINED":
    case "EXPIRED": case "OFFER_EXPIRED": case "DELIVERY_FAILED":
      return "neutral";
    default:
      return "accepted";
  }
}

function JourneyTable({ items }: { items: ReturnType<typeof parseJourneys>["items"] }) {
  return <table className="journey-order-table" role="table">
    <caption className="sr-only">Danh sách đơn hàng</caption>
    <thead role="rowgroup">
      <tr role="row">
        <th role="columnheader" scope="col">Đơn hàng</th>
        <th role="columnheader" scope="col">Thời gian đặt</th>
        <th role="columnheader" scope="col">Nhận món</th>
        <th role="columnheader" scope="col">Trạng thái</th>
        <th role="columnheader" scope="col">Tổng tiền</th>
        <th role="columnheader" scope="col"><span className="sr-only">Thao tác</span></th>
      </tr>
    </thead>
    <tbody role="rowgroup">
      {items.map(item => {
        const code = item.id.slice(0, 8);
        return <tr role="row" key={item.id}>
          <th role="rowheader" scope="row" className="journey-order-summary">
            <span className="journey-order-code">#{code}</span>
            <strong>{item.names.join(", ")}{item.lineCount > 2 && ` và ${item.lineCount - 2} món nữa`}</strong>
          </th>
          <td role="cell" className="journey-order-date">
            <span className="journey-mobile-label" aria-hidden="true">Thời gian đặt</span>
            <time dateTime={item.createdAt}><Stamp value={item.createdAt} /></time>
          </td>
          <td role="cell">
            <span className="journey-mobile-label" aria-hidden="true">Nhận món</span>
            {item.fulfillment === "DELIVERY" ? "Giao tận nơi" : "Nhận tại quán"}
          </td>
          <td role="cell">
            <span className="journey-mobile-label" aria-hidden="true">Trạng thái</span>
            <span className="cr-badge" data-tone={journeyTone(item.state)}>{journeyLabels[item.state]}</span>
          </td>
          <td role="cell" className="journey-order-total">
            <span className="journey-mobile-label" aria-hidden="true">Tổng tiền</span>
            {item.totalVnd === null ? <span className="cr-meta">Chưa chốt</span> : <strong>{formatVnd(item.totalVnd)}</strong>}
          </td>
          <td role="cell" className="journey-order-action">
            <Link to={journeyHref(item.kind, item.id)} aria-label={`Chi tiết đơn #${code}`}>
              Chi tiết <PixelIcon name="arrow" />
            </Link>
          </td>
        </tr>;
      })}
    </tbody>
  </table>;
}
export function LegacyJourneyRedirect({delivery=false}:{delivery?:boolean}){
 const {inquiryId,orderId}=useParams();
 const id=delivery?inquiryId:orderId;
 return <Navigate replace to={isUuid(id)?journeyHref(delivery?"delivery":"request",id):"/orders"}/>;
}
export function JourneyTrackingPage(){return <Layout detail><Tracking/></Layout>;}
function Tracking(){
 const {kind,id}=useParams(),s=useSession(),epoch=useBoundaryEpoch(),location=useLocation();
 const canRead=isJourneyKind(kind)&&isUuid(id);
 const query=useQuery({queryKey:["journeys",s.identity?.id,epoch,"detail",kind,id],enabled:!!s.identity&&canRead,
  queryFn:({signal})=>getJson(`/customer/journeys/${kind}/${id}`,parseJourney,signal),retry:false,gcTime:0,
  refetchInterval:q=>{
   const value=q.state.data;
   if(value&&terminal.has(value.request?.order?.state??value.request?.state??value.inquiry?.state??""))return false;
   if(q.state.error)return 15000;
   return 5000;
  },refetchIntervalInBackground:false});
 const item=query.data;
 if(item&&(item.kind!==kind||item.id!==id))return <Navigate replace to={journeyHref(item.kind,item.id)} state={location.state}/>;
 const status=item?.request?.order?.state??item?.request?.state??(item?.inquiry?.offer?.expired&&item.inquiry.state==="QUOTED"?"OFFER_EXPIRED":item?.inquiry?.state);
 const refresh=()=>{void query.refetch();};
 return <>
  <nav className="cr-actions"><Link to="/shop">Tiếp tục chọn món</Link><Link to="/orders">Xem tất cả đơn</Link></nav>
  {location.state?.submitted&&<p className="journey-banner" role="status">Đã gửi yêu cầu</p>}
  {!canRead&&<p role="alert">Mã theo dõi không hợp lệ.</p>}
  {canRead&&query.isPending&&<CustomerSkeleton label="Đang tải trạng thái…"/>}
  {query.error&&<p role="alert">Chưa cập nhật được trạng thái. <button onClick={refresh}>Thử lại</button></p>}
  {item&&status&&<>
   <header className="journey-banner"><span className="cr-badge">{journeyLabels[status]}</span>
    <h2>Đơn #{item.id.slice(0,8)}</h2><Stamp value={item.inquiry?.createdAt??item.request?.createdAt}/>
   </header>
   <Timeline state={status} delivery={!!item.inquiry||item.request?.fulfillment==="DELIVERY"} request={!!item.request}/>
   {status==="READY_FOR_PICKUP"&&<section className="journey-card"><h3>Điểm nhận món</h3>
    <p>{item.pickup?.address??"Nhận món tại quầy của quán."}</p>
    {item.pickup?.handoffNote&&<p>{item.pickup.handoffNote}</p>}
   </section>}
   {item.request?.state==="UNADMITTED" && !item.request.admitted &&
     <p>Chưa giữ nguyên liệu và chưa thể bắt đầu pha chế.</p>}
   {item.request?<><RequestTrackingCard v={item.request}/><CancelAcceptedRequest value={item.request}/>
    {item.request.state==="UNADMITTED"&&<Action key={item.request.version} path={`/order-requests/${item.request.id}/cancel`}
      label="Hủy yêu cầu" build={()=>({expectedVersion:item.request!.version})} onSuccess={refresh}>
      <label><input type="checkbox" required/> Tôi muốn hủy yêu cầu này</label>
    </Action>}</>:item.inquiry&&<QuoteTracking item={item.inquiry} refresh={refresh}/>}
   {(terminal.has(status)||status==="OFFER_EXPIRED")&&<Reorder kind={item.kind} id={item.id}/>}
  </>}
 </>;
}
function Timeline({state,delivery,request}:{state:string;delivery:boolean;request:boolean}){
 const stages: [string,readonly string[]][]=[["Đã gửi",["AWAITING_QUOTE","UNADMITTED","NEEDS_ADDRESS"]],
  ...(delivery?[["Báo phí",["QUOTED","OFFER_EXPIRED"]] as [string,string[]]]:[]),
  ["Tiếp nhận",["WAITING_PAYMENT","READY_TO_PREPARE"]],
  ["Chuẩn bị",["IN_PREPARATION"]],
  [delivery?"Giao hàng":"Nhận tại quán",["READY_FOR_PICKUP","READY_FOR_DELIVERY","OUT_FOR_DELIVERY"]],
  ["Hoàn tất",["DELIVERED","COMPLETED"]]];
 const current=state==="UNADMITTED"&&request&&delivery?1:stages.findIndex(([,states])=>states.includes(state));
 return <ol className="journey-timeline" aria-label="Tiến độ đơn">{stages.map(([label],index)=>
  <li key={label} aria-current={index===current?"step":undefined} data-complete={index<current||undefined}>{label}</li>)}
  {current<0&&terminal.has(state)&&<li className="journey-timeline-failed" aria-current="step">{journeyLabels[state]}</li>}
 </ol>;
}
function QuoteTracking({item,refresh}:{item:Inquiry;refresh:()=>void}){
 const offer=item.state==="QUOTED"&&!item.offer?.expired?item.offer:null;
 const path=`/customer/delivery-inquiries/${item.id}`;
 return <div className="journey-columns"><section className="journey-card"><h3>Món đã chọn</h3>
  <GridTable headers={["Món","SL","Đơn giá"]}>{item.lines.map(line=><tr key={line.cartLineId}>
   <td>{line.pricing.productName} · {line.pricing.variantName}{line.pricing.options.map((opt,index)=><small key={index}>{opt.valueName} × {opt.quantity}</small>)}</td>
   <td>{line.quantity}</td><td>{formatVnd(line.pricing.unitPriceVnd)}</td>
  </tr>)}</GridTable>
  {item.address&&<><h3>Địa chỉ nhận hàng</h3><p>{item.address.recipient_name} · {item.address.recipient_phone}</p>
   <p>{geographicAddress(item.address)}</p>{item.address.note&&<p>{item.address.note}</p>}</>}
  {item.message&&<p role="status">{item.message}</p>}
 </section><section className="journey-card"><h3>Thanh toán</h3>
  <p>Tiền món <strong>{formatVnd(item.subtotalVnd)}</strong></p>
  <p>Phí giao <strong>{offer?formatVnd(offer.feeVnd):"Chờ quán báo phí"}</strong></p>
  <p>Tổng tiền <strong>{offer?formatVnd(offer.totalVnd):"Chưa chốt"}</strong></p>
  <p>{item.paymentMethod==="VNPAY_SANDBOX"?"VNPay thử nghiệm":"Tiền mặt khi giao (COD)"}</p>
  {offer&&<><p>Báo phí có hiệu lực đến <Stamp value={offer.expiresAt}/></p>
   <Action key={offer.id} path={path+"/confirm"} label="Xác nhận báo phí" onSuccess={refresh}
    build={()=>({expectedVersion:item.version,offerId:offer.id})}>
    <label><input type="checkbox" required/> Tôi đồng ý địa chỉ và tổng tiền này</label>
   </Action></>}
  {item.state==="NEEDS_ADDRESS"&&<ReplaceAddress key={item.id} item={item} refresh={refresh}/>}
  {!terminal.has(item.state)&&<Action key={item.version} path={path+"/cancel"} label="Hủy yêu cầu giao hàng" onSuccess={refresh}
   build={()=>({expectedVersion:item.version})}><label><input type="checkbox" required/> Tôi muốn hủy yêu cầu này</label></Action>}
 </section></div>;
}


function ReplaceAddress({item,refresh}:{item:Inquiry;refresh:()=>void}){
 const [open,setOpen]=useState(false);
 const addresses=useAddresses(open);
 return <>
  <button type="button" className="bo-btn" onClick={()=>setOpen(true)}>Đổi địa chỉ giao hàng</button>
  {open&&<Dialog label="Cập nhật địa chỉ giao hàng" onClose={()=>setOpen(false)}>
   <AddressBook/>
   {addresses.query.data&&<Action path={`/customer/delivery-inquiries/${item.id}/replace-address`}
    label="Gửi lại yêu cầu" onSuccess={()=>{setOpen(false);refresh();}}
    build={form=>({expectedVersion:item.version,addressId:String(form.get("addressId"))})}>
    <label>Chọn địa chỉ đã cập nhật<select required name="addressId" defaultValue="">
     <option value="">Chọn địa chỉ</option>
     {addresses.query.data.filter(a=>a.active).map(a=><option key={a.id} value={a.id}>{a.detailAddress}, {a.wardOrCommune}</option>)}
    </select></label>
   </Action>}
  </Dialog>}
 </>;
}


function Reorder({kind,id}:{kind:"delivery"|"request";id:string}){
 const {state,coordinator}=useCart();
 const [added,setAdded]=useState(false);
 if(added)return <p role="status">Đã thêm món vào giỏ hàng. <Link to="/cart">Mở giỏ hàng</Link></p>;
 return <section className="journey-card"><h3>Đặt lại món</h3>
  <p>Quán kiểm tra lại giá, lựa chọn và giới hạn giỏ. Nếu có thay đổi, hãy chọn lại món trên thực đơn.</p>
  <Action path={`/customer/journeys/${kind}/${id}/reorder`} label="Thêm lại món"
   disabled={!state.cart||state.busy||state.uncertain} build={()=>({expectedCartVersion:state.cart?.version??"0"})}
   onSuccess={()=>{setAdded(true);window.setTimeout(()=>void coordinator.reloadAfterSubmission(),0);}}>
   <label><input type="checkbox" required/> Thêm món vào giỏ hiện tại</label>
  </Action>
 </section>;
}
