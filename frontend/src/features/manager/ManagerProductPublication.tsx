import { useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import type { components } from "../../shared/api/generated";
import { ApiError, errorMessage, getJson, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button } from "../../shared/ui/Button";
import { parseManagerProductDetail, type ManagerProductDetail } from "./contracts";
import { managerProductDetailQuery } from "./queries";

type Action = "publish" | "unpublish";
type Review = { action: Action; product: ManagerProductDetail };
const states = { DRAFT: "Bản nháp", PUBLISHED: "Đang bán", UNPUBLISHED: "Tạm ẩn" };
const types = { MADE_TO_ORDER_DRINK: "Đồ uống pha theo đơn (P01)", FINISHED_STOCK_CAKE: "Bánh thành phẩm (P02)", SCHEDULED_CUSTOM_CAKE: "Bánh đặt trước (P03)" };
const target = (action: Action) => action === "publish" ? "PUBLISHED" : "UNPUBLISHED";
const allowed = (action: Action, product: ManagerProductDetail) => action === "unpublish" ? product.status === "PUBLISHED" : product.status === "DRAFT" || product.status === "UNPUBLISHED";
function authorized(session: ReturnType<typeof useSession>) {
  return session.status === "success" && !session.busy && session.identity?.status === "ACTIVE" && session.identity.permissions.includes("CATALOG_MANAGE");
}
function PublicationDialog({ review, reason, onReason, busy, error, onCancel, onConfirm, returnFocus }: {
  review: Review; reason: string; onReason: (value: string) => void; busy: boolean; error: string; onCancel: () => void; onConfirm: () => void; returnFocus: HTMLElement | null;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const previous = returnFocus;
    ref.current?.showModal();
    return () => { if (previous instanceof HTMLElement && previous.isConnected) previous.focus(); };
  }, [returnFocus]);
  useEffect(() => {
    if (!busy) ref.current?.querySelector<HTMLButtonElement>("[data-publication-cancel]")?.focus();
  }, [busy]);
  const publish = review.action === "publish";
  return <dialog ref={ref} className="manager-publication-dialog" aria-labelledby="publication-title" aria-describedby="publication-effect" onCancel={event => { event.preventDefault(); if (!busy) onCancel(); }} onKeyDown={event => {
    if (event.key !== "Tab") return;
    const controls = [...event.currentTarget.querySelectorAll<HTMLElement>("button:not(:disabled), textarea:not(:disabled)")];
    const first = controls[0], last = controls.at(-1);
    if (first && last && (event.shiftKey && document.activeElement === first || !event.shiftKey && document.activeElement === last)) { event.preventDefault(); (event.shiftKey ? last : first).focus(); }
  }}>
    <form noValidate onSubmit={event => { event.preventDefault(); if (!busy) onConfirm(); }}>
      <h3 id="publication-title">{publish ? "Xác nhận công bố sản phẩm" : "Xác nhận tạm ẩn sản phẩm"}</h3>
      <p><strong>{review.product.name}</strong></p>
      <p>{states[review.product.status]} → {states[target(review.action)]} · Phiên bản {review.product.version}</p>
      <p id="publication-effect">{publish ? "Sản phẩm sẽ được cung cấp qua danh mục công khai nếu máy chủ chấp nhận. Công bố không đảm bảo tồn kho, năng lực sản xuất hay việc tiếp nhận đơn." : "Sản phẩm sẽ không còn được cung cấp qua danh mục công khai đang bán. Tạm ẩn không phải xóa sản phẩm hoặc lịch sử."}</p>
      <label>Lý do công bố hoặc tạm ẩn<textarea value={reason} maxLength={500} disabled={busy} onChange={event => onReason(event.target.value)} /></label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions"><Button data-publication-cancel autoFocus variant="secondary" disabled={busy} onClick={onCancel}>Hủy xác nhận</Button><Button type="submit" busy={busy}>{publish ? "Xác nhận công bố" : "Xác nhận tạm ẩn"}</Button></div>
    </form>
  </dialog>;
}
export function ManagerProductPublication({ product, hasUnsavedEdits, onLockChange }: {
  product: ManagerProductDetail; hasUnsavedEdits: boolean; onLockChange: (locked: boolean) => void;
}) {
  const client = useQueryClient();
  const session = useSession();
  const latestContext = useRef({ session, hasUnsavedEdits });
  useEffect(() => { latestContext.current = { session, hasUnsavedEdits }; }, [session, hasUnsavedEdits]);
  const [identity] = useState(session.identity?.id);
  const [epoch] = useState(session.boundary.epoch);
  const live = useRef(true);
  const controller = useRef(new AbortController());
  const operation = useRef(false);
  const [returnFocus, setReturnFocus] = useState<HTMLElement | null>(null);
  const [busy, setBusy] = useState(false);
  const [review, setReview] = useState<Review | null>(null);
  const [reason, setReason] = useState("");
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [unverified, setUnverified] = useState(false);
  const [authFailed, setAuthFailed] = useState(false);
  const [intent, setIntent] = useState<Action | null>(null);
  useEffect(() => { onLockChange(busy || review !== null); }, [busy, review, onLockChange]);
  useEffect(() => {
    live.current = true;
    controller.current = new AbortController();
    return () => { live.current = false; controller.current.abort(); onLockChange(false); };
  }, [onLockChange]);
  useEffect(() => session.boundary.subscribe(() => {
    if (session.boundary.epoch !== epoch) { setReview(null); setReason(""); setIntent(null); setAuthFailed(true); setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại trang trước khi công bố."); }
  }), [epoch, session.boundary]);
  const current = () => live.current && session.boundary.epoch === epoch && latestContext.current.session.identity?.id === identity && authorized(latestContext.current.session);
  const key = managerProductDetailQuery(product.id).queryKey;
  const invalidate = () => {
    void client.invalidateQueries({ queryKey: ["manager", "catalog", "products"] });
    // Never manufacture public availability; public GETs retain their backend filters.
    void client.invalidateQueries({ queryKey: ["catalog"] });
  };
  function adopt(root: ManagerProductDetail) {
    if (!current()) throw new ApiError("http", 401);
    const cached = client.getQueryData<ManagerProductDetail>(key);
    if (cached && (cached.version > root.version || cached.version === root.version && cached.status !== root.status)) throw new ApiError("invalid-data");
    client.setQueryData(key, root);
  }
  async function read() {
    const root = await getJson(`/staff/catalog/products/${encodeURIComponent(product.id)}`, value => {
      const parsed = parseManagerProductDetail(value);
      if (parsed.id !== product.id) throw new ApiError("invalid-data");
      return parsed;
    }, controller.current.signal);
    // Direct GET + guarded adoption prevents late responses entering a different identity's cache.
    adopt(root); return root;
  }
  function sessionError(failure: unknown) {
    if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
      setAuthFailed(true); void client.invalidateQueries({ queryKey: sessionKey, exact: true });
    }
  }
  async function begin(action?: Action) {
    if (operation.current || !current() || authFailed || latestContext.current.hasUnsavedEdits) return;
    if (action) setReturnFocus(document.activeElement instanceof HTMLElement ? document.activeElement : null);
    operation.current = true; setBusy(true); setError(""); setMessage("");
    try {
      const fresh = await read();
      if (!current() || latestContext.current.hasUnsavedEdits) return;
      setUnverified(false);
      if (!action) { setMessage(`Đã đọc lại trạng thái máy chủ: ${states[fresh.status]}. Hãy mở xác nhận mới nếu cần.`); invalidate(); return; }
      setIntent(action);
      if (!allowed(action, fresh)) { setMessage(`Trạng thái máy chủ đã là ${states[fresh.status]}. Không thực hiện chuyển trạng thái cũ; hãy xem lại.`); return; }
      setReview({ action, product: fresh });
    } catch (failure) {
      if (!current()) return;
      setUnverified(true); setError(`Chưa xác minh được trạng thái sản phẩm. ${errorMessage(failure)}`); sessionError(failure);
    } finally { operation.current = false; if (live.current) setBusy(false); }
  }
  async function reconcile(prefix: string) {
    setReview(null); setMessage(""); setUnverified(true);
    try {
      const fresh = await read();
      if (!current()) return;
      setUnverified(false); invalidate();
      setError(`${prefix} Đã đọc lại trạng thái máy chủ: ${states[fresh.status]}, phiên bản ${fresh.version}. Không tự gửi lại; hãy xem lại và xác nhận mới.`);
    } catch (failure) {
      if (!current()) return;
      setUnverified(true); sessionError(failure);
      setError(`${prefix} Chưa xác minh được trạng thái máy chủ. Không gửi lại thao tác; hãy đọc lại trạng thái trước.`);
    }
  }
  async function confirm() {
    if (operation.current || !review || authFailed || !current()) return;
    if (latestContext.current.hasUnsavedEdits) { setError("Lưu hoặc hủy thay đổi đang chỉnh sửa trước khi công bố."); return; }
    const auditReason = reason.trim();
    if (auditReason.length > 500) { setError("Ghi chú tối đa 500 ký tự."); return; }
    const command = review;
    operation.current = true; setBusy(true); setError(""); setMessage("");
    let release: (() => void) | undefined;
    let sent = false;
    try {
      release = await session.boundary.enter(controller.current.signal);
      if (!current()) return;
      const token = await csrf(controller.current.signal);
      if (!current() || latestContext.current.hasUnsavedEdits) return;
      const fresh = await read();
      if (!current() || latestContext.current.hasUnsavedEdits) return;
      if (fresh.version !== command.product.version || fresh.status !== command.product.status || !allowed(command.action, fresh)) {
        setReview(null); setError("Sản phẩm đã thay đổi sau khi mở xác nhận. Đã đọc lại dữ liệu; hãy review và xác nhận mới. Không có lệnh công bố nào được gửi."); return;
      }
      const body: components["schemas"]["CatalogTransition"] = { version: fresh.version, reason: auditReason };
      sent = true;
      const saved = await requestJson(`/staff/catalog/products/${encodeURIComponent(product.id)}/${command.action}`, value => {
        const root = parseManagerProductDetail(value);
        if (root.id !== product.id || root.status !== target(command.action) || root.version !== fresh.version + 1) throw new ApiError("invalid-data");
        return root;
      }, controller.current.signal, { method: "POST", expectedStatus: 200, csrf: token, body });
      if (!current()) return;
      adopt(saved); invalidate(); setReview(null); setIntent(null); setReason(""); setUnverified(false);
      setMessage(command.action === "publish" ? "Máy chủ đã xác nhận công bố sản phẩm." : "Máy chủ đã xác nhận tạm ẩn sản phẩm.");
    } catch (failure) {
      if (!current()) return;
      const status = failure instanceof ApiError ? failure.status : undefined;
      if (!sent && status !== 401 && status !== 403) { setReview(null); setUnverified(true); setError("Chưa gửi lệnh công bố: chưa xác minh được trạng thái sản phẩm mới nhất. Hãy đọc lại trước."); }
      else if (status === 409) await reconcile("Không thể thực hiện chuyển trạng thái: sản phẩm đã thay đổi hoặc chưa đủ điều kiện công bố.");
      else if (!(failure instanceof ApiError) || failure.kind !== "http" || (status ?? 0) >= 500) await reconcile("Chưa xác định được kết quả thao tác vừa gửi. Không thể quy kết trạng thái đọc lại là kết quả của riêng thao tác này.");
      else if (status === 401 || status === 403) { setReview(null); setError(errorMessage(failure)); sessionError(failure); }
      else if (status === 404) { setReview(null); setUnverified(true); setError("Sản phẩm không còn truy cập được. Chưa thể thực hiện công bố hoặc tạm ẩn."); }
      else setError(status === 400 ? "Yêu cầu công bố chưa hợp lệ. Kiểm tra lý do và trạng thái; chưa có xác nhận thành công." : errorMessage(failure));
    } finally { release?.(); operation.current = false; if (live.current) setBusy(false); }
  }
  const disabled = busy || review !== null || hasUnsavedEdits || !authorized(session) || authFailed;
  return <section className="manager-publication" aria-label="Công bố sản phẩm">
    <h3>Công bố sản phẩm</h3>
    <dl className="manager-publication-meta"><div><dt>Trạng thái hiện tại</dt><dd>{unverified ? "Chưa xác minh trạng thái mới nhất" : states[product.status]}</dd></div><div><dt>Loại sản phẩm</dt><dd>{types[product.type]}</dd></div><div><dt>Phiên bản sản phẩm</dt><dd>Phiên bản {product.version}</dd></div></dl>
    <p>Máy chủ kiểm tra danh mục đang hoạt động, biến thể đang hoạt động, tùy chọn hợp lệ và các lựa chọn bắt buộc tương thích.</p>
    <p>{product.type === "FINISHED_STOCK_CAKE" ? "Bánh thành phẩm (P02): công thức không bắt buộc để công bố." : "Đồ uống P01 và bánh đặt trước P03: mỗi biến thể đang hoạt động cần công thức đã công bố."}</p>
    <p>Điều kiện có thể chưa đầy đủ; chỉ máy chủ quyết định khả năng công bố. Công bố không đảm bảo tồn kho, năng lực sản xuất hoặc tiếp nhận đơn.</p>
    {hasUnsavedEdits && <p role="status">Lưu hoặc hủy biểu mẫu đang chỉnh sửa trước khi công bố hoặc tạm ẩn.</p>}
    {intent && !review && <p>Ý định trước: {intent === "publish" ? "Công bố" : "Tạm ẩn"}{reason && ` · Lý do: ${reason}`}</p>}
    {message && <p role="status">{message}</p>}
    {error && !review && <p role="alert">{error}</p>}
    <div className="manager-edit-actions">
      {product.status === "PUBLISHED" ? <Button disabled={disabled || unverified} onClick={() => void begin("unpublish")}>Đọc lại để tạm ẩn</Button> : <Button disabled={disabled || unverified} onClick={() => void begin("publish")}>Đọc lại để công bố</Button>}
      {unverified && <Button variant="secondary" disabled={disabled} onClick={() => void begin()}>Đọc lại trạng thái</Button>}
      {busy && <p role="status">Đang xác minh trạng thái công bố…</p>}
    </div>
    {review && <PublicationDialog returnFocus={returnFocus} review={review} reason={reason} onReason={setReason} busy={busy} error={error} onCancel={() => { setReview(null); setIntent(null); setError(""); }} onConfirm={() => void confirm()} />}
  </section>;
}
