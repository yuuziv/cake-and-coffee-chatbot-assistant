import { Link, useLocation } from "react-router";
import { useSession } from "../shared/session/sessionContext";

export function ManagerEntry() {
  const session = useSession();
  const { pathname } = useLocation();
  if (session.status !== "success" || session.busy || session.identity?.status !== "ACTIVE" ||
      !session.identity.permissions.includes("CATALOG_MANAGE")) return null;
  return <nav className="manager-entry" aria-label="Không gian quản lý">
    <Link to="/manager" aria-current={pathname.startsWith("/manager") ? "page" : undefined}>Quản lý thực đơn</Link>
  </nav>;
}
