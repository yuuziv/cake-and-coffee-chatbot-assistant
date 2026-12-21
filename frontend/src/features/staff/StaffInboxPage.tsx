import { DeliveryInquiryList } from "../orderRequests/DeliveryInquiryPages";
import { AcceptRequest } from "../mvp/MvpPages";
import { DeclineAction } from "./DeclineAction";
import { useEffect, useState } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { ApiError, getJson } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { ShellIcon } from "../../app/ShellIcon";
import { paymentMethodNames } from "../backoffice/api";
import { Empty, GridTable, Money, PageTitle, Panel, Stamp } from "../backoffice/ui";
import "./staff-inbox.css";
import { useStaffAccess } from "./access";
import { parseInboxRequest, parseInboxPage, type InboxRequest } from "./inboxApi";
import { requestPollInterval } from "../orderRequests/handoff";
function errorCopy(error:unknown){
  if(error instanceof ApiError){
    if(error.status===401)return "Phiên nhân viên đã hết hạn. Vui lòng đăng nhập lại.";
    if(error.status===403)return "Bạn chưa có quyền đọc hoặc membership cửa hàng đã bị thu hồi. Hãy liên hệ người quản trị cửa hàng.";
    if(error.status===404)return "Không tìm thấy yêu cầu trong cửa hàng được phân công.";
    if(error.status===503)return "Chưa xác nhận được cấu hình cửa hàng. Inbox hiện chưa khả dụng.";
  }
  return "Chưa tải được yêu cầu. Hãy kiểm tra kết nối và tải lại; không có thao tác đơn hàng nào được thực hiện.";
}
const status = {
  UNADMITTED: { label: "Chờ quán xem xét", tone: "waiting" },
  CUSTOMER_CANCELLED: { label: "Khách đã hủy", tone: "alert" },
  STORE_DECLINED: { label: "Quán đã từ chối", tone: "alert" },
  ACCEPTED_AWAITING_PAYMENT: { label: "Đã tiếp nhận", tone: "done" },
} as const;

function RequestStatus({value}:{value:InboxRequest}) {
  const {label,tone}=status[value.state];
  return <span className={`bo-badge bo-status--${tone}`}>{label}</span>;
}

function fulfillmentLabel(value:InboxRequest) {
  return value.fulfillment==="DELIVERY"?"Giao hàng":"Nhận tại quầy";
}

function paymentLabel(value:InboxRequest) {
  return value.intendedPaymentMethod ? paymentMethodNames[value.intendedPaymentMethod] : "—";
}

function RequestDetail({value,reconcile}:{value:InboxRequest;reconcile:()=>void}) {
  return <div className="bo-request-detail">
    <Panel title="Món đã yêu cầu" icon={<ShellIcon name="menu"/>}>
      <GridTable headers={["Món và tùy chọn","Số lượng","Đơn giá","Thành tiền"]}>
        {value.lines.map((line,index)=><tr key={index}>
          <td><strong>{line.productName}</strong><small>{line.variantName}</small>
            {line.options.map(option=><small key={`${option.groupId}:${option.valueId}`}>{option.groupName}: {option.valueName} ×{option.quantity}</small>)}
            {line.texts.map(note=><small key={note.groupId}>{note.groupName}: {note.text}</small>)}
          </td>
          <td>{line.quantity}</td><td><Money value={line.unitPriceVnd}/></td><td><Money value={line.lineTotalVnd}/></td>
        </tr>)}
      </GridTable>
    </Panel>
    <Panel title="Thông tin yêu cầu">
      <dl className="bo-request-summary">
        <div><dt>Mã yêu cầu</dt><dd>{value.id}</dd></div>
        <div><dt>Trạng thái</dt><dd><RequestStatus value={value}/></dd></div>
        <div><dt>Thời điểm gửi</dt><dd><time dateTime={value.createdAt}><Stamp value={value.createdAt}/></time></dd></div>
        <div><dt>Hình thức nhận món</dt><dd>{fulfillmentLabel(value)}</dd></div>
        <div><dt>Phương thức thanh toán</dt><dd>{paymentLabel(value)}</dd></div>
        <div><dt>Tạm tính</dt><dd><Money value={value.subtotalVnd}/></dd></div>
        {value.fulfillment==="DELIVERY"&&<div><dt>Phí giao hàng</dt><dd><Money value={value.deliveryFeeVnd}/></dd></div>}
        <div className="bo-request-total"><dt>Tổng tiền yêu cầu</dt><dd><Money value={value.totalVnd}/></dd></div>
        {value.declineReason&&<div><dt>Lý do từ chối</dt><dd>{value.declineReason}</dd></div>}
      </dl>
      {value.acceptedOrderId&&<div className="bo-detail"><Link className="bo-btn bo-primary" to={`/staff/work/${value.acceptedOrderId}`}>Theo dõi đơn đã tiếp nhận</Link></div>}
    </Panel>
    {(value.canAccept||value.canDecline)&&<div className="bo-request-decisions">
      <Panel title="Xử lý yêu cầu">
        <div className="bo-action-grid">
          <AcceptRequest id={value.id} version={value.version} allowed={!!value.canAccept}/>
          <DeclineAction key={`${value.id}:${value.version}`} value={value} reconcile={reconcile}/>
        </div>
      </Panel>
    </div>}
  </div>;
}

