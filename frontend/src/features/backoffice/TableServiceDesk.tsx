import { useState } from "react";
import { Link, useSearchParams } from "react-router";
import { isUuid } from "../../shared/lib/uuid";
import { CashPayment } from "./CashPayment";
import { Pos } from "./Pos";
import { list, row, rows, str, type Authority, type Row } from "./api";
import { useData } from "./hooks";
import { Action, Dialog, Empty, Field, Money, Notice, PageTitle, Panel, Stamp } from "./ui";
import "./table-service.css";

const api = "/backoffice/table-service";
const desk = "/backoffice/reservations";
const states: Record<string, string> = {
  AVAILABLE: "Trống", OCCUPIED: "Đang phục vụ", RESERVED: "Có lịch đặt",
  PAYMENT_PENDING: "Chờ thanh toán", PAID: "Đã thu · Chờ trả bàn", INACTIVE: "Ngừng sử dụng",
};
const reservationStates: Record<string, string> = {
  PENDING: "Chờ xác nhận", CONFIRMED: "Đã xác nhận", CHECKED_IN: "Đã nhận bàn",
  COMPLETED: "Hoàn tất", CANCELLED: "Đã hủy", NO_SHOW: "Không đến", DECLINED: "Đã từ chối",
};

export function TableServiceDesk({ authority }: { authority: Authority }) {
  const [params] = useSearchParams();
  const tableId = params.get("table");
  const sessionId = params.get("session");
  if (isUuid(sessionId)) return <SessionDetail key={sessionId} id={sessionId} authority={authority} />;
  if (isUuid(tableId)) return <SelectedTable id={tableId} authority={authority} />;
  return <TableBoard authority={authority} />;
}

function SelectedTable({ id, authority }: { id: string; authority: Authority }) {
  const query = useData(`${api}/tables?tableId=${id}&size=1`,row);
  const table = rows(query.data?.tables ?? [])[0];
  if (table) return <TableAvailability key={id} table={table} authority={authority} />;
  return <><Link to={desk}>← Sơ đồ bàn</Link><Notice error={query.error} />
    {query.isPending ? <p role="status">Đang tải bàn…</p> : !query.error && <Empty>Không tìm thấy bàn.</Empty>}</>;
}

function TableBoard({ authority }: { authority: Authority }) {
  const [filter, setFilter] = useState("");
  const [zone, setZone] = useState("");
  const [search, setSearch] = useState("");
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Row | null>(null);
  const params = new URLSearchParams({page:String(page),size:"50",status:filter,q:search,zone});
  const query = useData(`${api}/tables?${params}`,row);
  const shown = rows(query.data?.tables ?? []);
  return <section className="table-service">
    <PageTitle title="Phục vụ tại bàn" />
    <div className="bo-filters table-filters">
      <label className="bo-field">Trạng thái<select value={filter} onChange={(event) => {setPage(0);setFilter(event.target.value);}}>
        <option value="">Tất cả</option><option value="USED">Đang dùng</option>
        {Object.entries(states).map(([id,label]) => <option key={id} value={id}>{label}</option>)}
      </select></label>
      <label className="bo-field">Tìm bàn<input value={search} maxLength={120} onChange={(event) => {setPage(0);setSearch(event.target.value);}} placeholder="Mã hoặc tên bàn" /></label>
      <label className="bo-field">Khu vực<select value={zone} onChange={(event) => {setPage(0);setZone(event.target.value);}}>
        <option value="">Tất cả khu vực</option>
        {list(query.data?.zones).map((name) => <option key={name}>{name}</option>)}
      </select></label>
      {authority.owner && <button className="bo-btn bo-primary" onClick={() => setEditing({})}>Thêm bàn</button>}
      <button className="bo-btn" onClick={() => void query.refetch()}>Làm mới</button>
    </div>
    <Notice error={query.error} />
    {query.isPending ? <p role="status">Đang tải danh sách bàn…</p> :
      !query.error && (shown.length ? <div className="table-board">
        {shown.map((table) => <article className="table-card" key={str(table.id)}>
          <Link className="table-card-main" to={`${desk}?${table.session_id ? "session="+str(table.session_id) : "table="+str(table.id)}`}>
            <span className="table-status" data-status={str(table.status)}>{states[str(table.status)]}</span>
            <h2><span aria-hidden="true">▤ </span>{str(table.label)}</h2>
            <p>{[table.display_name,table.zone,`${str(table.seats)} chỗ`].filter(Boolean).join(" · ")}</p>
            {table.session_id!=null && <>
              <p>{str(table.guest_count)} khách · {str(table.item_count)} món · <Money value={table.total_vnd} /></p>
              <p>Mở lúc <Stamp value={table.opened_at} /></p>
            </>}
            {table.next_reservation_at!=null && <p>Lịch gần nhất <Stamp value={table.next_reservation_at} /></p>}
          </Link>
          {authority.owner && <button className="bo-btn" onClick={() => setEditing(table)}>Cấu hình {str(table.label)}</button>}
        </article>)}
      </div> : <Empty>Chưa có bàn phù hợp.</Empty>)}
    {(page>0 || query.data?.hasNext===true) && <div className="bo-filters">
      <button className="bo-btn" disabled={page===0} onClick={() => setPage(page-1)}>Trang trước</button>
      <span>Trang {page+1}</span>
      <button className="bo-btn" disabled={query.data?.hasNext!==true} onClick={() => setPage(page+1)}>Trang sau</button>
    </div>}
    {editing && <ConfigureTable table={editing} close={() => setEditing(null)} />}
  </section>;
}

