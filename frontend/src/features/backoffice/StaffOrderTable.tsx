import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { detailQuery } from "../catalog/queries";
import { ShellIcon } from "../../app/ShellIcon";
import { dateInStore, row, rows, stateNames, str, type Row } from "./api";
import { Empty, GridTable, Money, Notice, PageTitle, Panel, Stamp } from "./ui";

const pageSize = 10;
const queues = [
  { label: "Chờ xử lý", states: ["WAITING_PAYMENT", "READY_TO_PREPARE"], icon: "cart" },
  { label: "Đang xử lý", states: ["IN_PREPARATION", "READY_FOR_PICKUP", "READY_FOR_DELIVERY", "OUT_FOR_DELIVERY"], icon: "cup" },
  { label: "Hoàn tất", states: ["COMPLETED", "DELIVERED"], icon: "menu" },
] as const;

function OrderLine({ item, thumbnail }: { item: Row; thumbnail: boolean }) {
  const catalog = useQuery(detailQuery(thumbnail ? str(item.productId) : ""));
  const images = catalog.data?.images;
  const photo = images?.find((image) => image.primaryImage && image.url) ?? images?.find((image) => image.url);
  return (
    <div className="bo-staff-order-line">
      {photo?.url && <img src={photo.url} width={44} height={44} alt="" loading="lazy" referrerPolicy="no-referrer" onError={(event) => { event.currentTarget.hidden = true; }} />}
      <span>{str(item.productName ?? item.product_name)} ×{str(item.quantity)}</span>
    </div>
  );
}

function notes(order: Row, lines: Row[]) {
  const custom = lines.flatMap((line) => Array.isArray(line.texts) ? rows(line.texts).map((item) => str(item.text)).filter(Boolean) : []);
  const counter = order.walkIn == null ? "" : str(row(order.walkIn).note);
  return [...custom, ...[counter].filter(Boolean)];
}

export function StaffOrderTable({ orders, busy, error, reload }: {
  orders: Row[]; busy: boolean; error: unknown; reload: () => void;
}) {
  const [search, setSearch] = useState("");
  const [status, setStatus] = useState("");
  const [date, setDate] = useState("");
  const [source, setSource] = useState("");
  const [page, setPage] = useState(0);
  const filtered = orders.filter((order) => {
    const created = new Date(str(order.created_at));
    return str(order.id).toLowerCase().includes(search.trim().toLowerCase()) &&
      (!status || order.state === status) && (!source || str(order.intakeSource ?? order.intake_source) === source) && (!date || Number.isFinite(created.valueOf()) && dateInStore(created) === date);
  });
  const totalPages = Math.max(1, Math.ceil(filtered.length / pageSize));
  const index = Math.min(page, totalPages - 1);
  const availableStates = [...new Set([...orders.map((order) => str(order.state)), status].filter(Boolean))];

  return (
    <div className="bo-staff-orders">
      <PageTitle title="Quản lý đơn hàng" />
      {!busy && !error && (
        <>
          <div className="bo-staff-order-stats" aria-label="Phân loại danh sách đã tải">
            {queues.map(({ label, states, icon }) => (
              <div key={label} className="bo-staff-stat">
                <ShellIcon name={icon} />
                <span>{label}<strong>{orders.filter((order) => states.some((state) => state === order.state)).length}</strong></span>
              </div>
            ))}
            <img className="bo-staff-chef" src="/images/cozy-backoffice/chef-cat-table.webp" alt="" />
          </div>
          <p className="bo-staff-scope">Số liệu theo danh sách hiện tại.</p>
        </>
      )}
      <Panel title="Danh sách đơn hàng" icon={<ShellIcon name="menu" />} action={
        <div className="bo-staff-order-toolbar">
          <input type="search" aria-label="Tìm mã đơn" placeholder="Tìm mã đơn" value={search} onChange={(event) => { setSearch(event.target.value);setPage(0); }} />
          <select aria-label="Trạng thái" value={status} onChange={(event) => { setStatus(event.target.value);setPage(0); }}>
            <option value="">Tất cả trạng thái</option>
            {availableStates.map((state) => <option key={state} value={state}>{stateNames[state] ?? state}</option>)}
          </select>
          <select aria-label="Nguồn" value={source} onChange={(event) => { setSource(event.target.value);setPage(0); }}>
            <option value="">Tất cả nguồn</option><option value="CUSTOMER">Khách online</option><option value="WALK_IN">Tại quầy</option><option value="TABLE_SERVICE">Phục vụ tại bàn</option>
          </select>
          <input type="date" aria-label="Ngày tạo đơn" value={date} onChange={(event) => { setDate(event.target.value);setPage(0); }} />
          <button className="bo-btn" disabled={busy} onClick={reload}>Làm mới đơn</button>
        </div>
      }>
        <Notice error={error} />
        {busy && <p role="status">Đang tải đơn…</p>}
        {!busy && !error && (filtered.length ? (
          <>
            <GridTable headers={["Mã đơn", "Thời gian", "Sản phẩm", "Ghi chú", "Trạng thái", "Thao tác"]}>
              {filtered.slice(index * pageSize, (index + 1) * pageSize).map((order) => {
                const orderId = str(order.id);
                const lines = Array.isArray(order.lines) ? rows(order.lines) : [];
                const state = str(order.state);
                const table = (order.intakeSource ?? order.intake_source)==="TABLE_SERVICE";
                const tone = ["COMPLETED", "DELIVERED"].includes(state) ? "done" :
                  ["CANCELLED", "EXPIRED", "DELIVERY_FAILED", "DELIVERY_EXCEPTION_PAID"].includes(state) ? "alert" :
                  ["WAITING_PAYMENT", "READY_TO_PREPARE"].includes(state) ? "waiting" : "active";
                return <tr key={orderId}>
                  <td><strong className="bo-staff-order-id" title={orderId}>{orderId.slice(0, 8)}</strong></td>
                  <td><Stamp value={order.created_at} /><small>{table ? "Phục vụ tại bàn" : order.fulfillment==="DELIVERY" ? "Giao hàng" : "Nhận tại quầy"}</small></td>
                  <td>{lines.map((line, n) => <OrderLine key={n} item={line} thumbnail={n < 2} />)}</td>
                  <td>{notes(order, lines).join(" · ") || "—"}</td>
                  <td><span className={`bo-badge bo-status--${tone}`}>{table && state==="COMPLETED" ? "Đã mang" : table && ["READY_TO_PREPARE","IN_PREPARATION","READY_FOR_PICKUP"].includes(state) ? "Chưa mang" : stateNames[state] ?? state}</span><small><Money value={order.totalVnd ?? order.total_vnd} /></small><small>{order.paymentConfirmed===true ? "Đã có biên nhận" : "Chưa có xác nhận thu tiền"}</small></td>
                  <td><Link className="bo-btn" to={`?id=${encodeURIComponent(orderId)}`}>Xem chi tiết</Link></td>
                </tr>;
              })}
            </GridTable>
            <nav className="bo-staff-pager" aria-label="Phân trang đơn">
              <button className="bo-btn" disabled={!index} onClick={() => setPage(index - 1)}>Trang trước</button>
              <span>Trang {index + 1} / {totalPages}</span>
              <button className="bo-btn" disabled={index + 1 >= totalPages} onClick={() => setPage(index + 1)}>Trang sau</button>
            </nav>
          </>
        ) : <Empty>Không có đơn phù hợp.</Empty>)}
      </Panel>
    </div>
  );
}
