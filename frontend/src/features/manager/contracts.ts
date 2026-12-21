import type { components } from "../../shared/api/generated";
import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { parseDetail, type Page } from "../catalog/contracts";

type StaffHeader = components["schemas"]["CatalogStaffHeader"];
type StaffProduct = components["schemas"]["CatalogStaffProduct"];
type CategoryView = components["schemas"]["CatalogCategoryView"];
export type ManagerProduct = StaffHeader;
export type ManagerProductDetail = StaffProduct;
export type ManagerProductPage = Page<ManagerProduct>;
export type ManagerCategory = CategoryView;
export type ManagerCategoryPage = Page<ManagerCategory>;
export type ManagerUnit = components["schemas"]["CatalogUnitView"];
export type ManagerIngredient = components["schemas"]["CatalogIngredientView"];
export type ManagerIngredientPage = Page<ManagerIngredient>;
export type ManagerRecipe = components["schemas"]["CatalogRecipeView"];
type RecipeVersionResponse = components["schemas"]["CatalogVersionView"];
export type ManagerRecipeVersion = Omit<RecipeVersionResponse, "lines"> & {
  lines: (Omit<RecipeVersionResponse["lines"][number], "quantity"> & { quantity: string | number })[];
};

const productTypes = new Set([
  "MADE_TO_ORDER_DRINK",
  "FINISHED_STOCK_CAKE",
  "SCHEDULED_CUSTOM_CAKE",
]);
const statuses = new Set(["DRAFT", "PUBLISHED", "UNPUBLISHED"]);

function invalid(): never {
  throw new ApiError("invalid-data");
}

function integer(value: unknown, min = 0): value is number {
  return (
    typeof value === "number" &&
    Number.isSafeInteger(value) &&
    value >= min
  );
}

function validImageSource(url: string | null, storageKey: string | null) {
  const hasUrl = url !== null;
  const hasStorageKey = storageKey !== null;
  if (hasUrl === hasStorageKey) return false;
  if (hasStorageKey)
    return (
      /^[A-Za-z0-9][A-Za-z0-9_./-]{0,255}$/.test(storageKey!) &&
      !storageKey!.split("/").includes("..")
    );
  if (/^\/images\/products\/[a-z0-9]+(?:-[a-z0-9]+)*\.webp$/.test(url!))
    return true;
  try {
    const parsed = new URL(url!);
    return (
      parsed.protocol === "https:" &&
      !parsed.username &&
      !parsed.password &&
      !parsed.search &&
      !parsed.hash &&
      (parsed.port === "" || Number(parsed.port) <= 65535)
    );
  } catch {
    return false;
  }
}

function parseManagerImage(value: unknown) {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const image = value as Record<string, unknown>;
  const url = image.url === null ? null : image.url;
  const storageKey = image.storageKey === null ? null : image.storageKey;
  if (
    !isUuid(image.id) ||
    (url !== null && typeof url !== "string") ||
    (storageKey !== null && typeof storageKey !== "string") ||
    !validImageSource(url as string | null, storageKey as string | null) ||
    typeof image.altText !== "string" ||
    image.altText.length < 1 ||
    image.altText.length > 240 ||
    !integer(image.sortOrder) ||
    image.sortOrder > 10000 ||
    typeof image.primaryImage !== "boolean"
  )
    invalid();
  return image;
}

function parseManagerProduct(value: unknown): ManagerProduct {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const product = value as Record<string, unknown>;
  if (
    !isUuid(product.id) ||
    typeof product.name !== "string" ||
    product.name.length < 1 ||
    product.name.length > 160 ||
    typeof product.slug !== "string" ||
    !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(product.slug) ||
    !isUuid(product.categoryId) ||
    typeof product.type !== "string" ||
    !productTypes.has(product.type) ||
    !integer(product.version) ||
    typeof product.status !== "string" ||
    !statuses.has(product.status)
  ) {
    invalid();
  }
  return product as ManagerProduct;
}

export function parseManagerProductPage(
  value: unknown,
): ManagerProductPage {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const page = value as Record<string, unknown>;
  if (
    !integer(page.page) ||
    !integer(page.size, 1) ||
    page.size > 100 ||
    page.page * page.size > 2147483647 ||
    !integer(page.totalElements) ||
    !integer(page.totalPages) ||
    !Array.isArray(page.items) ||
    page.items.length > page.size
  ) {
    invalid();
  }
  return {
    items: page.items.map(parseManagerProduct),
    page: page.page,
    size: page.size,
    totalElements: page.totalElements,
    totalPages: page.totalPages,
  };
}

