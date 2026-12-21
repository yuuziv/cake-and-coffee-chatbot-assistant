import { checkedFee, type DeliveryFee } from "./deliveryFee";
import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";

export const labels = {
  AWAITING_QUOTE: "Chờ quán báo phí",
  NEEDS_ADDRESS: "Cần bổ sung địa chỉ",
  QUOTED: "Đã có báo giá",
  CONFIRMED: "Đã xác nhận báo giá",
  DECLINED: "Quán không thể giao",
  CANCELLED: "Đã hủy",
  EXPIRED: "Yêu cầu hết hạn",
} as const;
type State = keyof typeof labels;
export type Inquiry = {
  id: string; state: State; version: string; createdAt: string; expiresAt: string;
  subtotalVnd: string; paymentMethod: string; message: string | null; requestId: string | null;
  addressId: string | null; address: Record<string, string | null> | null; origin: string | null;
  lines: { cartLineId: string; quantity: number; pricing: {
    productName: string; variantName: string; unitPriceVnd: string;
    options: { valueName: string; quantity: number }[];
  } }[];
  offer: { id: string; distanceMetres: number; feeVnd: string; totalVnd: string; expiresAt: string; expired: boolean; reason: string } | null;
  canOffer: boolean; canDecline: boolean; feePolicy?: DeliveryFee | null;
  addressAdvice?: {state:"PENDING"|"RUNNING"|"COMPLETE"|"UNAVAILABLE";result:null|{completeness:string;missingFields:string[];suggestedReply:string}} | null;
};

export function parseInquiry(value: unknown): Inquiry {
  const item = value as Inquiry;
  if (!item || !isUuid(item.id) || !Object.hasOwn(labels, item.state) || !/^\d+$/.test(item.version)
    || !/^\d+$/.test(item.subtotalVnd) || !Array.isArray(item.lines)
    || (item.requestId !== null && !isUuid(item.requestId))
    || (item.offer && (!isUuid(item.offer.id) || !Number.isInteger(item.offer.distanceMetres)
      || !/^\d+$/.test(item.offer.feeVnd) || !/^\d+$/.test(item.offer.totalVnd)))) {
    throw new ApiError("invalid-data");
  }
  if(item.feePolicy)checkedFee(item.feePolicy);
  return item;
}

export function parseList(value: unknown) {
  const page = value as { items: unknown[]; totalPages: number; totalElements?: number };
  if (!page || !Array.isArray(page.items) || !Number.isInteger(page.totalPages)) throw new ApiError("invalid-data");
  return { items: page.items.map(parseInquiry), totalPages: page.totalPages, totalElements:Number.isSafeInteger(page.totalElements)?page.totalElements:undefined };
}

export function geographicAddress(address: Record<string, unknown>): string {
  return ["detail_address", "ward_or_commune", "district_or_area", "province_or_city"]
    .map(field => address[field]).filter(value => typeof value === "string" && value.trim()).join(", ");
}
