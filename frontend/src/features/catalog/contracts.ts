import type { components } from "../../shared/api/generated";
import { ApiError } from "../../shared/api/http";
import { formatVnd } from "../../shared/lib/vnd";
import { isUuid } from "../../shared/lib/uuid";
export { isUuid } from "../../shared/lib/uuid";

type Schemas = components["schemas"];
export type ProductSummary = Schemas["CatalogProductSummary"];
export type ProductDetail = Schemas["CatalogProductDetail"];
export type Category = Schemas["CatalogCategoryView"];
export type Image = Schemas["CatalogImageView"];
export type Variant = Schemas["CatalogVariantView"];
export type Group = Schemas["CatalogGroupView"];
export type ProductType = Schemas["CatalogProductType"];
export type Page<T> = {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
};

export const productTypes: Record<ProductType, string> = {
  MADE_TO_ORDER_DRINK: "Cà phê & đồ uống",
  FINISHED_STOCK_CAKE: "Bánh thành phẩm",
  SCHEDULED_CUSTOM_CAKE: "Bánh đặt trước",
};
export const isProductType = (value: unknown): value is ProductType =>
  typeof value === "string" && Object.hasOwn(productTypes, value);
const object = (v: unknown): v is Record<string, unknown> =>
  typeof v === "object" && v !== null && !Array.isArray(v);
const text = (v: unknown, min: number, max: number): v is string =>
  typeof v === "string" && v.length >= min && v.length <= max;
const integer = (
  v: unknown,
  min = 0,
  max = Number.MAX_SAFE_INTEGER,
): v is number =>
  typeof v === "number" && Number.isSafeInteger(v) && v >= min && v <= max;
const money = (v: unknown): boolean => {
  try {
    if (typeof v !== "string") return false;
    formatVnd(v);
    return true;
  } catch {
    return false;
  }
};
function requireShape(condition: boolean): asserts condition {
  if (!condition) throw new ApiError("invalid-data");
}
function collection<T>(
  v: unknown,
  max: number,
  validate: (x: unknown) => T,
): T[] {
  requireShape(Array.isArray(v) && v.length <= max);
  return v.map(validate);
}
function named(v: unknown, max: number): asserts v is Record<string, unknown> {
  requireShape(object(v) && isUuid(v.id) && text(v.name, 1, max));
}
function identity(
  v: unknown,
  max: number,
  slugMax: number,
): asserts v is Record<string, unknown> {
  named(v, max);
  requireShape(
    text(v.slug, 1, slugMax) &&
      /^[a-z0-9]+(-[a-z0-9]+)*$/.test(v.slug) &&
      integer(v.version),
  );
}
function image(v: unknown): Image {
  requireShape(
    object(v) &&
      isUuid(v.id) &&
      text(v.altText, 1, 240) &&
      integer(v.sortOrder, 0, 10000) &&
      typeof v.primaryImage === "boolean",
  );
  requireShape(v.storageKey === null || text(v.storageKey, 1, 256));
  if (v.url !== null) {
    requireShape(typeof v.url === "string");
    const localPhoto = /^\/images\/products\/[a-z0-9]+(?:-[a-z0-9]+)*\.webp$/.test(v.url) && v.url.endsWith(".webp");
    if (!localPhoto) try {
      const url = new URL(v.url);
      requireShape(
        url.protocol === "https:" &&
          !url.username &&
          !url.password &&
          !url.search &&
          !url.hash,
      );
    } catch {
      throw new ApiError("invalid-data");
    }
  }
  requireShape((v.url === null) !== (v.storageKey === null));
  return {
    id: v.id,
    url: v.url,
    storageKey: v.storageKey,
    altText: v.altText,
    sortOrder: v.sortOrder,
    primaryImage: v.primaryImage,
  } as Image;
}
function value(v: unknown): Schemas["CatalogValueView"] {
  named(v, 120);
  requireShape(
    money(v.surchargeVnd) &&
      integer(v.maxQuantity, 1, 20) &&
      v.active === true &&
      integer(v.sortOrder, 0, 10000),
  );
  return v as Schemas["CatalogValueView"];
}
function group(v: unknown): Group {
  named(v, 120);
  requireShape(
    typeof v.mode === "string" &&
      ["SINGLE_CHOICE", "MULTI_CHOICE", "TEXT"].includes(v.mode) &&
      integer(v.minSelections, 0, 20) &&
      integer(v.maxSelections, 1, 20) &&
      v.minSelections <= v.maxSelections,
  );
  requireShape(
    (v.maxTextLength === null || integer(v.maxTextLength, 1, 200)) &&
      money(v.textSurchargeVnd) &&
      v.active === true &&
      integer(v.sortOrder, 0, 10000),
  );
  const values = collection(v.values, 50, value);
  requireShape(
    v.mode === "TEXT"
      ? integer(v.maxTextLength, 1, 200) &&
          v.maxSelections === 1 &&
          values.length === 0
      : v.maxTextLength === null && v.textSurchargeVnd === "0",
  );
  return { ...v, values } as Group;
}
function variant(v: unknown): Variant {
  named(v, 120);
  requireShape(
    text(v.sku, 1, 80) &&
      money(v.priceVnd) &&
      v.active === true &&
      integer(v.version),
  );
  const groups = collection(v.groups, 10, group);
  const exclusions = collection(v.exclusions, 200, (pair) => {
    requireShape(
      object(pair) && isUuid(pair.firstValueId) && isUuid(pair.secondValueId),
    );
    return {
      firstValueId: pair.firstValueId,
      secondValueId: pair.secondValueId,
    };
  });
  const visible = new Set(
    groups.flatMap((g) => g.values.map((value) => value.id)),
  );
  requireShape(
    exclusions.every(
      (pair) =>
        pair.firstValueId !== pair.secondValueId &&
        visible.has(pair.firstValueId) &&
        visible.has(pair.secondValueId),
    ),
  );
  return { ...v, groups, exclusions } as Variant;
}
export function parseCategory(v: unknown): Category {
  identity(v, 120, 160);
  requireShape(v.active === true);
  return v as Category;
}
function product(v: unknown): asserts v is Record<string, unknown> {
  identity(v, 160, 180);
  requireShape(
    isUuid(v.categoryId) &&
      text(v.categoryName, 1, 120) &&
      isProductType(v.type) &&
      (v.deliveryEnabled === undefined || typeof v.deliveryEnabled === "boolean"),
  );
}
export function parseSummary(v: unknown): ProductSummary {
  product(v);
  requireShape(money(v.minimumBasePriceBeforeOptionsVnd));
  const cover = v.cover === null ? null : image(v.cover);
  return { ...v, cover } as ProductSummary;
}
export function parseDetail(v: unknown): ProductDetail {
  product(v);
  requireShape(text(v.description, 0, 4000));
  const variants = collection(v.variants, 50, variant);
  requireShape(variants.length > 0);
  const images = collection(v.images, 10, image);
  return { ...v, variants, images } as ProductDetail;
}
export function parsePage<T>(input: unknown, item: (v: unknown) => T): Page<T> {
  requireShape(
    object(input) &&
      integer(input.page, 0, 2147483647) &&
      integer(input.size, 1, 100) &&
      input.page * input.size <= 2147483647 &&
      integer(input.totalElements) &&
      integer(input.totalPages, 0, 2147483647),
  );
  const items = collection(input.items, input.size, item);
  return {
    items,
    page: input.page,
    size: input.size,
    totalElements: input.totalElements,
    totalPages: input.totalPages,
  };
}
