import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import { Art } from "../cozyV2/Art";
import { useSession } from "../../shared/session/sessionContext";
import { ApiError } from "../../shared/api/http";
import { BlockContent } from "./ArticleContent";
import { ProductPicker } from "./BlockInspector";
import { ask, cancel, proposalText, sameAnchor, status, type Anchor, type Application, type Connection, type Proposal } from "./contentAi";
import { blockLabels, type Block, type Document } from "./model";
import "./content-assistant.css";

const quick = [
  ["Tạo bài","Đề xuất một bài ngắn có tiêu đề, đoạn văn và lời mời xem thực đơn."],
  ["Viết lại","Viết lại nội dung đang chọn cho mạch lạc hơn."],
  ["Rút gọn","Viết ngắn hơn nhưng giữ ý chính."],
  ["Sửa chính tả","Sửa chính tả và ngữ pháp tiếng Việt. Giữ nguyên ý."],
  ["Gợi ý tiêu đề","Gợi ý năm tiêu đề tiếng Việt và trình bày dạng danh sách."],
  ["Đổi phong cách","Viết lại với giọng vui vẻ và dễ thương."],
] as const;
const connections:Record<Connection,string> = {
  READY:"Ollama sẵn sàng",DISABLED:"Ollama chưa bật",
  MODEL_MISSING:"Ollama thiếu model qwen3:4b-instruct",UNAVAILABLE:"Chưa kết nối được Ollama",
};
type Turn = { id:string; request:string; outcome:Proposal|null };
const compact="(max-width: 1279px)";
const privateInput=/[\w.+-]+@[\w.-]+\.[a-z]{2,}|(?:\d[ .()-]*){8,}|https?:\/\/|www\.|<[^>]*>|\b(?:bearer|password|secret|token|cookie|cccd)\b|mật khẩu|mã otp/iu;

function errorText(error:unknown) {
  if(error instanceof ApiError) {
    if(error.status===401 || error.status===403)return "Phiên hiện tại chưa có quyền sử dụng trợ lý.";
    if(error.code==="ASSISTANT_TIMEOUT" || error.kind==="timeout")return "Ollama trả lời quá lâu. Bạn có thể thử lại.";
    if(error.code==="ASSISTANT_OUTPUT_LIMIT")return "Đề xuất vượt giới hạn độ dài. Thử yêu cầu ngắn hơn.";
    if(error.code==="CONTENT_AI_STALE")return "Bài đã đổi phiên bản. Kiểm tra bản nháp rồi gửi lại.";
    if(error.code==="CONTENT_AI_PRIVATE_INPUT")return "Hãy bỏ thông tin cá nhân, liên kết hoặc dữ liệu đăng nhập khỏi yêu cầu.";
    if(error.code==="CONTENT_AI_INVALID_PROPOSAL")return "Đề xuất chưa qua kiểm tra nội dung. Thử mô tả rõ hơn hoặc yêu cầu bản ngắn hơn.";
    if(error.code==="CONTENT_AI_PRODUCT_UNAVAILABLE")return "Món đã chọn hiện không khả dụng trong thực đơn công khai.";
    if(error.code==="CONTENT_AI_CANCELLED")return "Đã hủy yêu cầu.";
    if(error.status===429)return "Trợ lý đang bận hoặc đã đến giới hạn lượt gọi. Vui lòng đợi rồi thử lại.";
    if(error.status===503)return error.code==="ASSISTANT_DISABLED"?"Ollama chưa bật. Bạn vẫn có thể chỉnh bài thủ công.":"Ollama chưa sẵn sàng. Kiểm tra kết nối hoặc chỉnh bài thủ công.";
    if(error.status===400 || error.status===413)return "Yêu cầu hoặc bản nháp không hợp lệ hay quá dài.";
  }
  return "Chưa nhận được đề xuất. Kiểm tra kết nối rồi thử lại.";
}

