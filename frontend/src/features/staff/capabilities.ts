import type { Identity } from "../../shared/session/contracts";
// Presentation hints from the normal DB permission model, never scoped work authority.
export const staffCapabilities = [
  { key: "sales", title: "Bán hàng", items: [
    { permission: "ORDER_STORE_READ", label: "Tiếp nhận đơn hàng" },
    { permission: "ORDER_CONFIRM", label: "Xác nhận đơn" },
    { permission: "PICKUP_HANDOVER", label: "Bàn giao tại quầy" },
  ] },
  { key: "production", title: "Pha chế / Làm bánh", items: [
    { permission: "PRODUCTION_ASSIGNED_UPDATE", label: "Công việc được phân công và tiến độ sản xuất" },
  ] },
  { key: "inventory", title: "Kho", items: [
    { permission: "INVENTORY_MANAGE", label: "Tồn kho nguyên liệu và nhập kho" },
    { permission: "INVENTORY_ADJUSTMENT_REQUEST", label: "Đề nghị kiểm kê / điều chỉnh" },
    { permission: "INVENTORY_ADJUSTMENT_APPROVE", label: "Xét duyệt điều chỉnh kho" },
  ] },
  { key: "delivery", title: "Giao hàng", items: [
    { permission: "DELIVERY_ASSIGNED_UPDATE", label: "Công việc giao hàng được phân công" },
  ] },
] as const;
export function staffGroups(identity: Identity | null | undefined) {
  if (identity?.status !== "ACTIVE") return [];
  return staffCapabilities.map(group => ({ ...group, items: group.items.filter(item => identity.permissions.includes(item.permission)) })).filter(group => group.items.length > 0);
}
