import { useCallback, useEffect, useId, useRef, useState, useSyncExternalStore } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { ShellIcon } from "../../app/ShellIcon";
import { useCart } from "../cart/cartContext";
import { CartFeedback } from "../cart/CartFeedback";
import { initialFilters } from "../catalog/filters";
import { productQuery } from "../catalog/queries";
import { ImageWithFallback } from "../../shared/ui/ImageWithFallback";
import { formatVnd } from "../../shared/lib/vnd";
import { useSession } from "../../shared/session/sessionContext";
import { askAssistant, assistantError, getConversation, deleteConversation, emptyConversation } from "./assistantApi";
import "./customer-assistant.css";

const mascot = "/images/cozy-decor/basket-cat.webp";
const prompts = ["Gợi ý 2 đồ uống", "Có món nào dưới 50.000đ?", "Xem giỏ hàng", "Ngân sách còn lại"];

function ChatGlyph() {
  return <svg width="25" height="25" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinejoin="round" aria-hidden="true"><path d="M21 11.5a9 9 0 0 1-9 9H4l2-4a9 9 0 1 1 15-5Z"/><path d="M8 11h.01M12 11h.01M16 11h.01" strokeWidth="3" strokeLinecap="round"/></svg>;
}

function MenuPreview({ close }: { close: () => void }) {
  const query = useQuery(productQuery(initialFilters));
  return <section className="ca-menu-preview" aria-label="Khám phá thực đơn">
    <div className="ca-section-head"><h3>Khám phá thực đơn</h3><Link to="/shop" onClick={close}>Xem tất cả</Link></div>
    <p className="ca-muted">Món đang có trên thực đơn.</p>
    {query.isError ? <p role="status">Chưa tải được thực đơn. <button type="button" onClick={() => { void query.refetch(); }}>Thử lại</button></p> :
      query.isPending ? <p role="status">Đang tải thực đơn…</p> :
      query.data.items.length === 0 ? <p>Chưa có món để hiển thị.</p> :
      <div className="ca-products">{query.data.items.slice(0, 3).map(product =>
        <article className="ca-product" key={product.id}>
          <ImageWithFallback src={product.cover?.url ?? null} alt={product.cover?.altText ?? product.name} loading="lazy" decoding="async" referrerPolicy="no-referrer"/>
          <h4>{product.name}</h4>
          <span className="ca-muted">Giá gốc từ</span>
          <strong>{formatVnd(product.minimumBasePriceBeforeOptionsVnd)}</strong>
          <Link to={`/shop/${product.id}`} onClick={close}>Xem món</Link>
        </article>
      )}</div>}
  </section>;
}

function CartSummary({ close }: { close: () => void }) {
  const { state } = useCart();
  const cart = state.cart;
  const reliable = !!cart && !state.busy && !state.uncertain && !state.error && cart.state === "ACTIVE" && !cart.issues.length;
  return <aside className="ca-side" aria-label="Tóm tắt giỏ hàng">
    <section className="ca-side-card">
      <h3><ShellIcon name="cart"/> Giỏ hàng{reliable ? ` (${cart.lines.reduce((n, line) => n + line.quantity, 0)})` : ""}</h3>
      {!reliable ? <p className="ca-muted" role="status">Chưa thể xác nhận giỏ hàng. Mở giỏ để kiểm tra.</p> :
        cart.lines.length ? <ul className="ca-cart-lines">{cart.lines.map((line,index) =>
          <li key={line.lineId}><span>{index+1}. {line.lastValidatedPricing.productName}<small>× {line.quantity} · {line.lastValidatedPricing.variantName}</small></span><strong>{line.currentPricing ? formatVnd(line.currentPricing.lineTotalVnd) : "Chưa xác nhận"}</strong></li>
        )}</ul> : <p className="ca-muted">Giỏ đang trống. Chọn một món bạn thích nhé!</p>}
      <div className="ca-total"><span>Tạm tính</span><strong>{reliable && cart.currentSubtotalVnd !== null ? formatVnd(cart.currentSubtotalVnd) : "Chưa xác nhận"}</strong></div>
      {cart?.pendingGuestCart && <p className="ca-muted">Có giỏ khách đang chờ gộp.</p>}
      <p className="ca-muted">Giỏ chưa giữ hàng. Kiểm tra giỏ và xác nhận theo quy trình hiện có.</p>
      <Link className="ca-primary" to="/cart" onClick={close}>Xem và chỉnh giỏ hàng</Link>
    </section>
    <section className="ca-side-card ca-tips">
      <h3>Mẹo nhỏ từ Mèo</h3>
      <p>Mèo có thể xem giỏ, chuẩn bị món, chỉnh số lượng hoặc xóa một dòng sau khi bạn xác nhận. Không tự đặt hàng.</p>
      <p>Đơn hàng chỉ được gửi sau khi bạn xác nhận.</p>
    </section>
  </aside>;
}

