import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useSearchParams } from "react-router";
import type { components } from "../../shared/api/generated";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { PageTitle } from "../../app/PageTitle";
import { Button } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { parseManagerUnit, type ManagerUnit } from "./contracts";
import { managerIngredientUnitsQuery, managerUnitPageQuery, readManagerUnits } from "./queries";

type Input = components["schemas"]["CatalogUnitInput"];
type Scope = { identityId: string | null | undefined; epoch: number };
const dimensions = { MASS: "Khối lượng", VOLUME: "Thể tích", COUNT: "Số lượng" };
function permitted(session: ReturnType<typeof useSession>) {
  return session.status === "success" && !session.busy && session.identity?.status === "ACTIVE" && session.identity.permissions.includes("CATALOG_MANAGE");
}
function UnitCreateForm({ open, scope, readAllowed, onCancel, onCreated }: { open: boolean; scope: Scope; readAllowed: boolean; onCancel: () => void; onCreated: (unit: ManagerUnit, refreshed: boolean) => void }) {
  const session = useSession();
  const latest = useRef({ session, readAllowed });
  useEffect(() => { latest.current = { session, readAllowed }; }, [session, readAllowed]);
  const client = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const reconcileButton = useRef<HTMLButtonElement>(null);
  const live = useRef(true);
  const controller = useRef(new AbortController());
  const flight = useRef(false);
  const reviewedEpoch = useRef(scope.epoch);
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [dimension, setDimension] = useState("");
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [stale, setStale] = useState(false);
  const [error, setError] = useState("");
  const [message, setMessage] = useState("");
  const [attempt, setAttempt] = useState<Input | null>(null);
  useEffect(() => {
    live.current = true; controller.current = new AbortController();
    return () => { live.current = false; controller.current.abort(); };
  }, []);
  useEffect(() => { if (open && !busy) { if (attempt) reconcileButton.current?.focus(); else input.current?.focus(); } }, [open, attempt, busy]);
  useEffect(() => session.boundary.subscribe(() => {
    if (session.boundary.epoch !== scope.epoch) { setStale(true); setError("Phiên đăng nhập đã thay đổi. Tải lại trang trước khi tạo đơn vị."); }
  }), [scope.epoch, session.boundary]);
  useEffect(() => {
    if (!busy && permitted(session) && scope.epoch === session.boundary.epoch && reviewedEpoch.current !== scope.epoch) {
      reviewedEpoch.current = scope.epoch; setStale(false);
    }
  }, [busy, scope.epoch, session]);
  const current = () => live.current && session.boundary.epoch === scope.epoch && latest.current.session.identity?.id === scope.identityId && latest.current.readAllowed && permitted(latest.current.session);
  function authFailure(failure: unknown) {
    if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
      setStale(true); void client.invalidateQueries({ queryKey: sessionKey, exact: true });
    }
  }
  async function reconcile(body: Input) {
    try {
      const units = await readManagerUnits(controller.current.signal);
      if (!current()) return;
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "units"], refetchType: "none" });
      if (!current()) return;
      // Only the complete authoritative read is eligible for this session's selector cache.
      client.setQueryData(managerIngredientUnitsQuery(scope).queryKey, units);
      void client.refetchQueries({ queryKey: ["manager", "catalog", "units"], type: "active" }, { throwOnError: true }).catch(() => { /* List shows its own read error; never repeat POST. */ });
      const exact = units.find(unit => unit.code === body.code && unit.name === body.name && unit.dimension === body.dimension);
      const sameCode = units.find(unit => unit.code === body.code);
      setMessage(exact
        ? `Đã xác nhận đơn vị ${exact.code} tồn tại đúng tên và loại đo lường (UUID ${exact.id}). Không thể xác định nguồn tạo hay audit của thao tác chưa rõ kết quả. Không gửi lại POST.`
        : sameCode
          ? `Mã ${body.code} đã tồn tại với định nghĩa khác. Không suy ra thao tác vừa gửi thành công; không đổi mã hoặc gửi lại tự động.`
          : `Đã đọc đủ ${units.length} đơn vị nhưng chưa tìm thấy đúng mã, tên và loại đo lường. Chưa thể kết luận thao tác chưa thực hiện. Không gửi lại POST.`);
      setError("");
    } catch (failure) {
      if (!current()) return;
      authFailure(failure);
      setError("Kết quả tạo chưa xác định. Chưa thể đối chiếu đầy đủ mọi trang đơn vị đo; giữ bản nhập và không gửi lại POST.");
    }
  }
  async function submit() {
    if (flight.current || attempt || stale || !current()) return;
    const body = { code: code.trim(), name: name.trim(), dimension, reason: reason.trim() };
    if (!/^[A-Z][A-Z0-9_]*$/.test(body.code) || body.code.length > 24) { setError("Mã đơn vị phải bắt đầu bằng chữ in hoa, chỉ dùng A–Z, số, dấu gạch dưới và tối đa 24 ký tự."); return; }
    if (!body.name || body.name.length > 80) { setError("Tên đơn vị không được trống và tối đa 80 ký tự."); return; }
    if (!Object.hasOwn(dimensions, body.dimension)) { setError("Vui lòng chọn loại đo lường: Khối lượng, Thể tích hoặc Số lượng."); return; }
    if (body.reason.length > 500) { setError("Ghi chú tạo tối đa 500 ký tự."); return; }
    const payload: Input = { ...body, dimension: body.dimension as Input["dimension"] };
    flight.current = true; setBusy(true); setError(""); setMessage("");
    let release: (() => void) | undefined;
    let sent = false;
    try {
      release = await session.boundary.enter(controller.current.signal);
      if (!current()) return;
      const token = await csrf(controller.current.signal);
      if (!current()) return;
      sent = true; setAttempt(payload);
      const saved = await requestJson("/staff/catalog/measurement-units", value => {
        const unit = parseManagerUnit(value);
        if (unit.code !== payload.code || unit.name !== payload.name || unit.dimension !== payload.dimension || unit.version !== 0) throw new ApiError("invalid-data");
        return unit;
      }, controller.current.signal, { method: "POST", expectedStatus: 201, csrf: token, body: payload });
      if (!current()) return;
      let refreshed = true;
      try { await client.invalidateQueries({ queryKey: ["manager", "catalog", "units"] }, { throwOnError: true }); }
      catch { refreshed = false; }
      if (!current()) return;
      setAttempt(null);
      setCode(""); setName(""); setDimension(""); setReason("");
      onCreated(saved, refreshed);
    } catch (failure) {
      if (!current()) return;
      authFailure(failure);
      const uncertain = !(failure instanceof ApiError) || failure.kind !== "http" || (failure.status ?? 0) >= 500;
      if (!sent || !uncertain) setAttempt(null);
      if (sent && uncertain) {
        setAttempt(payload); setError("Kết quả tạo chưa xác định. Đang đối chiếu đầy đủ danh sách; không gửi lại POST.");
        await reconcile(payload);
      } else if (failure instanceof ApiError && failure.status === 409) setError("Mã đơn vị đã tồn tại hoặc có xung đột. Giữ bản nhập để kiểm tra, không tự đổi mã hay gửi lại.");
      else setError(failure instanceof ApiError && failure.status === 400 ? "Thông tin đơn vị chưa hợp lệ. Kiểm tra mã, tên, loại đo lường và lý do." : sent ? errorMessage(failure) : `Chưa gửi lệnh tạo. ${errorMessage(failure)}`);
    } finally { release?.(); flight.current = false; if (live.current) setBusy(false); }
  }
  async function checkAgain() {
    if (!attempt || flight.current || !current() || stale) return;
    flight.current = true; setBusy(true); setMessage("");
    try { await reconcile(attempt); } finally { flight.current = false; if (live.current) setBusy(false); }
  }
  return <div hidden={!open}>
    <form className="manager-category-form manager-unit-form" aria-label="Tạo đơn vị đo" noValidate onSubmit={event => { event.preventDefault(); void submit(); }} onKeyDown={event => { if (event.key === "Escape" && !busy) { event.preventDefault(); onCancel(); } }}>
      <h3>Tạo đơn vị đo</h3>
      <p>Định nghĩa chuẩn chỉ tạo mới; không sửa, xóa hoặc quy đổi đơn vị tự động.</p>
      <fieldset disabled={busy || !!attempt || stale || !permitted(session) || !readAllowed}>
        <label>Mã đơn vị<input ref={input} value={code} maxLength={24} autoCapitalize="characters" autoComplete="off" onChange={event => setCode(event.target.value)} required /></label>
        <label>Tên đơn vị<input value={name} maxLength={80} onChange={event => setName(event.target.value)} required /></label>
        <label>Loại đo lường<select value={dimension} onChange={event => setDimension(event.target.value)} required><option value="">Chọn loại đo lường</option>{Object.entries(dimensions).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
        <label>Lý do tạo<textarea value={reason} maxLength={500} onChange={event => setReason(event.target.value)} /></label>
      </fieldset>
      {error && <p role="alert">{error}</p>}
      {message && <p role="status">{message}</p>}
      {attempt && <p>Bản nhập chưa xác định kết quả được giữ nguyên, kể cả khi đóng rồi mở lại biểu mẫu. Đối chiếu GET không xác nhận nguồn tạo hoặc audit.</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy} disabled={!!attempt || stale || !permitted(session) || !readAllowed}>Lưu đơn vị đo</Button>
        {attempt && <Button ref={reconcileButton} variant="secondary" busy={busy} disabled={stale || !readAllowed} onClick={() => void checkAgain()}>Đối chiếu lại danh sách</Button>}
        <Button variant="quiet" disabled={busy} onClick={onCancel}>Hủy</Button>
      </div>
    </form>
  </div>;
}
function UnitWorkspace() {
  const session = useSession();
  const scope: Scope = { identityId: session.identity?.id, epoch: session.boundary.epoch };
  const [params, setParams] = useSearchParams();
  const text = params.get("page") ?? "0", parsed = Number(text);
  const page = /^\d+$/.test(text) && Number.isSafeInteger(parsed) && parsed >= 0 && parsed * 20 <= 2147483647 ? parsed : 0;
  const base = managerUnitPageQuery(page, 20, scope);
  const query = useQuery({ ...base, enabled: permitted(session) });
  const client = useQueryClient();
  const denied = query.error instanceof ApiError && (query.error.status === 401 || query.error.status === 403);
  useEffect(() => { if (denied) void client.invalidateQueries({ queryKey: sessionKey, exact: true }); }, [client, denied]);
  const [open, setOpen] = useState(false);
  const [notice, setNotice] = useState("");
  const createButton = useRef<HTMLButtonElement>(null);
  const close = () => { setOpen(false); queueMicrotask(() => createButton.current?.focus()); };
  const data = query.data;
  return <section className="manager-units">
    <PageTitle title="Đơn vị đo lường · Quản lý" />
    <header className="manager-products__header"><div><p className="manager-shell__eyebrow">Định nghĩa chuẩn</p><h2>Đơn vị đo lường</h2><p>Đơn vị chuẩn liên kết với nguyên liệu bằng UUID. Đây không phải số lượng tồn kho hoặc hệ số quy đổi.</p></div><Button ref={createButton} disabled={open || !permitted(session) || denied} onClick={() => { setOpen(true); setNotice(""); }}>Tạo đơn vị đo</Button></header>
    {notice && <p role="status">{notice}</p>}
    <UnitCreateForm open={open} scope={scope} readAllowed={!denied} onCancel={close} onCreated={(unit, refreshed) => { close(); setNotice(`Máy chủ xác nhận đã tạo đơn vị ${unit.code}.${refreshed ? " Đã làm mới danh sách đơn vị." : " Chưa làm mới được danh sách; hãy tải lại."}`); }} />
    {query.isPending ? <Skeleton label="Đang tải đơn vị đo lường" /> : query.isError && !data ? <ErrorState onRetry={() => void query.refetch()}>Chưa tải được đơn vị đo lường. {errorMessage(query.error)}</ErrorState> : data && <>
      {query.isError && <ErrorState onRetry={() => void query.refetch()}>Chưa cập nhật được danh sách. Dữ liệu dưới đây là lần đọc trước.</ErrorState>}
      <p className="manager-products__count">Tổng số đơn vị: {data.totalElements}</p>
      {data.items.length === 0 ? <EmptyState title={data.totalElements ? "Trang này không có đơn vị" : "Chưa có đơn vị đo lường"}>Chỉ các định nghĩa do máy chủ trả về mới được hiển thị.</EmptyState> : <table className="manager-unit-table" role="table"><caption>Danh sách đơn vị chuẩn</caption><thead><tr><th scope="col">Mã đơn vị</th><th scope="col">Tên đơn vị</th><th scope="col">Loại đo lường</th><th scope="col">Phiên bản</th></tr></thead><tbody>{data.items.map(unit => <tr key={unit.id}>{[unit.code, unit.name, dimensions[unit.dimension], unit.version].map((value, index) => <td key={index}><span className="manager-unit-cell-label" aria-hidden="true">{["Mã đơn vị", "Tên đơn vị", "Loại đo lường", "Phiên bản"][index]}</span>{value}</td>)}</tr>)}</tbody></table>}
      <nav className="manager-pagination" aria-label="Phân trang đơn vị đo"><Button variant="quiet" disabled={page === 0 || query.isFetching} onClick={() => setParams({ page: String(page - 1) })}>Trước</Button><span>Trang {page + 1} / {Math.max(data.totalPages, 1)}</span><Button variant="quiet" disabled={page + 1 >= data.totalPages || query.isFetching || (page + 1) * 20 > 2147483647} onClick={() => setParams({ page: String(page + 1) })}>Sau</Button></nav>
    </>}
  </section>;
}
export function ManagerMeasurementUnitsPage() {
  const session = useSession();
  return <UnitWorkspace key={session.identity?.id ?? "anonymous"} />;
}
