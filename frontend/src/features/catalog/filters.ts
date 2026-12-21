import { isProductType, isUuid, type ProductType } from "./contracts";

export const priceSortLabels = {
  default: "Mặc định",
  priceAsc: "Giá tăng dần",
  priceDesc: "Giá giảm dần",
} as const;

type PriceSort = keyof typeof priceSortLabels;

export function validPriceRange(min: string, max: string): boolean {
  const valid = (price: string) =>
    price === "" || (/^(0|[1-9][0-9]{0,18})$/.test(price) && BigInt(price) <= 9223372036854775807n);
  return valid(min) && valid(max) && (!min || !max || BigInt(min) <= BigInt(max));
}

export type Filters = {
  page: number;
  size: number;
  q: string;
  categoryId: string;
  deliveryOnly?: boolean;
  type: ProductType | "";
  minPriceVnd: string;
  maxPriceVnd: string;
  sort: PriceSort;
};
export const initialFilters: Filters = {
  page: 0,
  size: 12,
  q: "",
  categoryId: "",
  type: "",
  minPriceVnd: "",
  maxPriceVnd: "",
  sort: "default",
};
export function parseFilters(params: URLSearchParams): Filters | null {
  for (const key of ["page", "size", "q", "categoryId", "type", "minPriceVnd", "maxPriceVnd", "sort", "deliveryOnly"])
    if (params.getAll(key).length > 1) return null;
  const page = params.get("page") ?? "0";
  const size = params.get("size") ?? "12";
  if (!/^(0|[1-9][0-9]{0,9})$/.test(page) || !/^[1-9][0-9]{0,2}$/.test(size))
    return null;
  const q = params.get("q") ?? "";
  const categoryId = params.get("categoryId") ?? "";
  const type = params.get("type") ?? "";
  const minPriceVnd = params.get("minPriceVnd");
  const maxPriceVnd = params.get("maxPriceVnd");
  const deliveryOnly = params.get("deliveryOnly");
  if (deliveryOnly !== null && deliveryOnly !== "true" && deliveryOnly !== "false") return null;
  const sort = params.get("sort") ?? "default";
  if (
    minPriceVnd === "" ||
    maxPriceVnd === "" ||
    !validPriceRange(minPriceVnd ?? "", maxPriceVnd ?? "") ||
    !Object.hasOwn(priceSortLabels, sort) ||
    Number(size) > 100 ||
    Number(page) > 2147483647 ||
    Number(page) * Number(size) > 2147483647 ||
    q.length > 120 ||
    (categoryId && !isUuid(categoryId)) ||
    (type && !isProductType(type))
  )
    return null;
  return {
    page: Number(page),
    size: Number(size),
    q,
    categoryId,
    ...(deliveryOnly === "true" ? { deliveryOnly: true } : {}),
    type: type as ProductType | "",
    minPriceVnd: minPriceVnd ?? "",
    maxPriceVnd: maxPriceVnd ?? "",
    sort: sort as PriceSort,
  };
}
export function filterParams(filters: Filters): URLSearchParams {
  const params = new URLSearchParams({
    page: String(filters.page),
    size: String(filters.size),
  });
  if (filters.q) params.set("q", filters.q);
  if (filters.categoryId) params.set("categoryId", filters.categoryId);
  if (filters.deliveryOnly) params.set("deliveryOnly", "true");
  if (filters.type) params.set("type", filters.type);
  if (filters.minPriceVnd) params.set("minPriceVnd", filters.minPriceVnd);
  if (filters.maxPriceVnd) params.set("maxPriceVnd", filters.maxPriceVnd);
  if (filters.sort !== "default") params.set("sort", filters.sort);
  return params;
}
export function shopUrl(filters: Filters): string {
  return `/shop?${filterParams(filters)}`;
}
