import { ApiError } from "../../shared/api/http";
export function AdminLoading() { return <div role="status" className="admin-loading"><p>Đang tải tài khoản…</p><div aria-hidden="true" /><div aria-hidden="true" /><div aria-hidden="true" /></div>; }
export function AdminError({ error, retry }: { error: unknown; retry: () => void }) {
  const e = error instanceof ApiError ? error : null;
  const message = e?.kind === "invalid-data" || e?.kind === "invalid-json" ? "Phản hồi tài khoản chưa đúng định dạng. Chưa thể hiển thị dữ liệu." : e?.kind === "network" || e?.kind === "timeout" ? "Chưa thể kết nối để đọc tài khoản. Vui lòng thử lại." :
    e?.status === 400 ? "Yêu cầu tra cứu chưa hợp lệ." : e?.status === 401 ? "Phiên truy cập cần được xác minh lại." : e?.status === 403 ? "Máy chủ từ chối quyền xem tài khoản." : e?.status === 404 ? "Không tìm thấy tài khoản được yêu cầu." : e?.status === 429 ? "Có quá nhiều yêu cầu. Vui lòng chờ trước khi thử lại." : e?.status === 503 ? "Dịch vụ tài khoản tạm thời chưa sẵn sàng." : "Chưa thể đọc thông tin tài khoản.";
  return <div className="admin-state" role="alert"><p>{message}</p>{![401, 403].includes(e?.status ?? 0) && <button className="button button--secondary" onClick={retry}>Thử lại</button>}</div>;
}
