import { queryOptions } from "@tanstack/react-query";
import { decodeRecipeJson } from "./recipeJson";
import { ApiError, getJson, requestJson } from "../../shared/api/http";
import {
  parseManagerProductDetail,
  parseManagerCategoryPage,
  parseManagerProductPage,
  type ManagerProductDetail,
  type ManagerProductPage,
  parseManagerIngredientPage,
  parseManagerUnitPage,
  parseManagerRecipe,
  parseManagerRecipeVersion,
} from "./contracts";

export const managerProductsQuery = (page: number, size: number) =>
  queryOptions<ManagerProductPage>({
    queryKey: ["manager", "catalog", "products", { page, size }],
    queryFn: ({ signal }) =>
      getJson(
        `/staff/catalog/products?page=${page}&size=${size}`,
        (value) => {
          const result = parseManagerProductPage(value);
          if (result.page !== page || result.size !== size) {
            throw new ApiError("invalid-data");
          }
          return result;
        },
        signal,
      ),
  });

export const managerProductDetailQuery = (id: string) =>
  queryOptions<ManagerProductDetail>({
    queryKey: ["manager", "catalog", "product", id],
    queryFn: ({ signal }) =>
      getJson(
        `/staff/catalog/products/${encodeURIComponent(id)}`,
        (value) => {
          const result = parseManagerProductDetail(value);
          if (result.id.toLowerCase() !== id.toLowerCase()) {
            throw new ApiError("invalid-data");
          }
          return result;
        },
        signal,
      ),
  });

export const managerCategoryPageQuery = (page: number, size: number) =>
  queryOptions({
    queryKey: ["manager", "catalog", "categories", { page, size }],
    queryFn: ({ signal }) =>
      getJson(
        `/staff/catalog/categories?page=${page}&size=${size}`,
        (value) => {
          const result = parseManagerCategoryPage(value);
          if (result.page !== page || result.size !== size) {
            throw new ApiError("invalid-data");
          }
          return result;
        },
        signal,
      ),
  });

export const managerCategoriesQuery = () =>
  queryOptions({
    queryKey: ["manager", "catalog", "categories", "product-selector"],
    queryFn: async ({ signal }) => {
      const read = (page: number) => getJson(
        `/staff/catalog/categories?page=${page}&size=100`,
        (value) => {
          const result = parseManagerCategoryPage(value);
          if (result.page !== page || result.size !== 100) throw new ApiError("invalid-data");
          return result;
        }, signal,
      );
      const first = await read(0);
      if (first.totalPages !== Math.ceil(first.totalElements / 100) ||
          Math.max(0, first.totalPages - 1) * 100 > 2147483647)
        throw new ApiError("invalid-data");
      const items = [...first.items];
      for (let page = 1; page < first.totalPages; page++) {
        const next = await read(page);
        // Offset pages can move during category edits; never expose a partial selector.
        if (next.totalElements !== first.totalElements || next.totalPages !== first.totalPages)
          throw new ApiError("invalid-data");
        items.push(...next.items);
      }
      if (items.length !== first.totalElements || new Set(items.map(item => item.id)).size !== items.length)
        throw new ApiError("invalid-data");
      return items;
    },
  });

type MasterPage<T> = { items: T[]; page: number; size: number; totalElements: number; totalPages: number };
async function completeMasterPages<T extends { id: string }>(read: (page: number) => Promise<MasterPage<T>>) {
  const first = await read(0);
  if (first.totalPages !== Math.ceil(first.totalElements / 100) ||
      Math.max(0, first.totalPages - 1) * 100 > 2147483647) throw new ApiError("invalid-data");
  const items = [...first.items];
  for (let page = 1; page < first.totalPages; page++) {
    const next = await read(page);
    if (next.totalElements !== first.totalElements || next.totalPages !== first.totalPages)
      throw new ApiError("invalid-data");
    items.push(...next.items);
  }
  if (items.length !== first.totalElements || new Set(items.map(item => item.id)).size !== items.length)
    throw new ApiError("invalid-data");
  return items;
}

export const readManagerUnits = async (signal: AbortSignal) => {
  const items = await completeMasterPages(async (page) => {
    const result = await getJson(`/staff/catalog/measurement-units?page=${page}&size=100`, parseManagerUnitPage, signal);
    if (result.page !== page || result.size !== 100) throw new ApiError("invalid-data");
    return result;
  });
  if (new Set(items.map(unit => unit.code)).size !== items.length) throw new ApiError("invalid-data");
  return items;
};
export const managerIngredientUnitsQuery = (scope?: { identityId: string | null | undefined; epoch: number }) => queryOptions({
  queryKey: ["manager", "catalog", "units", "ingredient-selector", ...(scope ? [scope] : [])],
  queryFn: ({ signal }) => readManagerUnits(signal),
});

// Ingredient has no detail GET: uncertain writes require a complete, validated list read.
export const readManagerIngredients = (signal: AbortSignal) => completeMasterPages(async (page) => {
  const result = await getJson(`/staff/catalog/ingredients?page=${page}&size=100`, parseManagerIngredientPage, signal);
  if (result.page !== page || result.size !== 100) throw new ApiError("invalid-data");
  return result;
});

export const managerUnitPageQuery = (page: number, size: number, scope?: { identityId: string | null | undefined; epoch: number }) =>
  queryOptions({
    queryKey: ["manager", "catalog", "units", { page, size }, ...(scope ? [scope] : [])],
    queryFn: ({ signal }) =>
      getJson(`/staff/catalog/measurement-units?page=${page}&size=${size}`, (value) => {
        const result = parseManagerUnitPage(value);
        if (result.page !== page || result.size !== size) throw new ApiError("invalid-data");
        return result;
      }, signal),
  });

export const managerIngredientPageQuery = (page: number, size: number) =>
  queryOptions({
    queryKey: ["manager", "catalog", "ingredients", { page, size }],
    queryFn: ({ signal }) =>
      getJson(`/staff/catalog/ingredients?page=${page}&size=${size}`, (value) => {
        const result = parseManagerIngredientPage(value);
        if (result.page !== page || result.size !== size) throw new ApiError("invalid-data");
        return result;
      }, signal),
  });

export const managerVariantRecipeQuery = (variantId: string) =>
  queryOptions({
    queryKey: ["manager", "catalog", "variant-recipe", variantId],
    queryFn: ({ signal }) =>
      getJson(`/staff/catalog/variants/${encodeURIComponent(variantId)}/recipe`, (value) => {
        const recipe = parseManagerRecipe(value);
        if (recipe.variantId.toLowerCase() !== variantId.toLowerCase()) throw new ApiError("invalid-data");
        return recipe;
      }, signal),
  });

export const managerRecipeVersionQuery = (versionId: string) =>
  queryOptions({
    queryKey: ["manager", "catalog", "recipe-version", versionId],
    queryFn: ({ signal }) =>
      requestJson(`/staff/catalog/recipe-versions/${encodeURIComponent(versionId)}`, (value) => {
        const version = parseManagerRecipeVersion(value);
        if (version.id.toLowerCase() !== versionId.toLowerCase()) throw new ApiError("invalid-data");
        return version;
      }, signal, { decodeJson: decodeRecipeJson }),
  });
