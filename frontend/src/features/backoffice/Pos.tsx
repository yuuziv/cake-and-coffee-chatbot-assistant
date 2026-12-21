import { useRef, useState } from "react";
import { Link, useNavigate } from "react-router";
import { ShellIcon } from "../../app/ShellIcon";
import { ImageWithFallback } from "../../shared/ui/ImageWithFallback";
import { useSession } from "../../shared/session/sessionContext";
import { configurationErrors } from "../cart/configuration";
import { parseSummary, parsePage, parseCategory, parseDetail, type ProductDetail, type Variant } from "../catalog/contracts";
import { useData } from "./hooks";
import { read, row, rows, str, type Row } from "./api";
import { Action, Dialog, Empty, Field, Money, Notice, PageTitle, Panel } from "./ui";
import "./pos.css";

type Choice = { valueId: string; quantity: number };
type Item = {
  key: string;
  productId: string;
  name: string;
  image: string | null;
  variant: Variant;
  choices: Choice[];
  quantity: number;
};
type Selection = { product: ProductDetail; item?: Item };

function itemKey(variantId: string, choices: Choice[]) {
  return JSON.stringify([variantId, choices]);
}

function loadPending(scope: string) {
  try {
    const text = sessionStorage.getItem(scope);
    if (!text) return null;
    const item = row(JSON.parse(text));
    return typeof item.key === "string" && typeof item.quoteId === "string" ? item : { invalid: true };
  } catch {
    return { invalid: true };
  }
}