function ConfigureTable({ table, close }: { table: Row; close: () => void }) {
  const [active, setActive] = useState(table.active!==false);
  return <Dialog label={table.id ? `Cấu hình ${str(table.label)}` : "Thêm bàn"} onClose={close}>
    <Action path="/backoffice/table-bookings/tables" method="PUT" label="Lưu bàn" onSuccess={close}
      build={(form) => ({
        id: table.id ?? null, version: table.version ?? "0", active,
        label: str(form.get("label")), displayName: str(form.get("displayName")), zone: str(form.get("zone")),
        seats: Number(form.get("seats")), sortOrder: Number(form.get("sortOrder")),
      })}>
      <Field label="Mã bàn" name="label" defaultValue={str(table.label)} maxLength={12} />
      <Field label="Tên hiển thị" name="displayName" defaultValue={str(table.display_name)} maxLength={80} required={false} />
      <Field label="Khu vực" name="zone" defaultValue={str(table.zone)} maxLength={80} required={false} />
      <label className="bo-field">Sức chứa<input name="seats" type="number" min={1} max={24} defaultValue={Number(table.seats ?? 4)} required /></label>
      <label className="bo-field">Thứ tự<input name="sortOrder" type="number" min={0} max={2147483647} defaultValue={Number(table.sort_order ?? 0)} required /></label>
      <label><input type="checkbox" checked={active} onChange={(event) => setActive(event.target.checked)} /> Đang sử dụng</label>
      {!active && table.active!==false && <label><input type="checkbox" required /> Xác nhận ngừng sử dụng bàn.</label>}
    </Action>
  </Dialog>;
}

// Input is in the store's time zone even if the workstation is configured differently.
function storeInstant(value: FormDataEntryValue | null) {
  return new Date(`${str(value)}:00+07:00`).toISOString();
}

