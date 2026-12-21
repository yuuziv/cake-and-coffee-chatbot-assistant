import { Dialog, GridTable, Stamp } from "../backoffice/ui";
import { parseInquiry } from "./deliveryInquiryApi";
import { DeliveryInquiryList } from "./DeliveryInquiryPages";
import { useAddresses } from "../customer/useAddresses";
import { AddressBook } from "../customer/AddressesPage";
import { csrf } from "../../shared/session/api";
import { requestJson } from "../../shared/api/http";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { Link, useNavigate, useParams, useSearchParams } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { getJson, ApiError } from "../../shared/api/http";
import { useSession } from "../../shared/session/sessionContext";
import { useCart } from "../cart/cartContext";
import { CustomerGate } from "../cozyV2/CustomerGate";
import { Art, Frame, Title, Paper } from "../cozyV2/Art";
import { CustomerRedesignAside, CustomerSkeleton } from "../cozyV2/CustomerRedesignAside";
import { formatVnd } from "../../shared/lib/vnd";
import { ShoppingFrame } from "../cozyV2/ShoppingFrame";
import { CartLineTable } from "../cart/CartLineTable";
import { CartFeedback } from "../cart/CartFeedback";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { VnpayEmbeddedQr } from "../../shared/ui/VnpayEmbeddedQr";
import { definiteRequestFailure, requestPollInterval } from "./handoff";
import { isUuid } from "../../shared/lib/uuid";
import { failure, parsePage, parseRequest, writeRequest, type Command, type RequestView, requestLines } from "./api";
const prefix="doancnpm-request:";
function useScope() {
  const {identity,boundary,busy}=useSession(),client=useQueryClient();
  const [epoch,setEpoch]=useState(boundary.epoch),controller=useRef(new AbortController());
  useEffect(()=>{
    controller.current=new AbortController();
    const unsubscribe=boundary.subscribe(()=>{
      controller.current.abort();controller.current=new AbortController();
      void client.cancelQueries({queryKey:["order-requests"]});client.removeQueries({queryKey:["order-requests"]});setEpoch(boundary.epoch);
    });return()=>{unsubscribe();controller.current.abort();};
  },[boundary,client]);
  const owner=identity?.id,allowed=!!owner&&!busy&&epoch===boundary.epoch&&identity?.permissions.includes("ORDER_OWN_READ");
  const assert=()=>{if(!allowed||boundary.epoch!==epoch||boundary.owner!==owner)throw new DOMException("Session changed","AbortError");};
  return{owner,epoch,allowed,assert,boundary,client,controller,writeAllowed:allowed&&identity?.permissions.includes("CHECKOUT_OWN_CREATE")};
}
function Shell({children,title}:{children:ReactNode;title:string}){
  return <Frame page={7}><Title text={title}/><CustomerGate><Paper><div style={{overflowWrap:"anywhere",minWidth:0}}><nav aria-label="Yêu cầu đặt món"><Link to="/cart">Giỏ hàng</Link>{" · "}<Link to="/orders">Lịch sử yêu cầu</Link></nav>{children}</div></Paper></CustomerGate></Frame>;
}
const orderLabels:Record<string,string>={WAITING_PAYMENT:"Chờ thu tiền tại quầy",READY_TO_PREPARE:"Chờ chế biến theo điều kiện thanh toán",IN_PREPARATION:"Đang chế biến",READY_FOR_PICKUP:"Món đã sẵn sàng nhận tại quầy",COMPLETED:"Đã nhận món tại quầy",CANCELLED:"Đã hủy",EXPIRED:"Hết hạn giữ nguyên liệu",READY_FOR_DELIVERY:"Đã chuẩn bị xong · chờ giao",OUT_FOR_DELIVERY:"Đang giao",DELIVERED:"Đã giao thành công",DELIVERY_FAILED:"Giao không thành công · cần quán xử lý",DELIVERY_EXCEPTION_PAID:"Đã thu tiền nhưng giao không thành công · cần quán xử lý"};
function SandboxPayment({ order }: { order: NonNullable<RequestView["order"]> }) {
  const scope = useScope();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  async function pay() {
    const signal = scope.controller.current.signal;
    setBusy(true);
    setError(undefined);
    let release: (() => void) | undefined;
    try {
      release = await scope.boundary.enter(signal);
      scope.assert();
      const token = await csrf(signal);
      const url = await requestJson(`/customer/checkout/vnpay/${order.id}`, value => {
        const candidate = (value as { url?: unknown })?.url;
        if (typeof candidate !== "string") throw new ApiError("invalid-data");
        const parsed = new URL(candidate);
        if (parsed.origin !== "https://sandbox.vnpayment.vn" ||
            parsed.pathname !== "/paymentv2/vpcpay.html" || parsed.username || parsed.password || parsed.hash)
          throw new ApiError("invalid-data");
        return parsed.href;
      }, signal, { method: "POST", csrf: token });
      scope.assert();
      window.location.assign(url);
    } catch (failure) {
      if (!signal.aborted) setError(failure);
    } finally {
      release?.();
      setBusy(false);
    }
  }

  return <section className="shopping-box" aria-label="Thanh toán VNPay thử nghiệm">
    <h3>VNPay thử nghiệm</h3>
    <p role="status">{order.sandboxReconciliation ? "Đang đối soát giao dịch thử nghiệm." :
      order.paymentConfirmed ? "Thanh toán thử nghiệm thành công." :
        ["EXPIRED", "CANCELLED"].includes(order.state) ? "Đơn đã hết hạn hoặc đã hủy." :
          order.sandboxDeclined ? "Giao dịch thử nghiệm chưa thành công." : "Chờ VNPay xác nhận thanh toán thử nghiệm."}</p>
    {!order.paymentConfirmed && !order.sandboxReconciliation && order.state === "WAITING_PAYMENT" && scope.allowed &&
      <VnpayEmbeddedQr key={order.id+":"+scope.epoch} path={`/customer/checkout/vnpay/${order.id}/qr`} queryScope="order-requests"/>}
    {!order.paymentConfirmed && !order.sandboxReconciliation && order.state === "WAITING_PAYMENT" &&
      <button className="button button--primary" disabled={busy || !scope.allowed} onClick={()=>void pay()}>
        Thanh toán qua VNPay thử nghiệm <PixelIcon name="arrow" />
      </button>}
    {error!=null && <p role="alert">{failure(error)}</p>}
  </section>;
}