export function parseManagerProductDetail(
  value: unknown,
): ManagerProductDetail {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const product = value as Record<string, unknown>;
  if (
    !isUuid(product.id) ||
    typeof product.name !== "string" ||
    product.name.length < 1 ||
    product.name.length > 160 ||
    typeof product.slug !== "string" ||
    !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(product.slug) ||
    !isUuid(product.categoryId) ||
    typeof product.type !== "string" ||
    !productTypes.has(product.type) ||
    !integer(product.version) ||
    product.description !== null &&
      (typeof product.description !== "string" ||
        product.description.length > 4000) ||
    typeof product.status !== "string" ||
    !statuses.has(product.status) ||
    (product.deliveryEnabled !== undefined && typeof product.deliveryEnabled !== "boolean") ||
    !isUuid(product.createdBy) ||
    !isUuid(product.updatedBy) ||
    typeof product.createdAt !== "string" ||
    Number.isNaN(Date.parse(product.createdAt)) ||
    typeof product.updatedAt !== "string" ||
    Number.isNaN(Date.parse(product.updatedAt)) ||
    !Array.isArray(product.variants) ||
    !Array.isArray(product.images) ||
    product.images.length > 10 ||
    product.images.some((image) => {
      parseManagerImage(image);
      return false;
    }) ||
    (product.images.length > 0 &&
      product.images.filter(
        (image) =>
          !!image &&
          typeof image === "object" &&
          !Array.isArray(image) &&
          (image as Record<string, unknown>).primaryImage === true,
      ).length !== 1)
  ) {
    invalid();
  }
  if (product.variants.length > 0) {
    const validationProduct = {
      ...product,
      variants: (product.variants as unknown[]).map((variant) => {
        if (!variant || typeof variant !== "object" || Array.isArray(variant))
          invalid();
        const source = variant as Record<string, unknown>;
        if (typeof source.active !== "boolean") invalid();
        return {
          ...source,
          active: true,
          groups: Array.isArray(source.groups)
            ? source.groups.map((group) => {
                if (!group || typeof group !== "object" || Array.isArray(group))
                  invalid();
                const sourceGroup = group as Record<string, unknown>;
                if (typeof sourceGroup.active !== "boolean") invalid();
                return {
                  ...sourceGroup,
                  active: true,
                  values: Array.isArray(sourceGroup.values)
                    ? sourceGroup.values.map((option) => {
                        if (
                          !option ||
                          typeof option !== "object" ||
                          Array.isArray(option)
                        )
                          invalid();
                        if (typeof (option as Record<string, unknown>).active !== "boolean") invalid();
                        return { ...(option as Record<string, unknown>), active: true };
                      })
                    : sourceGroup.values,
                };
              })
            : source.groups,
        };
      }),
    };
    parseDetail({
      ...validationProduct,
      description: product.description ?? "",
      categoryName: "Manager catalog",
    });
  }
  return product as ManagerProductDetail;
}

export function parseManagerUnit(value: unknown): ManagerUnit {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const unit = value as Record<string, unknown>;
  if (
    !isUuid(unit.id) ||
    typeof unit.code !== "string" ||
    !/^[A-Z][A-Z0-9_]*$/.test(unit.code) ||
    unit.code.length > 24 ||
    typeof unit.name !== "string" ||
    unit.name.length < 1 ||
    unit.name.length > 80 ||
    typeof unit.dimension !== "string" || !["MASS", "VOLUME", "COUNT"].includes(unit.dimension) ||
    !integer(unit.version)
  ) invalid();
  return unit as ManagerUnit;
}

function parseManagerIngredient(value: unknown): ManagerIngredient {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const ingredient = value as Record<string, unknown>;
  if (
    !isUuid(ingredient.id) ||
    typeof ingredient.code !== "string" ||
    !/^[A-Z][A-Z0-9_]*$/.test(ingredient.code) ||
    ingredient.code.length > 40 ||
    typeof ingredient.name !== "string" ||
    ingredient.name.length < 1 ||
    ingredient.name.length > 120 ||
    typeof ingredient.active !== "boolean" ||
    !isUuid(ingredient.unitId) ||
    typeof ingredient.unitCode !== "string" ||
    !/^[A-Z][A-Z0-9_]*$/.test(ingredient.unitCode) ||
    !integer(ingredient.version)
  ) invalid();
  return ingredient as ManagerIngredient;
}

