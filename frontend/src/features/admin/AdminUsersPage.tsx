import { Link, useSearchParams } from "react-router";
import { roleLabels } from "../../shared/session/contracts";
import { useAdminUsers } from "./queries";
import { adminStatusLabels, validAdminPage } from "./contracts";
import { AdminError, AdminLoading } from "./AdminStates";
export function AdminUsersPage() {
  const [params, setParams] = useSearchParams();
  const raw = params.get("page") ?? "0";
  const page = /^(0|[1-9]\d*)$/.test(raw) ? Number(raw) : -1;
  const query = useAdminUsers(page);
  if (!validAdminPage(page)) return <div role="alert"><p>Số trang chưa hợp lệ.</p><Link to="/admin/users">Về trang đầu</Link></div>;
  return <div>
    <h2>Danh bạ tài khoản</h2>
    {query.isFetching || query.isPending ? <AdminLoading /> : query.isError ? <AdminError error={query.error} retry={() => void query.refetch()} /> : <>
      <p className="admin-count">Tổng số tài khoản: {query.data.totalElements}</p>
      {query.data.items.length ? <ul className="admin-user-list">{query.data.items.map(user => <li key={user.id}><article className="admin-user-row">
        <h3>{user.displayName}</h3>
        <dl><div><dt>Email</dt><dd>{user.email}</dd></div><div><dt>Trạng thái</dt><dd><span className="admin-status">{adminStatusLabels[user.status]}</span></dd></div><div><dt>Vai trò được gán</dt><dd>{user.roles.length ? user.roles.map(r => roleLabels[r]).join(", ") : "Chưa gán vai trò"}</dd></div></dl>
        <Link to={`/admin/users/${user.id}`} state={{ directoryPage: page }} aria-label={`Xem chi tiết ${user.displayName}`}>Xem chi tiết</Link>
      </article></li>)}</ul> : <div className="admin-state"><h3>{query.data.totalElements === 0 ? "Chưa có tài khoản" : "Trang yêu cầu không có tài khoản"}</h3><p>Danh sách này phản ánh dữ liệu máy chủ trả về.</p></div>}
      <nav className="admin-pagination" aria-label="Phân trang tài khoản">
        <button className="button button--secondary" disabled={page === 0} onClick={() => setParams(page > 1 ? { page: String(page - 1) } : {})}>Trước</button>
        <p aria-live="polite">{query.data.totalPages === 0 ? "Chưa có trang dữ liệu" : page < query.data.totalPages ? `Trang ${page + 1} / ${query.data.totalPages}` : `Trang yêu cầu: ${page + 1} · Tổng số trang: ${query.data.totalPages}`}</p>
        <button className="button button--secondary" disabled={page + 1 >= query.data.totalPages} onClick={() => setParams({ page: String(page + 1) })}>Sau</button>
      </nav>
    </>}
  </div>;
}
