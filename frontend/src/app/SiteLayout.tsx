import { NotificationBell } from "../features/orderRequests/NotificationBell";
import {WorkspaceFrame} from "../features/backoffice/WorkspaceFrame";
import { ManagerEntry } from "./ManagerEntry";
import { StaffEntry } from "../features/staff/StaffEntry";
import { AdminEntry } from "../features/admin/AdminEntry";
import { ShellArt } from "./ShellArt";
import { useContext, useEffect, useRef, useState } from "react";
import { Link, Outlet, ScrollRestoration, useLocation } from "react-router";
import { CartProvider } from "../features/cart/CartProvider";
import { useCart } from "../features/cart/cartContext";
import { SessionProvider } from "../shared/session/SessionProvider";
import { AccountDisclosure } from "./AccountDisclosure";
import { ShellIcon } from "./ShellIcon";
import { SessionContext, useSession } from "../shared/session/sessionContext";
import { useIdentityAction } from "../features/auth/useIdentityAction";
import { useQueryClient } from "@tanstack/react-query";
import { sessionKey } from "../shared/session/api";
import { CafeLoadingOverlay } from "./CafeLoadingOverlay";
import { CustomerAssistant } from "../features/assistant/CustomerAssistant";

function PixelShell() {
  const { pathname } = useLocation();
  const location = useLocation();
  const { state } = useCart();
  const [menu, setMenu] = useState({ key: location.key, open: false });
  // Reset the disclosure for every history entry, including Back/Forward to an older key.
  if (menu.key !== location.key) setMenu({ key: location.key, open: false });
  const menuOpen = menu.key === location.key && menu.open;
  const menuButton = useRef<HTMLButtonElement>(null);
  const [dismissedCafeLoading, setDismissedCafeLoading] = useState<string | null>(null);
  const [closingCafeLoading, setClosingCafeLoading] = useState<string | null>(null);
  const session = useSession();
  const auth = useIdentityAction();
  const client = useQueryClient();
  const count = state.cart?.lines.reduce((sum, line) => sum + line.quantity, 0);
  useEffect(() => {
    if (!location.state || typeof location.state !== "object" || !("cafeLoading" in location.state)) return;
    const dismiss = () => {
      setClosingCafeLoading(location.key);
      window.setTimeout(() => setDismissedCafeLoading(location.key), 350);
    };
    const fallback = window.setTimeout(dismiss, 5000);
    const ready = () => dismiss();
    window.addEventListener("cafe-loading-ready", ready);
    return () => {
      window.clearTimeout(fallback);
      window.removeEventListener("cafe-loading-ready", ready);
    };
  }, [location.key, location.state]);
  return (
    <div className="pixel-theme site-shell">
      <a className="skip-link" href="#main">
        Đến nội dung chính
      </a>
      <div className="pixel-header-surface home-header" onKeyDown={(event) => {
        if (event.key === "Escape" && !event.defaultPrevented && menuOpen &&
          !(event.target instanceof Element && event.target.closest(".journey-notifications"))) {
          setMenu({ key: location.key, open: false });
          menuButton.current?.focus();
        }
      }}>
        <div className="header-ivy-wrap" aria-hidden="true">
          <ShellArt sprite="ivy-left" className="header-ivy header-ivy--left" />
        </div>
        <header className="site-header container">
          <Link
            className="wordmark"
            to="/"
            aria-label="Cake & Coffee — Trang chủ"
          >
            <span className="wordmark__name">
              Cake &amp; Coffee
            </span>
          </Link>
          <button
            ref={menuButton}
            className="home-menu-toggle"
            aria-expanded={menuOpen}
            aria-controls="home-navigation"
            onClick={() => setMenu({ key: location.key, open: !menuOpen })}
          >
            <ShellIcon name="menu" />
            <span>Điều hướng</span>
          </button>
          <nav
            className="site-nav home-navigation"
            id="home-navigation"
            data-open={menuOpen}
            aria-label="Điều hướng chính"
            onClick={() => setMenu({ key: location.key, open: false })}
          >
            <Link to="/" aria-current={pathname === "/" ? "page" : undefined}>
              <ShellIcon name="home" />
              <span className="home-navigation__label">Trang chủ</span>
            </Link>
            <Link
              to="/shop"
              aria-current={pathname.startsWith("/shop") ? "page" : undefined}
            >
              <ShellIcon name="menu" />
              <span className="home-navigation__label">Thực đơn</span>
            </Link>
            <Link to="/news" aria-current={pathname.startsWith("/news") ? "page" : undefined}>
              <ShellIcon name="orders" />
              <span className="home-navigation__label">Bảng tin</span>
            </Link>
            <Link
              to="/space"
              aria-current={pathname === "/space" ? "page" : undefined}
            >
              <ShellIcon name="space" />
              <span className="home-navigation__label">Không gian</span>
            </Link>
            <Link to="/#ve-chung-minh">
              <ShellIcon name="info" />
              <span className="home-navigation__label">Về chúng mình</span>
            </Link>
          </nav>
          <div className="customer-nav">
            <NotificationBell />
            <Link
              className="cart-header header-action"
              to="/cart"
              aria-current={pathname === "/cart" ? "page" : undefined}
            >
              <ShellIcon name="cart" />
              Giỏ hàng
              {count !== undefined && !state.busy && !state.uncertain
                ? ` (${count})`
                : ""}
            </Link>
            {session.status === "success" && !session.busy && !auth.busy ? (
              session.identity ? (
                session.identity.status === "ACTIVE" && session.identity.roles.includes("CUSTOMER") ? (
                  <AccountDisclosure key={`${session.identity.id}:${location.key}`} name={session.identity.displayName}
                    onLogout={() => { void auth.run("logout"); }} />
                ) : (
                  <>
                    <span className="home-user"><ShellIcon name="account" />{session.identity.displayName}</span>
                    <button type="button" className="home-login header-action" onClick={() => { void auth.run("logout"); }}>
                      <ShellIcon name="logout" />Đăng xuất
                    </button>
                  </>
                )
              ) : (
                <>
                  <Link className="home-login header-action" to="/login"
                    aria-current={pathname === "/login" ? "page" : undefined}>
                    <ShellIcon name="login" />Đăng nhập
                  </Link>
                  <Link className="home-register header-action" to="/register"
                    aria-current={pathname === "/register" ? "page" : undefined}>Đăng ký</Link>
                </>
              )
            ) : session.status === "error" ? (
              <button
                type="button"
                className="home-login header-action"
                onClick={() => {
                  void client.invalidateQueries({ queryKey: sessionKey });
                }}
              >
                Thử lại phiên
              </button>
            ) : (
              <span role="status" className="home-session-pending">
                Đang kiểm tra phiên…
              </span>
            )}
          </div>
        </header>
        <div className="workspace-links"><ManagerEntry /><AdminEntry /><StaffEntry /></div>
        {auth.error != null && (
          <p role="alert" className="home-auth-error">
            Chưa thể đăng xuất. Hãy kiểm tra lại trạng thái phiên.
          </p>
        )}
      </div>
      <main id="main" tabIndex={-1}>
        <Outlet />
      </main>
      {location.state &&
        typeof location.state === "object" &&
        "cafeLoading" in location.state &&
        dismissedCafeLoading !== location.key && (
          <CafeLoadingOverlay closing={closingCafeLoading === location.key} />
        )}
      <footer className="site-footer home-footer" id="ve-chung-minh">
        <div className="footer-garden" aria-hidden="true">
          <img className="footer-coffee-sign" src="/images/cozy-decor/footer-coffee-sign.webp" alt="" decoding="async" />
          <img className="footer-sleeping-cat" src="/images/cozy-decor/footer-sleeping-cat.webp" alt="" decoding="async" />
        </div>
        <div className="footer-columns">
          <div className="footer-brand">
            <Link to="/" className="footer-brand-name"><ShellIcon name="cup" /> Cake &amp; Coffee</Link>
            <p>Cà phê, bánh ngọt và những khoảnh khắc thư giãn.</p>
            <img src="/images/homepage/ornament.svg" alt="" className="footer-brand-sprig" />
          </div>
          <section className="footer-contact" aria-labelledby="footer-contact-title">
            <h2 id="footer-contact-title"><ShellIcon name="location" /> Thông tin cửa hàng <small>(Minh họa)</small></h2>
            <p><ShellIcon name="location" /> 123 Đường ABC, TP. Hồ Chí Minh</p>
            <p><ShellIcon name="phone" /> Số điện thoại · acbxyz</p>
          </section>
          <section className="footer-terms" aria-labelledby="footer-terms-title">
            <h2 id="footer-terms-title"><ShellIcon name="shield" /> Chính sách</h2>
            <details>
              <summary>Điều khoản dịch vụ</summary>
              <p>Cửa hàng kiểm tra tuyến giao và báo phí trước khi khách xác nhận. Phí và phạm vi phục vụ áp dụng theo chính sách cửa hàng.</p>
            </details>
            <details>
              <summary>Quyền riêng tư khi giao hàng</summary>
              <p>Địa chỉ giao được dùng để kiểm tra khả năng phục vụ và bàn giao đơn. Trợ lý cục bộ chỉ hỗ trợ rà soát địa chỉ; nhân viên xác nhận tuyến và báo phí.</p>
            </details>
            <a className="footer-photo-credits" href="/photo-credits.html">Nguồn ảnh sản phẩm</a>
          </section>
          <ShellArt sprite="planter" className="footer-plants" />
        </div>
        <p className="footer-copyright">© 2026 Cake &amp; Coffee. </p>
      </footer>
      {/* Keep this read-only UI mounted during a background identity refetch.
          A failed/unknown session or a different confirmed identity still removes it. */}
      {session.status === "success" && !auth.busy &&
        ((session.identity === null &&
          /^(?:\/|\/(?:shop|cart|checkout|space)(?:\/.*)?)$/.test(pathname)) ||
          (session.identity?.status === "ACTIVE" &&
            session.identity.roles.length === 1 && session.identity.roles[0] === "CUSTOMER" &&
            /^(?:\/|\/(?:shop|cart|checkout|order-received|orders|account|space)(?:\/.*)?)$/.test(pathname))) &&
        <CustomerAssistant key={`${session.identity?.id ?? "guest"}:${pathname}`} guest={session.identity === null} />}
      <ScrollRestoration />
    </div>
  );
}
function SiteContent(){
 const {pathname}=useLocation();
 const workspace=/^\/(?:manager|staff|admin)(?:\/|$)/.test(pathname);
 const previousPath=useRef<string | null>(null);
 useEffect(()=>{
  if(previousPath.current===pathname)return;
  if(previousPath.current===null && workspace){previousPath.current=pathname;return;}
  const frame=requestAnimationFrame(()=>{
   previousPath.current=pathname;
   const main=document.querySelector("main");
   const focused=document.activeElement;
   if(focused!==main && main?.contains(focused))return;
   main?.querySelector<HTMLElement>("[data-route-heading]")?.focus({preventScroll:true});
  });
  return()=>cancelAnimationFrame(frame);
 },[pathname, workspace]);
 if (workspace) return <WorkspaceFrame><Outlet /></WorkspaceFrame>;
 return <CartProvider><PixelShell /></CartProvider>;
}
export function SiteLayout() {
  const inherited=useContext(SessionContext);
  if (inherited) return <SiteContent />;
  return (
    <SessionProvider>
      <SiteContent />
    </SessionProvider>
  );
}