export function ContentAssistantPanel({post,document,current,selected,open,canAsk,onClose,onApply,onHoldChange}:{
  post:string; document:Document; current:Anchor; selected:Block|null; open:boolean;canAsk:boolean;
  onClose:()=>void;onApply:(proposal:Proposal,action:Application)=>boolean;onHoldChange:(revision:string|null)=>void;
}) {
  const {boundary}=useSession();
  const [editorId]=useState(()=>crypto.randomUUID());
  const panel=useRef<HTMLDialogElement>(null), textarea=useRef<HTMLTextAreaElement>(null), scroll=useRef<HTMLDivElement>(null);
  const requestRef=useRef<{id:string;controller:AbortController}|null>(null);
  const [turns,setTurns]=useState<Turn[]>([]);
  const [input,setInput]=useState("");
  const [scope,setScope]=useState<"article"|"block">("article");
  const [product,setProduct]=useState<string|null>(null);
  const [working,setWorking]=useState(false);
  const [connection,setConnection]=useState<Connection|null>(null);
  const [probe,setProbe]=useState(0);
  const [error,setError]=useState("");
  const [notice,setNotice]=useState("");
  const [retry,setRetry]=useState("");
  const [authorized,setAuthorized]=useState(true);
  const titleId=useId(), fieldId=useId();
  const anchor={...current,blockId:scope==="block"?selected?.id??null:null};
  const latest=turns.at(-1);
  const proposal=[...turns].reverse().find(turn=>turn.outcome)?.outcome;
  const stale=proposal?!sameAnchor(proposal.anchor,current):false;

  useEffect(()=>{
    const off=boundary.subscribe(()=>{
      requestRef.current?.controller.abort();
      requestRef.current=null;
      setTurns([]);setWorking(false);setInput("");setRetry("");setAuthorized(false);onHoldChange(null);
    });
    return ()=>{
      off();
      const request=requestRef.current;
      if(request) {
        request.controller.abort();
        void cancel(boundary,post,editorId,request.id).catch(()=>{});
      }
    };
  },[boundary,editorId,onHoldChange,post]);

  useEffect(()=>{
    const node=panel.current;
    if(!open || !node)return;
    const media=window.matchMedia(compact);
    const place=()=>{
      if(node.open)node.close();
      if(media.matches)node.showModal();
      else node.show();
      textarea.current?.focus();
    };
    place();
    media.addEventListener("change",place);
    return ()=>{media.removeEventListener("change",place);if(node.open)node.close();};
  },[open]);

  useEffect(()=>{
    if(!open || !authorized){onHoldChange(null);return;}
    const controller=new AbortController();
    function refresh() {
      void status(post,controller.signal).then(value=>{if(!controller.signal.aborted)setConnection(value);}).catch(failure=>{
        if(controller.signal.aborted)return;
        if(failure instanceof ApiError && (failure.status===401||failure.status===403)) {
          setTurns([]);setInput("");setRetry("");setAuthorized(false);
          requestRef.current?.controller.abort();
        }
        setConnection("UNAVAILABLE");
      });
    }
    refresh();
    const timer=window.setInterval(refresh,15000);
    return ()=>{controller.abort();window.clearInterval(timer);};
  },[authorized,onHoldChange,open,post,probe]);

  useEffect(()=>{if(scroll.current)scroll.current.scrollTop=scroll.current.scrollHeight;},[turns,working,open]);

  async function send(value:string) {
    const trimmed=value.trim();
    if(!trimmed || requestRef.current || !canAsk || !authorized || scope==="block" && !selected)return;
    if(trimmed.length>600){setError("Yêu cầu tối đa 600 ký tự.");return;}
    if(privateInput.test(trimmed)){setError("Hãy bỏ thông tin cá nhân, liên kết hoặc dữ liệu đăng nhập khỏi yêu cầu.");return;}
    const context=anchor;
    const id=crypto.randomUUID();
    const controller=new AbortController();
    requestRef.current={id,controller};
    onHoldChange(context.revision);
    setWorking(true);setInput("");setNotice("");setError("");setRetry(trimmed);
    setTurns(previous=>[...previous.slice(-4),{id,request:trimmed,outcome:null}]);
    try {
      const outcome=await ask(boundary,post,editorId,id,context,trimmed,document,product,controller.signal);
      if(requestRef.current?.id!==id)return;
      setConnection("READY");setRetry("");
      setTurns(previous=>previous.map(turn=>turn.id===id?{...turn,outcome}:turn));
    } catch(failure) {
      if(controller.signal.aborted)return;
      onHoldChange(null);
      if(failure instanceof ApiError && (failure.status===401 || failure.status===403)) {
        setTurns([]);setInput("");setRetry("");setAuthorized(false);
      }
      if(failure instanceof ApiError && failure.status===503)setProbe(value=>value+1);
      if(failure instanceof ApiError && failure.code==="CONTENT_AI_PRIVATE_INPUT") {
        setTurns(previous=>previous.filter(turn=>turn.id!==id));setRetry("");
      }
      setError(errorText(failure));
    } finally {
      if(requestRef.current?.id===id) {requestRef.current=null;setWorking(false);}
    }
  }

  async function stop() {
    const pending=requestRef.current;
    if(!pending)return;
    pending.controller.abort();
    onHoldChange(null);
    setNotice("Đang hủy yêu cầu…");
    try {
      await cancel(boundary,post,editorId,pending.id);
      setNotice("Đã hủy yêu cầu.");
    } catch(failure) {
      if(failure instanceof ApiError && (failure.status===401||failure.status===403)) {
        setTurns([]);setInput("");setRetry("");setAuthorized(false);
      }
      setNotice("Đã dừng chờ ở tab này. Phiên Ollama sẽ kết thúc khi đến hạn.");
    } finally {
      if(requestRef.current===pending) {requestRef.current=null;setWorking(false);}
    }
  }

  function apply(value:Proposal,action:Application) {
    if (!sameAnchor(value.anchor,current)) {setError("Bài hoặc block đã đổi. Hãy tạo đề xuất mới.");return;}
    if(action==="block" && !window.confirm("Thay nội dung block đang chọn bằng đề xuất?"))return;
    if(action==="document" && (document.blocks.length>0 || document.title || document.excerpt) &&
      !window.confirm("Áp dụng đề xuất cho toàn bài? Có thể hoàn tác trong editor."))return;
    if(!onApply(value,action)){setError("Chưa thể áp dụng. Kiểm tra phạm vi, bản nháp và giới hạn số block.");return;}
    onHoldChange(null);
    setNotice("Đã áp dụng vào bản nháp. Có thể hoàn tác.");setError("");
  }

  function submit(event:FormEvent) {event.preventDefault();void send(input);}
  if(!open)return null;
  return <dialog ref={panel} className="news-ai-panel" aria-labelledby={titleId}
    onCancel={event=>{event.preventDefault();onClose();}} onKeyDown={event=>{
      if(event.key==="Escape"){event.preventDefault();event.stopPropagation();onClose();}
      if((event.ctrlKey||event.metaKey) && ["s","z"].includes(event.key.toLowerCase()))event.stopPropagation();
    }}>
    <header className="news-ai-header">
      <Art id="A09-avatar-cat" eager/>
      <div><h3 id={titleId}>Mèo Sáng Tạo</h3>
        <p role="status">{connection?connections[connection]:"Đang kiểm tra Ollama…"}</p>
      </div>
      <button type="button" onClick={onClose} aria-label="Thu gọn Mèo Sáng Tạo">Thu gọn</button>
    </header>
    <div className="news-ai-context">
      <label>Phạm vi
        <select value={scope} onChange={event=>setScope(event.target.value==="block"?"block":"article")} disabled={working}>
          <option value="article">Toàn bộ bản nháp</option><option value="block">Block đang chọn</option>
        </select>
      </label>
      {scope==="block" && <p>{selected?blockLabels[selected.type]:"Chọn một block trong canvas để biên tập."}</p>}
      <details><summary>Chọn món từ thực đơn (tùy chọn)</summary>
        <fieldset disabled={working||!authorized}><ProductPicker value={product} onChange={setProduct}/></fieldset>
      </details>
    </div>
    <div className="news-ai-thread" ref={scroll} aria-label="Hội thoại với Mèo Sáng Tạo" role="log">
      {!turns.length && <p>Yêu cầu viết hoặc sửa nội dung tiếng Việt. Đề xuất chỉ vào bản nháp khi bạn áp dụng.</p>}
      {turns.map(turn=><div key={turn.id} className="news-ai-turn">
        <p className="news-ai-user">{turn.request}</p>
        {turn.outcome && <div className="news-ai-proposal">
          <p>{turn.outcome.message}</p>
          {turn.outcome.title && <strong>{turn.outcome.title}</strong>}
          {turn.outcome.excerpt && <p>{turn.outcome.excerpt}</p>}
          <div className="news-document">{turn.outcome.blocks.map(block=>
            block.type==="image" && !block.image?<p key={block.id}>Vị trí ảnh · chọn ảnh trong editor</p>:
              <BlockContent key={block.id} block={block} preview/>)}</div>
        </div>}
      </div>)}
      {working && <p role="status">Mèo đang soạn đề xuất…</p>}
    </div>
    <div className="news-ai-controls">
      {error && <p role="alert">{error}</p>}
      {notice && <p role="status">{notice}</p>}
      {!working && retry && error && authorized && <button type="button" onClick={()=>void send(retry)} disabled={!canAsk || scope==="block"&&!selected}>Thử lại</button>}
      {connection && connection!=="READY" && <button type="button" disabled={!authorized || working} onClick={()=>{setConnection(null);setProbe(value=>value+1);}}>Kiểm tra Ollama</button>}
      {proposal && authorized && <div className="news-ai-actions" aria-label="Thao tác với đề xuất gần nhất">
        {stale && <p>Bài hoặc block đã thay đổi. Tạo đề xuất mới để áp dụng.</p>}
        {proposal.blocks.length>0 && <>
          <button type="button" disabled={stale || !canAsk || working} onClick={()=>apply(proposal,"insert")}>Chèn tại vị trí hiện tại</button>
          <button type="button" disabled={stale || !canAsk || working} onClick={()=>apply(proposal,"append")}>Thêm cuối bài</button>
        </>}
        {proposal.blocks.length===1 && selected && <button type="button" disabled={stale || !canAsk || working} onClick={()=>apply(proposal,"block")}>Thay block</button>}
        {!proposal.anchor.blockId && (proposal.blocks.length>0 || proposal.title!==null || proposal.excerpt!==null) &&
          <button type="button" disabled={stale || !canAsk || working} onClick={()=>apply(proposal,"document")}>
            {proposal.blocks.length?"Thay toàn bộ nội dung":"Áp dụng tiêu đề và tóm tắt"}
          </button>}
        <button type="button" onClick={()=>{
          if(!navigator.clipboard){setNotice("Trình duyệt chưa cấp quyền sao chép.");return;}
          void navigator.clipboard.writeText(proposalText(proposal)).then(()=>setNotice("Đã sao chép văn bản."),()=>setNotice("Chưa sao chép được văn bản."));
        }}>Sao chép</button>
        <button type="button" disabled={working || !canAsk || scope==="block"&&!selected || !latest} onClick={()=>void send("Viết lại đề xuất gần nhất bằng cách diễn đạt khác.")}>Viết lại đề xuất</button>
      </div>}
      <div className="news-ai-actions" aria-label="Gợi ý yêu cầu">
        {quick.map(([label,value])=><button key={label} type="button" disabled={!authorized||working} onClick={()=>{
          setInput(value);
          setScope(label==="Tạo bài" || label==="Gợi ý tiêu đề" || !selected?"article":"block");
          textarea.current?.focus();
        }}>{label}</button>)}
      </div>
      <form onSubmit={submit}>
        <label htmlFor={fieldId}>Yêu cầu biên tập</label>
        <small>Chỉ nhập nội dung biên tập. Tránh thông tin cá nhân.</small>
        <textarea ref={textarea} id={fieldId} maxLength={600} rows={3} value={input}
          disabled={!authorized} placeholder="Ví dụ: Viết lại đoạn mở đầu cho gần gũi hơn"
          onChange={event=>setInput(event.target.value)} onKeyDown={event=>{
            if(event.key==="Enter" && (event.ctrlKey || event.metaKey) && !event.nativeEvent.isComposing) {
              event.preventDefault();event.stopPropagation();void send(input);
            }
          }}/>
        <div className="news-ai-actions">
          <button type="submit" className="news-admin-primary" disabled={!input.trim()||working||!authorized||!canAsk||scope==="block"&&!selected}>Gửi</button>
          {working && <button type="button" onClick={()=>void stop()}>Hủy yêu cầu</button>}
        </div>
      </form>
    </div>
  </dialog>;
}
