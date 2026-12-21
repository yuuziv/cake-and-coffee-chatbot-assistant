import { storeDisplayName } from "./storeDisplayName";
import { Link } from "react-router";
import { ShellIcon } from "../../app/ShellIcon";
import { useSession } from "../../shared/session/sessionContext";
import { type Authority, rows } from "./api";
import { useData } from "./hooks";
import { OperationsBrief } from "./OwnerTools";
import { Empty, Notice, Panel } from "./ui";

export function StaffOverview({ authority }: { authority: Authority }) {
  const { identity } = useSession();
  const capabilities = authority.capabilities;
  const orders = !!(capabilities.can_accept || capabilities.can_cash || capabilities.can_manage_queue ||
    capabilities.can_handover || capabilities.can_prepare);
  const work = orders || !!capabilities.can_deliver;
  const requests = !!(capabilities.can_accept || capabilities.can_decline || capabilities.can_manage_queue);
  const queue = useData(orders ? "/mvp/processing/orders" : "/mvp/delivery/orders",
    (value) => ({ orders: rows(value) }), work);
  const canReadRequests = requests && !!identity?.permissions.includes("ORDER_STORE_READ");
  const pending = useData("/mvp/requests", rows, canReadRequests);
  const visibleOrders = work && !queue.error ? queue.data?.orders : undefined;
  const summary = [
    { label: "Chờ xác nhận", icon: "info", count: canReadRequests && !pending.error ? pending.data?.filter(({ state }) => state === "UNADMITTED").length : undefined },
    { label: "Đang chuẩn bị", icon: "cup", count: orders ? visibleOrders?.filter(({ state }) => state === "IN_PREPARATION").length : undefined },
    { label: "Đang giao", icon: "cart", count: visibleOrders?.filter(({ state }) => state === "OUT_FOR_DELIVERY").length },
  ] as const;

  return (
    <div className="bo-staff-overview">
      <header className="bo-staff-hero">
        <div>
          <h1 data-route-heading tabIndex={-1}>Xin chào, {identity?.displayName ?? "Nhân viên"}!</h1>
          <p>{storeDisplayName(authority.storeName)}</p>
          {authority.pos && <Link className="bo-btn bo-staff-cta bo-staff-pos-cta" to="/backoffice/pos"><ShellIcon name="cup" /> Bán tại quầy</Link>}
        </div>
        <img className="bo-staff-hero-art" src="/images/cozy-backoffice/coffee-cake-banner.webp" alt="" />
      </header>
      {(work || canReadRequests) && <OperationsBrief />}
      <div className="bo-staff-cards">
        {(work || requests) && (
          <Panel title="Đơn hàng đang xử lý" icon={<img className="bo-staff-queue-icon" src="/images/cozy-backoffice/order-basket.svg" width={32} height={32} alt="" />}>
            {work && <Notice error={queue.error} />}
            {canReadRequests && <Notice error={pending.error} />}
            <dl className="bo-staff-queue">
              {summary.map(({ label, icon, count }) => (
                <div key={label}>
                  <dt><ShellIcon name={icon} />{label}</dt>
                  <dd aria-label={count === undefined ? "Chưa có dữ liệu xác nhận" : undefined}>{count ?? "—"}</dd>
                </div>
              ))}
            </dl>

            {(work || canReadRequests) && <div className="bo-staff-card-footer">
              <Link className="bo-btn bo-staff-cta" to={orders ? "/backoffice/orders" : work ? "/backoffice/delivery" : "/staff/order-requests"}>
                {orders ? "Xem đơn hàng →" : work ? "Xem giao hàng →" : "Xem yêu cầu →"}
              </Link>
            </div>}
          </Panel>
        )}
        {requests && (
          <Panel title="Yêu cầu đặt món" icon={<ShellIcon name="info" />}>
            <p>Mở hộp yêu cầu để xem và xử lý theo quyền tại cửa hàng.</p>
            <div className="bo-staff-card-footer"><Link className="bo-btn bo-staff-cta" to="/staff/order-requests">Mở hộp yêu cầu →</Link></div>
          </Panel>
        )}
        {!orders && !work && !requests && !authority.pos && <Empty>Chưa có công việc được giao.</Empty>}
      </div>
      <div className="bo-staff-grass" aria-hidden="true" />
    </div>
  );
}
