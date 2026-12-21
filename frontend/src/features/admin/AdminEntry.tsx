import { Link } from "react-router";
import { useAuditAccess } from "../audit/access";
import { useAdminAccess } from "./access";
export function AdminEntry() {
  const { allowed } = useAdminAccess();
  const audit = useAuditAccess();
  return allowed || audit.domains.length > 0 ? <nav className="admin-entry" aria-label="Quản trị kỹ thuật">{allowed && <Link to="/admin/users">Tài khoản hệ thống</Link>}{audit.domains.length > 0 && <Link to="/admin/audit">Nhật ký</Link>}</nav> : null;
}
