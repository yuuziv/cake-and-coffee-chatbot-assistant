import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";

export const categories = {
  NEWS: "Tin quán", PROMOTION: "Ưu đãi tại quầy", PRODUCT: "Món mới",
  EVENT: "Sự kiện", ANNOUNCEMENT: "Thông báo", STORY: "Câu chuyện",
} as const;
export type Category = keyof typeof categories;
export const states = {
  DRAFT: "Bản nháp", SCHEDULED: "Đã lên lịch", PUBLISHED: "Đang xuất bản",
  ARCHIVED: "Đã lưu trữ", UNPUBLISHED: "Đã ẩn",
} as const;

export type Media = { assetId: string; alt: string; caption: string; decorative: boolean };
export type Target = { kind: "route"; route: "SHOP" | "NEWS" | "SPACE" }
  | { kind: "product"; productId: string } | { kind: "news"; slug: string };
export type Run = { text: string; marks: ("bold" | "italic" | "underline")[]; target: Target | null };
type Piece<T, A> = { id: string; type: T; attrs: A };
type Aligned = { align: string };
export type SimpleBlock =
  | (Piece<"heading", Aligned & { level: number; size: string; tone: string }> & { text: string })
  | (Piece<"paragraph", Aligned & { size: string; lineHeight: string }> & { runs: Run[] })
  | (Piece<"list", { kind: string; spacing: string }> & { items: string[] })
  | (Piece<"quote", Aligned & { tone: string }> & { text: string; attribution: string })
  | (Piece<"image", Aligned & { width: string; ratio: string; fit: string }> & { image: Media | null })
  | (Piece<"gallery", { columns: number; ratio: string }> & { images: Media[] })
  | (Piece<"button", Aligned & { style: string; size: string }> & { label: string; target: Target })
  | (Piece<"product", { layout: string }> & { productId: string | null })
  | Piece<"divider", { style: string }>
  | Piece<"spacer", { size: number }>;
export type Block = SimpleBlock | (Piece<"columns", { ratio: string }> & { columns: [SimpleBlock[], SimpleBlock[]] });
export type Metadata = { schemaVersion: 1; title: string; excerpt: string; category: Category; cover: Media | null };
export type Document = Metadata & { blocks: Block[] };
export type Article<T = Metadata> = { slug: string; pin: number | null; publishedAt: string; document: T };
export type Post = {
  id: string; slug: string; version: string; status: keyof typeof states; pin: number | null;
  updatedAt: string; publishedAt: string | null; scheduledAt: string | null; slugLocked: boolean;
  draftChanged: boolean; draft: Document; live: Document | null;
};
export type IndexRow = Omit<Post, "draft" | "live" | "slugLocked"> & Pick<Metadata, "title" | "category" | "cover">;
export type Revision = { id: string; sequence: number; createdAt: string; document: Document };
export type Page<T> = { items: T[]; hasNext: boolean };
export const blockLabels = {
  heading: "Tiêu đề", paragraph: "Đoạn văn", list: "Danh sách", quote: "Trích dẫn",
  image: "Ảnh", gallery: "Bộ ảnh", button: "Nút liên kết", product: "Món trong thực đơn",
  divider: "Đường phân cách", spacer: "Khoảng cách", columns: "Hai cột",
} as const;
export const slugPattern = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;
export const emptyDocument = (): Document => ({ schemaVersion: 1, title: "", excerpt: "", category: "NEWS", cover: null, blocks: [] });
export function toSlug(title: string) {
  return title.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replace(/đ/g, "d")
    .replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "").slice(0, 100).replace(/-$/, "");
}
export function makeBlock(type: Block["type"]): Block {
  const id = crypto.randomUUID();
  switch (type) {
    case "heading": return { id,type,attrs:{level:2,size:"lg",align:"left",tone:"primary"},text:"" };
    case "paragraph": return { id,type,attrs:{align:"left",size:"md",lineHeight:"normal"},runs:[{text:"",marks:[],target:null}] };
    case "list": return { id,type,attrs:{kind:"unordered",spacing:"normal"},items:[""] };
    case "quote": return { id,type,attrs:{tone:"muted",align:"left"},text:"",attribution:"" };
    case "image": return { id,type,attrs:{width:"normal",ratio:"natural",fit:"cover",align:"center"},image:null };
    case "gallery": return { id,type,attrs:{columns:2,ratio:"4:3"},images:[] };
    case "button": return { id,type,attrs:{style:"primary",size:"md",align:"left"},label:"Xem thực đơn",target:{kind:"route",route:"SHOP"} };
    case "product": return { id,type,attrs:{layout:"compact"},productId:null };
    case "divider": return { id,type,attrs:{style:"subtle"} };
    case "spacer": return { id,type,attrs:{size:24} };
    case "columns": return { id,type,attrs:{ratio:"1:1"},columns:[[],[]] };
  }
}
export function cloneBlock(block: Block): Block {
  const copy = structuredClone(block);
  copy.id = crypto.randomUUID();
  if (copy.type === "columns") copy.columns.forEach(column => column.forEach(child => { child.id = crypto.randomUUID(); }));
  return copy;
}
function readyImage(media: Media | null) { return !!media && (media.decorative || !!media.alt.trim()); }
function readyTarget(link: Target) {
  return link.kind === "route" || (link.kind === "product" ? isUuid(link.productId) : slugPattern.test(link.slug));
}
export function incompleteBlock(block:Block):string|null {
  switch(block.type) {
    case "heading": case "quote": return block.text.trim()?null:block.id;
    case "paragraph": return block.runs.some(run=>!!run.text.trim()) && block.runs.every(run=>!run.target || readyTarget(run.target))?null:block.id;
    case "list": return block.items.every(item=>!!item.trim())?null:block.id;
    case "image": return readyImage(block.image)?null:block.id;
    case "gallery": return block.images.length>=2 && block.images.every(readyImage)?null:block.id;
    case "button": return block.label.trim() && readyTarget(block.target)?null:block.id;
    case "product": return isUuid(block.productId)?null:block.id;
    case "columns": return block.columns.flat().map(incompleteBlock).find(Boolean)??null;
    case "spacer": case "divider": return null;
  }
}
export function documentKey(doc: Document) {
  return JSON.stringify(doc, (_key, value: unknown) => {
    if (!value || typeof value !== "object" || Array.isArray(value)) return value;
    return Object.fromEntries(Object.entries(value).sort(([left], [right])=>left.localeCompare(right)));
  });
}
export function move<T>(items: T[], from: number, to: number): T[] {
  if (from < 0 || from >= items.length || to < 0 || to >= items.length || from === to) return items;
  const result = [...items];
  result.splice(to, 0, result.splice(from, 1)[0]!);
  return result;
}