export function RequestTrackingCard({v}:{v:RequestView}){
 const order=v.order;
 const method=v.intendedPaymentMethod==="VNPAY_SANDBOX"?"VNPay thử nghiệm":v.fulfillment==="DELIVERY"?"Tiền mặt khi giao (COD)":"Tiền mặt tại quầy";
 return <div className="journey-columns">
  <section className="journey-card"><h3>Món đã đặt</h3>
   <GridTable headers={["Món · tùy chọn","SL","Đơn giá","Thành tiền"]}>{requestLines(v).map((line,index)=><tr key={index}>
    <td><strong>{line.productName}</strong> · {line.variantName}
     {line.options.map(option=><small key={option.valueId}>{option.groupName} · {option.valueName} × {option.quantity}</small>)}
     {line.texts.map(entry=><small key={entry.groupId}>{entry.groupName} · {entry.text}</small>)}
    </td><td>{line.quantity}</td><td>{formatVnd(line.unitPriceVnd)}</td><td>{formatVnd(line.lineTotalVnd)}</td>
   </tr>)}</GridTable>
   {v.deliveryAddress&&<section aria-label="Địa chỉ trong đơn"><h3>Địa chỉ nhận hàng</h3>
    <p>{v.deliveryAddress.recipient_name} · {v.deliveryAddress.recipient_phone}</p>
    <p>{[v.deliveryAddress.detail_address,v.deliveryAddress.ward_or_commune,v.deliveryAddress.province_or_city].filter(Boolean).join(", ")}</p>
    {v.deliveryAddress.note&&<p>{v.deliveryAddress.note}</p>}
   </section>}
   {v.declineReason&&<p>{v.declineReason}</p>}
   {v.requoteRequired&&<p role="alert">Địa chỉ hoặc chính sách đã thay đổi. Hủy yêu cầu chưa tiếp nhận và đặt lại để có báo phí mới.</p>}
   {order?.needsManagerReview&&<p role="alert">Quán đang xử lý ngoại lệ. Kiểm tra trạng thái trước khi thanh toán thêm.</p>}
   {!!order?.history.length&&<details><summary>Lịch sử cập nhật</summary><ol>{order.history.map((event,index)=>
    <li key={index}>{orderLabels[event.state]??event.state} · <Stamp value={event.created_at}/></li>)}</ol></details>}
  </section>
  <section className="journey-card"><h3>Thanh toán</h3>
   <p>{method}</p><p>Tiền món <strong>{formatVnd(v.subtotalVnd??v.totalVnd)}</strong></p>
   {v.fulfillment==="DELIVERY"&&<p>Phí giao <strong>{v.deliveryFeeVnd?formatVnd(v.deliveryFeeVnd):"Chưa xác định"}</strong></p>}
   <p>Tổng tiền <strong>{formatVnd(v.totalVnd)}</strong></p>
   {order?.paymentConfirmed?<p>Đã xác nhận thanh toán</p>:<p>Chưa xác nhận thanh toán</p>}
   {order?.state==="WAITING_PAYMENT"&&v.intendedPaymentMethod!=="VNPAY_SANDBOX"&&<p>Vui lòng thanh toán tại quầy.</p>}
   {order?.state==="OUT_FOR_DELIVERY"&&!order.paymentConfirmed&&v.intendedPaymentMethod==="CASH_ON_DELIVERY"&&<p>COD cần trả {formatVnd(v.totalVnd)}</p>}
   {order?.state==="WAITING_PAYMENT"&&order.expires_at&&<p>Giữ món đến <Stamp value={order.expires_at}/></p>}
   {order?.receipt&&<p>Biên nhận #{order.receipt.id.slice(0,8)} · {formatVnd(order.receipt.amount)}</p>}
   {order&&v.intendedPaymentMethod==="VNPAY_SANDBOX"&&<SandboxPayment order={order}/>}
  </section>
 </div>;
}
export function RequestCheckoutPage() {
  return (
    <ShoppingFrame current="checkout" title="Gửi yêu cầu đặt món" subtitle="Xem lại món, chọn cách nhận và xác nhận yêu cầu đặt món.">
      <CustomerGate><Submit /></CustomerGate>
    </ShoppingFrame>
  );
}
type Quote={id:string;fulfillment:"PICKUP"|"DELIVERY";subtotalVnd:string;deliveryFeeVnd:string;totalVnd:string;currency:"VND";paymentMethod:string;expiresAt:string;deliveryPricingMethod?:"ZONE_FIXED_V1"|"ROAD_DISTANCE_V1"|null;distanceMetres?:number|null;durationSeconds?:number|null;address?:Record<string,string>|null};
function parseQuote(input:unknown):Quote{const q=input as Quote;if(!q||!isUuid(q.id)||!["PICKUP","DELIVERY"].includes(q.fulfillment)||q.currency!=="VND"||![q.subtotalVnd,q.deliveryFeeVnd,q.totalVnd].every(v=>typeof v==="string"&&/^(0|[1-9]\d{0,18})$/.test(v)&&BigInt(v)<=9223372036854775807n)||BigInt(q.subtotalVnd)+BigInt(q.deliveryFeeVnd)!==BigInt(q.totalVnd)||!Number.isFinite(Date.parse(q.expiresAt)))throw new ApiError("invalid-data");if(q.fulfillment==="DELIVERY"&&(!q.address||!["recipient_name","recipient_phone","detail_address","ward_or_commune","province_or_city"].every(k=>typeof q.address?.[k]==="string")))throw new ApiError("invalid-data");if(q.deliveryPricingMethod==="ROAD_DISTANCE_V1"&&(q.fulfillment!=="DELIVERY"||typeof q.distanceMetres!=="number"||!Number.isSafeInteger(q.distanceMetres)||q.distanceMetres<0||q.distanceMetres>5000))throw new ApiError("invalid-data");return q;}
function Submit(){const s=useSession();return <SubmitForOwner key={`${s.identity?.id}:${s.boundary.epoch}`}/>;}
function SubmitForOwner(){
 const s=useScope(),{state,coordinator}=useCart(),navigate=useNavigate(),[busy,setBusy]=useState(false),[error,setError]=useState<unknown>(),active=useRef(false);
 const [pending,setPending]=useState<Command|null>(()=>{try{const c=JSON.parse(sessionStorage.getItem(prefix+s.owner)??"null") as Command|null;return c&&isUuid(c.cartId)&&typeof c.expectedCartVersion==="string"&&/^\d+$/.test(c.expectedCartVersion)&&isUuid(c.key)&&(!c.quoteId||isUuid(c.quoteId))?c:null;}catch{return null;}}),[fulfillment,setFulfillment]=useState<"PICKUP"|"DELIVERY">("DELIVERY"),[addressId,setAddressId]=useState(''),[quoted,setQuote]=useState<(Quote&{scope:string})|null>(null),[confirmation,setConfirmed]=useState("");
 const [requestedPayment,setRequestedPayment]=useState<"CASH_AT_COUNTER"|"VNPAY_SANDBOX">("CASH_AT_COUNTER");
 const addresses=useAddresses(fulfillment==="DELIVERY");
 const [addressBook,setAddressBook]=useState<"closed"|"add"|"manage">("closed");
 const cart=state.cart,eligible=!!cart?.cartId&&cart.state==="ACTIVE"&&cart.currentSubtotalVnd!==null&&cart.lines.every(line=>line.currentPricing!==null)&&!state.busy&&!state.uncertain&&!state.error&&!cart.pendingGuestCart&&!cart.issues.length&&cart.lines.length>=1&&cart.lines.length<=20&&cart.lines.reduce((n,l)=>n+l.quantity,0)<=50;
 const sandbox=useQuery({queryKey:["order-requests",s.owner,s.epoch,"vnpay"],enabled:!!s.writeAllowed&&eligible,
   queryFn:({signal})=>getJson("/customer/checkout/vnpay", value => (value as {available?:unknown})?.available===true,signal),
   retry:false,gcTime:0});
 const online=requestedPayment==="VNPAY_SANDBOX";
 const chosenAddress = addresses.query.data?.find((address) => address.id === addressId) ??
   addresses.query.data?.find((address) => address.isDefault);
 const selectedAddress = chosenAddress?.id ?? "";
 const delivery=useQuery({queryKey:["delivery-readiness",s.owner,s.epoch],enabled:fulfillment==="DELIVERY"&&!!s.writeAllowed,
  queryFn:({signal})=>getJson("/customer/delivery-inquiries/readiness",value=>value as {enabled:boolean;cod:boolean;vnpay:boolean},signal),retry:false,gcTime:0});
 type InquiryCommand={cartId:string;expectedCartVersion:string;addressId:string;paymentMethod:string;key:string};
 const inquiryKey=`doancnpm-delivery-inquiry:${s.owner}`;
 const [inquiry,setInquiry]=useState<InquiryCommand|null>(()=>{
  try {
   const command=JSON.parse(sessionStorage.getItem(inquiryKey)??"null") as InquiryCommand|null;
   return command&&isUuid(command.cartId)&&isUuid(command.addressId)&&isUuid(command.key)
    &&/^\d+$/.test(command.expectedCartVersion)&&["VNPAY_SANDBOX","CASH_ON_DELIVERY"].includes(command.paymentMethod)?command:null;
  } catch {return null;}
 });
 const canInquire=eligible&&!!selectedAddress&&delivery.data?.enabled===true&&(online?delivery.data.vnpay&&sandbox.data===true:delivery.data.cod);
 async function sendInquiry() {
  if(active.current||!s.writeAllowed||(!inquiry&&!canInquire))return;
  active.current=true;setBusy(true);setError(undefined);
  const signal=s.controller.current.signal;
  let release:(()=>void)|undefined;
  try {
   release=await s.boundary.enter(signal);s.assert();
   const {key,...body}=inquiry??{cartId:cart!.cartId!,expectedCartVersion:cart!.version,addressId:selectedAddress,
    paymentMethod:online?"VNPAY_SANDBOX":"CASH_ON_DELIVERY",key:crypto.randomUUID()};
   sessionStorage.setItem(inquiryKey,JSON.stringify({key,...body}));
   setInquiry({key,...body});
   const token=await csrf(signal);s.assert();
   const result=await requestJson("/customer/delivery-inquiries",parseInquiry,signal,{method:"POST",csrf:token,idempotencyKey:key,body});
   s.assert();sessionStorage.removeItem(inquiryKey);release?.();release=undefined;void coordinator?.reloadAfterSubmission();navigate(`/orders/track/delivery/${result.id}`,{state:{submitted:true}});
  } catch(e) {
   if(!signal.aborted){setError(e);if(definiteRequestFailure(e)){sessionStorage.removeItem(inquiryKey);setInquiry(null);}}
  } finally {release?.();active.current=false;setBusy(false);}
 }
 function invalidateQuote() {
   setQuote(null);
   setConfirmed("");
 }
 const quoteScope=`${cart?.cartId}:${cart?.version}:${fulfillment}:${online}:`;
 const scopedQuote=quoted?.scope===quoteScope?quoted:null;
 const quote=eligible?scopedQuote:null;
 const confirmed=!!quote&&confirmation===quote.id;
 useEffect(()=>{if(!scopedQuote)return;const timer=setTimeout(()=>setQuote(null),Math.min(2147483647,Math.max(0,Date.parse(scopedQuote.expiresAt)-Date.now())));return()=>clearTimeout(timer);},[scopedQuote]);
 async function quoteCart(){const requestedScope=quoteScope;if(active.current||!eligible||!s.writeAllowed||online&&sandbox.data!==true)return;active.current=true;setBusy(true);setError(undefined);let release:(()=>void)|undefined;const signal=s.controller.current.signal;
  try{release=await s.boundary.enter(signal);s.assert();const token=await csrf(signal);s.assert();const value=await requestJson("/customer/checkout/quote",parseQuote,signal,{method:"POST",body:{cartId:cart!.cartId,expectedCartVersion:cart!.version,fulfillment,addressId:null,...(online?{paymentMethod:"VNPAY_SANDBOX"}:{})},csrf:token});s.assert();if(value.fulfillment!==fulfillment||value.paymentMethod!==(online?"VNPAY_SANDBOX":fulfillment==="DELIVERY"?"CASH_ON_DELIVERY":"CASH_AT_COUNTER"))throw new ApiError("invalid-data");setQuote({...value,scope:requestedScope});setConfirmed("");}catch(e){if(!signal.aborted){setQuote(null);setError(e);}}finally{release?.();active.current=false;setBusy(false);}}
 async function submit(){if(active.current||!s.writeAllowed||(!pending&&(!eligible||!quote||!confirmed)))return;active.current=true;setBusy(true);setError(undefined);let release:(()=>void)|undefined;const signal=s.controller.current.signal;
  try{release=await s.boundary.enter(signal);s.assert();const command=pending??{cartId:cart!.cartId!,expectedCartVersion:cart!.version,quoteId:quote!.id,key:crypto.randomUUID()};sessionStorage.setItem(prefix+s.owner,JSON.stringify(command));setPending(command);
   const value=await writeRequest("/order-requests",{cartId:command.cartId,expectedCartVersion:command.expectedCartVersion,...(command.quoteId?{quoteId:command.quoteId}:{})},signal,command.key);s.assert();sessionStorage.removeItem(prefix+s.owner);setPending(null);await s.client.invalidateQueries({queryKey:["order-requests"]});s.assert();release?.();release=undefined;void coordinator?.reloadAfterSubmission();navigate(`/orders/track/request/${value.id}`,{state:{submitted:true}});
  }catch(e){if(!signal.aborted){setError(e);if(definiteRequestFailure(e)){sessionStorage.removeItem(prefix+s.owner);setPending(null);setQuote(null);setConfirmed("");if(e instanceof ApiError&&e.status===401)s.boundary.confirm(null);}}}finally{release?.();active.current=false;setBusy(false);}}
 return (
  <div className="shopping-checkout-grid">
    <div className="shopping-box shopping-checkout-main">
      <section aria-labelledby="checkout-lines">
        <div className="shopping-section-heading">
          <h2 id="checkout-lines"><PixelIcon name="cart" /> Món trong đơn</h2>
          <Link to="/cart">Chỉnh sửa giỏ hàng</Link>
        </div>
        {cart?.lines.length ? <CartLineTable lines={cart.lines} label="Món trong đơn" showPrices={eligible&&!pending&&!inquiry} /> : <p className="shopping-note">Chưa có món để xem lại.</p>}
        <p className="shopping-note">Tối đa 20 dòng và 50 phần. Bánh chưa đủ điều kiện vận hành vẫn bị chặn.</p>
        <CartFeedback />
      </section>
      {!pending && (
        <fieldset className="shopping-fulfillment" disabled={busy||!!inquiry}>
          <legend>Cách nhận món</legend>
          <div className="shopping-fulfillment-options">
            {([
              ["DELIVERY", "Giao tận nơi", "Chọn địa chỉ giao hàng", "cart"],
              ["PICKUP", "Nhận tại quán", "Tiền mặt tại quầy", "cup"],
            ] as const).map(([value, title, description, icon]) => (
              <label key={value}>
                <input type="radio" name="fulfillment" checked={fulfillment===value} onChange={()=>{
                  setFulfillment(value);
                  invalidateQuote();
                }} />
                <PixelIcon name={icon} />
                <span><strong>{title}</strong><small>{description}</small></span>
              </label>
            ))}
          </div>
        </fieldset>
      )}
      {!pending && fulfillment==="DELIVERY" && (
        <section className="shopping-addresses" aria-labelledby="checkout-addresses">
          <h2 id="checkout-addresses">Địa chỉ giao hàng</h2>
          <div className="shopping-address-grid">
            <div className="shopping-address-selected">
              {chosenAddress && (
                <div className="shopping-address-card">
                  <p><strong>{chosenAddress.recipientName}</strong> · {chosenAddress.recipientPhone}{chosenAddress.isDefault && <small> Mặc định</small>}</p>
                  <p>{[chosenAddress.detailAddress, chosenAddress.wardOrCommune, chosenAddress.districtOrArea, chosenAddress.provinceOrCity].filter(Boolean).join(", ")}</p>
                </div>
              )}
            </div>
            <div className="shopping-address-actions">
              <button type="button" className="button button--secondary" disabled={busy||!!inquiry||!addresses.allowed}
                onClick={()=>setAddressBook("manage")}>Chọn địa chỉ</button>
              <button type="button" className="button button--secondary" disabled={busy||!!inquiry||!addresses.allowed}
                onClick={()=>setAddressBook("add")}>Thêm địa chỉ</button>
            </div>
          </div>
          {delivery.error&&<p role="alert">Chưa kiểm tra được khả năng giao hàng. <button type="button" onClick={()=>void delivery.refetch()}>Thử lại</button></p>}
          {delivery.isPending&&<p role="status">Đang kiểm tra khả năng giao nội bộ…</p>}
          {delivery.isSuccess&&!delivery.data.enabled&&<p role="status">Quán chưa nhận giao nội bộ. Bạn có thể chọn nhận tại quán.</p>}
          {delivery.data?.enabled&&!(online?delivery.data.vnpay&&sandbox.data===true:delivery.data.cod)&&<p role="status">Phương thức thanh toán này hiện chưa hỗ trợ giao nội bộ.</p>}
          {addresses.query.error && <p role="alert">Chưa xác nhận được sổ địa chỉ.</p>}
          {addresses.query.isFetching && <p role="status">Đang tải địa chỉ…</p>}
          {addressBook!=="closed"&&<Dialog label={addressBook==="add"?"Thêm địa chỉ":"Chọn địa chỉ giao hàng"}
            onClose={()=>setAddressBook("closed")} locked={busy}>
            {addressBook==="add"?<AddressBook startAdding onSaved={address=>{setAddressId(address.id);setAddressBook("closed");}}/>:
             <fieldset><legend>Địa chỉ đã lưu</legend>{addresses.query.data?.map(address=><label className="bo-field" key={address.id}>
              <input type="radio" name="choice-address" checked={selectedAddress===address.id} onChange={()=>{setAddressId(address.id);invalidateQuote();}}/>
              {address.recipientName} · {address.detailAddress}, {address.wardOrCommune}
             </label>)}
             <button type="button" className="bo-btn bo-primary" onClick={()=>setAddressBook("closed")}>Dùng địa chỉ này</button></fieldset>}
          </Dialog>}

        </section>
      )}
    </div>
    {(sandbox.data===true||online)&&!pending&&<fieldset className="shopping-box" disabled={busy}>
      <legend>Phương thức thanh toán</legend>
      <label><input type="radio" name="checkout-payment" checked={requestedPayment==="CASH_AT_COUNTER"}
        onChange={()=>{setRequestedPayment("CASH_AT_COUNTER");invalidateQuote();}}/> {fulfillment==="DELIVERY"?"Tiền mặt khi giao (COD)":"Tiền mặt tại quầy"}</label>
      <label><input type="radio" name="checkout-payment" checked={requestedPayment==="VNPAY_SANDBOX"} disabled={sandbox.data!==true||fulfillment==="DELIVERY"&&!delivery.data?.vnpay}
        onChange={()=>{setRequestedPayment("VNPAY_SANDBOX");invalidateQuote();}}/> VNPay thử nghiệm</label>
      {online&&<p className="shopping-note">Bạn thanh toán thử nghiệm sau khi quán duyệt đơn.</p>}
    </fieldset>}
    <section className="shopping-box shopping-quote" aria-labelledby="checkout-quote">
      <h2 id="checkout-quote"><PixelIcon name="spark" /> Báo giá từ quán</h2>
      {!eligible&&!pending&&<p role="alert">Giỏ hàng chưa được xác nhận. Kiểm tra món, số lượng, giá, hạn giỏ và giỏ chờ hợp nhất.</p>}
      {!pending && (
        <section aria-label={quote ? "Báo giá đã xác nhận" : "Tạm tính giỏ hàng"}>
          <dl className="shopping-quote-amounts">
            <dt>Tạm tính</dt>
            <dd>{quote ? formatVnd(quote.subtotalVnd) : eligible&&!inquiry&&cart?.currentSubtotalVnd != null ? formatVnd(cart.currentSubtotalVnd) : "Chưa thể xác nhận"}</dd>
            {!quote && fulfillment==="DELIVERY" && <><dt>Phí giao</dt><dd>Chờ quán báo phí</dd><dt>Tổng tiền</dt><dd>Chưa chốt</dd></>}
            {quote && <>
              <dt>{quote.deliveryPricingMethod==="ZONE_FIXED_V1"?"Phí giao theo vùng":"Phí giao"}</dt><dd>{formatVnd(quote.deliveryFeeVnd)}</dd>
              <dt className="shopping-quote-total">Tổng cần thanh toán</dt><dd className="shopping-quote-total">{formatVnd(quote.totalVnd)}</dd>
            </>}
          </dl>
          {quote && (
            <>
              <p className="shopping-note">Có hiệu lực đến <time dateTime={quote.expiresAt}>{new Date(quote.expiresAt).toLocaleString("vi-VN")}</time>. Máy chủ kiểm tra lại khi gửi và khi quán nhận đơn.</p>
              {quote.address && <p className="shopping-note">Giao cho {quote.address.recipient_name} · {quote.address.recipient_phone}: {quote.address.detail_address}, {quote.address.ward_or_commune}, {quote.address.province_or_city}</p>}
            </>
          )}
        </section>
      )}
      {fulfillment==="DELIVERY"&&!pending ? <>
        <button type="button" className="button button--primary shopping-quote-submit"
          disabled={busy||!s.writeAllowed||(!inquiry&&!canInquire)} onClick={()=>void sendInquiry()}>
          {busy?"Đang gửi…":inquiry?"Thử lại cùng yêu cầu":"Gửi yêu cầu giao hàng"}
        </button>
        <p className="shopping-note">Quán kiểm tra tuyến và gửi phí để bạn xác nhận.</p>
      </> : <>
        {!pending&&<button type="button" className="button button--secondary shopping-quote-check" disabled={busy||!eligible||!s.writeAllowed} onClick={()=>void quoteCart()}>Kiểm tra giá</button>}
        {quote&&!pending&&<label className="shopping-confirm"><input type="checkbox" disabled={busy} checked={confirmed} onChange={event=>setConfirmed(event.target.checked?quote.id:"")}/> Tôi xác nhận món và tổng tiền này.</label>}
        {pending&&<p role="status">Đã lưu mã chống gửi lặp. Thử lại giữ nguyên yêu cầu.</p>}
        <button type="button" className="button button--primary shopping-quote-submit" disabled={busy||!s.writeAllowed||(!pending&&(!eligible||!quote||!confirmed))} onClick={()=>void submit()}>
          {busy?"Đang kiểm tra kết quả…":pending?"Thử lại cùng yêu cầu":"Gửi yêu cầu đặt món"}<PixelIcon name="arrow" />
        </button>
        <p className="shopping-note">Quán sẽ kiểm tra trước khi tiếp nhận.</p>
      </>}
      {error!=null&&<p role="alert">{failure(error)}</p>}
      <nav className="shopping-quote-links" aria-label="Liên kết đặt món">
        <Link className="button button--secondary" to="/cart">Quay lại giỏ hàng</Link>
        <Link className="button button--secondary" to="/orders">Lịch sử yêu cầu</Link>
      </nav>
    </section>
  </div>
 );
}
export function RequestHistoryPage() {
  const session = useSession();
  const [historyParams,setHistoryParams]=useSearchParams();
  const showInquiries=historyParams.get("tab")==="delivery";
  return <Frame page={7}>
    <Title text="Lịch sử yêu cầu đặt món" art="S08-flower-divider"/>
    <CustomerGate>
      <Paper className="customer-redesign">
        <nav className="cr-breadcrumb" aria-label="Yêu cầu đặt món">
          <Link to="/cart">Giỏ hàng</Link>
          <span aria-hidden="true">/</span>
          <span aria-current="page">Lịch sử yêu cầu</span>
        </nav>
        <div className="cr-grid">
          <div className="cr-main">
            <nav className="cr-actions" aria-label="Loại yêu cầu">
              <button type="button" aria-pressed={!showInquiries} onClick={()=>setHistoryParams({})}>Đơn đặt món</button>
              <button type="button" aria-pressed={showInquiries} onClick={()=>setHistoryParams({tab:"delivery"})}>Báo phí giao hàng</button>
            </nav>
            {showInquiries?<DeliveryInquiryList/>:<History key={`${session.identity?.id}:${session.boundary.epoch}`}/>}
          </div>
          <CustomerRedesignAside kind="history"/>
        </div>
      </Paper>
    </CustomerGate>
  </Frame>;
}

const requestHistoryLabels: Record<RequestView["state"], string> = {
  UNADMITTED: "Chưa được quán xác nhận",
  ACCEPTED_AWAITING_PAYMENT: "Đã tiếp nhận · theo dõi đơn",
  STORE_DECLINED: "Quán đã từ chối",
  CUSTOMER_CANCELLED: "Khách đã hủy",
};

function historyLabel(request: RequestView) {
  return request.order
    ? orderLabels[request.order.state] ?? "Đang cập nhật trạng thái"
    : requestHistoryLabels[request.state];
}

function historyTone(v: RequestView) {
  switch (v.order?.state ?? v.state) {
    case "UNADMITTED": return "pending";
    case "ACCEPTED_AWAITING_PAYMENT":
    case "WAITING_PAYMENT":
    case "READY_TO_PREPARE": return "accepted";
    case "IN_PREPARATION": return "preparing";
    case "EXPIRED": return "warn";
    case "STORE_DECLINED":
    case "DELIVERY_FAILED":
    case "DELIVERY_EXCEPTION_PAID": return "danger";
    case "CUSTOMER_CANCELLED":
    case "CANCELLED": return "neutral";
    default: return "success";
  }
}
const historyTime = new Intl.DateTimeFormat("vi-VN", {
  dateStyle: "short",
  timeStyle: "short",
  timeZone: "Asia/Ho_Chi_Minh",
});

function normalizeHistorySearch(value: string) {
  return value.toLocaleLowerCase("vi-VN").normalize("NFD").replace(/\p{M}/gu, "").replace(/đ/g, "d");
}

function History() {
  const scope = useScope();
  const [page, setPage] = useState(0);
  const [search, setSearch] = useState("");
  const [status, setStatus] = useState("");
  const [sort, setSort] = useState("newest");
  const query = useQuery({
    queryKey: ["order-requests", scope.owner, scope.epoch, "page", page],
    enabled: scope.allowed,
    queryFn: async ({ signal }) => {
      scope.assert();
      const result = await getJson(`/order-requests?page=${page}&size=20`, parsePage, signal);
      scope.assert();
      return result;
    },
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: false,
  });
  const result = scope.allowed && !query.error ? query.data : undefined;
  const items = result?.items ?? [];
  const term = normalizeHistorySearch(search.trim());
  const labels = [...new Set(items.map(historyLabel))].sort((a, b) => a.localeCompare(b, "vi"));
  const sortDirection = sort === "oldest" ? 1 : -1;
  const visible = items.filter(request => {
    if (status && historyLabel(request) !== status) return false;
    return !term || normalizeHistorySearch(request.id).includes(term) ||
      requestLines(request).some(line => normalizeHistorySearch(line.productName).includes(term));
  }).sort((a, b) => sortDirection * (Date.parse(a.createdAt) - Date.parse(b.createdAt)));

  function changePage(next: number) {
    setPage(next);
    setSearch("");
    setStatus("");
  }

  return <>
    <h2 className="cr-section-title"><PixelIcon name="menu"/> Yêu cầu của tôi</h2>
    {query.isPending && scope.allowed ? <CustomerSkeleton label="Đang tải yêu cầu…"/> :
      query.isFetching && <p role="status">Đang tải lại yêu cầu…</p>}
    {query.error && <p role="alert">{failure(query.error)}</p>}
    {!scope.allowed && <p role="alert">Chưa có quyền đọc yêu cầu hoặc phiên đang được kiểm tra.</p>}
    {result && <>
      <p className="cr-note">Tìm kiếm, lọc và sắp xếp trong trang hiện tại.</p>
      <div className="cr-tools">
        <div className="cr-control">
          <label htmlFor="history-search">Tìm yêu cầu</label>
          <input id="history-search" type="search" value={search} onChange={event => setSearch(event.target.value)} placeholder="Tên món hoặc mã yêu cầu"/>
        </div>
        <div className="cr-control">
          <label htmlFor="history-status">Trạng thái</label>
          <select id="history-status" value={status} onChange={event => setStatus(event.target.value)}>
            <option value="">Tất cả trạng thái</option>
            {status && !labels.includes(status) && <option value={status}>{status}</option>}
            {labels.map(label => <option key={label}>{label}</option>)}
          </select>
        </div>
        <div className="cr-control">
          <label htmlFor="history-sort">Sắp xếp</label>
          <select id="history-sort" value={sort} onChange={event => setSort(event.target.value)}>
            <option value="newest">Mới nhất</option>
            <option value="oldest">Cũ nhất</option>
          </select>
        </div>
      </div>
      {!items.length ? <p>{page ? "Trang này chưa có yêu cầu đặt món." : "Chưa có yêu cầu đặt món."}</p> :
        !visible.length ? <p role="status">Không có yêu cầu phù hợp trong trang này.</p> :
          <ul className="cr-list">{visible.map(request => <li key={request.id}>
            <Link className="cr-row" to={`/orders/${request.id}`}>
              <span className="cr-thumb"><Art id="I03-cup"/></span>
              <span className="cr-info">
                <strong>{requestLines(request).map(line => `${line.productName} ×${line.quantity}`).join(", ")}</strong>
                <span className="cr-meta">
                  <span className="cr-code">{request.id}</span>
                  <time dateTime={request.createdAt}>{historyTime.format(new Date(request.createdAt))}</time>
                  {" · "}{formatVnd(request.totalVnd)}
                </span>
              </span>
              <span className="cr-badge" data-tone={historyTone(request)}>{historyLabel(request)}</span>
              <span className="cr-arrow"><PixelIcon name="arrow"/></span>
            </Link>
          </li>)}</ul>}
    </>}
    <div className="cr-actions cr-history-actions">
      {(result || page > 0) && <nav className="cr-pagination" aria-label="Phân trang lịch sử">
        <button type="button" disabled={page === 0 || query.isFetching} onClick={() => changePage(page - 1)}>Trang trước</button>
        <span>Trang {page + 1}{result && result.totalPages > 0 ? ` / ${result.totalPages}` : ""}</span>
        <button type="button" disabled={!result || page + 1 >= result.totalPages || query.isFetching} onClick={() => changePage(page + 1)}>Trang sau</button>
      </nav>}
      <button type="button" className="cr-primary" disabled={!scope.allowed || query.isFetching} onClick={() => void query.refetch()}>Tải lại lịch sử</button>
    </div>
  </>;
}
export function RequestDetailPage(){return <Shell title="Chi tiết yêu cầu đặt món"><Detail/></Shell>;}
function Detail(){
  const{orderId=""}=useParams(),s=useScope(),[error,setError]=useState<unknown>(),[busy,setBusy]=useState(false),[confirm,setConfirm]=useState(false),active=useRef(false);
  const q=useQuery({queryKey:["order-requests",s.owner,s.epoch,"detail",orderId],enabled:s.allowed&&isUuid(orderId),queryFn:async({signal})=>{s.assert();const v=await getJson(`/order-requests/${orderId}`,parseRequest,signal);s.assert();if(v.id!==orderId)throw new ApiError("invalid-data");return v;},retry:false,gcTime:0,refetchOnWindowFocus:true,refetchInterval:query=>requestPollInterval(query.state.data,query.state.error),refetchIntervalInBackground:false});
  async function cancel(){if(active.current||!s.writeAllowed||!q.data||q.data.state!=="UNADMITTED")return;active.current=true;setBusy(true);setError(undefined);let release:(()=>void)|undefined;const signal=s.controller.current.signal;
    try{release=await s.boundary.enter(signal);s.assert();await writeRequest(`/order-requests/${orderId}/cancel`,{expectedVersion:q.data.version},signal);s.assert();setConfirm(false);await s.client.invalidateQueries({queryKey:["order-requests"]});}
    catch(e){if(!signal.aborted)setError(e);}finally{release?.();active.current=false;setBusy(false);}}
  return <>{!isUuid(orderId)&&<p role="alert">Mã yêu cầu không hợp lệ.</p>}{q.isPending&&q.isFetching&&<p role="status">Đang tải chi tiết…</p>}{q.error&&<p role="alert">{failure(q.error)}</p>}
    {s.allowed&&!q.error&&q.data&&<><h2>{q.data.order?orderLabels[q.data.order.state]:q.data.state==="CUSTOMER_CANCELLED"?"Khách đã hủy":q.data.state==="STORE_DECLINED"?"Quán đã từ chối":"Chờ quán tiếp nhận"}</h2>{q.data.state==="UNADMITTED"&&<p role="status">Quán đang xem xét yêu cầu. Chưa thu tiền hoặc giữ nguyên liệu.</p>}<RequestTrackingCard v={q.data}/>{q.data.order&&<CancelAcceptedRequest value={q.data}/>} {q.data.state==="UNADMITTED"&&s.writeAllowed&&(!confirm?<button onClick={()=>setConfirm(true)}>Hủy yêu cầu</button>:<section aria-label="Xác nhận hủy yêu cầu"><p>Bạn muốn hủy yêu cầu chưa được quán xác nhận này?</p><button disabled={busy} onClick={()=>void cancel()}>Xác nhận hủy yêu cầu</button><button disabled={busy} onClick={()=>setConfirm(false)}>Giữ yêu cầu</button></section>)}</>}
    {error!=null&&<p role="alert">{failure(error)}</p>}<button disabled={!s.allowed||q.isFetching||busy||!isUuid(orderId)} onClick={()=>void q.refetch()}>Kiểm tra trạng thái mới nhất</button></>;
}

export function CancelAcceptedRequest({value}:{value:RequestView}){
 const s=useScope(),[confirm,setConfirm]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState<unknown>(),command=useRef<{version:string;key:string}|null>(null),active=useRef(false);
 const order=value.order,eligible=!!order&&!order.paymentConfirmed&&(order.state==="WAITING_PAYMENT"||value.fulfillment==="DELIVERY"&&order.state==="READY_TO_PREPARE"&&!order.started_at);
 async function cancel(){if(active.current||!eligible||!order||!s.writeAllowed)return;active.current=true;setBusy(true);setError(undefined);const signal=s.controller.current.signal;let release:(()=>void)|undefined;
  try{release=await s.boundary.enter(signal);s.assert();const token=await csrf(signal);s.assert();command.current??={version:order.version,key:crypto.randomUUID()};await requestJson(`/mvp/orders/${order.id}/cancel`,v=>{const r=v as {id:string;state:string;paymentConfirmed:boolean};if(!r||r.id!==order.id||r.state!=="CANCELLED"||r.paymentConfirmed!==false)throw new ApiError("invalid-data");return r;},signal,{method:"POST",csrf:token,idempotencyKey:command.current.key,body:{expectedVersion:command.current.version}});s.assert();await s.client.invalidateQueries({queryKey:["order-requests"]});setConfirm(false);}catch(e){if(!signal.aborted)setError(e);}finally{release?.();active.current=false;setBusy(false);}
 }
 if(!eligible||!s.writeAllowed)return null;
 return <section aria-label="Hủy trước khi chế biến hoặc thu tiền">{confirm?<><p>Hủy đơn chưa thu tiền và chưa bắt đầu chế biến? Máy chủ kiểm tra lại trạng thái trước khi hoàn giữ nguyên liệu.</p><button disabled={busy} onClick={()=>void cancel()}>Xác nhận hủy đơn</button><button disabled={busy} onClick={()=>setConfirm(false)}>Giữ đơn</button></>:<button onClick={()=>setConfirm(true)}>Hủy đơn chưa thu tiền / chưa chế biến</button>}{error!=null&&<p role="alert">{failure(error)}</p>}</section>;
}
