import { useEffect, useState, type ReactNode } from "react";
import { Link } from "react-router";
import { useAdminAccess, clearAdminUsers } from "./access";
import { AdminScope } from "./adminContext";
import { sessionKey } from "../../shared/session/api";
export function AdminGate({ children }: { children: ReactNode }) {
  const { session, client, allowed, scope, base, assertCurrent } = useAdminAccess();
  const [blocked, setBlocked] = useState<{ base: string; status: number } | null>(null);
  useEffect(() => {
    if (!allowed) clearAdminUsers(client);
    return () => clearAdminUsers(client, scope);
  }, [allowed, client, scope]);
  const refresh = async () => { await client.invalidateQueries({ queryKey: sessionKey, exact: true }); setBlocked(null); };
  if (session.status === "error") return <div className="admin-gate" role="alert"><p>Chưa xác nhận được phiên quản trị.</p><button className="button" onClick={() => void refresh()}>Thử lại phiên</button></div>;
  if (session.status === "pending" || session.busy) return <p className="admin-gate" role="status">Đang kiểm tra quyền quản trị…</p>;
  if (!session.identity) return <p className="admin-gate">Vui lòng <Link to="/login">đăng nhập</Link> để tiếp tục.</p>;
  if (session.identity.status !== "ACTIVE") return <p className="admin-gate" role="alert">Tài khoản chưa ở trạng thái hoạt động.</p>;
  if (!session.identity.permissions.includes("IDENTITY_USERS_READ")) return <p className="admin-gate" role="alert">Bạn không có quyền xem tài khoản hệ thống.</p>;
  if (blocked?.base === base) return <div className="admin-gate" role="alert"><p>{blocked.status === 401 ? "Phiên truy cập cần được xác minh lại." : "Máy chủ từ chối quyền xem tài khoản."}</p><button className="button" onClick={() => void refresh()}>Kiểm tra lại phiên</button></div>;
  if (!allowed) return <div className="admin-gate" role="status"><p>Đang chờ xác minh lại phiên quản trị.</p><button className="button" onClick={() => void refresh()}>Kiểm tra lại phiên</button></div>;
  return <AdminScope value={{ key: scope, assertCurrent, denied: status => { setBlocked({ base, status }); clearAdminUsers(client); void client.invalidateQueries({ queryKey: sessionKey, exact: true }); } }}><div key={scope}>{children}</div></AdminScope>;
}
