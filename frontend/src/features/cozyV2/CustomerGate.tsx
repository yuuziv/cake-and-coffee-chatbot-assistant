import type { ReactNode } from "react";
import { Link, useLocation } from "react-router";
import { useQueryClient } from "@tanstack/react-query";
import { useSession } from "../../shared/session/sessionContext";
import { sessionKey } from "../../shared/session/api";
export function CustomerGate({ children }: { children: ReactNode }) {
  const s = useSession(),
    client = useQueryClient(),
    location = useLocation();
  if (s.status === "pending") return <p role="status">Đang kiểm tra phiên…</p>;
  if (s.status === "error")
    return (
      <div role="alert">
        <p>Chưa xác nhận được phiên.</p>
        <button
          onClick={() => {
            void client.invalidateQueries({ queryKey: sessionKey });
          }}
        >
          Thử lại phiên
        </button>
      </div>
    );
  if (!s.identity)
    return (
      <p>
        Vui lòng{" "}
        <Link to={`/login?next=${encodeURIComponent(location.pathname)}`}>
          đăng nhập
        </Link>{" "}
        để tiếp tục.
      </p>
    );
  if (s.identity.status !== "ACTIVE" || !s.identity.roles.includes("CUSTOMER"))
    return (
      <p role="alert">
        Trang này dành cho tài khoản khách hàng đang hoạt động.
      </p>
    );
  return (
    <>
      <p hidden={!s.busy} role="status">
        Đang kiểm tra phiên…
      </p>
      <div key={s.identity.id} hidden={s.busy} inert={s.busy}>
        {children}
      </div>
    </>
  );
}
