import type { components } from "../../shared/api/generated";
import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";

type S = components["schemas"];
export type Cart = S["CartView"];
export type CartLine = S["CartLine"];
export type Configuration = Pick<
  S["CartAdd"],
  "choices" | "texts" | "quantity"
>;
export function exactInteger(v: unknown): v is string {
  return (
    typeof v === "string" &&
    /^(0|[1-9][0-9]{0,18})$/.test(v) &&
    BigInt(v) <= 9223372036854775807n
  );
}
function shape(ok: unknown): asserts ok {
  if (!ok) throw new ApiError("invalid-data");
}
function record(v: unknown, allowed: string[]): Record<string, unknown> {
  shape(v && typeof v === "object" && !Array.isArray(v));
  shape(Object.keys(v as object).every((key) => allowed.includes(key)));
  return v as Record<string, unknown>;
}
function list(v: unknown, max: number) {
  shape(Array.isArray(v) && v.length <= max);
  return v as unknown[];
}
const integer = (v: unknown, min: number, max: number) =>
  typeof v === "number" && Number.isSafeInteger(v) && v >= min && v <= max;
const text = (v: unknown, max: number) =>
  typeof v === "string" && v.length > 0 && v.length <= max;
function pricing(input: unknown): S["CartPricing"] {
  const v = record(input, [
    "productName",
    "variantName",
    "basePriceVnd",
    "surchargeVnd",
    "unitPriceVnd",
    "lineTotalVnd",
  ]);
  shape(text(v.productName, 160) && text(v.variantName, 120));
  for (const key of [
    "basePriceVnd",
    "surchargeVnd",
    "unitPriceVnd",
    "lineTotalVnd",
  ])
    shape(exactInteger(v[key]));
  return {
    productName: v.productName,
    variantName: v.variantName,
    basePriceVnd: v.basePriceVnd,
    surchargeVnd: v.surchargeVnd,
    unitPriceVnd: v.unitPriceVnd,
    lineTotalVnd: v.lineTotalVnd,
  } as S["CartPricing"];
}
function line(input: unknown): CartLine {
  const v = record(input, [
      "lineId",
      "variantId",
      "productId",
      "quantity",
      "selection",
      "lastValidatedPricing",
      "currentPricing",
    ]),
    s = record(v.selection, ["variantId", "choices", "texts"]);
  shape(
    isUuid(v.lineId) &&
      isUuid(v.variantId) &&
      (v.productId == null || isUuid(v.productId)) &&
      integer(v.quantity, 1, 10) &&
      s.variantId === v.variantId,
  );
  const choices = list(s.choices, 100).map((input) => {
    const c = record(input, ["valueId", "quantity"]);
    shape(isUuid(c.valueId) && integer(c.quantity, 1, 20));
    return { valueId: c.valueId, quantity: c.quantity } as S["CartChoice"];
  });
  const texts = list(s.texts, 10).map((input) => {
    const t = record(input, ["groupId", "text"]);
    shape(isUuid(t.groupId) && text(t.text, 2048));
    return { groupId: t.groupId, text: t.text } as S["CartText"];
  });
  shape(
    new Set(choices.map((c) => c.valueId)).size === choices.length &&
      new Set(texts.map((t) => t.groupId)).size === texts.length,
  );
  return {
    lineId: v.lineId,
    variantId: v.variantId,
    ...(v.productId !== undefined ? { productId: v.productId } : {}),
    quantity: v.quantity,
    selection: { variantId: v.variantId, choices, texts },
    lastValidatedPricing: pricing(v.lastValidatedPricing),
    currentPricing:
      v.currentPricing === null ? null : pricing(v.currentPricing),
  } as CartLine;
}
export function parseCart(input: unknown, nested = false): Cart {
  const v = record(input, [
    "cartId",
    "version",
    "state",
    "lines",
    "issues",
    "currentSubtotalVnd",
    "availabilityStatus",
    "pendingGuestCart",
  ]);
  shape(
    (v.cartId === null || isUuid(v.cartId)) &&
      exactInteger(v.version) &&
      (v.state === "ACTIVE" || v.state === "EXPIRED") &&
      v.availabilityStatus === "NOT_RESERVED",
  );
  shape(v.currentSubtotalVnd === null || exactInteger(v.currentSubtotalVnd));
  const lines = list(v.lines, 20).map(line);
  shape(
    new Set(lines.map((l) => l.lineId)).size === lines.length &&
      lines.reduce((sum, l) => sum + l.quantity, 0) <= 50,
  );
  const issues = list(v.issues, 21).map((input) => {
    const i = record(input, ["lineId", "code"]);
    shape(
      (i.lineId === null || lines.some((l) => l.lineId === i.lineId)) &&
        ["CATALOG_CHANGED", "STALE_SELECTION", "CART_EXPIRED"].includes(
          String(i.code),
        ),
    );
    return { lineId: i.lineId, code: i.code } as S["CartIssue"];
  });
  shape(!nested || v.pendingGuestCart === null);
  shape(v.cartId !== null || (v.version === "0" && lines.length === 0));
  return {
    cartId: v.cartId,
    version: v.version,
    state: v.state,
    lines,
    issues,
    currentSubtotalVnd: v.currentSubtotalVnd,
    availabilityStatus: "NOT_RESERVED",
    pendingGuestCart:
      v.pendingGuestCart === null ? null : parseCart(v.pendingGuestCart, true),
  } as Cart;
}
