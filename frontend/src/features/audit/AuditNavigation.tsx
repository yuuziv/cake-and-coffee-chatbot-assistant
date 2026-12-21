import { NavLink } from "react-router";
import { useAdminAccess } from "../admin/access";
import { useAuditAccess } from "./access";
export function AuditNavigation() {
  const users=useAdminAccess(),audit=useAuditAccess();
  return <nav aria-label="Điều hướng quản trị">{users.allowed&&<NavLink to="/admin/users">Danh bạ tài khoản</NavLink>}{audit.domains.length>0&&<NavLink to="/admin/audit">Nhật ký</NavLink>}</nav>;
}
