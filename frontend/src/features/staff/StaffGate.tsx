import { useEffect, useRef, type ReactNode } from "react";
import { Link, useLocation } from "react-router";
import { ApiError } from "../../shared/api/http";
import { sessionKey } from "../../shared/session/api";
import { ShellIcon } from "../../app/ShellIcon";
import { PageTitle } from "../../app/PageTitle";
import { useStaffAccess } from "./access";
import { staffGroups } from "./capabilities";

export function StaffGate({ children }: { children: ReactNode }) {
  const { session, client, allowed } = useStaffAccess();
  const { pathname } = useLocation();
  const login = `/login?next=${encodeURIComponent(pathname)}`;
  const attemptedEpoch = useRef<number | undefined>(undefined);
  const checking = session.status === "pending" || session.busy;
  const hasAccess = session.identity?.status === "ACTIVE" && staffGroups(session.identity).length > 0;
  const needsVerification = session.status === "success" && !checking && hasAccess && !allowed && !session.boundary.locked;
  const epoch = session.boundary.epoch;

  useEffect(() => {
    if (!needsVerification || attemptedEpoch.current === epoch) return;
    attemptedEpoch.current = epoch;
    void client.invalidateQueries({ queryKey: sessionKey, exact: true });
  }, [client, epoch, needsVerification]);

  if (allowed) return children;

  const forbidden = session.error instanceof ApiError && session.error.status === 403;
  const error = session.status === "error" && !checking && !forbidden;
  const signedOut = !checking && !error && !forbidden && !session.identity;
  const denied = !checking && !error && !signedOut && (forbidden || !hasAccess);
  const title = checking ? "Đang xác minh phiên" : error ? "Không thể kết nối để xác minh"
    : signedOut ? "Cần đăng nhập lại" : denied ? "Không đủ quyền truy cập" : "Cần xác minh lại phiên";
  const detail = checking ? "Đang kiểm tra phiên và quyền nhân viên với máy chủ."
    : error ? "Kiểm tra kết nối, sau đó thử lại."
    : signedOut ? "Phiên đã hết hạn hoặc bạn chưa đăng nhập."
    : denied ? (forbidden || session.identity?.status === "ACTIVE" ? "Tài khoản chưa có quyền nghiệp vụ phù hợp." : "Tài khoản chưa ở trạng thái hoạt động.")
    : "Quyền truy cập sẽ được mở khi máy chủ xác nhận phiên hiện tại.";

  return <section className="staff-gate staff-session-card" aria-labelledby="staff-session-title">
    <PageTitle title="Không gian nhân viên" />
    <span className="staff-session-icon"><ShellIcon name="shield"/></span>
    <p className="staff-eyebrow">Không gian nhân viên</p>
    <h1 id="staff-session-title" data-route-heading tabIndex={-1}>{title}</h1>
    <p role={error || denied ? "alert" : "status"}>{detail}</p>
    <div className="staff-session-actions">
      {signedOut && <Link className="button button--primary" to={login}>Đăng nhập lại</Link>}
      {(error || (!checking && !denied && hasAccess)) && <button type="button" className="button button--primary"
        onClick={() => void client.invalidateQueries({ queryKey: sessionKey, exact: true })}>
        Kiểm tra lại phiên nhân viên
      </button>}
      <Link to="/">Về trang chủ</Link>
    </div>
  </section>;
}