export function StaffInboxPage({detail=false}:{detail?:boolean}){
  const [params,setParams]=useSearchParams();
  const delivery=!detail&&params.get("tab")==="delivery";
  return <section className="staff-inbox">
    <PageTitle title={detail?"Chi tiết yêu cầu đặt món":delivery?"Báo phí giao hàng":"Hộp thư yêu cầu đặt món"}/>
    {!detail&&<nav aria-label="Hộp thư yêu cầu" className="staff-inbox-nav">
      <button type="button" className="bo-btn" aria-pressed={!delivery} onClick={()=>setParams({})}>Yêu cầu đặt món</button>
      <button type="button" className="bo-btn" aria-pressed={delivery} onClick={()=>setParams({tab:"delivery"})}>Yêu cầu báo phí</button>
    </nav>}
    {delivery?<div className="staff-inbox-results"><DeliveryInquiryList staff/></div>:<OrderInbox detail={detail}/>}
  </section>;
}

function OrderInbox({detail=false}:{detail?:boolean}){
  const {session,client,allowed:staffAllowed}=useStaffAccess();
  const {requestId=""}=useParams(),[page,setPage]=useState(0),[state,setState]=useState("UNADMITTED");
  const boundary=session.boundary,owner=session.identity?.id,epoch=boundary.epoch;
  const allowed=staffAllowed&&!!session.identity?.permissions.includes("ORDER_STORE_READ");
  const assertCurrent=()=>{if(!allowed||boundary.epoch!==epoch||boundary.owner!==owner)throw new DOMException("Session changed","AbortError");};
  useEffect(()=>boundary.subscribe(()=>{void client.cancelQueries({queryKey:["staff-request-inbox"]});client.removeQueries({queryKey:["staff-request-inbox"]});}),[boundary,client]);
  const q=useQuery({queryKey:["staff-request-inbox",owner,epoch,detail?"detail":"list",detail?requestId:page,state],enabled:allowed&&(!detail||isUuid(requestId)),
    queryFn:async({signal})=>{assertCurrent();
      if(detail){const value=await getJson(`/staff/order-requests/${requestId}?full=true`,parseInboxRequest,signal);assertCurrent();if(value.id!==requestId)throw new ApiError("invalid-data");return{detail:value};}
      const result=await getJson(`/staff/order-requests?page=${page}&size=20&state=${state}&full=true`,parseInboxPage,signal);assertCurrent();if(result.page!==page||result.size!==20)throw new ApiError("invalid-data");return{page:result};
    },retry:false,gcTime:0,staleTime:0,refetchOnWindowFocus:true,refetchInterval:query=>detail?requestPollInterval(query.state.data?.detail,query.state.error):state==="UNADMITTED"?requestPollInterval(undefined,query.state.error):false,refetchIntervalInBackground:false});
  const invalidId=detail&&!isUuid(requestId);
  const result=q.data?.page;
  const reconcile=()=>{
    void client.invalidateQueries({queryKey:["staff-request-inbox"]});
    void client.invalidateQueries({queryKey:["order-requests"]});
  };

  return <section className="bo-request-inbox staff-inbox-results" aria-label={detail?"Tổng quan yêu cầu":"Danh sách yêu cầu"}>
      <div className="staff-inbox-toolbar">
        {detail?<Link className="bo-btn" to="/staff/order-requests">Về danh sách</Link>:
          <label>Trạng thái<select aria-label="Trạng thái yêu cầu" value={state} disabled={!allowed} onChange={event=>{setState(event.target.value);setPage(0);}}>
            {Object.entries(status).map(([value,{label}])=><option key={value} value={value}>{label}</option>)}
          </select></label>}
        <button type="button" className="bo-btn" disabled={!allowed||q.isFetching||invalidId} onClick={()=>void q.refetch()}>Tải lại yêu cầu</button>
        {!detail&&result&&q.error==null&&<p className="staff-inbox-count">{result.totalElements} yêu cầu trong bộ lọc</p>}
      </div>
      <div aria-busy={q.isFetching}>
        {!allowed&&<p className="bo-notice bo-danger" role="alert">Bạn chưa có quyền đọc yêu cầu hoặc phiên đang được xác minh.</p>}
        {allowed&&invalidId&&<p className="bo-notice bo-danger" role="alert">Mã yêu cầu không hợp lệ.</p>}
        {allowed&&q.error&&<p className="bo-notice bo-danger" role="alert">{errorCopy(q.error)}</p>}
        {allowed&&!q.error&&q.isPending&&q.isFetching&&<p className="bo-empty" role="status">Đang tải yêu cầu…</p>}
        {allowed&&!q.error&&q.data?.detail&&<RequestDetail value={q.data.detail} reconcile={reconcile}/>}
        {allowed&&!q.error&&result&&<>
          {result.items.length===0?<Empty>Không có yêu cầu trong danh sách này.</Empty>:
            <GridTable headers={["Mã yêu cầu","Thời điểm gửi","Món yêu cầu","Nhận món","Tổng tiền","Trạng thái","Thao tác"]}>
              {result.items.map(value=><tr key={value.id}>
                <td><strong className="bo-staff-order-id" title={value.id}>{value.id.slice(0,8)}</strong></td>
                <td><time dateTime={value.createdAt}><Stamp value={value.createdAt}/></time></td>
                <td>{value.lines.map((line,index)=><div key={index} className="bo-staff-order-line">{line.productName} · {line.variantName} ×{line.quantity}</div>)}</td>
                <td>{fulfillmentLabel(value)}<small>{paymentLabel(value)}</small></td>
                <td className="staff-inbox-amount"><Money value={value.totalVnd}/></td>
                <td><RequestStatus value={value}/></td>
                <td><Link className="bo-btn" to={`/staff/order-requests/${value.id}`} aria-label={`Xem yêu cầu ${value.id}`}>Xem yêu cầu</Link></td>
              </tr>)}
            </GridTable>}
          {(page>0||result.totalPages>1)&&<nav className="bo-staff-pager" aria-label="Phân trang yêu cầu">
            <button className="bo-btn" disabled={page===0||q.isFetching} onClick={()=>setPage(page-1)}>Trang trước</button>
            <span>Trang {page+1} / {Math.max(page+1,result.totalPages)}</span>
            <button className="bo-btn" disabled={page+1>=result.totalPages||q.isFetching} onClick={()=>setPage(page+1)}>Trang sau</button>
          </nav>}
        </>}
      </div>
  </section>;
}
