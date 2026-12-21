import { JourneyListPage, JourneyTrackingPage, LegacyJourneyRedirect } from "../features/orderRequests/JourneyPages";
import { StaffDeliveryInquiryPage } from "../features/orderRequests/DeliveryInquiryPages";
import { lazy } from "react";
import { AddressesPage } from "../features/customer/AddressesPage";
import {WorkspaceRedirect} from "../features/backoffice/WorkspaceRedirect";
import { StaffInboxPage } from "../features/staff/StaffInboxPage";
import { ManagerHomePage } from "../features/manager/ManagerHomePage";
import { Deferred, StaffHomePage, AuditRoute, AdminUsersPage, AdminUserDetailPage, ManagerProductListPage, ManagerProductDetailPage, ManagerCategoryPage, ManagerProductCreatePage, ManagerIngredientPage, ManagerRecipePage, ManagerVariantOptionsPage, ManagerMeasurementUnitsPage } from "./DeferredPages";
import { StaffGate } from "../features/staff/StaffGate";
import { AdminGate } from "../features/admin/AdminGate";
import { AdminLayout } from "../features/admin/AdminLayout";
import { ReceivedPage } from "../features/cozyV2/CommercePages";
import { RequestCheckoutPage } from "../features/orderRequests/RequestPages";
import { AccountPage } from "../features/cozyV2/AccountPage";
import { SpacePage } from "../features/cozyV2/SpacePage";
import { HomePage } from "../features/home/HomePage";
import { RecoveryPage } from "../features/auth/RecoveryPage";
import { AuthPage, LegacyStaffLogin } from "../features/auth/AuthPage";
import { CopilotShell } from "../features/copilot/CopilotShell";
import { SessionProvider } from "../shared/session/SessionProvider";
import { Outlet, type RouteObject } from "react-router";
import { SiteLayout } from "./SiteLayout";
import { CatalogPage } from "../features/catalog/CatalogPage";
import { ProductDetailPage } from "../features/catalog/ProductDetailPage";
import { CartPage } from "../features/cart/CartPage";
import { NotFoundPage } from "./NotFoundPage";
import { RouteErrorPage } from "./RouteErrorPage";
import { ManagerGate } from "../features/manager/ManagerGate";
import { ManagerLayout } from "../features/manager/ManagerLayout";
// eslint-disable-next-line react-refresh/only-export-components -- Lazy route is consumed by the exported route configuration.
const NewsList = lazy(() => import("../features/news/NewsPages").then(m => ({ default: m.NewsListPage })));
const NewsArticle = lazy(() => import("../features/news/NewsPages").then(m => ({ default: m.NewsArticlePage })));
const BackofficeRoot = lazy(() => import("../features/backoffice/Backoffice").then(m => ({ default: m.BackofficeRoot })));
const pageRoutes: RouteObject[] = [
  {
    element: <SiteLayout />,
    errorElement: <RouteErrorPage />,
    children: [
      { index: true, element: <HomePage /> },
      { path: "login", element: <AuthPage key="login" /> },
      { path: "staff/login", element: <LegacyStaffLogin /> },
      { path: "register", element: <AuthPage key="register" register /> },
      { path: "verify-email", element: <RecoveryPage key="verify" screen="verify" /> },
      { path: "forgot-password", element: <RecoveryPage key="forgot" screen="forgot" /> },
      { path: "reset-password", element: <RecoveryPage key="reset" screen="reset" /> },
      { path: "news", element: <Deferred><NewsList /></Deferred> },
      { path: "news/:slug", element: <Deferred><NewsArticle /></Deferred> },
      { path: "shop", element: <CatalogPage /> },
      { path: "shop/:productId", element: <ProductDetailPage /> },
      { path: "cart", element: <CartPage /> },
      { path: "checkout", element: <RequestCheckoutPage /> },
      { path: "order-received", element: <ReceivedPage /> },
      { path: "manager/stock", element: <WorkspaceRedirect page="inventory"/> },
      { path: "staff/stock", element: <WorkspaceRedirect page="inventory"/> },
      { path: "staff/work", element: <WorkspaceRedirect page="work"/> },
      { path: "staff/work/:id", element: <WorkspaceRedirect page="work"/> },
      { path: "staff/order-requests", element: <StaffGate><StaffInboxPage /></StaffGate> },
      { path: "staff/order-requests/:requestId", element: <StaffGate><StaffInboxPage detail /></StaffGate> },
      { path: "staff/delivery-inquiries/:inquiryId", element: <StaffGate><StaffDeliveryInquiryPage /></StaffGate> },
      { path: "delivery-inquiries/:inquiryId", element: <LegacyJourneyRedirect delivery /> },
      { path: "orders", element: <JourneyListPage /> },
      { path: "orders/track/:kind/:id", element: <JourneyTrackingPage /> },
      { path: "orders/:orderId", element: <LegacyJourneyRedirect /> },
      { path: "account", element: <AccountPage /> },
      { path: "account/addresses", element: <AddressesPage /> },
      { path: "space", element: <SpacePage /> },
      {
        path: "manager",
        element: (
          <ManagerGate>
            <ManagerLayout />
          </ManagerGate>
        ),
        children: [
          { index: true, element: <ManagerHomePage /> },
          { path: "products", element: <Deferred><ManagerProductListPage /></Deferred> },
          { path: "products/new", element: <Deferred><ManagerProductCreatePage /></Deferred> },
          { path: "products/:productId", element: <Deferred><ManagerProductDetailPage /></Deferred> },
          { path: "categories", element: <Deferred><ManagerCategoryPage /></Deferred> },
          { path: "ingredients", element: <Deferred><ManagerIngredientPage /></Deferred> },
          { path: "measurement-units", element: <Deferred><ManagerMeasurementUnitsPage /></Deferred> },
          { path: "products/:productId/variants/:variantId/options", element: <Deferred><ManagerVariantOptionsPage /></Deferred> },
          { path: "products/:productId/variants/:variantId/recipe", element: <Deferred><ManagerRecipePage /></Deferred> },
        ],
      },
      { path: "staff", element: <StaffGate><Deferred><StaffHomePage /></Deferred></StaffGate> },
      { path: "admin/audit", element: <Deferred><AuditRoute /></Deferred> },
      { path: "admin/users", element: <AdminGate><AdminLayout /></AdminGate>, children: [
        { index: true, element: <Deferred><AdminUsersPage /></Deferred> },
        { path: ":userId", element: <Deferred><AdminUserDetailPage /></Deferred> },
      ] },
      { path: "*", element: <NotFoundPage /> },
    ],
  },
  { path: "backoffice/:page?", element: <Deferred><BackofficeRoot /></Deferred>, errorElement: <RouteErrorPage /> },
];

export const routes: RouteObject[] = [{
  element: <SessionProvider><CopilotShell><Outlet /></CopilotShell></SessionProvider>,
  children: pageRoutes,
}];
