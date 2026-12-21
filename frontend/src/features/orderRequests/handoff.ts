import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";

/** Only an explicit client-side rejection clears the saved command.
 * Timeout / throttling / early-data rejection are not proof of no commit.
 */
export function definiteRequestFailure(error: unknown): boolean {
  return error instanceof ApiError && error.kind==="http" &&
    typeof error.status==="number" && error.status>=400 && error.status<500 &&
    ![408,425,429].includes(error.status);
}

const terminal=new Set(["CUSTOMER_CANCELLED","STORE_DECLINED","COMPLETED","DELIVERED","CANCELLED","EXPIRED","DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID"]);
export function requestPollInterval(value: {state:string;order?:{state:string}|null}|undefined,error:unknown): number|false {
  if(error instanceof ApiError && [401,403,404].includes(error.status??0))return false;
  if(value && terminal.has(value.order?.state??value.state))return false;
  if(value?.state==="ACCEPTED_AWAITING_PAYMENT"&&!value.order)return false;
  return 5000;
}

/** Admission response can be a replay after a subsequent transition.
 * Validate correlation and the supported payment channel, not the legacy cash-only DTO.
 * This is navigation evidence, never payment/stock authority.
 */
export function parseAdmission(input:unknown,requestId:string):{id:string;requestId:string} {
  const v=input as {id?:unknown;requestId?:unknown;state?:unknown;intendedPaymentMethod?:unknown;totalVnd?:unknown;paymentConfirmed?:unknown}|null;
  if(!v||!isUuid(v.id)||v.requestId!==requestId||!isUuid(requestId)||
    !["WAITING_PAYMENT","READY_TO_PREPARE","IN_PREPARATION","READY_FOR_PICKUP","COMPLETED","CANCELLED","EXPIRED","READY_FOR_DELIVERY","OUT_FOR_DELIVERY","DELIVERED","DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID"].includes(String(v.state))||
    !["CASH_AT_COUNTER","CASH_ON_DELIVERY","VNPAY_SANDBOX"].includes(String(v.intendedPaymentMethod))||
    typeof v.totalVnd!=="string"||!/^\d{1,19}$/.test(v.totalVnd)||typeof v.paymentConfirmed!=="boolean")throw new ApiError("invalid-data");
  return {id:v.id,requestId};
}