export function Pos({ storeId, table }: { storeId: string; table?: { id: string; version: string; draft: Row; batches: Row[]; canEdit: boolean; canHandover?: boolean; onDraftEdit: (editing: boolean) => void } }) {
  const session = useSession();
  const scope = `doancnpm-bo-pos:${session.identity?.id}:${storeId}`;
  const navigate = useNavigate();
  const [pending, setPending] = useState(() => table ? null : loadPending(scope));
  const [search, setSearch] = useState("");
  const [category, setCategory] = useState("");
  const [cart, setCart] = useState<Item[]>([]);
  const [selection, setSelection] = useState<Selection | null>(null);
  const [quote, setQuote] = useState<Row | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [posFrozen, setPosFrozen] = useState(false);
  const [frozenVersion, setFrozenVersion] = useState<string | null>(null);
  const frozen = table ? frozenVersion===table.version : posFrozen;
  const setFrozen = (value: boolean) => {
    if (table) setFrozenVersion(value ? table.version : null);
    else setPosFrozen(value);
  };
  const showCatalog = !table || table.canEdit;
  const [loading, setLoading] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [cartMessage, setCartMessage] = useState("");
  const [paymentMethod, setPaymentMethod] = useState<"CASH_AT_COUNTER" | "VNPAY_SANDBOX">("CASH_AT_COUNTER");
  const qr = useData("/backoffice/pos/vnpay", row, !pending && !table);
  const loadLock = useRef(false);
  const currentCart = useRef<Item[]>([]);
  const trigger = useRef<HTMLButtonElement>(null);
  const searchField = useRef<HTMLInputElement>(null);
  const products = useData(
    `/catalog/products?size=100&type=MADE_TO_ORDER_DRINK&q=${encodeURIComponent(search)}${category ? `&categoryId=${encodeURIComponent(category)}` : ""}`,
    (value) => parsePage(value, parseSummary),
    !pending && showCatalog,
  );
  const categories = useData("/catalog/categories?size=100", (value) => parsePage(value, parseCategory), !pending && showCatalog);

  function updateCart(next: Item[]) {
    if (next.length > 20 || next.some((item) => item.quantity > 10) || next.reduce((n, item) => n + item.quantity, 0) > 50) {
      setCartMessage("Tối đa 20 dòng, 10 món mỗi dòng và 50 món mỗi đơn.");
      return false;
    }
    currentCart.current = next;
    setCart(next);
    table?.onDraftEdit(next.length>0);
    setQuote(null);
    setCartMessage("");
    return true;
  }

  function add(product: ProductDetail, variant: Variant, choices: Choice[], previous?: Item) {
    const key = itemKey(variant.id, choices);
    const others = cart.filter((item) => item.key !== previous?.key);
    const existing = others.find((item) => item.key === key);
    const quantity = previous?.quantity ?? 1;
    const image = (product.images.find((entry) => entry.primaryImage) ?? product.images[0])?.url ?? null;
    const item = { key, productId: product.id, name: product.name, image, variant, choices, quantity };
    return updateCart(existing
      ? others.map((entry) => entry.key === key ? { ...entry, quantity: entry.quantity + quantity } : entry)
      : [...others, item]);
  }

  function closeSelection() {
    setSelection(null);
    requestAnimationFrame(() => {
      if (trigger.current?.isConnected) trigger.current.focus();
      else searchField.current?.focus();
    });
  }

  async function choose(id: string, button: HTMLButtonElement, item?: Item) {
    if (loadLock.current || frozen) return;
    const epoch = session.boundary.epoch;
    loadLock.current = true;
    trigger.current = button;
    setLoading(id);
    setError(null);
    setCartMessage("");
    try {
      const product = await read(`/catalog/products/${id}`, parseDetail, new AbortController().signal);
      if (epoch !== session.boundary.epoch) return;
      const [only] = product.variants;
      if (!item && product.variants.length === 1 && only && !only.groups.length) {
        add(product, only, []);
        requestAnimationFrame(() => { if (button.isConnected) button.focus(); });
      }
      else setSelection(item ? { product, item } : { product });
    } catch (failure) {
      if (epoch === session.boundary.epoch) setError(failure);
    } finally {
      loadLock.current = false;
      setLoading(null);
    }
  }

  async function editSavedDraft(lines: Row[]) {
    if (loadLock.current) return;
    loadLock.current = true;
    setLoading("saved");
    setError(null);
    const epoch = session.boundary.epoch;
    try {
      const items = await Promise.all(lines.map(async (line) => {
        const price = row(line.pricing);
        const product = await read(`/catalog/products/${str(price.productId)}`, parseDetail, new AbortController().signal);
        const variant = product.variants.find((entry) => entry.id===price.variantId);
        if (!variant) throw new Error("Variant missing");
        const choices = rows(row(line.selection).choices ?? []).map((choice) => ({ valueId: str(choice.valueId), quantity: Number(choice.quantity) }));
        return {
          key: itemKey(variant.id, choices), name: product.name, productId: product.id, variant, choices, quantity: Number(line.quantity),
          image: (product.images.find((image) => image.primaryImage) ?? product.images[0])?.url ?? null,
        };
      }));
      if (epoch===session.boundary.epoch) updateCart(items);
    } catch (failure) {
      if (epoch===session.boundary.epoch) setError(failure);
    } finally {
      loadLock.current = false;
      setLoading(null);
    }
  }

  const cartKey = JSON.stringify(cart.map(({ key, quantity }) => [key, quantity]));
  const draftPath = `/backoffice/table-service/sessions/${table?.id}/draft`;
  const command = { expectedVersion: table?.version };
  const savedLines = table?.draft.id ? decodedRows(table.draft.lines) : [];

  if (pending) return <PendingWalkin pending={pending} clear={() => { sessionStorage.removeItem(scope); setPending(null); }} />;

  return <section className="pos-workspace" data-table={!!table} data-readonly={!showCatalog}>
    {!table && <PageTitle title="Mua mang đi" />}
    <div className="pos-columns">
      {showCatalog && <Panel title="Thực đơn" icon={<ShellIcon name="cup" />}>
        <fieldset className="pos-catalog" disabled={frozen || loading !== null || !!table && !table.canEdit}>
          <div className="pos-controls">
            <label htmlFor="pos-search">Tìm món</label>
            <input id="pos-search" ref={searchField} value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Nhập tên món" />
            <div className="pos-categories" role="group" aria-label="Danh mục">
              <button className="bo-btn" aria-pressed={category === ""} onClick={() => setCategory("")}>Tất cả</button>
              {categories.data?.items.map((entry) => <button key={entry.id} className="bo-btn"
                aria-pressed={category === entry.id} onClick={() => setCategory(entry.id)}>{entry.name}</button>)}
            </div>
          </div>
          <div className="pos-scroll">
            <Notice error={categories.error || products.error || error} />
            {loading && <p className="pos-status" role="status">Đang tải phiên bản món…</p>}
            {products.isPending ? <p className="pos-status" role="status">Đang tải thực đơn…</p> :
              !products.error && (products.data?.items.length ? <div className="pos-grid">
                {products.data.items.map((product) => <button key={product.id} className="pos-product"
                  onClick={(event) => void choose(product.id, event.currentTarget)}>
                  <ImageWithFallback src={product.cover?.url ?? null} alt="" loading="lazy" />
                  <span><strong>{product.name}</strong><small>Từ <Money value={product.minimumBasePriceBeforeOptionsVnd} /></small></span>
                  <span aria-hidden="true" className="pos-add">+</span>
                </button>)}
              </div> : <Empty>Chưa có đồ uống phù hợp.</Empty>)}
          </div>
        </fieldset>
      </Panel>}
      <div className="pos-order-stack">
      {(showCatalog || savedLines.length>0) && <Panel title={table ? "Món mới" : "Đơn đang tạo"} icon={<ShellIcon name="cart" />}>
        <fieldset className="pos-scroll pos-lines" disabled={frozen || loading !== null || !!table && !table.canEdit}>
          {!cart.length && !savedLines.length && <Empty>Chọn món để bắt đầu.</Empty>}
          {cart.map((item, index) => {
            const priced = quote && rows(quote.lines)[index];
            const pricing = priced && row(priced.pricing);
            const names = item.variant.groups.flatMap((group) => group.values)
              .filter((value) => item.choices.some((choice) => choice.valueId === value.id))
              .map((value) => `${value.name} × ${item.choices.find((choice) => choice.valueId === value.id)?.quantity}`);
            return <article className="pos-line" key={item.key}>
              <ImageWithFallback src={item.image} alt="" loading="lazy" />
              <div className="pos-line-body"><strong>{item.name}</strong>
              <small>{item.variant.name}{names.length > 0 && ` · ${names.join(", ")}`}</small>
              <small>{pricing ? <Money value={pricing.unitPriceVnd} /> : <>Giá gốc <Money value={item.variant.priceVnd} /></>}</small>
              {priced && <small>Thành tiền <Money value={priced.lineTotalVnd} /></small>}
              <div className="pos-line-controls">
                <button className="bo-btn" onClick={() => updateCart(cart.map((line) => line.key === item.key ? { ...line, quantity: line.quantity - 1 } : line).filter((line) => line.quantity > 0))} aria-label={`Giảm ${item.name}`}>−</button>
                <span aria-label="Số lượng">{item.quantity}</span>
                <button className="bo-btn" disabled={item.quantity >= 10} onClick={() => updateCart(cart.map((line) => line.key === item.key ? { ...line, quantity: line.quantity + 1 } : line))} aria-label={`Tăng ${item.name}`}>+</button>
                <button className="bo-btn" onClick={(event) => void choose(item.productId, event.currentTarget, item)}>Sửa</button>
                <button className="bo-btn" onClick={() => updateCart(cart.filter((line) => line.key !== item.key))}>Xóa</button>
              </div></div>
            </article>;
          })}
        </fieldset>
        <div className="pos-footer" id="pos-checkout" tabIndex={-1}>
          {cartMessage && <p role="status">{cartMessage}</p>}
          {!table && <p className="bo-total">Báo giá: <Money value={quote?.totalVnd} /></p>}
          <fieldset disabled={loading !== null}>
          {table?.canEdit && cart.length > 0 && <Action key={`${table.version}:${cartKey}`} path={draftPath} method="PUT" label="Lưu nháp và lấy giá"
            build={(form) => ({ ...command, note: str(form.get("note")), lines: cart.map(({ variant, choices, quantity }) => ({ variantId: variant.id, choices, quantity })) })}
            onAttempt={() => setFrozen(true)} onDefiniteFailure={() => setFrozen(false)}
            onSuccess={() => { updateCart([]); setFrozen(false); }}>
            <Field name="note" label="Ghi chú đợt món" maxLength={240} required={false} defaultValue={typeof table.draft.draft_note==="string" ? table.draft.draft_note : ""} />
            {savedLines.length>0 && <label><input type="checkbox" required /> Thay thế món nháp đã lưu bằng lựa chọn mới.</label>}
          </Action>}
          {table && savedLines.length > 0 && <>
            <ul className="pos-quote-lines">{savedLines.map((line) => <li key={str(line.cartLineId)}>
              <span>{str(line.quantity)} × {str(row(line.pricing).productName)} · {str(row(line.pricing).variantName)}</span>
              <Money value={row(line.pricing).unitPriceVnd} />
            </li>)}</ul>
            <p>Nháp đã lưu · <Money value={table.draft.total_vnd} />{Boolean(table.draft.draft_note) && <> · {str(table.draft.draft_note)}</>}</p>
            {table.canEdit && <><Action key={`send:${table.version}`} path={`/backoffice/table-service/sessions/${table.id}/send`} label="Xác nhận giá & gửi pha chế"
              build={() => command} disabled={cart.length>0} onAttempt={() => setFrozen(true)}
              onDefiniteFailure={() => setFrozen(false)} onSuccess={() => setFrozen(false)}>
              <label><input type="checkbox" required /> Khách đã xác nhận món và tổng tiền nháp.</label>
            </Action>
            <div className="table-draft-actions">
              <button className="bo-btn" type="button" disabled={frozen || cart.length>0 || loading!==null} onClick={() => void editSavedDraft(savedLines)}>Sửa món nháp</button>
              <Action key={`refresh:${table.version}`} path={draftPath} method="PUT" label="Lấy lại giá nháp"
                disabled={frozen || cart.length>0} build={() => ({ ...command, note: str(table.draft.draft_note), lines: savedLines.map((line) => ({
                  variantId: row(line.selection).variantId, choices: row(line.selection).choices, quantity: line.quantity,
                })) })} />
              <Action key={`clear:${table.version}`} path={draftPath} method="PUT" label="Xóa nháp đã lưu" disabled={frozen || cart.length>0} build={() => ({ ...command, lines: [] })} />
            </div></>}
          </>}
          {!table && cart.length > 0 && (quote ?
            <button className="bo-btn bo-primary" onClick={() => setConfirming(true)}>Tiếp tục tạo đơn</button> :
            <Action key={cartKey} path="/backoffice/pos/quote" label="Kiểm tra báo giá" idempotent={false}
              build={() => ({ lines: cart.map((item) => ({ variantId: item.variant.id, choices: item.choices, quantity: item.quantity })) })}
              onSuccess={(result) => {
                if (cart === currentCart.current) { setQuote(result); setConfirming(true); }
              }} />)}
          </fieldset>
        </div>
      </Panel>}
    {table && <Panel title="Đã gọi">
      {table.batches.length===0 && <Empty>Chưa gửi món pha chế.</Empty>}
      {table.batches.map((batch, index) => {
        const state=str(batch.state);
        const awaitingHandover=["READY_TO_PREPARE","IN_PREPARATION","READY_FOR_PICKUP"].includes(state);
        return <div className="table-batch" key={str(batch.id)}>
          <header className="table-batch-header">
            <h3>Đợt {index+1}</h3>
            {table.canHandover && awaitingHandover && (state==="READY_FOR_PICKUP" ?
              <Action key={str(batch.version)} path={`/mvp/orders/${str(batch.id)}/handover`} label="Đánh dấu đã mang"
                build={()=>({expectedVersion:str(batch.version),confirmedHandover:true})}/> :
              <div className="table-handover-pending">
                <button className="bo-btn" type="button" disabled>Đánh dấu đã mang</button>
                <small>Món chưa sẵn sàng. Làm mới phiên sau khi pha xong.</small>
              </div>)}
          </header>
          <div className="table-submitted-lines">{rows(batch.lines).map((line,index) => <article className="pos-line" key={index}>
            <ImageWithFallback src={typeof line.image_url==="string" ? line.image_url : null} alt="" loading="lazy" />
            <div className="pos-line-body">
              <strong>{str(line.quantity)} × {str(line.product_name)}</strong>
              <span className="bo-badge" data-served={state==="COMPLETED"}>{batchLabels[state] ?? "Chưa mang"}</span>
              <small>{str(line.variant_name)}{decodedRows(line.options).map((opt) => ` · ${str(opt.valueName)} × ${str(opt.quantity)}`)}</small>
              {Boolean(line.note) && <small>{str(line.note)}</small>}
              <small>Đơn giá <Money value={line.unit_price_vnd} /> · Thành tiền <Money value={line.line_total_vnd} /></small>
            </div>
          </article>)}</div>
          <Link to={`/backoffice/orders?id=${str(batch.id)}`}>Chi tiết đợt {index+1}</Link>
        </div>;
      })}
    </Panel>}
      </div>
    </div>
    {cart.length > 0 && <a className="bo-btn bo-primary pos-mobile-cart" href="#pos-checkout">Đến đơn đang tạo · {cart.length} dòng</a>}
    {selection && <Dialog label={selection.product.name} onClose={closeSelection}>
      <VariantPicker selection={selection} add={(variant, choices) => {
        if (add(selection.product, variant, choices, selection.item)) closeSelection();
      }} />
      {cartMessage && <p role="alert">{cartMessage}</p>}
    </Dialog>}
    {confirming && quote && <Dialog label="Thanh toán đơn mang đi" locked={frozen} onClose={() => setConfirming(false)}>
      <p className="bo-total">Báo giá: <Money value={quote.totalVnd} /></p>
      <ul className="pos-quote-lines">
        {rows(quote.lines).map((line, index) => <li key={str(line.cartLineId)}>
          <span>{str(line.quantity)} × {cart[index]?.name}</span><Money value={line.lineTotalVnd} />
        </li>)}
      </ul>
      <p>Hiệu lực đến {new Date(str(quote.expiresAt)).toLocaleTimeString("vi-VN", { timeZone: "Asia/Ho_Chi_Minh" })}</p>
      <Action path="/backoffice/pos/orders" intentScope={scope} label="Tạo đơn mang đi"
        onAttempt={() => setFrozen(true)} onDefiniteFailure={() => setFrozen(false)}
        build={(form) => ({
          quoteId: str(quote.id), guestName: String(form.get("guestName") ?? ""), serviceMode: "TAKEAWAY",
          tableLabel: "",
          note: String(form.get("note") ?? ""), paymentMethod,
        })}
        onSuccess={(value) => navigate(`/backoffice/orders?id=${str(value.id)}`)}>
        <Field label="Tên khách (không bắt buộc)" name="guestName" required={false} maxLength={70} />
        <Field label="Ghi chú phục vụ" name="note" required={false} maxLength={240} />
        {(qr.data?.available === true || paymentMethod === "VNPAY_SANDBOX") && <label className="bo-field">Phương thức thanh toán
          <select value={paymentMethod} onChange={event => setPaymentMethod(event.target.value === "VNPAY_SANDBOX" ? "VNPAY_SANDBOX" : "CASH_AT_COUNTER")}>
            <option value="CASH_AT_COUNTER">Tiền mặt tại quầy</option>
            <option value="VNPAY_SANDBOX" disabled={qr.data?.available !== true}>VNPay thử nghiệm</option>
          </select>
        </label>}
        {paymentMethod === "VNPAY_SANDBOX" && <p className="bo-notice">Mở VNPay sau khi tạo đơn. Chỉ chế biến khi thanh toán được xác nhận. Giao dịch thử nghiệm, không thu tiền thật.</p>}
        <label><input type="checkbox" required />Khách đã xác nhận món và báo giá. Đơn mới sẽ chờ {paymentMethod === "VNPAY_SANDBOX" ? "thanh toán VNPay thử nghiệm." : "thu tiền mặt."}</label>
      </Action>
      {!frozen && <button className="bo-btn" onClick={() => { setConfirming(false); setQuote(null); }}>Lấy báo giá mới</button>}
    </Dialog>}
  </section>;
}