function AssistantDialog({ onClose, guest }: { onClose: () => void; guest: boolean }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const title = useId();
  const input = useId();
  const [draft, setDraft] = useState("");
  const [conversation,setConversation]=useState(emptyConversation);
  const [ready,setReady]=useState(false);
  const [busy,setBusy]=useState(false);
  const [sending,setSending]=useState<string|null>(null);
  const [animatedRevision,setAnimatedRevision]=useState<number|null>(null);
  const [error,setError]=useState("");
  const session=useSession();
  const {state:cartState,coordinator}=useCart();
  const confirming=useRef(false);
  const previewEpoch=useRef<number|null>(null);
  const [visiblePreviewEpoch,setVisiblePreviewEpoch]=useState<number|null>(null);
  const currentEpoch=useSyncExternalStore(
    session.boundary.subscribe,
    ()=>session.boundary.epoch
  );
  const updatePreviewEpoch=useCallback((epoch:number|null)=>{
    previewEpoch.current=epoch;
    setVisiblePreviewEpoch(epoch);
  },[]);
  const consumedRevision=useRef<number|null>(null);
  const pending=useRef<AbortController|null>(null);
  const end=useRef<HTMLDivElement>(null);
  const draftRef=useRef<HTMLTextAreaElement>(null);
  const refresh=useCallback(async()=>{
    if(pending.current||confirming.current)return;
    updatePreviewEpoch(null);
    setConversation(old=>({...old,cartPreview:null,cartChange:null}));
    setAnimatedRevision(null);
    const request=new AbortController();pending.current=request;setBusy(true);setError("");
    try{
      const view=await getConversation(request.signal);
      if(pending.current!==request||request.signal.aborted)return;
      setConversation({...view,cartPreview:null,cartChange:null});setReady(true);
    }catch(failure){
      if(pending.current===request&&!request.signal.aborted){setReady(false);setError(assistantError(failure));}
    }finally{if(pending.current===request){pending.current=null;setBusy(false);}}
  },[updatePreviewEpoch]);
  useEffect(() => {
    let disposed = false;
    // Defer initial loading until after setup; StrictMode replay must not
    // start a request from the disposed effect.
    void Promise.resolve().then(() => { if (!disposed) void refresh(); });
    return () => { disposed = true; pending.current?.abort(); pending.current = null; };
  }, [refresh]);
  useEffect(()=>{end.current?.scrollIntoView?.({block:"nearest"});},[conversation.turns,busy,error,sending]);
  async function send(){
    const message=draft.trim();
    if(!message||!ready||conversation.busy||pending.current||confirming.current||cartState.busy||session.busy||session.boundary.locked)return;
    updatePreviewEpoch(null);
    setConversation(old=>({...old,cartPreview:null,cartChange:null}));
    const epoch=session.boundary.epoch;
    const request=new AbortController();pending.current=request;setBusy(true);setError("");
    setSending(message);setAnimatedRevision(null);
    try{
      const view=await askAssistant(message,conversation,request.signal);
      if(pending.current!==request||request.signal.aborted)return;
      if(epoch!==session.boundary.epoch)return;
      updatePreviewEpoch(view.cartPreview||view.cartChange?epoch:null);
      consumedRevision.current=null;
      setConversation(view);setAnimatedRevision(view.revision);setDraft("");
    }catch(failure){
      if(pending.current===request&&!request.signal.aborted){setReady(false);setError(assistantError(failure));}
    }finally{if(pending.current===request){pending.current=null;setBusy(false);setSending(null);}}
  }
  async function confirmPreview(){
    const preview=conversation.cartPreview;
    const cart=coordinator.snapshot();
    if(!preview||!ready||busy||conversation.busy||pending.current||confirming.current||
       consumedRevision.current===conversation.revision||previewEpoch.current!==session.boundary.epoch||session.busy||
       session.boundary.locked||!cart.cart||cart.busy||cart.uncertain||cart.error||cart.cart.state!=="ACTIVE"||
       cart.cart.issues.length||cart.cart.pendingGuestCart)return;
    confirming.current=true;consumedRevision.current=conversation.revision;updatePreviewEpoch(null);
    setConversation(old=>({...old,cartPreview:null,cartChange:null}));
    try{
      await coordinator.mutate({path:"/cart/items",method:"POST",body:{
        variantId:preview.variantId,quantity:preview.quantity,
        choices:preview.choices.map(({valueId,quantity})=>({valueId,quantity})),texts:[],
        expectedVersion:cart.cart.version,expectedUnitPriceVnd:preview.unitPriceVnd,
      }});
    }finally{confirming.current=false;}
  }
  async function confirmChange(){
    const change=conversation.cartChange;
    const snapshot=coordinator.snapshot();
    const cart=snapshot.cart;
    if(!change||!ready||busy||conversation.busy||pending.current||confirming.current||
       consumedRevision.current===conversation.revision||previewEpoch.current!==session.boundary.epoch||session.busy||
       session.boundary.locked||!cart||snapshot.busy||snapshot.uncertain||snapshot.error||cart.state!=="ACTIVE"||
       cart.issues.length||cart.pendingGuestCart)return;
    const line=cart.lines.find(l=>l.lineId===change.lineId);
    if(cart.cartId!==change.cartId||cart.version!==change.version||!line||line.quantity!==change.oldQuantity||
       !line.currentPricing||line.currentPricing.unitPriceVnd!==change.unitPriceVnd){
      updatePreviewEpoch(null);
      setConversation(old=>({...old,cartChange:null}));
      setError("Giỏ đã thay đổi. Hãy xem giỏ và yêu cầu lại thao tác.");
      return;
    }
    confirming.current=true;consumedRevision.current=conversation.revision;updatePreviewEpoch(null);
    setConversation(old=>({...old,cartPreview:null,cartChange:null}));
    try{
      const path="/cart/items/"+change.lineId;
      if(change.quantity===0)await coordinator.mutate({path,method:"DELETE",ifMatch:'"'+change.version+'"'});
      else await coordinator.mutate({path,method:"PATCH",body:{
        choices:line.selection.choices,texts:line.selection.texts,quantity:change.quantity,
        expectedVersion:change.version,expectedUnitPriceVnd:change.unitPriceVnd,
      }});
    }finally{confirming.current=false;}
  }
  async function newConversation(){
    if(!ready||pending.current||confirming.current||cartState.busy||session.busy||session.boundary.locked)return;
    updatePreviewEpoch(null);
    setConversation(old=>({...old,cartPreview:null,cartChange:null}));
    const id=conversation.conversationId;
    if(!id){setDraft("");return;}
    const request=new AbortController();pending.current=request;setBusy(true);setError("");
    try{
      await deleteConversation(id,request.signal);
      if(pending.current!==request||request.signal.aborted)return;
      setConversation(emptyConversation);setAnimatedRevision(null);setDraft("");
    }catch(failure){
      if(pending.current===request&&!request.signal.aborted){setReady(false);setError(assistantError(failure));}
    }finally{if(pending.current===request){pending.current=null;setBusy(false);}}
  }
  useEffect(() => {
    const element = dialog.current;
    // React StrictMode replays effects on the same DOM node. Opening is
    // idempotent; do not close it during effect cleanup. Removing a dialog
    // from the DOM removes it from the browser top layer.
    if (element && !element.open) element.showModal();
  }, []);
  function close() {
    pending.current?.abort();
    pending.current = null;
    dialog.current?.close();
    onClose();
  }
  return <dialog ref={dialog} className="ca-dialog" aria-labelledby={title}
    onCancel={event => { event.preventDefault(); close(); }}>
    <div className="ca-frame">
      <nav className="ca-nav" aria-label="Điều hướng trợ lý">
        <div className="ca-brand"><ShellIcon name="cup"/><span>Cake &amp; Coffee</span></div>
        <span className="ca-nav-current"><ChatGlyph/> Chat với Mèo</span>
        <Link to="/shop" onClick={close}><ShellIcon name="menu"/> Thực đơn</Link>
        <Link to="/cart" onClick={close}><ShellIcon name="cart"/> Giỏ hàng</Link>
        {guest ? <Link to="/login" onClick={close}><ShellIcon name="account"/> Đăng nhập</Link> : <Link to="/orders" onClick={close}><ShellIcon name="account"/> Đơn hàng</Link>}
        <img className="ca-nav-mascot" src={mascot} alt="" decoding="async"/>
      </nav>
      <div className="ca-main">
        <header className="ca-header">
          <img src={mascot} alt="" width="48" height="48"/>
          <div className="ca-heading"><h2 id={title}>Mèo Barista</h2><p><span className="ca-status-dot"/> AI local · Tư vấn thử nghiệm</p></div>
          <button type="button" className="ca-close" onClick={close} aria-label="Đóng Mèo Barista">×</button>
        </header>
        <div className="ca-thread">

          <div className="ca-message"><img src={mascot} alt="" width="40" height="40"/><div><strong>Mèo Barista</strong><p>Chào bạn! Mèo có thể tư vấn đồ uống, bánh và tìm món từ thực đơn thật. Bạn muốn tìm món gì?</p></div></div>
          {guest && <p className="ca-muted">Bạn có thể xem thực đơn và giỏ khách mà không cần tài khoản. <Link to="/login" onClick={close}>Đăng nhập để gửi yêu cầu đặt món.</Link></p>}
          <MenuPreview close={close}/>
          <div className="ca-note"><ShellIcon name="info"/><p>Mèo nhớ các lượt gần đây trong phiên chat (30 phút không hoạt động). Mèo tra thực đơn, xem giỏ và chuẩn bị thay đổi giỏ để bạn xác nhận; chưa xác nhận tồn kho, thành phần hoặc đặt hàng.</p></div>
          <div className="ca-quick" aria-label="Câu hỏi gợi ý">{prompts.map(prompt => <button type="button" key={prompt} disabled={busy} onClick={() => { setDraft(prompt); draftRef.current?.focus(); }}>{prompt}</button>)}</div>
          <div className="ca-memory-actions">
            <button type="button" disabled={busy} onClick={()=>{void refresh();}}>Tải lại chat</button>
            <button type="button" disabled={busy||!ready||session.busy} onClick={()=>{void newConversation();}}>Cuộc trò chuyện mới</button>
          </div>
          <div className="ca-turns" role="log" aria-label="Cuộc trò chuyện với Mèo">
            {conversation.turns.map((turn, index) => <div className="ca-turn" key={`${conversation.conversationId}-${conversation.revision-conversation.turns.length+index+1}`}>
              <div className="ca-user-message"><strong>Bạn</strong><p>{turn.question}</p></div>
              <div className={animatedRevision===conversation.revision&&index===conversation.turns.length-1?"ca-message ca-pop-in":"ca-message"}><img src={mascot} alt="" width="40" height="40"/><div><strong>Mèo Barista · AI</strong><p className="ca-answer">{turn.answer}</p></div></div>
            </div>)}
            {conversation.cartPreview&&visiblePreviewEpoch===currentEpoch&&<section className="ca-order-preview ca-pop-in" aria-label="Xem trước món thêm giỏ">
              <h3>Xác nhận cấu hình món</h3>
              <p>{conversation.cartPreview.quantity} × {conversation.cartPreview.productName} — {conversation.cartPreview.variantName}</p>
              {conversation.cartPreview.choices.length>0&&<ul>{conversation.cartPreview.choices.map(choice=><li key={choice.valueId}>{choice.groupName}: {choice.valueName} × {choice.quantity}</li>)}</ul>}
              <p>Đơn giá: {formatVnd(conversation.cartPreview.unitPriceVnd)}</p>
              <p><strong>Tạm tính: {formatVnd(conversation.cartPreview.totalVnd)}</strong></p>
              <p className="ca-muted">Chưa giữ hàng, chưa tạo đơn. Giá thay đổi sẽ cần xem trước lại.</p>
              <button type="button" className="ca-primary" disabled={!ready||busy||conversation.busy||session.busy||session.boundary.locked||cartState.busy||cartState.uncertain||!!cartState.error||!cartState.cart||cartState.cart.state!=="ACTIVE"||!!cartState.cart.issues.length||!!cartState.cart.pendingGuestCart}
                onClick={()=>{void confirmPreview();}}>Xác nhận thêm vào giỏ</button>
              <button type="button" disabled={cartState.busy} onClick={()=>{updatePreviewEpoch(null);setConversation(old=>({...old,cartPreview:null,cartChange:null}));}}>Bỏ bản xem trước</button>
            </section>}
            {conversation.cartChange&&visiblePreviewEpoch===currentEpoch&&<section className="ca-order-preview ca-pop-in" aria-label="Xem trước thay đổi giỏ">
              <h3>{conversation.cartChange.quantity===0?"Xác nhận xóa món":"Xác nhận chỉnh số lượng"}</h3>
              <p>{conversation.cartChange.productName} — {conversation.cartChange.variantName}</p>
              <p>Số lượng: {conversation.cartChange.oldQuantity} → {conversation.cartChange.quantity}</p>
              <p>Đơn giá hiện tại: {formatVnd(conversation.cartChange.unitPriceVnd)}</p>
              <p><strong>Thành tiền dòng sau thay đổi: {formatVnd(conversation.cartChange.lineTotalVnd)}</strong></p>
              {cartState.cart?.cartId!==conversation.cartChange.cartId||cartState.cart?.version!==conversation.cartChange.version?
                <p role="status">Giỏ đang hiển thị không khớp bản xem trước. Tải lại giỏ hoặc gửi lại yêu cầu.</p>:null}
              <button type="button" className="ca-primary" disabled={!ready||busy||conversation.busy||session.busy||session.boundary.locked||cartState.busy||cartState.uncertain||!!cartState.error||!cartState.cart||cartState.cart.state!=="ACTIVE"||!!cartState.cart.issues.length||!!cartState.cart.pendingGuestCart||cartState.cart.cartId!==conversation.cartChange.cartId||cartState.cart.version!==conversation.cartChange.version}
                onClick={()=>{void confirmChange();}}>{conversation.cartChange.quantity===0?"Xác nhận xóa khỏi giỏ":"Xác nhận cập nhật giỏ"}</button>
              <button type="button" disabled={cartState.busy} onClick={()=>{updatePreviewEpoch(null);setConversation(old=>({...old,cartChange:null}));}}>Bỏ bản xem trước</button>
            </section>}
            <CartFeedback/>
            {sending!==null&&<div className="ca-turn">
              <div className="ca-user-message ca-pop-in"><strong>Bạn</strong><p>{sending}</p></div>
              <div className="ca-message ca-thinking" role="status" aria-label="Mèo đang suy nghĩ">
                <img src={mascot} alt="" width="40" height="40"/>
                <div><strong>Mèo đang suy nghĩ</strong><span className="ca-thinking-dots" aria-hidden="true"><i/><i/><i/></span></div>
              </div>
            </div>}
            {busy&&sending===null&&<p role="status">Đang tải cuộc trò chuyện…</p>}
            {!busy && conversation.busy && <p role="status">Một lượt chat đang xử lý. Tải lại chat để kiểm tra kết quả.</p>}
            {error && <p role="alert" className="ca-chat-error">{error}</p>}
            <div ref={end}/>
          </div>
        </div>
        <form className="ca-composer" onSubmit={event => { event.preventDefault(); void send(); }}>
          <label htmlFor={input} className="sr-only">Tin nhắn cho Mèo (bản nháp)</label>
          <div className="ca-input-row"><textarea ref={draftRef} id={input} rows={2} maxLength={1000} disabled={busy} value={draft} onChange={event => setDraft(event.target.value)} placeholder="Nhập tin nhắn cho Mèo…" aria-describedby={`${input}-hint`}/><button type="submit" disabled={busy || !ready || conversation.busy || session.busy || cartState.busy || !draft.trim()} aria-label="Gửi tin nhắn"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true"><path d="m3 3 18 9-18 9 4-9-4-9Zm4 9h14"/></svg></button></div>
          <small id={`${input}-hint`}>Không gửi dữ liệu riêng tư, mật khẩu hay OTP. Lịch sử tạm lưu trên máy chủ, không lưu vào tài khoản.</small>
        </form>
      </div>
      <CartSummary close={close}/>
    </div>
  </dialog>;
}

export function CustomerAssistant({ guest }: { guest: boolean }) {
  const [open, setOpen] = useState(false);
  const launcher = useRef<HTMLButtonElement>(null);
  const launcherLabel = useId();
  return <>
    <button ref={launcher} type="button" className="ca-launcher" aria-labelledby={launcherLabel} aria-haspopup="dialog" aria-expanded={open} onClick={() => setOpen(true)}>
      <img src={mascot} alt="" width="46" height="46"/><span id={launcherLabel}>Chat với Mèo{" "}<small>Trợ lý chọn món</small></span><ChatGlyph/>
    </button>
    {open && <AssistantDialog guest={guest} onClose={() => { setOpen(false); launcher.current?.focus(); }}/>}
  </>;
}