export function parseManagerUnitPage(value: unknown): Page<ManagerUnit> {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const page = value as Record<string, unknown>;
  if (
    !integer(page.page) || !integer(page.size, 1) || page.size > 100 ||
    !integer(page.totalElements) || !integer(page.totalPages) ||
    !Array.isArray(page.items) || page.items.length > page.size
  ) invalid();
  return {
    items: page.items.map(parseManagerUnit),
    page: page.page as number,
    size: page.size as number,
    totalElements: page.totalElements as number,
    totalPages: page.totalPages as number,
  };
}

export function parseManagerIngredientPage(value: unknown): ManagerIngredientPage {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const page = value as Record<string, unknown>;
  if (
    !integer(page.page) || !integer(page.size, 1) || page.size > 100 ||
    !integer(page.totalElements) || !integer(page.totalPages) ||
    !Array.isArray(page.items) || page.items.length > page.size
  ) invalid();
  return {
    items: page.items.map(parseManagerIngredient),
    page: page.page as number,
    size: page.size as number,
    totalElements: page.totalElements as number,
    totalPages: page.totalPages as number,
  };
}

export function parseManagerRecipe(value: unknown): ManagerRecipe {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const recipe = value as Record<string, unknown>;
  if (
    !isUuid(recipe.id) || !isUuid(recipe.variantId) ||
    typeof recipe.name !== "string" || recipe.name.length < 1 || recipe.name.length > 160 ||
    (recipe.currentVersionId !== null && !isUuid(recipe.currentVersionId)) ||
    !integer(recipe.version)
  ) invalid();
  return recipe as ManagerRecipe;
}

function parseRecipeLine(value: unknown) {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const line = value as Record<string, unknown>;
  if (
    !isUuid(line.ingredientId) ||
    typeof line.ingredientName !== "string" || line.ingredientName.length < 1 ||
    line.ingredientName.length > 120 ||
    typeof line.unitCode !== "string" || line.unitCode.length < 1 || line.unitCode.length > 24 ||
    typeof line.unitName !== "string" || line.unitName.length < 1 || line.unitName.length > 80 ||
    (typeof line.quantity !== "number" && typeof line.quantity !== "string") ||
    !/^[0-9]{1,12}(?:\.[0-9]{1,6})?$/.test(String(line.quantity)) ||
    !/[1-9]/.test(String(line.quantity))
  ) invalid();
  return line;
}

export function parseManagerRecipeVersion(value: unknown): ManagerRecipeVersion {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const version = value as Record<string, unknown>;
  if (
    !isUuid(version.id) || !isUuid(version.recipeId) ||
    !integer(version.number, 1) ||
    !["DRAFT", "PUBLISHED"].includes(String(version.status)) ||
    !integer(version.version) || !integer(version.recipeVersion) ||
    typeof version.reason !== "string" || version.reason.length < 1 || version.reason.length > 500 ||
    !isUuid(version.createdBy) ||
    (version.publishedBy !== null && !isUuid(version.publishedBy)) ||
    typeof version.createdAt !== "string" || Number.isNaN(Date.parse(version.createdAt)) ||
    (version.publishedAt !== null &&
      (typeof version.publishedAt !== "string" || Number.isNaN(Date.parse(version.publishedAt)))) ||
    !Array.isArray(version.lines) || version.lines.length > 200
  ) invalid();
  version.lines.forEach(parseRecipeLine);
  return version as ManagerRecipeVersion;
}

export function parseManagerCategoryPage(value: unknown): ManagerCategoryPage {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid();
  const page = value as Record<string, unknown>;
  if (
    !integer(page.page) ||
    !integer(page.size, 1) ||
    page.size > 100 ||
    !integer(page.totalElements) ||
    !integer(page.totalPages) ||
    !Array.isArray(page.items) ||
    page.items.length > page.size
  ) {
    invalid();
  }
  return {
    items: page.items.map((item) => {
    if (!item || typeof item !== "object" || Array.isArray(item)) invalid();
    const category = item as Record<string, unknown>;
    if (
      !isUuid(category.id) ||
      typeof category.name !== "string" ||
      category.name.length < 1 ||
      category.name.length > 120 ||
      typeof category.slug !== "string" ||
      !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(category.slug) ||
      typeof category.active !== "boolean" ||
      !integer(category.version)
    ) {
      invalid();
    }
    return category as ManagerCategory;
    }),
    page: page.page,
    size: page.size,
    totalElements: page.totalElements,
    totalPages: page.totalPages,
  };
}