const batchLabels: Record<string,string> = {
  READY_TO_PREPARE:"Chưa mang", IN_PREPARATION:"Chưa mang", READY_FOR_PICKUP:"Chưa mang",
  COMPLETED:"Đã mang", CANCELLED:"Đã hủy", EXPIRED:"Hết hạn giữ kho",
};

function decodedRows(value: unknown): Row[] {
  if (typeof value!=="string") return [];
  try { return rows(JSON.parse(value)); } catch { return []; }
}

function VariantPicker({ selection, add }: { selection: Selection; add: (variant: Variant, choices: Choice[]) => void }) {
  const { product, item } = selection;
  const [variantId, setVariantId] = useState(item?.variant.id ?? product.variants[0]?.id);
  const variant = product.variants.find((entry) => entry.id === variantId);
  return <div className="pos-variant">
    <h2>{product.name}</h2>
    <label className="bo-field">Phiên bản<select value={variantId} onChange={(event) => setVariantId(event.target.value)}>
      {product.variants.map((entry) => <option value={entry.id} key={entry.id}>{entry.name}</option>)}
    </select></label>
    {variant ? <VariantChoices key={variant.id} variant={variant} initial={item?.variant.id === variant.id ? item.choices : []} add={add} /> :
      <p role="status">Món chưa có phiên bản khả dụng.</p>}
  </div>;
}

