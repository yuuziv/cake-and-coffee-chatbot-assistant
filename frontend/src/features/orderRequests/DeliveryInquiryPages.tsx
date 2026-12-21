import { defaultFee, feeForDistance, metresFromKm } from "./deliveryFee";
import { useState } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { formatVnd } from "../../shared/lib/vnd";
import { useSession } from "../../shared/session/sessionContext";
import { useData } from "../backoffice/hooks";
import { Action, GridTable, Notice, Panel, Stamp } from "../backoffice/ui";
import { Frame, Paper, Title } from "../cozyV2/Art";
import { CustomerGate } from "../cozyV2/CustomerGate";
import "../backoffice/operational-tables.css";

import { geographicAddress, labels, parseInquiry, parseList, type Inquiry } from "./deliveryInquiryApi";

const base = (staff: boolean) => staff ? "/staff/delivery-inquiries" : "/customer/delivery-inquiries";
const href = (staff: boolean, id: string) => `${staff ? "/staff" : ""}/delivery-inquiries/${id}`;
const active = (item: Inquiry) => ["AWAITING_QUOTE", "NEEDS_ADDRESS", "QUOTED"].includes(item.state);

export function DeliveryInquiryList({ staff = false, detailBase }: { staff?: boolean; detailBase?: string }) {
  const [page, setPage] = useState(0);
  const [state, setState] = useState("");
  const [code, setCode] = useState("");
  const session = useSession();
  const query = useData(`${base(staff)}?page=${page}&size=20${state ? `&state=${state}` : ""}`, parseList, !!session.identity, staff ? 5000 : false);
  const items = query.data?.items.filter(item => !code.trim() || item.id.includes(code.trim().toLowerCase()));
  return <section aria-label="Yêu cầu báo phí giao hàng">
    <div className={staff?"staff-inbox-toolbar":"cr-actions"}>
    <label>Trạng thái <select value={state} onChange={event => { setState(event.target.value); setPage(0); }}>
      <option value="">Tất cả</option>
      {Object.entries(labels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
    </select></label>
    {staff&&<label>Mã yêu cầu trên trang này <input value={code} maxLength={36} onChange={event=>setCode(event.target.value)}/></label>}
    <button className={staff?"bo-btn":"button button--secondary"} type="button" disabled={query.isFetching} onClick={()=>void query.refetch()}>Tải lại</button>
    {staff&&query.data?.totalElements!==undefined&&<p className="staff-inbox-count">{query.data.totalElements} yêu cầu trong bộ lọc</p>}
    </div>
    <Notice error={query.error}/>
    {query.isPending && <p role="status">Đang tải yêu cầu…</p>}
    {!query.error && query.data && <>
      {!items?.length ? <p className={staff?"bo-empty":undefined}>Chưa có yêu cầu báo phí phù hợp.</p> : staff ?
        <GridTable headers={["Mã", "Thời gian", "Nhận món", "Tạm tính", "Trạng thái", "Chi tiết"]}>{items.map(item => <tr key={item.id}>
          <td>{item.id.slice(0, 8)}</td><td><Stamp value={item.createdAt}/></td><td>Giao nội bộ</td>
          <td>{formatVnd(item.subtotalVnd)}</td><td>{labels[item.state]}</td>
          <td><Link to={detailBase ? detailBase+"?"+new URLSearchParams({id:item.id}) : href(staff, item.id)}>Xem yêu cầu {item.id.slice(0, 8)}</Link></td>
        </tr>)}</GridTable> : <ul>{items.map(item => <li key={item.id}>
          <Link to={href(staff, item.id)}>{labels[item.state]} · {item.id.slice(0, 8)}</Link>
          {" · "}<Stamp value={item.createdAt}/> · {formatVnd(item.subtotalVnd)}
        </li>)}</ul>}
      {(page > 0 || query.data.totalPages > 1) && <nav className={staff?"bo-staff-pager":"cr-actions"} aria-label="Trang yêu cầu báo phí">
        <button className={staff?"bo-btn":"button button--secondary"} type="button" disabled={!page} onClick={() => setPage(page - 1)}>Trang trước</button>
        <button className={staff?"bo-btn":"button button--secondary"} type="button" disabled={page + 1 >= query.data.totalPages} onClick={() => setPage(page + 1)}>Trang sau</button>
      </nav>}
    </>}
  </section>;
}

export function DeliveryMapActions({ destination, origin }: { destination: string; origin?: string | null }) {
  const [message, setMessage] = useState("");
  if (!destination) return null;
  const params = new URLSearchParams({ api: "1", destination, travelmode: "two-wheeler" });
  if (origin) params.set("origin", origin);
  return <div className="cr-actions">
    <a className="button button--secondary" href={`https://www.google.com/maps/dir/?${params}`}
      target="_blank" rel="noopener noreferrer" referrerPolicy="no-referrer">Mở chỉ đường Google Maps</a>
    <button type="button" onClick={async () => {
      try { await navigator.clipboard.writeText(destination); setMessage("Đã sao chép địa chỉ."); }
      catch { setMessage("Không thể sao chép. Bạn có thể chọn và sao chép địa chỉ trên màn hình."); }
    }}>Sao chép địa chỉ</button>
    {message && <span role="status">{message}</span>}
  </div>;
}

function StaffActions({ item, path }: { item: Inquiry; path: string }) {
  const advice=item.addressAdvice?.result?.suggestedReply??"";
  const [distance, setDistance] = useState("");
  const metres = metresFromKm(distance);
  const policy=item.feePolicy??defaultFee;
  const fee=feeForDistance(policy,metres);
  return <>
    {item.address && item.origin ? <DeliveryMapActions destination={geographicAddress(item.address)} origin={item.origin}/> : <p>Quán cần lưu địa chỉ điểm đi để mở tuyến.</p>}
    {item.canOffer && <Action path={path + "/offer"} label="Gửi báo giá" build={form => {
      if (fee===null || form.get("route") !== "on") throw new ApiError("invalid-data");
      return { expectedVersion: item.version, distanceMetres: metres, confirmedRoute: true };
    }}>
      <label>Quãng đường xe máy (km) <input inputMode="decimal" required value={distance}
        onChange={event => setDistance(event.target.value)}/></label>
      {fee !== null && <p>Phí giao dự kiến {formatVnd(String(fee))} · Tổng dự kiến {formatVnd(String(BigInt(item.subtotalVnd)+BigInt(fee)))}</p>}
      {item.offer && <p>Khách cần xác nhận lại nếu bạn gửi báo giá thay thế.</p>}
      {distance&&fee===null&&<p role="status">Nhập từ 0 đến {policy.maxMetres/1000} km, tối đa ba chữ số thập phân.</p>}
      <label><input name="route" type="checkbox" required/> Tôi đã kiểm tra tuyến quán → nơi nhận.</label>
    </Action>}
    {item.canOffer && <Action path={path + "/needs-address"} label="Yêu cầu bổ sung địa chỉ"
        build={form => ({ expectedVersion: item.version, message: String(form.get("message")||advice) })}>
        <label>Nội dung gửi khách (tùy chọn) <input name="message" maxLength={240} placeholder={advice}/></label>
      </Action>}
    {item.canDecline && <Action path={path + "/decline"} label="Từ chối báo phí"
        build={() => ({ expectedVersion: item.version })}>
        <label><input type="checkbox" required/> Xác nhận gửi phản hồi từ chối</label>
      </Action>}
    <p role="status">{item.addressAdvice?.state==="PENDING"||item.addressAdvice?.state==="RUNNING"?"AI đang kiểm tra địa chỉ":
      item.addressAdvice?.state==="COMPLETE"?(item.addressAdvice.result?.completeness==="COMPLETE"?"Thông tin có vẻ đầy đủ":"AI gợi ý kiểm tra thêm"):
      "AI không khả dụng · kiểm tra thủ công"}</p>
    {advice && <p role="status">{advice}</p>}
  </>;
}

function InquiryDetail({ staff = false, reference, listPath }: { staff?: boolean; reference?: string; listPath?: string }) {
  const params = useParams();
  const inquiryId=reference??params.inquiryId??"";
  const session = useSession();
  const path = `${base(staff)}/${inquiryId}`;
  const query = useData(path, parseInquiry, !!session.identity && isUuid(inquiryId), (item) => !item || active(item) ? 5000 : false);
  const item = query.error ? undefined : query.data;
  return <div className="delivery-inquiry-detail"><Panel title="Yêu cầu báo phí giao hàng">
    <div className="inquiry-content"><div className="inquiry-toolbar"><Link to={listPath??(staff ? "/staff/order-requests?tab=delivery" : "/orders?tab=delivery")}>Về danh sách</Link>
    <button type="button" disabled={!isUuid(inquiryId)||query.isFetching} onClick={()=>void query.refetch()}>Tải lại</button></div>
    {!isUuid(inquiryId) && <p role="alert">Mã yêu cầu không hợp lệ.</p>}
    <Notice error={query.error}/>
    {item && <>
      <h3 className="inquiry-state">{labels[item.state]} · {item.id.slice(0, 8)}</h3>
      {!staff && <p className="inquiry-progress">Đã gửi → Quán báo phí → Bạn xác nhận → Quán tiếp nhận → Theo dõi đơn</p>}
      {item.message && <p>{item.message}</p>}
      {active(item) && <p>Yêu cầu hết hạn lúc <Stamp value={item.expiresAt}/></p>}
      {item.address && <div className="inquiry-address">
        <p>{item.address.recipient_name} · {item.address.recipient_phone}</p>
        <p>{geographicAddress(item.address)}</p>
        {item.address.note && <p>Ghi chú {item.address.note}</p>}
      </div>}
      {!!item.lines.length && <GridTable headers={["Món / tùy chọn","Số lượng","Đơn giá"]}>{item.lines.map(line => <tr key={line.cartLineId}>
        <td>{line.pricing.productName} · {line.pricing.variantName}
          {line.pricing.options.map((option,index)=><small key={index}>{option.valueName} × {option.quantity}</small>)}</td>
        <td>{line.quantity}</td><td>{formatVnd(line.pricing.unitPriceVnd)}</td>
      </tr>)}</GridTable>}
      <dl className="inquiry-totals"><dt>Tạm tính</dt><dd>{formatVnd(item.subtotalVnd)}</dd>
        <dt>Thanh toán</dt><dd>{item.paymentMethod === "VNPAY_SANDBOX" ? "VNPay thử nghiệm" : "Tiền mặt khi giao (COD)"}</dd>
        {item.offer && <>
          <dt>Quãng đường nhân viên đã kiểm tra</dt><dd>{item.offer.distanceMetres.toLocaleString("vi-VN")} m</dd>
          <dt>Phí giao</dt><dd>{formatVnd(item.offer.feeVnd)}</dd>
          <dt className="inquiry-total">Tổng cộng</dt><dd className="inquiry-total">{formatVnd(item.offer.totalVnd)}</dd>
          <dt>Báo giá hết hạn</dt><dd><Stamp value={item.offer.expiresAt}/></dd>
        </>}
      </dl>
      {item.requestId && <Link to={staff ? `/staff/order-requests/${item.requestId}` : `/orders/${item.requestId}`}>Theo dõi yêu cầu đặt món</Link>}
      {!staff && !active(item) && !item.requestId && <Link to="/checkout">Về thanh toán để gửi lại</Link>}
      {staff ? <StaffActions key={item.version} item={item} path={path}/> : active(item) && <div className="inquiry-actions" key={item.version}>
        {item.state === "NEEDS_ADDRESS" && <p><Link to="/account/addresses">Cập nhật sổ địa chỉ</Link> · <Link to="/checkout">Về thanh toán để gửi yêu cầu mới sau khi hủy yêu cầu này</Link></p>}
        {item.state === "QUOTED" && item.offer && !item.offer.expired && <Action path={path + "/confirm"} label="Xác nhận báo giá"
          build={() => ({ expectedVersion: item.version, offerId: item.offer!.id })}>
          <label><input type="checkbox" required/> Tôi xác nhận món, địa chỉ, phí giao và tổng cộng ở trên.</label>
        </Action>}
        {item.state === "QUOTED" && item.offer?.expired && <p>Báo giá đã hết hạn. Quán có thể gửi báo giá mới.</p>}
        <Action path={path + "/cancel"} label="Hủy yêu cầu báo phí" build={() => ({ expectedVersion: item.version })}/>
      </div>}
    </>}
    </div>
  </Panel></div>;
}

export function CustomerDeliveryInquiryPage() {
  return <Frame page={7}><Title text="Báo phí giao hàng" art="S08-flower-divider"/>
    <CustomerGate><Paper className="customer-redesign"><InquiryDetail/></Paper></CustomerGate>
  </Frame>;
}

export function StaffDeliveryInquiryPage() {
  return <InquiryDetail staff/>;
}


export function BackofficeDeliveryInquiries() {
  const [params]=useSearchParams();
  const reference=params.get("id");
  const path="/backoffice/delivery-inquiries";
  return isUuid(reference)
    ? <InquiryDetail key={reference} reference={reference} listPath={path} staff/>
    : <Panel title="Yêu cầu giao hàng"><DeliveryInquiryList detailBase={path} staff/></Panel>;
}