function invalid(): never { throw new ApiError("invalid-data"); }
export function object(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : invalid();
}
function string(value: unknown) { return typeof value === "string" ? value : invalid(); }
function list(value: unknown, max = 80): unknown[] { return Array.isArray(value) && value.length <= max ? value : invalid(); }
function id(value: unknown) { return isUuid(value) ? value : invalid(); }
function oneOf<T extends string>(value: unknown, values: readonly T[]): T {
  return values.includes(value as T) ? value as T : invalid();
}
function bool(value: unknown) { return typeof value === "boolean" ? value : invalid(); }
function timestamp(value: unknown) {
  const text = string(value);
  return Number.isFinite(Date.parse(text)) ? text : invalid();
}
function version(value: unknown) { const text = string(value); return /^\d{1,19}$/.test(text) ? text : invalid(); }
function slug(value: unknown) { const text = string(value); return text.length <= 100 && slugPattern.test(text) ? text : invalid(); }
function pin(value: unknown) { return value === null || value === 1 || value === 2 || value === 3 ? value : invalid(); }
function nullable<T>(value:unknown, parse:(v:unknown)=>T) { return value === null ? null : parse(value); }
function numberOption(value:unknown, options:readonly number[]) {
  return typeof value === "number" && options.includes(value) ? value : invalid();
}
export function parseMedia(value:unknown): Media {
  const row=object(value);
  return {assetId:id(row.assetId),alt:string(row.alt),caption:string(row.caption),decorative:bool(row.decorative)};
}
function target(value:unknown): Target {
  const row=object(value);
  switch (row.kind) {
    case "route": return {kind:"route",route:oneOf(row.route,["SHOP","NEWS","SPACE"])};
    case "product": return {kind:"product",productId:row.productId===""?"":id(row.productId)};
    case "news": return {kind:"news",slug:row.slug===""?"":slug(row.slug)};
    default: return invalid();
  }
}
export function targetHref(value:Target) {
  if (value.kind === "news") return "/news/" + value.slug;
  if (value.kind === "product") return "/shop/" + value.productId;
  return {SHOP:"/shop",NEWS:"/news",SPACE:"/space"}[value.route];
}
const align = (value:unknown) => oneOf(value,["left","center","right"]);
const size = (value:unknown) => oneOf(value,["xs","sm","md","lg","xl","2xl"]);
const tone = (value:unknown) => oneOf(value,["primary","muted","accent"]);
const ratio = (value:unknown) => oneOf(value,["natural","1:1","4:3","16:9"]);
function block(value:unknown, nested:true): SimpleBlock;
function block(value:unknown, nested?:false): Block;
function block(value:unknown, nested=false): Block {
  const row=object(value), key=id(row.id), attrs=object(row.attrs), type=row.type;
  switch (type) {
    case "heading": return {id:key,type,attrs:{align:align(attrs.align),level:numberOption(attrs.level,[2,3,4]),size:size(attrs.size),tone:tone(attrs.tone)},text:string(row.text)};
    case "paragraph": return {id:key,type,attrs:{align:align(attrs.align),size:size(attrs.size),lineHeight:oneOf(attrs.lineHeight,["compact","normal","relaxed"])},
      runs:list(row.runs,40).map(v=>{const run=object(v);return {text:string(run.text),marks:list(run.marks,3).map(m=>oneOf(m,["bold","italic","underline"])),target:nullable(run.target,target)};})};
    case "list": return {id:key,type,attrs:{kind:oneOf(attrs.kind,["ordered","unordered"]),spacing:oneOf(attrs.spacing,["compact","normal"])},items:list(row.items,20).map(string)};
    case "quote": return {id:key,type,attrs:{align:align(attrs.align),tone:tone(attrs.tone)},text:string(row.text),attribution:string(row.attribution)};
    case "image": return {id:key,type,attrs:{align:align(attrs.align),width:oneOf(attrs.width,["narrow","normal","wide","full"]),ratio:ratio(attrs.ratio),fit:oneOf(attrs.fit,["cover","contain"])},image:nullable(row.image,parseMedia)};
    case "gallery": return {id:key,type,attrs:{columns:numberOption(attrs.columns,[2,3]),ratio:ratio(attrs.ratio)},images:list(row.images,6).map(parseMedia)};
    case "button": return {id:key,type,attrs:{align:align(attrs.align),style:oneOf(attrs.style,["primary","secondary","outline"]),size:oneOf(attrs.size,["sm","md","lg"])},label:string(row.label),target:target(row.target)};
    case "product": return {id:key,type,attrs:{layout:oneOf(attrs.layout,["compact","card"])},productId:nullable(row.productId,id)};
    case "divider": return {id:key,type,attrs:{style:oneOf(attrs.style,["subtle","ornament"])}};
    case "spacer": return {id:key,type,attrs:{size:numberOption(attrs.size,[8,16,24,32,48])}};
    case "columns": {
      const columns=list(row.columns,2);
      if (nested || columns.length !== 2) return invalid();
      return {id:key,type,attrs:{ratio:oneOf(attrs.ratio,["1:1","1:2","2:1"])},columns:[
        list(columns[0],8).map(item=>block(item,true)),list(columns[1],8).map(item=>block(item,true)),
      ]};
    }
    default: return invalid();
  }
}
function metadata(input:unknown):Metadata {
  const row=object(input);
  if(row.schemaVersion!==1) return invalid();
  return {schemaVersion:1,title:string(row.title),excerpt:string(row.excerpt),
    category:oneOf(row.category,Object.keys(categories) as Category[]),cover:nullable(row.cover,parseMedia)};
}
export function parseDocument(input:unknown):Document {
  return {...metadata(input),blocks:list(object(input).blocks,60).map(item=>block(item))};
}
export function parseArticle<T>(parse:(input:unknown)=>T) {
  return (input:unknown):Article<T>=>{
    const row=object(input);
    return {slug:slug(row.slug),pin:pin(row.pin),publishedAt:timestamp(row.publishedAt),document:parse(row.document)};
  };
}
export const parseSummary = parseArticle(metadata);
export const parseDetail = parseArticle(parseDocument);
export const parseFeatured = (input:unknown) => list(input,3).map(parseSummary);
function indexFields(row:Record<string, unknown>) {
  return {id:id(row.id),slug:slug(row.slug),version:version(row.version),status:oneOf(row.status,Object.keys(states) as (keyof typeof states)[]),
    pin:pin(row.pin),updatedAt:timestamp(row.updatedAt),publishedAt:nullable(row.publishedAt,timestamp),
    scheduledAt:nullable(row.scheduledAt,timestamp),draftChanged:bool(row.draftChanged)};
}
export function parseIndexRow(value:unknown):IndexRow {
  const row=object(value);
  return {...indexFields(row),title:string(row.title),category:oneOf(row.category,Object.keys(categories) as Category[]),cover:nullable(row.cover,parseMedia)};
}
export function parsePost(value:unknown):Post {
  const row=object(value);
  return {...indexFields(row),draft:parseDocument(row.draft),live:nullable(row.live,parseDocument),slugLocked:bool(row.slugLocked)};
}
export function parsePage<T>(parser:(v:unknown)=>T) {
  return (value:unknown):Page<T>=>{
    const row=object(value);
    return {items:list(row.items,30).map(parser),hasNext:bool(row.hasNext)};
  };
}
export function parseHistory(value:unknown):Revision[] {
  return list(value,10).map(item=>{
    const row=object(item);
    if(typeof row.sequence!=="number" || !Number.isSafeInteger(row.sequence)) return invalid();
    return {id:id(row.id),sequence:row.sequence,createdAt:timestamp(row.createdAt),document:parseDocument(row.document)};
  });
}
export function parseAsset(value:unknown) { return id(object(value).id); }
