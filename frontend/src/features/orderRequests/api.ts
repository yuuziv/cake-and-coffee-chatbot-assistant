import { type MvpOrder } from "../mvp/api";
import { ApiError, requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { isUuid } from "../../shared/lib/uuid";
type CustomerOrder=Omit<MvpOrder,"state"|"intendedPaymentMethod"|"receipt"|"history">&{state:string;intendedPaymentMethod:"CASH_AT_COUNTER"|"CASH_ON_DELIVERY"|"VNPAY_SANDBOX";history:{state:string;note:string;created_at:string}[];receipt:{id:string;amount:string;kind:"CASH"|"COD"|"VNPAY_SANDBOX";currency:"VND";received_at:string}|null;deliveryException?:string|null;sandboxReconciliation?:boolean;sandboxDeclined?:boolean};
export type RequestLine={productId:string;variantId:string;productName:string;variantName:string;quantity:number;basePriceVnd:string;surchargeVnd:string;unitPriceVnd:string;lineTotalVnd:string;options:{groupId:string;groupName:string;valueId:string;valueName:string;quantity:number;surchargeVnd:string}[];texts:{groupId:string;groupName:string;text:string;surchargeVnd:string}[]};
export type RequestView={id:string;storeId:string;cartId:string;cartVersion:string;state:"UNADMITTED"|"CUSTOMER_CANCELLED"|"STORE_DECLINED"|"ACCEPTED_AWAITING_PAYMENT";version:string;fulfillment:"PICKUP"|"DELIVERY";currency:"VND";totalVnd:string;subtotalVnd?:string;deliveryFeeVnd?:string;deliveryAddress?:Record<string,string>|null;requoteRequired?:boolean;createdAt:string;cancelledAt:string|null;declinedAt:string|null;declineReason:string|null;admitted:boolean;paymentConfirmed:boolean;reservationState:"NOT_RESERVED"|"HELD"|"CONSUMED"|"RELEASED";order?:CustomerOrder|null;intendedPaymentMethod?:"CASH_AT_COUNTER"|"CASH_ON_DELIVERY"|"VNPAY_SANDBOX";message:string;line:RequestLine;lines?:RequestLine[]};
const money=(x:unknown):x is string=>typeof x==="string"&&/^(0|[1-9]\d{0,18})$/.test(x)&&BigInt(x)<=9223372036854775807n;
export const requestLines=(v:RequestView)=>v.lines??[v.line];
const operationalStates=["WAITING_PAYMENT","READY_TO_PREPARE","IN_PREPARATION","READY_FOR_PICKUP","COMPLETED","CANCELLED","EXPIRED","READY_FOR_DELIVERY","OUT_FOR_DELIVERY","DELIVERED","DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID"];
export function parseRequest(input:unknown):RequestView{
 const v=input as RequestView;
 if(!v||![v.id,v.storeId,v.cartId].every(isUuid)||!money(v.cartVersion)||!["UNADMITTED","CUSTOMER_CANCELLED","STORE_DECLINED","ACCEPTED_AWAITING_PAYMENT"].includes(v.state)||v.version!==(v.state==="UNADMITTED"?"0":"1")||!["PICKUP","DELIVERY"].includes(v.fulfillment)||v.currency!=="VND"||!money(v.totalVnd)||!Number.isFinite(Date.parse(v.createdAt))||typeof v.message!=="string"||typeof v.admitted!=="boolean"||typeof v.paymentConfirmed!=="boolean"||!["NOT_RESERVED","HELD","CONSUMED","RELEASED"].includes(v.reservationState))throw new ApiError("invalid-data");
 const lines=requestLines(v);
 if(!Array.isArray(lines)||lines.length<1||lines.length>20)throw new ApiError("invalid-data");
 let sum=0n,count=0;
 for(const l of lines){
  if(!l||![l.productId,l.variantId].every(isUuid)||!Number.isInteger(l.quantity)||l.quantity<1||l.quantity>50||![l.productName,l.variantName].every(x=>typeof x==="string"&&x.length>0&&x.length<=160)||![l.basePriceVnd,l.surchargeVnd,l.unitPriceVnd,l.lineTotalVnd].every(money)||!Array.isArray(l.options)||!Array.isArray(l.texts))throw new ApiError("invalid-data");
  if(BigInt(l.unitPriceVnd)!==BigInt(l.basePriceVnd)+BigInt(l.surchargeVnd)||BigInt(l.lineTotalVnd)!==BigInt(l.unitPriceVnd)*BigInt(l.quantity))throw new ApiError("invalid-data");
  if(l.options.some(o=>!o||!isUuid(o.groupId)||!isUuid(o.valueId)||typeof o.groupName!=="string"||typeof o.valueName!=="string"||!Number.isSafeInteger(o.quantity)||o.quantity<1||!money(o.surchargeVnd))||l.texts.some(t=>!t||!isUuid(t.groupId)||typeof t.groupName!=="string"||typeof t.text!=="string"||!money(t.surchargeVnd)))throw new ApiError("invalid-data");
  sum+=BigInt(l.lineTotalVnd);count+=l.quantity;
 }
 const subtotal=v.subtotalVnd??v.totalVnd,fee=v.deliveryFeeVnd??"0";
 if(count>50||!money(subtotal)||!money(fee)||sum!==BigInt(subtotal)||sum+BigInt(fee)!==BigInt(v.totalVnd)||v.fulfillment==="PICKUP"&&fee!=="0")throw new ApiError("invalid-data");
 if(v.fulfillment==="DELIVERY"&&(!v.deliveryAddress||typeof v.deliveryAddress.recipient_name!=="string"||typeof v.deliveryAddress.detail_address!=="string"||v.intendedPaymentMethod!=="CASH_ON_DELIVERY"&&v.intendedPaymentMethod!=="VNPAY_SANDBOX"))throw new ApiError("invalid-data");
 if(v.state==="CUSTOMER_CANCELLED"?typeof v.cancelledAt!=="string"||!Number.isFinite(Date.parse(v.cancelledAt)):v.cancelledAt!==null)throw new ApiError("invalid-data");
 if(v.state==="STORE_DECLINED"?typeof v.declinedAt!=="string"||!Number.isFinite(Date.parse(v.declinedAt))||typeof v.declineReason!=="string"||v.declineReason.trim().length<3||Array.from(v.declineReason).length>240:v.declinedAt!==null||v.declineReason!==null)throw new ApiError("invalid-data");
 if(v.state==="ACCEPTED_AWAITING_PAYMENT"){
  const o=v.order;
  if(!o||!isUuid(o.id)||o.requestId!==v.id||!operationalStates.includes(o.state)||!money(o.version)||o.totalVnd!==v.totalVnd||!v.admitted||typeof o.needsManagerReview!=="boolean"||o.paymentConfirmed!==v.paymentConfirmed||o.reservationState!==v.reservationState||!Array.isArray(o.history)||o.history.some(e=>!operationalStates.includes(e.state)||typeof e.note!=="string"||!Number.isFinite(Date.parse(e.created_at))))throw new ApiError("invalid-data");
  if(o.paymentConfirmed!==!!o.paid_at)throw new ApiError("invalid-data");
  if(o.paymentConfirmed?(!o.receipt||!isUuid(o.receipt.id)||o.receipt.kind!==(v.intendedPaymentMethod==="VNPAY_SANDBOX"?"VNPAY_SANDBOX":v.fulfillment==="DELIVERY"?"COD":"CASH")||o.receipt.amount!==v.totalVnd||o.receipt.currency!=="VND"):o.receipt!==null)throw new ApiError("invalid-data");
 }else if(v.admitted||v.paymentConfirmed||v.reservationState!=="NOT_RESERVED")throw new ApiError("invalid-data");
 return v;
}
export function parsePage(input: unknown) {
  const v = input as { items: unknown[]; page: number; size: number; totalElements: number; totalPages: number };
  if (!v || !Array.isArray(v.items) || ![v.page,v.size,v.totalElements,v.totalPages].every(x=>Number.isSafeInteger(x)&&x>=0) || v.size < 1 || v.size > 100 || v.items.length > v.size) throw new ApiError("invalid-data");
  return { ...v, items: v.items.map(parseRequest) };
}
export type Command = { cartId: string; expectedCartVersion: string; key: string; quoteId?:string };
export async function writeRequest(path: string, body: object, signal: AbortSignal, key?: string) {
  const token = await csrf(signal);
  return requestJson(path, parseRequest, signal, { method: "POST", body, csrf: token,
    ...(key ? { idempotencyKey: key, expectedStatus: [200,201] } : {}) });
}
export function failure(error: unknown) {
  if (!(error instanceof ApiError) || error.kind !== "http") return "Chưa rõ kết quả. Kiểm tra lịch sử hoặc thử lại cùng yêu cầu; không gửi một yêu cầu mới.";
  if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
  if (error.status === 403) return "Không có quyền thực hiện hoặc phiên bảo mật đã thay đổi. Hãy kiểm tra lại phiên.";
  if (error.code === "STORE_CONFIGURATION_UNAVAILABLE") return "Quán hiện chưa thể nhận yêu cầu đặt món. Vui lòng thử lại sau.";
  if (error.code === "NOT_SELLABLE") return "Có món không còn nhận đặt online. Hãy cập nhật giỏ hàng trước khi tiếp tục.";
  if (error.code === "CATALOG_CHANGED") return "Món, tùy chọn hoặc giá đã thay đổi. Hãy xác nhận lại giỏ trước khi gửi.";
  if (error.code === "CART_EXPIRED") return "Giỏ hàng đã hết hạn. Hãy kiểm tra lại giỏ.";
  if (error.code === "CART_MERGE_REQUIRED") return "Cần xử lý giỏ hàng đang chờ hợp nhất trước khi gửi.";
  if (error.code === "P01_CART_REQUIRED") return "Chỉ hỗ trợ đồ uống P01. Bánh và món chưa có đủ điều kiện vận hành chưa được mở.";
  if(error.code==="DELIVERY_INQUIRY_EXISTS")return "Giỏ hàng đã có yêu cầu đang chờ. Mở tab báo phí giao hàng trong lịch sử để theo dõi.";
  if(error.code==="DELIVERY_INQUIRY_RATE_LIMITED")return "Bạn vừa gửi nhiều yêu cầu báo phí. Chờ một chút rồi thử lại.";
  if(error.code==="DELIVERY_DISABLED")return "Quán hiện không nhận giao hàng. Có thể chọn nhận tại quán.";
  if(error.code==="DELIVERY_PAYMENT_UNAVAILABLE")return "Phương thức thanh toán này hiện không hỗ trợ giao hàng.";
  if(error.code==="STORE_DELIVERY_NOT_CONFIGURED")return "Quán chưa hoàn tất cấu hình giao hàng. Có thể chọn nhận tại quán.";
  if(error.code==="GOOGLE_LOCATION_REQUIRED")return "Cần xác nhận lại điểm giao hoặc điểm bàn giao qua Google Maps. Bạn vẫn có thể nhận tại quán.";
  if(error.code==="ADDRESS_LOCATION_REQUIRED")return "Xác nhận vị trí trong sổ địa chỉ rồi tính lại phí giao.";
  if(error.code==="DELIVERY_ROUTE_UNAVAILABLE")return "Chưa tìm được tuyến xe máy. Kiểm tra vị trí địa chỉ hoặc chọn nhận tại quán.";
  if(error.code==="DELIVERY_OUT_OF_RANGE")return "Quán giao trong phạm vi 5 km. Hãy chọn địa chỉ khác hoặc nhận tại quán.";
  if(error.code==="DELIVERY_DISTANCE_UNAVAILABLE")return "Tạm thời chưa tính được phí giao. Thử lại sau hoặc chọn nhận tại quán.";
  if(error.code==="DELIVERY_DISTANCE_RATE_LIMITED")return "Chờ một chút trước khi tính lại phí giao.";
  if(error.code==="DELIVERY_CONFIGURATION_UNAVAILABLE")return "Địa chỉ chưa thuộc vùng giao được cấu hình. Có thể chọn nhận tại quán.";
  if(error.code==="CHECKOUT_QUOTE_ALREADY_USED")return "Báo giá đã được sử dụng. Kiểm tra lịch sử trước khi tạo yêu cầu mới.";
  if(error.code?.startsWith("CHECKOUT_QUOTE")||error.code==="ADDRESS_STALE")return "Địa chỉ, giá hoặc phí giao đã thay đổi / báo giá hết hạn. Vui lòng kiểm tra và xác nhận báo giá mới.";
  if (error.code === "CART_ALREADY_SUBMITTED") return "Giỏ này đã có yêu cầu. Hãy kiểm tra lịch sử trước khi tiếp tục.";
  if (error.status === 404) return "Không tìm thấy yêu cầu của bạn.";
  if (error.status === 409) return "Dữ liệu hoặc trạng thái đã thay đổi. Kiểm tra giỏ và lịch sử; không tự gửi yêu cầu mới.";
  return "Chưa thể hoàn tất. Vui lòng kiểm tra lại và thử lại an toàn.";
}
