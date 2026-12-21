import { NavLink, Outlet, useLocation } from "react-router";
import { PageTitle } from "../backoffice/ui";

const sections = [
  ["/manager", "Tổng quan"],
  ["/manager/products", "Sản phẩm"],
  ["/manager/categories", "Danh mục"],
  ["/manager/measurement-units", "Đơn vị đo"],
  ["/manager/ingredients", "Nguyên liệu"],
] as const;

export function ManagerLayout() {
  const path = useLocation().pathname.replace(/\/+$/, "");
  const hasBanner = path === "/manager" || path === "/manager/products";
  return (
    <section className="manager-shell bo-catalog">
      {!hasBanner && <PageTitle title="Quản lý thực đơn" />}
      <nav className="manager-shell__nav" aria-label="Điều hướng quản lý">
        {sections.map(([to, label]) => <NavLink key={to} to={to} end={to === "/manager"}>{label}</NavLink>)}
      </nav>
      <Outlet />
    </section>
  );
}
