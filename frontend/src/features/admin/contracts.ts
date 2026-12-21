import type { components } from "../../shared/api/generated";
import { ApiError } from "../../shared/api/http";
import { parseIdentity } from "../../shared/session/contracts";
type AdminUser = components["schemas"]["UserView"];
type AdminUserPage = components["schemas"]["UserPage"];
export const adminStatusLabels = { ACTIVE: "Đang hoạt động", DISABLED: "Đã vô hiệu hóa", PENDING_VERIFICATION: "Chờ xác minh" };
const invalid = () => { throw new ApiError("invalid-data"); };
export function parseAdminUser(input: unknown, expectedId?: string): AdminUser {
  if (!input || typeof input !== "object" || !("status" in input) || typeof input.status !== "string") return invalid();
  const user = parseIdentity(input);
  if (user.permissions.some(p => !p.trim()) || expectedId && user.id.toLowerCase() !== expectedId.toLowerCase()) return invalid();
  return user;
}
export function validAdminPage(page: number) { return Number.isSafeInteger(page) && page >= 0 && page * 20 <= 2147483647; }
export function parseAdminPage(input: unknown, expectedPage: number, expectedSize = 20): AdminUserPage {
  if (!input || typeof input !== "object" || Array.isArray(input)) return invalid();
  const v = input as Record<string, unknown>;
  if (Object.keys(v).length !== 5 || Object.keys(v).some(k => !["items", "page", "size", "totalElements", "totalPages"].includes(k))) return invalid();
  const { page, size, totalElements: total, totalPages: pages } = v;
  if (typeof page !== "number" || typeof size !== "number" || typeof total !== "number" || typeof pages !== "number" ||
      ![page, size, total, pages].every(Number.isSafeInteger) || page < 0 || page * size > 2147483647 || size < 1 || size > 100 || total < 0 || pages < 0 || pages > 2147483647 ||
      page !== expectedPage || size !== expectedSize || pages !== Math.ceil(total / size) || !Array.isArray(v.items) || v.items.length !== Math.min(size, Math.max(0, total - page * size))) return invalid();
  const items = v.items.map(item => parseAdminUser(item));
  const ids = items.map(item => item.id.toLowerCase());
  if (new Set(ids).size !== ids.length || ids.some((id, i) => i > 0 && id <= ids[i - 1]!)) return invalid();
  return { items, page, size, totalElements: total, totalPages: pages };
}
