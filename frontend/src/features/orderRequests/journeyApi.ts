import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { parseRequest } from "./api";
import { parseInquiry } from "./deliveryInquiryApi";

export const journeyLabels: Record<string,string> = {
 AWAITING_QUOTE:"Quán đang kiểm tra và báo phí", NEEDS_ADDRESS:"Cần bổ sung địa chỉ", QUOTED:"Đã có báo phí",
 OFFER_EXPIRED:"Báo phí hết hiệu lực", CONFIRMED:"Chờ quán tiếp nhận", UNADMITTED:"Chờ quán tiếp nhận",
 WAITING_PAYMENT:"Chờ thanh toán", READY_TO_PREPARE:"Quán đã nhận đơn", IN_PREPARATION:"Đang chuẩn bị",
 READY_FOR_PICKUP:"Món sẵn sàng tại quầy", READY_FOR_DELIVERY:"Món đã sẵn sàng giao", OUT_FOR_DELIVERY:"Đang giao",
 COMPLETED:"Đã nhận món", DELIVERED:"Đã giao thành công", CANCELLED:"Đã hủy", CUSTOMER_CANCELLED:"Bạn đã hủy",
 DECLINED:"Quán chưa thể giao", STORE_DECLINED:"Quán đã từ chối", EXPIRED:"Đã hết hạn",
 DELIVERY_FAILED:"Giao chưa thành công", DELIVERY_EXCEPTION_PAID:"Đã thu tiền · quán đang xử lý",
 PAYMENT_CONFIRMED:"Đã xác nhận thanh toán", ACCEPTED_AWAITING_PAYMENT:"Quán đã nhận đơn",
};
export type JourneyKind="delivery"|"request";
export const isJourneyKind=(v:unknown):v is JourneyKind=>v==="delivery"||v==="request";
export const journeyHref=(kind:JourneyKind,id:string)=>`/orders/track/${kind}/${id}`;
export function object(value:unknown):Record<string,unknown>{
 if(!value||typeof value!=="object"||Array.isArray(value))throw new ApiError("invalid-data");
 return value as Record<string,unknown>;
}
const count=(v:unknown):v is number=>typeof v==="number"&&Number.isSafeInteger(v)&&v>=0;
const stamp=(v:unknown):v is string=>typeof v==="string"&&Number.isFinite(Date.parse(v));
const amount=(v:unknown):v is string=>typeof v==="string"&&/^\d{1,19}$/.test(v)&&BigInt(v)<=9223372036854775807n;
const state=(v:unknown):v is string=>typeof v==="string"&&Object.hasOwn(journeyLabels,v);
export function parseJourneys(value:unknown){
 const page=object(value);
 if(!Array.isArray(page.items)||!count(page.page)||!count(page.totalPages))throw new ApiError("invalid-data");
 return {page:page.page,totalPages:page.totalPages,items:page.items.map(value=>{
  const item=object(value);
  if(!isUuid(item.id)||!isJourneyKind(item.kind)||!state(item.state)||!stamp(item.createdAt)||
    !Array.isArray(item.names)||item.names.length>2||item.names.some(n=>typeof n!=="string")||
    !count(item.lineCount)||(item.totalVnd!==null&&!amount(item.totalVnd))||
    (item.fulfillment!=="DELIVERY"&&item.fulfillment!=="PICKUP"))throw new ApiError("invalid-data");
  return {id:item.id,kind:item.kind,state:item.state,createdAt:item.createdAt,fulfillment:item.fulfillment,
   totalVnd:item.totalVnd,names:item.names as string[],lineCount:item.lineCount};
 })};
}
export function parseJourney(value:unknown){
 const item=object(value);
 if(!isUuid(item.id)||!isJourneyKind(item.kind))throw new ApiError("invalid-data");
 const inquiry=item.inquiry===null?null:parseInquiry(item.inquiry),request=item.request===null?null:parseRequest(item.request);
 if(item.kind==="delivery"?(!inquiry||inquiry.requestId!==(request?.id??null)):(inquiry!==null||request?.id!==item.id))
  throw new ApiError("invalid-data");
 const pickup=item.pickup==null?null:object(item.pickup);
 if(pickup&&(typeof pickup.address!=="string"||typeof pickup.handoffNote!=="string"))throw new ApiError("invalid-data");
 return {id:item.id,kind:item.kind,inquiry,request,pickup:pickup?{address:String(pickup.address),handoffNote:String(pickup.handoffNote)}:null};
}
export const bookingNotices: Record<string,string> = {
 BOOKING_PENDING:"Đã gửi yêu cầu đặt bàn",BOOKING_CONFIRMED:"Quán đã xác nhận đặt bàn",
 BOOKING_CHECKED_IN:"Đã nhận khách tại quán",BOOKING_COMPLETED:"Đã hoàn tất lượt đặt bàn",
 BOOKING_CANCELLED:"Đã hủy đặt bàn",BOOKING_DECLINED:"Quán chưa thể giữ bàn",
 BOOKING_EXPIRED:"Yêu cầu giữ bàn đã hết hạn",BOOKING_NO_SHOW:"Quán ghi nhận khách chưa đến",
};
export const noticeLabel=(event:string)=>bookingNotices[event]??journeyLabels[event];
export const noticeHref=(kind:JourneyKind|"booking",id:string)=>kind==="booking"?"/account":journeyHref(kind,id);
export function parseNotifications(value:unknown){
 const feed=object(value);
 if(!count(feed.unread)||!Array.isArray(feed.items))throw new ApiError("invalid-data");
 return {unread:feed.unread,items:feed.items.map(value=>{
  const item=object(value);
  if(typeof item.id!=="string"||!/^\d+$/.test(item.id)||!(state(item.event)||typeof item.event==="string"&&Object.hasOwn(bookingNotices,item.event))||!stamp(item.createdAt)||
    typeof item.read!=="boolean"||!(isJourneyKind(item.kind)||item.kind==="booking")||!isUuid(item.journeyId))throw new ApiError("invalid-data");
  return {id:item.id,event:item.event,createdAt:item.createdAt,read:item.read,kind:item.kind as JourneyKind|"booking",journeyId:item.journeyId};
 })};
}
