import { AuditNavigation } from "../audit/AuditNavigation";
import { Link, Outlet } from "react-router";
import { PageTitle } from "../../app/PageTitle";
export function AdminLayout() {
  return <section className="admin-shell">
    <PageTitle title="Tài khoản hệ thống" />
    <header className="admin-shell__header"><div><p className="admin-eyebrow">Quản trị kỹ thuật</p><h1 data-route-heading tabIndex={-1}>Tài khoản hệ thống</h1><p>Tra cứu danh bạ và thông tin Identity. Khu vực này chỉ đọc.</p></div><Link className="button button--secondary" to="/">Về trang chủ</Link></header>
    <p className="workspace-readonly">Chỉ xem thông tin · Tạo tài khoản và thay đổi trạng thái chưa được mở.</p>
    <AuditNavigation />
    <Outlet />
  </section>;
}