function TableAvailability({ table, authority }: { table: Row; authority: Authority }) {
  const [showBooking, setShowBooking] = useState(false);
  const [session, setSession] = useState("");
  const id = str(table.id);
  const canOperate = !authority.owner && (authority.capabilities.can_accept || authority.capabilities.can_manage_queue);
  const query = useData(`${api}/tables/${id}/reservations`,rows);
  const openPath = `${api}/tables/${id}/open`;
  if (session || table.session_id) return <SessionDetail id={session || str(table.session_id)} authority={authority} />;
  return <section className="table-service">
    <Link to={desk}>← Sơ đồ bàn</Link>
    <PageTitle title={str(table.label)}>{[table.display_name,table.zone,`${str(table.seats)} chỗ`].filter(Boolean).join(" · ")}</PageTitle>
    {canOperate && table.active===true && <Panel title="Khách đến trực tiếp">
      <Action key={str(table.version)} path={openPath} label="Mở bàn" onSuccess={(value) => setSession(str(value.id))}
        build={(form) => ({ expectedVersion: table.version, guestCount: Number(form.get("people")), note: str(form.get("note")) })}>
        <label className="bo-field">Số khách<input name="people" type="number" min={1} max={Number(table.seats)} required /></label>
        <Field label="Ghi chú phục vụ" name="note" maxLength={240} required={false} />
      </Action>
    </Panel>}
    <Panel title="Lịch đặt trước" action={canOperate && table.active===true && <button className="bo-btn" onClick={() => setShowBooking(true)}>Đặt trước</button>}>
      <Notice error={query.error} />
      {query.isPending && <p role="status">Đang tải lịch đặt…</p>}
      {query.data?.length===0 && <Empty>Chưa có lịch đặt.</Empty>}
      {query.data?.map((booking) => <div className="table-batch" key={str(booking.id)}>
        <h3><Stamp value={booking.starts_at} /> · {str(booking.party_size)} khách</h3>
        <p>{reservationStates[str(booking.state)] ?? str(booking.state)}{Boolean(booking.note) && <> · {str(booking.note)}</>}</p>
        {canOperate && (booking.state==="CONFIRMED" || booking.legacy===true && booking.state==="CHECKED_IN") && <>
          <Action key={`open:${str(booking.version)}`} path={openPath} label="Nhận khách và mở bàn" onSuccess={(value) => setSession(str(value.id))}
            build={() => ({ expectedVersion: table.version, guestCount: booking.party_size, reservationVersion: booking.version,
              [booking.legacy===true ? "legacyBookingId" : "reservationId"]: booking.id })} />
          {booking.state==="CONFIRMED" && <div className="table-draft-actions">
            {["cancel","no-show"].filter((action) => booking.legacy!==true || action==="no-show").map((action) =>
              <Action key={`${action}:${str(booking.version)}`}
                path={booking.legacy===true ? `/backoffice/table-bookings/${str(booking.id)}/no_show` : `${api}/reservations/${str(booking.id)}/${action}`}
                label={action==="cancel" ? "Hủy lịch" : "Khách không đến"}
                build={(form) => booking.legacy===true ? { version: booking.version } : { expectedVersion: booking.version, reason: str(form.get("reason")) }}>
                {booking.legacy!==true && <Field label="Lý do" name="reason" maxLength={240} />}
              </Action>)}
          </div>}
        </>}
        {canOperate && booking.legacy===true && booking.state==="CHECKED_IN" &&
          <Action key={`complete:${str(booking.version)}`} path={`/backoffice/table-bookings/${str(booking.id)}/complete`}
            label="Hoàn tất lịch cũ" build={() => ({version:booking.version})}>
            <label><input type="checkbox" required /> Khách đã rời bàn và lịch này chưa liên kết phiên P1.</label>
          </Action>}
        {canOperate && booking.legacy===true && (booking.state==="PENDING" || booking.state==="CONFIRMED") &&
          <div className="table-draft-actions">{(booking.state==="PENDING" ? ["confirm","decline"] : ["decline"]).map((action) =>
            <Action key={`${action}:${str(booking.version)}`} path={`/backoffice/table-bookings/${str(booking.id)}/${action}`}
              label={action==="confirm" ? "Xác nhận lịch cũ" : "Từ chối lịch cũ"} build={() => ({ version: booking.version })} />)}</div>}
      </div>)}
    </Panel>
    {showBooking && <Dialog label={`Đặt trước ${str(table.label)}`} onClose={() => setShowBooking(false)}>
      <Action path={`${api}/tables/${id}/reservations`} label="Xác nhận đặt trước" onSuccess={() => setShowBooking(false)}
        build={(form) => ({
          expectedVersion: table.version, startsAt: storeInstant(form.get("start")), endsAt: storeInstant(form.get("end")),
          partySize: Number(form.get("people")), note: str(form.get("note")),
        })}>
        <Field label="Giờ đến (giờ Việt Nam)" name="start" type="datetime-local" />
        <Field label="Giờ kết thúc dự kiến (giờ Việt Nam)" name="end" type="datetime-local" />
        <label className="bo-field">Số khách<input name="people" type="number" min={1} max={Number(table.seats)} required /></label>
        <Field label="Ghi chú đặt trước" name="note" maxLength={240} required={false} />
      </Action>
    </Dialog>}
  </section>;
}

