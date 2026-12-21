import { lazy, Suspense, type ReactNode } from "react";
export const StaffHomePage = lazy(() => import("../features/staff/StaffHomePage").then(module => ({ default: module.StaffHomePage })));
export const AuditRoute = lazy(() => import("../features/audit/AuditPage").then(module => ({ default: module.AuditRoute })));
export const AdminUsersPage = lazy(() => import("../features/admin/AdminUsersPage").then(module => ({ default: module.AdminUsersPage })));
export const AdminUserDetailPage = lazy(() => import("../features/admin/AdminUserDetailPage").then(module => ({ default: module.AdminUserDetailPage })));
export const ManagerProductListPage = lazy(() => import("../features/manager/ManagerProductListPage").then(module => ({ default: module.ManagerProductListPage })));
export const ManagerProductDetailPage = lazy(() => import("../features/manager/ManagerProductDetailPage").then(module => ({ default: module.ManagerProductDetailPage })));
export const ManagerCategoryPage = lazy(() => import("../features/manager/ManagerCategoryPage").then(module => ({ default: module.ManagerCategoryPage })));
export const ManagerProductCreatePage = lazy(() => import("../features/manager/ManagerProductCreatePage").then(module => ({ default: module.ManagerProductCreatePage })));
export const ManagerIngredientPage = lazy(() => import("../features/manager/ManagerIngredientPage").then(module => ({ default: module.ManagerIngredientPage })));
export const ManagerRecipePage = lazy(() => import("../features/manager/ManagerRecipePage").then(module => ({ default: module.ManagerRecipePage })));
export const ManagerVariantOptionsPage = lazy(() => import("../features/manager/ManagerVariantOptionsPage").then(module => ({ default: module.ManagerVariantOptionsPage })));
export const ManagerMeasurementUnitsPage = lazy(() => import("../features/manager/ManagerMeasurementUnitsPage").then(module => ({ default: module.ManagerMeasurementUnitsPage })));
export function Deferred({ children }: { children: ReactNode }) {
  return <Suspense fallback={<p role="status" className="route-pending">Đang mở nội dung…</p>}>{children}</Suspense>;
}
