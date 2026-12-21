import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useParams } from "react-router";
import type { components } from "../../shared/api/generated";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { isUuid } from "../../shared/lib/uuid";
import { formatVnd } from "../../shared/lib/vnd";
import { Button, ButtonLink } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { PageTitle } from "../../app/PageTitle";
import { managerProductDetailQuery } from "./queries";
import { parseManagerProductDetail, type ManagerProductDetail } from "./contracts";

type Schemas = components["schemas"];
type Group = Schemas["CatalogGroupView"];
type Value = Schemas["CatalogValueView"];
type Pair = Schemas["CatalogExcludedPair"];
type Edit = { kind: "group"; group?: Group } | { kind: "value"; group: Group; value?: Value } | { kind: "exclusions" };
type Command = { path: string; method: "POST" | "PUT"; body: object; title: string; pairLabels?: string[] };
const modes = { SINGLE_CHOICE: "Chọn một", MULTI_CHOICE: "Chọn nhiều", TEXT: "Nhập nội dung" };
function permitted(session: ReturnType<typeof useSession>) {
  return session.status === "success" && !session.busy && session.identity?.status === "ACTIVE" && session.identity.permissions.includes("CATALOG_MANAGE");
}
function numberField(data: FormData, name: string, min: number, max: number) {
  const text = String(data.get(name) ?? "").trim();
  const value = Number(text);
  if (!/^\d+$/.test(text) || !Number.isSafeInteger(value) || value < min || value > max) throw new Error("Giới hạn số lượng hoặc thứ tự chưa hợp lệ.");
  return value;
}
function moneyField(data: FormData, name: string) {
  const text = String(data.get(name) ?? "").trim();
  if (!/^(0|[1-9][0-9]{0,18})$/.test(text) || BigInt(text) > 9223372036854775807n) throw new Error("Phụ phí phải là chuỗi số nguyên VND từ 0 đến 9223372036854775807.");
  return text;
}
function named(data: FormData, field: string, max: number) {
  const text = String(data.get(field) ?? "").trim();
  if ((!text && field !== "reason") || text.length > max) throw new Error(field === "reason" ? "Ghi chú tối đa 500 ký tự." : "Tên là bắt buộc, tối đa 120 ký tự.");
  return text;
}
function Confirmation({ command, busy, onCancel, onConfirm }: { command: Command; busy: boolean; onCancel: () => void; onConfirm: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const previous = document.activeElement;
    dialog.current?.showModal();
    return () => { if (previous instanceof HTMLElement && previous.isConnected) previous.focus(); };
  }, []);
  return <dialog ref={dialog} className="manager-options-dialog" aria-labelledby="options-confirm-title" aria-describedby="options-confirm-description" onKeyDown={event => {
    if (event.key !== "Tab") return;
    const buttons = [...event.currentTarget.querySelectorAll<HTMLButtonElement>("button:not(:disabled)")];
    const first = buttons[0], last = buttons.at(-1);
    if (first && last && (event.shiftKey && document.activeElement === first || !event.shiftKey && document.activeElement === last)) {
      event.preventDefault(); (event.shiftKey ? last : first).focus();
    }
  }} onCancel={event => { event.preventDefault(); if (!busy) onCancel(); }}>
    <h3 id="options-confirm-title">Xác nhận thay đổi tùy chọn</h3>
    <p id="options-confirm-description">{command.title}. Thay đổi có thể ảnh hưởng đến tùy chọn đang bán.</p>
    {command.pairLabels && command.pairLabels.length > 0 && <ul>{command.pairLabels.map(label => <li key={label}>{label}</li>)}</ul>}
    <dl className="manager-options-review">{Object.entries(command.body).filter(([key]) => key !== "pairs").map(([key, value]) => <div key={key}><dt>{{ name: "Tên", version: "Phiên bản sản phẩm", reason: "Lý do", active: "Hoạt động", sortOrder: "Thứ tự", mode: "Kiểu nhóm", minSelections: "Tối thiểu", maxSelections: "Tối đa", maxTextLength: "Độ dài nội dung", textSurchargeVnd: "Phụ phí nội dung (VND)", surchargeVnd: "Phụ phí (VND)", maxQuantity: "Số lượng mỗi giá trị tối đa" }[key] ?? key}</dt><dd>{key === "mode" ? modes[value as Group["mode"]] : typeof value === "boolean" ? value ? "Có" : "Không" : value === null ? "Không áp dụng" : String(value)}</dd></div>)}</dl>
    <div className="manager-edit-actions">
      <Button autoFocus variant="secondary" disabled={busy} onClick={onCancel}>Quay lại biểu mẫu</Button>
      <Button busy={busy} onClick={onConfirm}>Xác nhận lưu</Button>
    </div>
  </dialog>;
}
function OptionEditor({ product, variantId, edit, onCancel, onSaved }: { product: ManagerProductDetail; variantId: string; edit: Edit; onCancel: () => void; onSaved: () => void }) {
  const client = useQueryClient();
  const session = useSession();
  const currentSession = useRef(session);
  useEffect(() => { currentSession.current = session; }, [session]);
  const [epoch] = useState(session.boundary.epoch);
  const [owner] = useState(session.identity?.id);
  const live = useRef(true);
  const inFlight = useRef(false);
  useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  const [busy, setBusy] = useState(false);
  const [blocked, setBlocked] = useState(false);
  const [error, setError] = useState("");
  const [proposal, setProposal] = useState<Command | null>(null);
  const [mode, setMode] = useState<Group["mode"]>(edit.kind === "group" ? edit.group?.mode ?? "SINGLE_CHOICE" : "SINGLE_CHOICE");
  const variant = product.variants.find(v => v.id === variantId)!;
  const [pairs, setPairs] = useState<Pair[]>(variant.exclusions);
  const [first, setFirst] = useState("");
  const [second, setSecond] = useState("");
  const values = variant.groups.flatMap(g => g.values.map(v => ({ ...v, label: `${g.name} / ${v.name}${v.active ? "" : " (tạm tắt)"}` })));
  const base = `/staff/catalog/variants/${encodeURIComponent(variantId)}`;
  const title = edit.kind === "exclusions" ? "Thay thế quy tắc loại trừ" : edit.kind === "group" ? edit.group ? "Chỉnh sửa nhóm" : "Thêm nhóm tùy chọn" : edit.value ? "Chỉnh sửa giá trị" : "Thêm giá trị";
  const sameSession = () => live.current && permitted(currentSession.current) && currentSession.current.identity?.id === owner && session.boundary.epoch === epoch;
  useEffect(() => session.boundary.subscribe(hard => {
    if (hard && session.boundary.epoch !== epoch) { setBlocked(true); setProposal(null); setError("Phiên đăng nhập đã thay đổi. Hủy và tải lại dữ liệu."); }
  }), [epoch, session.boundary]);
  function prepare(form: HTMLFormElement) {
    try {
      const data = new FormData(form);
      const common = { version: product.version, reason: named(data, "reason", 500) };
      let command: Command;
      if (edit.kind === "exclusions") {
        const ids = new Set(values.map(v => v.id));
        if (pairs.length > 200 || pairs.some(p => p.firstValueId === p.secondValueId || !ids.has(p.firstValueId) || !ids.has(p.secondValueId))) throw new Error("Cặp loại trừ phải gồm hai giá trị khác nhau thuộc biến thể này, tối đa 200 cặp.");
        command = { path: `${base}/option-exclusions`, method: "PUT", body: { ...common, pairs }, pairLabels: pairs.map(p => `${values.find(v => v.id === p.firstValueId)?.label} ↔ ${values.find(v => v.id === p.secondValueId)?.label}`), title: pairs.length ? `Thay thế toàn bộ bằng ${pairs.length} cặp loại trừ` : "Xóa toàn bộ cặp loại trừ đã lưu" };
      } else {
        const body = { ...common, name: named(data, "name", 120), active: data.get("active") === "on", sortOrder: numberField(data, "sortOrder", 0, 10000) };
        if (edit.kind === "group") {
          const min = numberField(data, "minSelections", 0, 20), max = numberField(data, "maxSelections", 1, 20);
          if (min > max || (mode !== "MULTI_CHOICE" && max !== 1)) throw new Error("Số lượng tối thiểu không vượt tối đa. Nhóm chọn một/nhập nội dung có tối đa 1.");
          if (mode === "TEXT" && (product.type !== "SCHEDULED_CUSTOM_CAKE" || (edit.group?.values.length ?? 0) > 0)) throw new Error("Nhập nội dung chỉ dành cho bánh đặt trước và nhóm không có giá trị.");
          const groupBody: Schemas["CatalogGroupInput"] = { ...body, mode, minSelections: min, maxSelections: max, maxTextLength: mode === "TEXT" ? numberField(data, "maxTextLength", 1, 200) : null, textSurchargeVnd: mode === "TEXT" ? moneyField(data, "textSurchargeVnd") : "0" };
          command = { path: `${base}/option-groups${edit.group ? `/${edit.group.id}` : ""}`, method: edit.group ? "PUT" : "POST", body: groupBody, title: `${title}: ${body.name}` };
        } else {
          const maxQuantity = numberField(data, "maxQuantity", 1, 20);
          if (edit.group.mode === "TEXT" || (edit.group.mode === "SINGLE_CHOICE" && maxQuantity !== 1)) throw new Error("Nhóm chọn một yêu cầu số lượng tối đa 1; nhóm nhập nội dung không có giá trị.");
          const valueBody: Schemas["CatalogValueInput"] = { ...body, surchargeVnd: moneyField(data, "surchargeVnd"), maxQuantity };
          command = { path: `${base}/option-groups/${edit.group.id}/values${edit.value ? `/${edit.value.id}` : ""}`, method: edit.value ? "PUT" : "POST", body: valueBody, title: `${title}: ${body.name}` };
        }
      }
      if (!sameSession()) throw new Error("Chưa xác nhận được quyền quản lý hiện tại. Hủy và tải lại dữ liệu.");
      setError(""); setProposal(command);
    } catch (failure) { setError(failure instanceof Error ? failure.message : "Thông tin chưa hợp lệ."); }
  }
  async function save() {
    if (!proposal || inFlight.current || blocked || !sameSession()) return;
    const latest = client.getQueryData<ManagerProductDetail>(managerProductDetailQuery(product.id).queryKey);
    if (latest && latest.version !== product.version) { setBlocked(true); setProposal(null); setError("Sản phẩm đã thay đổi. Hủy và tải lại trước khi chỉnh sửa."); return; }
    inFlight.current = true; setBusy(true); setError("");
    let release: (() => void) | undefined;
    const signal = new AbortController().signal;
    try {
      release = await session.boundary.enter(signal);
      if (!sameSession()) throw new ApiError("http", 401);
      const token = await csrf(signal);
      if (!sameSession()) throw new ApiError("http", 401);
      const saved = await requestJson(proposal.path, value => {
        const root = parseManagerProductDetail(value);
        if (root.id !== product.id || root.version !== product.version + 1 || !root.variants.some(v => v.id === variantId)) throw new ApiError("invalid-data");
        return root;
      }, signal, { method: proposal.method, body: proposal.body, expectedStatus: proposal.method === "POST" ? 201 : 200, csrf: token });
      if (!sameSession()) return;
      client.setQueryData(managerProductDetailQuery(product.id).queryKey, saved);
      // Public detail/options and list metadata can be stale after any child change.
      void client.invalidateQueries({ queryKey: ["manager", "catalog", "products"] });
      void client.invalidateQueries({ queryKey: ["catalog"] });
      onSaved();
    } catch (failure) {
      if (!sameSession()) return;
      setProposal(null);
      const status = failure instanceof ApiError ? failure.status : undefined;
      const uncertain = !(failure instanceof ApiError) || failure.kind !== "http" || (status ?? 0) >= 500;
      setBlocked(uncertain || status === 401 || status === 403 || status === 404 || status === 409);
      setError(uncertain ? "Chưa xác định kết quả lưu. Không gửi lại. Hủy biểu mẫu và tải lại sản phẩm để kiểm tra trên máy chủ." : status === 400 ? "Thông tin tùy chọn chưa hợp lệ. Kiểm tra giới hạn, phụ phí và cấu hình nhóm." : status === 409 ? "Dữ liệu đã thay đổi hoặc cấu hình chưa đủ điều kiện nghiệp vụ. Hủy và tải lại; không tự gửi lại." : errorMessage(failure));
      if (status === 401 || status === 403) void client.invalidateQueries({ queryKey: sessionKey, exact: true });
      // Mark stale without triggering reads/writes from a different session.
      if (uncertain || status === 409) void client.invalidateQueries({ queryKey: managerProductDetailQuery(product.id).queryKey, exact: true, refetchType: "none" });
    } finally {
      release?.(); inFlight.current = false;
      if (live.current) setBusy(false);
    }
  }
  const model = edit.kind === "group" ? edit.group : edit.kind === "value" ? edit.value : undefined;
  return <>
    <form aria-label={title} className="manager-product-edit manager-options-form" noValidate onSubmit={event => { event.preventDefault(); if (!blocked && !busy) prepare(event.currentTarget); }}>
      <h3>{title}</h3>
      <p>Phiên bản sản phẩm: {product.version}. Lý do sẽ được lưu trong nhật ký.</p>
      <fieldset disabled={busy || blocked || !permitted(session)}>
        {edit.kind !== "exclusions" ? <>
          <label>Tên<input name="name" defaultValue={model?.name ?? ""} maxLength={120} required /></label>
          {edit.kind === "group" ? <>
            <label>Kiểu nhóm<select value={mode} onChange={e => setMode(e.target.value as Group["mode"])}>
              {Object.entries(modes).filter(([key]) => key !== "TEXT" || product.type === "SCHEDULED_CUSTOM_CAKE").map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select></label>
            <label>Số lượng tối thiểu<input name="minSelections" inputMode="numeric" defaultValue={edit.group?.minSelections ?? 0} /></label>
            <label>Số lượng tối đa<input name="maxSelections" inputMode="numeric" defaultValue={edit.group?.maxSelections ?? 1} /></label>
            <p>Số lượng là tổng số đơn vị được chọn. Chọn một và nhập nội dung: tối đa 1.</p>
            {mode === "TEXT" && <>
              <label>Độ dài nội dung tối đa<input name="maxTextLength" inputMode="numeric" defaultValue={edit.group?.maxTextLength ?? ""} /></label>
              <label>Phụ phí nội dung (VND)<input name="textSurchargeVnd" inputMode="numeric" defaultValue={edit.group?.textSurchargeVnd ?? "0"} /></label>
            </>}
          </> : <>
            <label>Phụ phí (VND)<input name="surchargeVnd" inputMode="numeric" defaultValue={edit.value?.surchargeVnd ?? "0"} /></label>
            <label>Số lượng mỗi giá trị tối đa<input name="maxQuantity" inputMode="numeric" defaultValue={edit.value?.maxQuantity ?? 1} /></label>
          </>}
          <label>Thứ tự hiển thị<input name="sortOrder" inputMode="numeric" defaultValue={model?.sortOrder ?? 0} /></label>
          <label className="manager-options-check"><input name="active" type="checkbox" defaultChecked={model?.active ?? true} />Hoạt động</label>
        </> : <>
          <p>Danh sách thay thế toàn bộ quy tắc hiện tại. Bỏ hết các cặp sẽ xóa toàn bộ quy tắc sau khi xác nhận.</p>
          <label>Giá trị thứ nhất<select value={first} onChange={e => setFirst(e.target.value)}><option value="">Chọn giá trị</option>{values.map(v => <option key={v.id} value={v.id}>{v.label}</option>)}</select></label>
          <label>Giá trị thứ hai<select value={second} onChange={e => setSecond(e.target.value)}><option value="">Chọn giá trị</option>{values.map(v => <option key={v.id} value={v.id}>{v.label}</option>)}</select></label>
          <Button variant="secondary" disabled={pairs.length >= 200} onClick={() => {
            if (!first || !second || first === second) { setError("Chọn hai giá trị khác nhau thuộc biến thể."); return; }
            if (pairs.some(p => [p.firstValueId, p.secondValueId].sort().join() === [first, second].sort().join())) { setError("Cặp loại trừ đã có, kể cả khi đảo thứ tự."); return; }
            setPairs([...pairs, { firstValueId: first, secondValueId: second }]); setError("");
          }}>Thêm cặp</Button>
          <ul className="manager-options-pairs">{pairs.map((p, index) => <li key={`${p.firstValueId}:${p.secondValueId}`}>
            <span>{values.find(v => v.id === p.firstValueId)?.label} ↔ {values.find(v => v.id === p.secondValueId)?.label}</span>
            <Button variant="quiet" aria-label={`Bỏ cặp ${index + 1}`} onClick={() => setPairs(pairs.filter((_, i) => i !== index))}>Bỏ cặp</Button>
          </li>)}</ul>
          {pairs.length === 0 && <p>Không có cặp loại trừ trong bản chỉnh sửa.</p>}
        </>}
        <label>Lý do thay đổi<textarea name="reason" maxLength={500} /></label>
      </fieldset>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions"><Button type="submit" disabled={blocked || !permitted(session)} busy={busy}>Kiểm tra thay đổi</Button><Button variant="secondary" disabled={busy} onClick={onCancel}>Hủy biểu mẫu</Button></div>
    </form>
    {proposal && <Confirmation command={proposal} busy={busy} onCancel={() => setProposal(null)} onConfirm={() => void save()} />}
  </>;
}
function OptionsContent({ product, variantId }: { product: ManagerProductDetail; variantId: string }) {
  const client = useQueryClient();
  const query = managerProductDetailQuery(product.id);
  const [edit, setEdit] = useState<Edit | null>(null);
  const [snapshot, setSnapshot] = useState(product);
  const [search, setSearch] = useState("");
  const [notice, setNotice] = useState("");
  const [reloading, setReloading] = useState(false);
  const [needsRead, setNeedsRead] = useState(false);
  const variant = product.variants.find(v => v.id === variantId);
  if (!variant) return <EmptyState title="Biến thể không thuộc sản phẩm">Trở lại sản phẩm và chọn biến thể hiện tại.</EmptyState>;
  const begin = (next: Edit) => { setSnapshot(product); setEdit(next); setNotice(""); };
  const groups = variant.groups.filter(g => `${g.name} ${g.values.map(v => v.name).join(" ")}`.toLocaleLowerCase("vi").includes(search.toLocaleLowerCase("vi")));
  return <section className="manager-options">
    <PageTitle title={`Tùy chọn ${variant.name} · Quản lý`} />
    <header className="manager-detail-header"><div><p className="manager-shell__eyebrow">Cấu hình biến thể · {variant.sku}</p><h2>Tùy chọn: {variant.name}</h2><p>{product.name} · Phiên bản sản phẩm {product.version}</p></div><ButtonLink variant="secondary" to={`/manager/products/${product.id}`}>← Về sản phẩm</ButtonLink></header>
    {notice && <p role="status">{notice}</p>}
    {edit ? <OptionEditor product={snapshot} variantId={variantId} edit={edit} onCancel={() => { setEdit(null); setNeedsRead(true); }} onSaved={() => { setEdit(null); setNeedsRead(false); setNotice("Đã lưu tùy chọn."); }} /> : <>
      <div className="manager-edit-actions"><Button disabled={needsRead || reloading || variant.groups.length >= 10} onClick={() => begin({ kind: "group" })}>Thêm nhóm tùy chọn</Button><Button disabled={needsRead || reloading} variant="secondary" onClick={() => begin({ kind: "exclusions" })}>Sửa quy tắc loại trừ ({variant.exclusions.length})</Button><Button variant="secondary" busy={reloading} onClick={() => { setReloading(true); setNotice(""); void client.fetchQuery({ ...query, staleTime: 0 }).then(() => setNeedsRead(false)).catch(() => { setNeedsRead(true); setNotice("Chưa tải lại được dữ liệu. Thao tác ghi tiếp tục bị khóa."); }).finally(() => setReloading(false)); }}>Tải lại sản phẩm</Button></div>
      {needsRead && <p role="alert">Hãy tải lại sản phẩm trước khi mở biểu mẫu mới. Không tự gửi lại thao tác cũ.</p>}
      <label className="manager-options-search">Tìm nhóm hoặc giá trị<input type="search" value={search} onChange={e => setSearch(e.target.value)} /></label>
      {groups.length === 0 && <EmptyState title={variant.groups.length ? "Không có tùy chọn phù hợp" : "Chưa có nhóm tùy chọn"}>Thêm nhóm rồi thêm giá trị; nhóm nhập nội dung không có danh sách giá trị.</EmptyState>}
      {groups.map(group => <article className="manager-variant-card" key={group.id}>
        <header><div><h3>{group.name}</h3><p>{modes[group.mode]} · {group.active ? "Đang hoạt động" : "Tạm tắt"} · Thứ tự {group.sortOrder}</p></div><Button variant="secondary" disabled={needsRead || reloading} onClick={() => begin({ kind: "group", group })} aria-label={`Sửa nhóm ${group.name}`}>Sửa nhóm</Button></header>
        <p>{group.minSelections}–{group.maxSelections} đơn vị{group.mode === "TEXT" ? ` · Tối đa ${group.maxTextLength} ký tự · +${formatVnd(group.textSurchargeVnd)}` : ""}</p>
        {group.mode !== "TEXT" && <>
          {!group.values.length && <p>Chưa có giá trị trong nhóm.</p>}
          <ul className="manager-options-values">{group.values.map(value => <li key={value.id}><div><strong>{value.name}</strong><p>+{formatVnd(value.surchargeVnd)} · Tối đa {value.maxQuantity} · {value.active ? "Đang hoạt động" : "Tạm tắt"} · Thứ tự {value.sortOrder}</p></div><Button variant="secondary" disabled={needsRead || reloading} aria-label={`Sửa giá trị ${value.name}`} onClick={() => begin({ kind: "value", group, value })}>Sửa giá trị</Button></li>)}</ul>
          <Button variant="secondary" disabled={needsRead || reloading || group.values.length >= 50} onClick={() => begin({ kind: "value", group })} aria-label={`Thêm giá trị vào ${group.name}`}>Thêm giá trị</Button>
        </>}
      </article>)}
    </>}
  </section>;
}
export function ManagerVariantOptionsPage() {
  const { productId = "", variantId = "" } = useParams();
  const valid = isUuid(productId) && isUuid(variantId);
  const query = useQuery({ ...managerProductDetailQuery(productId), enabled: valid });
  if (!valid) return <EmptyState title="Định danh sản phẩm hoặc biến thể không hợp lệ"><ButtonLink to="/manager/products">Về danh sách sản phẩm</ButtonLink></EmptyState>;
  if (query.isPending) return <Skeleton label="Đang tải cấu hình tùy chọn" />;
  if (query.isError) return <ErrorState onRetry={() => void query.refetch()}>{errorMessage(query.error)}</ErrorState>;
  return <OptionsContent key={`${productId}:${variantId}`} product={query.data} variantId={variantId} />;
}
