import { Link, useLocation, useParams } from "react-router";
import { roleLabels } from "../../shared/session/contracts";
import { isUuid } from "../../shared/lib/uuid";
import { useAdminUser } from "./queries";
import { adminStatusLabels, validAdminPage } from "./contracts";
import { AdminError, AdminLoading } from "./AdminStates";
export function AdminUserDetailPage() {
  const { userId = "" } = useParams();
  const { state } = useLocation();
  const previous: unknown = state && typeof state === "object" && "directoryPage" in state ? state.directoryPage : undefined;
  const page = typeof previous === "number" && validAdminPage(previous) ? previous : 0;
  const query = useAdminUser(userId);
  const data = query.data;
  return <div>
    <div className="admin-detail-heading"><h2>Chi tiết tài khoản</h2><Link to={page ? `/admin/users?page=${page}` : "/admin/users"}>Về danh bạ tài khoản</Link></div>
    {!isUuid(userId) ? <p role="alert">Mã tài khoản chưa hợp lệ.</p> : <>
      <button className="button button--secondary" disabled={query.isFetching} onClick={() => void query.refetch()}>Tải lại chi tiết</button>
      {query.isFetching || query.isPending ? <AdminLoading /> : query.isError ? <AdminError error={query.error} retry={() => void query.refetch()} /> : data && <article className="admin-detail">
        <h3>{data.displayName}</h3>
        <dl className="admin-detail-fields"><div><dt>Email</dt><dd>{data.email}</dd></div><div><dt>UUID tài khoản</dt><dd>{data.id}</dd></div><div><dt>Trạng thái</dt><dd>{adminStatusLabels[data.status]}</dd></div><div><dt>Phiên bản</dt><dd>{data.version}</dd></div><div><dt>Vai trò được gán</dt><dd>{data.roles.length ? data.roles.map(r => roleLabels[r]).join(", ") : "Chưa gán vai trò"}</dd></div></dl>
        <h4>Quyền hiệu lực</h4><p>Mã quyền do hệ thống trả về.</p>
        {data.permissions.length ? <ul className="admin-permissions">{data.permissions.map(permission => <li key={permission}><code>{permission}</code></li>)}</ul> : <p>Chưa có quyền hiệu lực.</p>}
      </article>}
    </>}
  </div>;
}
