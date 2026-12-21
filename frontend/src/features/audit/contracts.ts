import type { components } from "../../shared/api/generated";
import { ApiError } from "../../shared/api/http";
import { reviewedAuditPairs } from "./registry";
export type AuditDomain = "SYSTEM" | "BUSINESS";
export type AuditPage = components["schemas"]["AuditMetadataPage"];
export type AuditEvent = components["schemas"]["AuditMetadataEvent"];
export type AuditReference = components["schemas"]["AuditMetadataReference"];
export type AuditFilter = { domain: AuditDomain; from: string; through: string };
export const auditDomainLabels = { SYSTEM: "Nhật ký hệ thống", BUSINESS: "Nhật ký nghiệp vụ" };
export const auditPermissions = { SYSTEM: "AUDIT_SYSTEM_READ", BUSINESS: "AUDIT_BUSINESS_READ" };
export function isAuditDomain(v: unknown): v is AuditDomain { return v === "SYSTEM" || v === "BUSINESS"; }
const invalid = (): never => { throw new ApiError("invalid-data"); };
function record(v: unknown, keys: string[]) {
  if (!v || typeof v !== "object" || Array.isArray(v) || Object.keys(v).length !== keys.length || Object.keys(v).some(k => !keys.includes(k))) return invalid();
  return v as Record<string, unknown>;
}
export function validAuditCursor(v: unknown, positive = false): v is string {
  return typeof v === "string" && (positive ? /^[1-9]\d{0,18}$/ : /^(0|[1-9]\d{0,18})$/).test(v) && BigInt(v) <= 9223372036854775807n;
}
function validAuditDate(v: string, allowZero = false) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(v) || !allowZero && v.startsWith("0000")) return false;
  const date = new Date(`${v}T00:00:00Z`);
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0,10) === v;
}
export function validAuditRange(from: string, through: string) {
  return validAuditDate(from) && validAuditDate(through) && from <= through && (Date.parse(`${through}T00:00:00Z`)-Date.parse(`${from}T00:00:00Z`))/86400000 < 31;
}
export function vietnamAuditDate(now = new Date()) {
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh", year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(now);
  return ["year", "month", "day"].map(k => parts.find(p => p.type === k)!.value).join("-");
}
export function recentAuditDates(now = new Date()) {
  const through = vietnamAuditDate(now);
  return { from: new Date(Date.parse(`${through}T00:00:00Z`)-6*86400000).toISOString().slice(0,10), through };
}
function validTimestamp(v: unknown): v is string {
  if (typeof v !== "string") return false;
  const match = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.\d{1,9})?(Z|[+-](\d{2}):(\d{2}))$/.exec(v);
  return !!match && validAuditDate(match[1]!, true) && Number(match[2]) < 24 && Number(match[3]) < 60 && Number(match[4]) < 60 && (match[5] === "Z" || Number(match[6]) < 24 && Number(match[7]) < 60) && Number.isFinite(Date.parse(v));
}
function reference(input: unknown, actor: boolean): AuditReference {
  const v = record(input,["kind","value"]);
  if (v.kind === "REDACTED" && v.value === null) return { kind: "REDACTED", value: null };
  if (v.kind === "UUID" && typeof v.value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(v.value)) return { kind: "UUID", value: v.value };
  if (v.kind === "TECHNICAL" && typeof v.value === "string" && (actor ? ["ANONYMOUS","SYSTEM","SYSTEM:IDENTITY_MAIL","SYSTEM:LOCAL_BOOTSTRAP"] : ["ANONYMOUS","NEW_ACCOUNT"]).includes(v.value)) return { kind: "TECHNICAL", value: v.value };
  return invalid();
}
export function parseAuditPage(input: unknown, domain: AuditDomain, after: string, limit = 50): AuditPage {
  const v = record(input,["domain","coverage","items","nextAfter"]);
  if (!validAuditCursor(after) || !Number.isInteger(limit) || limit < 1 || limit > 100 || v.domain !== domain || v.coverage !== "RECOGNIZED_METADATA_V1" || !Array.isArray(v.items) || v.items.length > limit || v.items.length > 100) return invalid();
  let previous = BigInt(after);
  const items: AuditEvent[] = v.items.map(inputEvent => {
    const e = record(inputEvent,["id","occurredAt","actor","action","resourceType","resource","outcome"]);
    if (!validAuditCursor(e.id,true) || BigInt(e.id) <= previous || !validTimestamp(e.occurredAt) || typeof e.resourceType !== "string" || typeof e.action !== "string" || !Object.hasOwn(reviewedAuditPairs[domain], e.resourceType) || !reviewedAuditPairs[domain][e.resourceType]!.includes(e.action) || !["SUCCESS","FAILURE","DENIED"].includes(typeof e.outcome === "string" ? e.outcome : "")) return invalid();
    previous = BigInt(e.id);
    return { id: e.id, occurredAt: e.occurredAt, actor: reference(e.actor,true), action: e.action, resourceType: e.resourceType, resource: reference(e.resource,false), outcome: e.outcome as AuditEvent["outcome"] };
  });
  if (v.nextAfter !== null && (!validAuditCursor(v.nextAfter,true) || items.length !== limit || v.nextAfter !== items.at(-1)?.id)) return invalid();
  return { domain, coverage: "RECOGNIZED_METADATA_V1", items, nextAfter: v.nextAfter as string | null };
}
