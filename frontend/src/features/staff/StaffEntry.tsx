import { Link, useLocation } from "react-router";
import { useStaffAccess } from "./access";
export function StaffEntry() {
  const { pathname } = useLocation();
  const { allowed } = useStaffAccess();
  return allowed ? <nav className="staff-entry" aria-label="Không gian làm việc"><Link to="/backoffice" aria-current={pathname === "/staff" ? "page" : undefined}>Không gian nhân viên</Link></nav> : null;
}
