import { storeDisplayName } from "./storeDisplayName";
import { OperationsBrief } from "./OwnerTools";
import { Link } from "react-router";
import { ShellIcon } from "../../app/ShellIcon";
import { useSession } from "../../shared/session/sessionContext";
import { dateRange, reportData, row, rows, stateNames, str, type Authority } from "./api";
import { useData } from "./hooks";
import { IllustratedBanner } from "./IllustratedBanner";
import { Inventory } from "./Operations";
import { Empty, Money, Notice, Panel, Stamp } from "./ui";

export function ManagementOverview({ authority }: { authority: Authority }) {
  const { identity } = useSession();
  const { owner, capabilities } = authority;
  const catalog = identity?.permissions.includes("CATALOG_MANAGE");
  const orders = !!(capabilities.can_accept || capabilities.can_cash || capabilities.can_manage_queue ||
    capabilities.can_handover || capabilities.can_prepare);
  const requests = !!identity?.permissions.includes("ORDER_STORE_READ") &&
    !!(capabilities.can_accept || capabilities.can_decline || capabilities.can_manage_queue);
  const supervision = useData("/backoffice/supervision", row, owner);
  const queue = useData("/mvp/processing/orders", rows, !owner && orders);
  const inbox = useData("/mvp/requests", rows, !owner && requests);
  const stock = owner || capabilities.can_stock_read || capabilities.can_stock_write;
  const shortcuts = [
    ...(owner ? [
      ["/backoffice/reports", "Báo cáo & thống kê", "menu"],
      ["/backoffice/security", "Bảo mật Owner", "shield"],
    ] as const : []),
    ...(!owner && catalog ? [
      ["/manager/products", "Sản phẩm", "cup"],
      ["/manager/categories", "Danh mục", "menu"],
      ["/manager/ingredients", "Nguyên liệu", "flower"],
      ["/manager/measurement-units", "Đơn vị đo", "space"],
    ] as const : []),
    ...(owner || authority.manager ? [
      ["/backoffice/staff", "Nhân viên & phân quyền", "account"],
    ] as const : []),
    ...(!owner && (orders || capabilities.can_deliver) ? [
    ] as const : []),
    ...(!owner && authority.pos ? [["/backoffice/pos", "Bán tại quầy", "cup"]] as const : []),
  ];

  return (
    <div className="bo-workspace-overview">
      <IllustratedBanner title={owner ? "Xin chào, Chủ cửa hàng!" : "Tổng quan vận hành"}
        image={owner ? "owner-cat-coffee.webp" : "manager-cat-laptop.webp"}>
        <p>{[identity?.displayName, storeDisplayName(authority.storeName)].filter(Boolean).join(" · ")}</p>
        {!owner && catalog && <Link className="bo-btn bo-primary" to="/manager/products">Quản lý sản phẩm →</Link>}
      </IllustratedBanner>
      {owner && <DashboardKpis />}
      {(owner || authority.manager) && <OperationsBrief owner={owner} />}
      {!!shortcuts.length && <nav className="bo-shortcuts" aria-label="Truy cập nhanh">
        {shortcuts.map(([to, label, icon]) => <Link className="bo-btn bo-shortcut" key={to} to={to}>
          <ShellIcon name={icon} />{label}
        </Link>)}
      </nav>}
      <div className="bo-ops">
        <div>
          {owner && <Panel title="Giám sát đơn và yêu cầu" action={<Link to="/backoffice/orders">Xem đơn →</Link>}>
            <Notice error={supervision.error} />
            {supervision.isPending && <p role="status">Đang tải hoạt động…</p>}
            {supervision.data && !supervision.error && <>
              <div className="bo-flow"><strong>Yêu cầu khách đang chờ</strong><b>{rows(supervision.data.requests).length}</b></div>
              {Object.entries(countStates(rows(supervision.data.orders))).map(([state, count]) =>
                <div className="bo-flow" key={state}><strong>{stateNames[state] ?? state}</strong><b>{count}</b></div>)}
              {!rows(supervision.data.orders).length && <Empty>Chưa có đơn trong danh sách giám sát.</Empty>}
              <p className="bo-footnote">Số liệu theo danh sách hiện tại.</p>
            </>}
          </Panel>}
          {!owner && orders && <Panel title="Hàng đợi được phép truy cập" action={<Link to="/backoffice/orders">Xem đơn →</Link>}>
            <Notice error={queue.error} />
            {queue.isPending && <p role="status">Đang tải hàng đợi…</p>}
            {queue.data && !queue.error && <>
              {queue.data.slice(0, 5).map(order => <div className="bo-flow" key={str(order.id)}>
                <Link to={`/backoffice/orders?id=${encodeURIComponent(str(order.id))}`}>{str(order.id).slice(0, 8)}</Link>
                <span className="bo-badge">{stateNames[str(order.state)] ?? str(order.state)}</span>
                <small><Stamp value={order.created_at} /></small>
              </div>)}
              {queue.data.length === 0 && <Empty />}
              <p className="bo-footnote">Hiển thị {Math.min(5, queue.data.length)} / {queue.data.length} đơn trong hàng đợi đã tải.</p>
            </>}
          </Panel>}
          {!owner && requests && <Panel title="Yêu cầu đặt món" action={<Link to="/staff/order-requests">Mở yêu cầu →</Link>}>
            <Notice error={inbox.error} />
            {inbox.isPending && <p role="status">Đang tải yêu cầu…</p>}
            {inbox.data && !inbox.error && <div className="bo-flow">
              <strong>Chờ xác nhận trong danh sách đã tải</strong>
              <b>{inbox.data.filter(request => request.state === "UNADMITTED").length}</b>
            </div>}
          </Panel>}
        </div>
        {stock && <Inventory authority={authority} compact />}
      </div>
    </div>
  );
}

function countStates(orders: ReturnType<typeof rows>) {
  const counts: Record<string, number> = Object.create(null);
  for (const order of orders) {
    const state = str(order.state);
    counts[state] = (counts[state] ?? 0) + 1;
  }
  return counts;
}

function DashboardKpis() {
  const day = dateRange("today");
  const report = useData(`/mvp/reports?from=${day.from}&through=${day.through}&limit=5`, reportData);
  if (report.error) return <Notice error={report.error} />;
  if (!report.data) return <p role="status">Đang tải KPI trong ngày…</p>;
  const payments = row(report.data.payments);
  const cohort = row(report.data.acceptedCohortCurrentPosition);
  return <div className="bo-stat-grid">
    <Panel title="Doanh thu thực thu hôm nay"><strong><Money value={payments.collected_vnd} /></strong><p>Thu theo biên nhận tiền mặt và COD</p></Panel>
    <Panel title="Đơn tiếp nhận hôm nay"><strong>{str(cohort.accepted)}</strong><p>Theo ngày nghiệp vụ tại Việt Nam</p></Panel>
    <Panel title="Tiền giao hàng chưa thu"><strong><Money value={cohort.cod_outstanding_vnd} /></strong><p>Khoản còn phải thu của các đơn tiếp nhận hôm nay</p></Panel>
  </div>;
}