function VariantChoices({ variant, initial, add }: { variant: Variant; initial: Choice[]; add: (variant: Variant, choices: Choice[]) => void }) {
  const [values, setValues] = useState<Record<string, number>>(() => Object.fromEntries(initial.map((choice) => [choice.valueId, choice.quantity])));
  const [attempted, setAttempted] = useState(false);
  const activeValues = new Set(variant.groups.flatMap((group) => group.values.map((value) => value.id)));
  const choices = Object.entries(values).filter(([id, quantity]) => activeValues.has(id) && quantity > 0)
    .map(([valueId, quantity]) => ({ valueId, quantity })).sort((a, b) => a.valueId.localeCompare(b.valueId));
  const errors = configurationErrors(variant, { choices, texts: [], quantity: 1 });
  const requiresText = variant.groups.some((group) => group.mode === "TEXT" && group.minSelections > 0);
  return <form onSubmit={(event) => {
    event.preventDefault();
    setAttempted(true);
    if (!Object.keys(errors).length && !requiresText) add(variant, choices);
  }}>
    <p>Giá gốc <Money value={variant.priceVnd} /></p>
    {variant.groups.filter((group) => group.mode !== "TEXT").map((group) => <fieldset key={group.id}>
      <legend>{group.name} · {group.minSelections > 0 ? "Bắt buộc" : "Tùy chọn"}</legend>
      {group.mode === "SINGLE_CHOICE" ? <select aria-label={group.name}
        value={group.values.find((value) => values[value.id])?.id ?? ""}
        onChange={(event) => {
          const id = event.target.value;
          setValues({ ...values, ...Object.fromEntries(group.values.map((value) => [value.id, Number(value.id === id)])) });
        }}>
        <option value="">Chưa chọn</option>
        {group.values.map((value) => <option key={value.id} value={value.id}>{value.name}</option>)}
      </select> : group.values.map((value) => <label className="bo-field" key={value.id}>{value.name}
        <input type="number" min={0} max={value.maxQuantity} value={values[value.id] ?? 0}
          onChange={(event) => setValues({ ...values, [value.id]: Number(event.target.value) })} />
      </label>)}
      {attempted && errors[group.id] && <p role="alert">{errors[group.id]}</p>}
    </fieldset>)}
    {attempted && errors.exclusions && <p role="alert">{errors.exclusions}</p>}
    {requiresText && <p role="status">Phiên bản yêu cầu nội dung tùy chỉnh và chưa bán được tại quầy.</p>}
    <button className="bo-btn bo-primary" disabled={requiresText}>Xác nhận món</button>
  </form>;
}
function PendingWalkin({pending,clear}:{pending:Row;clear:()=>void}){const navigate=useNavigate();const [attempt,setAttempt]=useState(0),[message,setMessage]=useState("");return <><PageTitle title="Đối soát đơn tại quầy trước"/><p className="bo-notice">Đang giữ mã thao tác cũ. Chưa thể tạo đơn mới cho đến khi máy chủ xác nhận kết quả hoặc báo quote hết hạn mà không có đơn. Không lưu tên khách, ghi chú hay giá trong trình duyệt.</p>{pending.invalid?<p role="alert">Dữ liệu đối soát cục bộ không hợp lệ. Cần hỗ trợ kiểm tra; không tự mở khóa tạo lại.</p>:<Action key={attempt} path="/backoffice/pos/reconcile" label="Kiểm tra kết quả trên máy chủ" idempotent={false} build={()=>({quoteId:pending.quoteId,key:pending.key})} onSuccess={v=>{if(v.code==="POS_ORDER_FOUND"&&typeof v.orderId==="string"){clear();navigate(`/backoffice/orders?id=${v.orderId}`);}else if(v.code==="POS_EXPIRED_NO_ORDER"){clear();}else {setMessage("Máy chủ chưa kết luận; quote vẫn còn hiệu lực. Chờ rồi kiểm tra lại, không tạo mã mới.");setAttempt(n=>n+1);}}}/>}<p role="status">{message}</p></>;}