function SessionDetail({ id, authority }: { id: string; authority: Authority }) {
  const query = useData(`${api}/sessions/${id}`,row);
  const [review, setReview] = useState(false);
  const [editingDraft, setEditingDraft] = useState(false);
  const data = query.data;
  const caps = authority.capabilities;
  const operator = !authority.owner && (caps.can_accept || caps.can_manage_queue || caps.can_cash);
  const canCash = !authority.owner && caps.can_cash;
  const bill = data?.bill ? row(data.bill) : {};
  const draft = data?.draft ? row(data.draft) : {};
  const batches = rows(data?.batches ?? []);
  const settled = batches.every((batch) => ["COMPLETED","CANCELLED","EXPIRED"].includes(str(batch.state)));
  const hasServed = batches.some((batch) => batch.state==="COMPLETED");
  const command = { expectedVersion: data?.version, billId: bill.id };
  const path = `${api}/sessions/${id}`;
  return <section className="table-service">
    <div className="table-session-links"><Link to={desk}>← Sơ đồ bàn</Link><button className="bo-btn" onClick={() => void query.refetch()}>Làm mới phiên</button></div>
    <Notice error={query.error} />
    {query.isPending && <p role="status">Đang tải phiên bàn…</p>}
    {!!data && !query.error && <>
      <PageTitle title={`${str(data.label)} · ${str(data.display_name || data.zone || "Phục vụ tại bàn")}`}>
        <p>{str(data.guest_count)} khách · Mở <Stamp value={data.opened_at} /> · {sessionLabel(str(data.state))}</p>
        {Boolean(data.note) && <p>{str(data.note)}</p>}
      </PageTitle>
      <Pos storeId={authority.storeId} table={{ id, version:str(data.version), draft, batches, canHandover:!authority.owner&&caps.can_handover===true, canEdit: authority.pos && data.state==="OPEN", onDraftEdit: setEditingDraft }} />
      <Panel title="Thanh toán bàn">
        <div className="table-bill">
          <p className="bo-total">{data.state==="OPEN" ? "Tạm tính" : "Tổng hóa đơn"} <Money value={bill.net_vnd ?? bill.total_vnd ?? data.total_vnd} /></p>
          {data.state==="OPEN" && !settled && <p>Hoàn tất giao món trước khi chốt hóa đơn.</p>}
          {data.state==="OPEN" && (draft.id!=null || editingDraft) && <p>Gửi hoặc xóa nháp trước khi chốt hóa đơn.</p>}
          {operator && data.state==="OPEN" && settled && draft.id==null && !editingDraft && hasServed &&
            <Action key={`bill:${str(data.version)}`} path={`${path}/bill`} label="Thanh toán" build={() => command}
              onSuccess={() => setReview(true)} />}
          {operator && data.state==="OPEN" && settled && !hasServed && draft.id==null && !editingDraft &&
            <Action key={`cancel:${str(data.version)}`} path={`${path}/cancel`} label="Hủy phiên chưa phục vụ"
              build={(form) => ({ ...command, reason: str(form.get("reason")) })}>
              <Field label="Lý do hủy phiên" name="reason" maxLength={240} />
            </Action>}
          {data.state==="PAYMENT_PENDING" && <button className="bo-btn bo-primary" onClick={() => setReview(true)}>Xem hóa đơn</button>}
          {bill.receipt_id!=null && <p role="status">Đã thu đủ tiền mặt · Phiếu thu {str(bill.receipt_id)}</p>}
          {!authority.owner && (caps.can_cash || caps.can_handover) && data.state==="PAID" &&
            <Action key={`release:${str(data.version)}`} path={`${path}/release`} label="Trả bàn sau khi khách rời đi" build={() => command}/>}
        </div>
      </Panel>
      {review && bill.id!=null && <Dialog label={`Hóa đơn bàn ${str(data.label)}`} onClose={() => setReview(false)}>
        <div className="table-bill">
          <h2>Hóa đơn bàn {str(data.label)}</h2><p>Mã hóa đơn {str(bill.id)}</p>
          {batches.filter((batch) => batch.state==="COMPLETED").map((batch,index) => <div key={str(batch.id)}>
            <h3>Đợt {index+1}</h3>
            <ul>{rows(batch.lines).map((line,index) => <li key={index}>{str(line.quantity)} × {str(line.product_name)} · {str(line.variant_name)} · <Money value={line.unit_price_vnd} /></li>)}</ul>
          </div>)}
          {data.state!=="PAYMENT_PENDING" && <>
            {str(bill.discount_vnd)!=="0" && bill.discount_vnd!=null && <p>Giảm giá <Money value={bill.discount_vnd}/></p>}
            <p className="bo-total">Đã thu <Money value={bill.net_vnd ?? bill.total_vnd} /></p>
          </>}
          <p>{data.state==="PAYMENT_PENDING" ? "Chờ thu tiền mặt" : "Đã thu tiền mặt"}</p>
        </div>
        {canCash && data.state==="PAYMENT_PENDING" && <CashPayment key={str(data.version)} quotePath={`${path}/cash-quote`} collectPath={`${path}/collect`}
          version={str(data.version)} billId={str(bill.id)} onPaid={()=>setReview(false)}/>}
        {operator && data.state==="PAYMENT_PENDING" && <Action path={`${path}/reopen`} label="Mở lại để gọi thêm"
          build={(form) => ({ ...command, reason: str(form.get("reason")) })} onSuccess={() => setReview(false)}>
          <Field label="Lý do mở lại" name="reason" maxLength={240} />
        </Action>}
      </Dialog>}
    </>}
  </section>;
}

function sessionLabel(state: string) {
  return ({ OPEN:"Đang phục vụ", PAYMENT_PENDING:"Chờ thu tiền", PAID:"Đã thu tiền", CLOSED:"Đã trả bàn", CANCELLED:"Đã hủy" })[state] ?? state;
}
