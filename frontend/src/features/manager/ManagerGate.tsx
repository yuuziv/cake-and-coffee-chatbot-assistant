import type { ReactNode } from "react";
import { useEffect, useRef } from "react";
import { Link, useLocation } from "react-router";
import { useQueryClient } from "@tanstack/react-query";
import { useSession } from "../../shared/session/sessionContext";
import { sessionKey } from "../../shared/session/api";

export function ManagerGate({ children }: { children: ReactNode }) {
  const session = useSession();
  const client = useQueryClient();
  const location = useLocation();
  const previousIdentity = useRef<string | null | undefined>(undefined);
  useEffect(() => {
    if (session.status !== "success") return;
    const identityId = session.identity?.id ?? null;
    if (
      previousIdentity.current !== undefined &&
      previousIdentity.current !== identityId
    ) {
      void client.removeQueries({ queryKey: ["manager", "catalog"] });
    }
    previousIdentity.current = identityId;
  }, [client, session.identity?.id, session.status]);

  if (session.status === "pending") {
    return <p role="status">Đang kiểm tra quyền quản lý…</p>;
  }
  if (session.status === "error") {
    return (
      <div role="alert">
        <p>Chưa xác nhận được phiên quản lý.</p>
        <button onClick={() => void client.invalidateQueries({ queryKey: sessionKey })}>
          Thử lại phiên
        </button>
      </div>
    );
  }
  if (!session.identity) {
    return (
      <p>
        Vui lòng{" "}
        <Link to={`/login?next=${encodeURIComponent(location.pathname)}`}>
          đăng nhập
        </Link>{" "}
        để tiếp tục.
      </p>
    );
  }
  if (session.identity.status !== "ACTIVE") {
    return <p role="alert">Tài khoản chưa ở trạng thái hoạt động.</p>;
  }
  if (!session.identity.permissions.includes("CATALOG_MANAGE")) {
    return <p role="alert">Bạn không có quyền quản lý danh mục.</p>;
  }
  return <>{children}</>;
}
