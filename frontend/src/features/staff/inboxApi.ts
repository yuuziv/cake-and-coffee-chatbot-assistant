import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import type { RequestLine, RequestView } from "../orderRequests/api";
export type InboxRequest=Pick<RequestView,"id"|"state"|"version"|"createdAt"|"cancelledAt"|"fulfillment"|"currency"|"totalVnd"|"subtotalVnd"|"deliveryFeeVnd"|"intendedPaymentMethod"|"declinedAt"|"declineReason"> & {lines:RequestLine[];canDecline:boolean;canAccept?:boolean;acceptedOrderId?:string|null};
const money=(v:unknown)=>typeof v==="string"&&/^(0|[1-9]\d{0,18})$/.test(v)&&BigInt(v)<=9223372036854775807n;
export function parseInboxRequest(input:unknown):InboxRequest {
  const v=input as InboxRequest & {line?:RequestLine|null};
  if(!v||!isUuid(v.id)||!["UNADMITTED","CUSTOMER_CANCELLED","STORE_DECLINED","ACCEPTED_AWAITING_PAYMENT"].includes(v.state)||v.version!==(v.state==="UNADMITTED"?"0":"1")||
    !Number.isFinite(Date.parse(v.createdAt))||(v.state!=="CUSTOMER_CANCELLED"?v.cancelledAt!==null:typeof v.cancelledAt!=="string"||!Number.isFinite(Date.parse(v.cancelledAt)))||
    !["PICKUP","DELIVERY"].includes(v.fulfillment)||v.currency!=="VND"||!money(v.totalVnd))throw new ApiError("invalid-data");
  const lines=v.lines ?? (v.line ? [v.line] : []);
  if(!Array.isArray(lines)||lines.length<1||lines.length>20)throw new ApiError("invalid-data");
  let subtotal=0n;
  let quantity=0;
  for(const line of lines){
    if(!line||!Number.isSafeInteger(line.quantity)||line.quantity<1||line.quantity>50||![line.productId,line.variantId].every(isUuid)||
      ![line.productName,line.variantName].every(x=>typeof x==="string"&&x.length>0&&x.length<=160)||
      ![line.basePriceVnd,line.surchargeVnd,line.unitPriceVnd,line.lineTotalVnd].every(money)||
      !Array.isArray(line.options)||!Array.isArray(line.texts))throw new ApiError("invalid-data");
    if(BigInt(line.unitPriceVnd)!==BigInt(line.basePriceVnd)+BigInt(line.surchargeVnd)||
      BigInt(line.lineTotalVnd)!==BigInt(line.unitPriceVnd)*BigInt(line.quantity))throw new ApiError("invalid-data");
    if(line.options.some(o=>!o||!isUuid(o.groupId)||!isUuid(o.valueId)||typeof o.groupName!=="string"||typeof o.valueName!=="string"||!Number.isSafeInteger(o.quantity)||o.quantity<1||!money(o.surchargeVnd))||
      line.texts.some(t=>!t||!isUuid(t.groupId)||typeof t.groupName!=="string"||typeof t.text!=="string"||!money(t.surchargeVnd)))throw new ApiError("invalid-data");
    subtotal+=BigInt(line.lineTotalVnd);
    quantity+=line.quantity;
  }
  const fee=v.deliveryFeeVnd??"0";
  const method=v.intendedPaymentMethod;
  const methods=v.fulfillment==="DELIVERY"?["CASH_ON_DELIVERY","VNPAY_SANDBOX"]:["CASH_AT_COUNTER","VNPAY_SANDBOX"];
  if(quantity>50||!money(fee)||!money(v.subtotalVnd??v.totalVnd)||subtotal!==BigInt(v.subtotalVnd??v.totalVnd)||
    subtotal+BigInt(fee)!==BigInt(v.totalVnd)||v.fulfillment==="PICKUP"&&fee!=="0"||
    (v.lines!==undefined||v.fulfillment==="DELIVERY"||method!==undefined)&&(!methods.includes(method??"")||!money(v.deliveryFeeVnd)||!money(v.subtotalVnd)))throw new ApiError("invalid-data");
  if(v.state==="STORE_DECLINED" ? typeof v.declinedAt!=="string"||!Number.isFinite(Date.parse(v.declinedAt))||typeof v.declineReason!=="string"||v.declineReason.trim().length<3||Array.from(v.declineReason).length>240 : v.declinedAt!==null||v.declineReason!==null)throw new ApiError("invalid-data");
  if(typeof v.canDecline!=="boolean" || v.state!=="UNADMITTED"&&v.canDecline)throw new ApiError("invalid-data");
  if(v.canAccept!==undefined&&typeof v.canAccept!=="boolean"||v.acceptedOrderId!=null&&!isUuid(v.acceptedOrderId)||v.state==="ACCEPTED_AWAITING_PAYMENT"&&!isUuid(v.acceptedOrderId))throw new ApiError("invalid-data");
  return {...v,lines};
}
export function parseInboxPage(input:unknown){
  const v=input as{items:unknown[];page:number;size:number;totalElements:number;totalPages:number};
  if(!v||!Array.isArray(v.items)||![v.page,v.size,v.totalElements,v.totalPages].every(n=>Number.isSafeInteger(n)&&n>=0)||v.size<1||v.size>100||v.items.length>v.size)throw new ApiError("invalid-data");
  return{...v,items:v.items.map(parseInboxRequest)};
}
