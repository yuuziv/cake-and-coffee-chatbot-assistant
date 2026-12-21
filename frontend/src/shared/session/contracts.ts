import type { components } from "../api/generated";
import { ApiError } from "../api/http";
import { isUuid } from "../lib/uuid";

type User = components["schemas"]["UserView"];
export type Identity = Pick<
  User,
  "id" | "email" | "displayName" | "status" | "roles" | "permissions" | "version"
>;
export const roleLabels = {
  CUSTOMER: "Khách hàng",
  SALES_STAFF: "Nhân viên bán hàng",
  BARISTA: "Nhân viên pha chế",
  BAKER: "Nhân viên làm bánh",
  INVENTORY_STAFF: "Nhân viên kho",
  DELIVERY_STAFF: "Nhân viên giao hàng",
  MANAGER: "Quản lý",
  SYSTEM_ADMIN: "Quản trị hệ thống",
};
function record(v: unknown, keys: string[]): Record<string, unknown> {
  if (
    !v ||
    typeof v !== "object" ||
    Array.isArray(v) ||
    Object.keys(v).some((key) => !keys.includes(key))
  )
    throw new ApiError("invalid-data");
  return v as Record<string, unknown>;
}
function text(v: unknown, max: number): v is string {
  return typeof v === "string" && v.length > 0 && v.length <= max;
}
export function parseIdentity(input: unknown): Identity {
  const v = record(input, [
    "id",
    "email",
    "displayName",
    "status",
    "version",
    "roles",
    "permissions",
  ]);
  if (
    !isUuid(v.id) ||
    !text(v.email, 254) ||
    !/^[^\s@]+@[^\s@]+$/.test(v.email) ||
    !text(v.displayName, 120) ||
    !["ACTIVE", "DISABLED", "PENDING_VERIFICATION"].includes(
      String(v.status),
    ) ||
    typeof v.version !== "number" ||
    !Number.isSafeInteger(v.version) ||
    v.version < 0 ||
    !Array.isArray(v.roles) ||
    v.roles.length > 8 ||
    v.roles.some(
      (r: unknown) => typeof r !== "string" || !Object.hasOwn(roleLabels, r),
    ) ||
    new Set(v.roles).size !== v.roles.length ||
    !Array.isArray(v.permissions) ||
    v.permissions.some((p: unknown) => typeof p !== "string") ||
    new Set(v.permissions).size !== v.permissions.length
  )
    throw new ApiError("invalid-data");
  // Retain only the fields rendered by this read-only slice. No credentials or permission cache.
  return {
    id: v.id,
    version: v.version,
    email: v.email,
    displayName: v.displayName,
    status: v.status as User["status"],
    roles: v.roles as User["roles"],
    permissions: v.permissions as User["permissions"],
  };
}
export function parseCsrf(input: unknown) {
  const v = record(input, ["token", "headerName", "parameterName"]);
  if (
    !text(v.token, 4096) ||
    /[\r\n]/.test(v.token) ||
    v.headerName !== "X-CSRF-TOKEN" ||
    v.parameterName !== "_csrf"
  )
    throw new ApiError("invalid-data");
  return v.token;
}
