import { queryOptions, useInfiniteQuery } from "@tanstack/react-query";
import { ApiError, getJson } from "../../shared/api/http";
import {
  parseCategory,
  parseDetail,
  parsePage,
  parseSummary,
  isUuid,
} from "./contracts";
import { filterParams, type Filters } from "./filters";

export function productQuery(filters: Filters) {
  return queryOptions({
    queryKey: ["catalog", "products", filters],
    queryFn: ({ signal }) =>
      getJson(
        `/catalog/products?${filterParams(filters)}`,
        (v) => {
          const page = parsePage(v, parseSummary);
          if (page.page !== filters.page || page.size !== filters.size)
            throw new ApiError("invalid-data");
          return page;
        },
        signal,
      ),
  });
}
export function detailQuery(id: string) {
  return queryOptions({
    queryKey: ["catalog", "product", id],
    enabled: isUuid(id),
    queryFn: ({ signal }) =>
      getJson(
        `/catalog/products/${id}`,
        (v) => {
          const product = parseDetail(v);
          if (product.id.toLowerCase() !== id.toLowerCase())
            throw new ApiError("invalid-data");
          return product;
        },
        signal,
      ),
  });
}
export function useCategories() {
  return useInfiniteQuery({
    queryKey: ["catalog", "categories", { size: 100 }],
    initialPageParam: 0,
    queryFn: ({ signal, pageParam }) =>
      getJson(
        `/catalog/categories?page=${pageParam}&size=100`,
        (v) => parsePage(v, parseCategory),
        signal,
      ),
    getNextPageParam: (last) =>
      last.page + 1 < last.totalPages && (last.page + 1) * 100 <= 2147483647
        ? last.page + 1
        : undefined,
  });
}
