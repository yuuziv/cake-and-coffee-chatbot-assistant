import { useCallback, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useLocation, useNavigate } from "react-router";
import { ApiError, getJson, requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { useBoundaryEpoch } from "../backoffice/hooks";
import { Art } from "../cozyV2/Art";
import { BlockContent } from "../news/ArticleContent";
import { ask, applyProposal, cancel as cancelContent, proposalText, sameAnchor, type Application, type Proposal } from "../news/contentAi";
import { emptyDocument, object } from "../news/model";
import { ProductPicker } from "../news/BlockInspector";
import { ShellIcon } from "../../app/ShellIcon";
import { CopilotContext, useCopilot, type EditorBridge, type Prepared } from "./context";
import { needsManualNavigation, parseCurrent, parseTarget, parseTurn, targetLabels, targetPath, type Action, type Card, type Current, type Turn } from "./contract";
import "./copilot.css";

const api="/backoffice/copilot";
const small="(max-width: 1399px)";
const internal=(path:string)=>/^\/(?:backoffice|staff|manager)(?:\/|$)/.test(path) && !/^\/(?:staff\/login|backoffice\/recovery)$/.test(path);
const connections:Record<string,string>={READY:"Trợ lý sẵn sàng",DISABLED:"Trợ lý đang tắt",MODEL_MISSING:"Trợ lý chưa sẵn sàng",UNAVAILABLE:"Trợ lý mất kết nối"};
const privateInput=/[\w.+-]+@[\w.-]+\.[a-z]{2,}|(?:\d[ .()-]*){8,}|https?:\/\/|www\.|<[^>]*>|\b(?:bearer|password|secret|token|cookie|cccd)\b|mật khẩu|mã otp/iu;
type Message = { id:string; question:string; turn?:Turn; status?:string };
type Pending = { id:string; controller:AbortController; session:Current; content?:{post:string|null;editor:string} };

function errorText(failure:unknown){
  if(failure instanceof ApiError){
    if(failure.status===401||failure.status===403)return "Phiên hiện tại không có quyền cho thao tác này.";
    if(failure.status===404)return "Mục không còn khả dụng. Hãy tìm lại.";
    if(failure.code==="ASSISTANT_TIMEOUT"||failure.kind==="timeout")return "Trợ lý phản hồi quá lâu. Bạn có thể thử lại.";
    if(failure.status===409)return "Phiên, bài viết hoặc lựa chọn đã thay đổi. Hãy kiểm tra rồi thử lại.";
    if(failure.status===429)return "Mèo đang bận hoặc đã đến giới hạn gọi. Vui lòng đợi.";
    if(failure.status===422)return "Đề xuất chưa hợp lệ hoặc món không còn công khai. Thử diễn đạt ngắn hơn.";
    if(failure.status===503)return "Chưa thực hiện được yêu cầu. Thử lại sau.";
    if(failure.status===400||failure.status===413)return "Yêu cầu không hợp lệ hoặc chứa dữ liệu không phù hợp.";
  }
  return "Chưa nhận được kết quả. Kiểm tra kết nối và thử lại.";
}
function parseConnection(value:unknown){const state=object(value).state;return typeof state==="string"&&Object.hasOwn(connections,state)?state:"UNAVAILABLE";}

export function CopilotLauncher(){
  const copilot=useCopilot();
  if(!copilot?.active)return null;
  return <button type="button" className="bo-btn copilot-launcher" onClick={copilot.show} aria-label="Mở Mèo Trợ Lý">
    <ShellIcon name="cup"/> <span>Mèo Trợ Lý</span>
  </button>;
}

export function CopilotShell({children}:{children:ReactNode}) {
  const session=useSession(), epoch=useBoundaryEpoch(), location=useLocation(), navigate=useNavigate(), client=useQueryClient();
  const allowed=internal(location.pathname)&&session.status==="success"&&!!session.identity;
  const scope=`${session.identity?.id??""}:${epoch}`;
  const cache=["internal-copilot",scope] as const;
  const profile=useQuery({
    queryKey:cache,enabled:allowed,retry:false,gcTime:0,staleTime:0,refetchOnWindowFocus:false,
    queryFn:({signal})=>getJson(api,parseCurrent,signal),
  });
  const active=allowed&&!!profile.data?.enabled&&!profile.error;
  const [open,setOpen]=useState(false), [input,setInput]=useState(""), [messages,setMessages]=useState<Message[]>([]);
  const [connection,setConnection]=useState(""), [pending,setPending]=useState(false);
  const [issue,setIssue]=useState(""), [last,setLast]=useState(""),[notice,setNotice]=useState("");
  const [suggestion,setSuggestion]=useState<{post:string|null;proposal:Proposal}|null>(null);
  const [prepared,setPrepared]=useState<Prepared|null>(null);
  const [product,setProduct]=useState<string|null>(null);
  const [useBlock,setUseBlock]=useState(true);
  const [editorLabel,setEditorLabel]=useState("");
  const editor=useRef<EditorBridge|null>(null);
  const job=useRef<Pending|null>(null);
  const editorId=useRef(crypto.randomUUID());
  const focusOrigin=useRef<HTMLElement|null>(null);
  const modal=useRef<HTMLDialogElement>(null), inputRef=useRef<HTMLTextAreaElement>(null), thread=useRef<HTMLDivElement>(null);
  const locationRef=useRef(location);
  const pendingNav=useRef<{message:string;path:string;from:string}|null>(null);
  const handled=useRef(new Set<string>());
  const lifetime=useRef<{scope:string;token:symbol}|null>(null);
  const heading=useId(), field=useId();
  const current=profile.data;

  async function request<T>(path:string,body:object|undefined,parse:(v:unknown)=>T,signal:AbortSignal,method:"POST"|"DELETE"="POST",expected=200,timeout=32000){
    const at=session.boundary.epoch, token=await csrf(signal);
    if(at!==session.boundary.epoch)throw new ApiError("http",403);
    const result=await requestJson(path,parse,signal,{method,csrf:token,expectedStatus:expected,...(body?{body}:{})},timeout);
    if(at!==session.boundary.epoch)throw new ApiError("http",403);
    return result;
  }

  const register=useCallback((bridge:EditorBridge)=>{
    editor.current=bridge;
    setEditorLabel(bridge.selected?bridge.selected.type:"article");
    return ()=>{if(editor.current===bridge){editor.current=null;setEditorLabel("");}};
  },[]);

  useEffect(()=>{
    locationRef.current=location;
    const nav=pendingNav.current;
    if(!nav||nav.from===location.key)return;
    const path=location.pathname+location.search;
    if(nav.path===path){
      setMessages(previous=>previous.map(message=>message.id===nav.message?{...message,status:"Đã mở màn hình."}:message));
    }
    pendingNav.current=null;
  },[location]);

  useEffect(()=>{
    if (active)return;
    job.current?.controller.abort();
    job.current=null;
    editor.current?.hold(null);
    pendingNav.current=null;
    handled.current.clear();
    setOpen(false);setMessages([]);setInput("");setSuggestion(null);setPrepared(null);setProduct(null);
    setPending(false);setIssue("");setNotice("");setLast("");setConnection("");
    editorId.current=crypto.randomUUID();
  },[active,scope]);

  useEffect(()=>{
    if(!allowed)return;
    const token=Symbol();
    lifetime.current={scope,token};
    return ()=>{
      queueMicrotask(()=>{
        const replacement=lifetime.current;
        if(replacement?.scope===scope&&replacement.token!==token)return;
        if(replacement?.token!==token)return;
        lifetime.current=null;
        const task=job.current;
        task?.controller.abort();
        job.current=null;
        if(epoch!==session.boundary.epoch)return;
        if(task?.content){
          const {post,editor}=task.content;
          void cancelContent(session.boundary,post,editor,task.id).catch(()=>{});
        }
        void request(api,undefined,()=>null,AbortSignal.timeout(3500),"DELETE",204,3000).catch(()=>{});
      });
    };
    // Internal route changes do not recreate the session.
  },[allowed,scope]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(()=>{
    const panel=modal.current;
    if(!open||!active||!panel)return;
    const layout=window.matchMedia(small);
    const place=()=>{
      if(panel.open)panel.close();
      if(layout.matches)panel.showModal();
      else panel.show();
      inputRef.current?.focus();
    };
    place();
    layout.addEventListener("change",place);
    return ()=>{layout.removeEventListener("change",place);if(panel.open)panel.close();};
  },[open,active]);

  useEffect(()=>{
    if(!open||!active)return;
    const controller=new AbortController();
    void getJson(`${api}/connection`,parseConnection,controller.signal,4500)
      .then(value=>{if(!controller.signal.aborted)setConnection(value);})
      .catch(error=>{
        if(controller.signal.aborted)return;
        setConnection("UNAVAILABLE");
        if(error instanceof ApiError && (error.status===401||error.status===403))void profile.refetch();
      });
    return ()=>controller.abort();
  },[open,active,scope]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(()=>{if(thread.current)thread.current.scrollTop=thread.current.scrollHeight;},[messages,suggestion,pending]);

  function show(){focusOrigin.current=document.activeElement instanceof HTMLElement?document.activeElement:null;setOpen(true);}
  function hide(){editor.current?.hold(null);setOpen(false);requestAnimationFrame(()=>focusOrigin.current?.focus());}
  function updateMessage(id:string,patch:Partial<Message>){setMessages(previous=>previous.map(message=>message.id===id?{...message,...patch}:message));}

  async function follow(action:Action,turn:Turn,messageId:string,automatic:boolean,signal:AbortSignal) {
    if(handled.current.has(action.token))return;
    const before=locationRef.current;
    const editorDirty=editor.current?.dirty;
    if(automatic&&editorDirty)return;
    if(needsManualNavigation(before.pathname,before.search)) {
      if(automatic)return;
      if(!window.confirm("Màn hình hiện tại có thể còn thao tác chưa lưu. Rời màn hình để mở mục đã chọn?"))return;
    }
    handled.current.add(action.token);
    try{
      const target=await request(`${api}/action`,{conversation:turn.conversation,revision:turn.revision,token:action.token},parseTarget,signal,"POST",200,8000);
      if(locationRef.current.key!==before.key||signal.aborted)return;
      const path=targetPath(target);
      if(path===before.pathname+before.search){updateMessage(messageId,{status:"Màn hình này đang mở."});return;}
      pendingNav.current={message:messageId,path,from:before.key};
      if(editorDirty)hide();
      void navigate(path);
    }catch(failure){if(!signal.aborted)updateMessage(messageId,{status:errorText(failure)});}
  }

  async function send(value:string) {
    const question=value.trim();
    if(!current||!active||!question||job.current)return;
    const check=/mở đơn|trạng thái đơn|yêu cầu giao|báo phí giao/iu.test(question)
      ?question.replace(/#[a-f0-9]{8}(?:-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})?\b/i,""):question;
    if(privateInput.test(check)){setIssue("Bỏ thông tin cá nhân, liên kết và dữ liệu đăng nhập khỏi yêu cầu.");return;}
    const task:Pending={id:crypto.randomUUID(),controller:new AbortController(),session:current};
    job.current=task;
    handled.current.clear();
    editor.current?.hold(null);
    const signal=task.controller.signal, from=location.key, bridge=editor.current;
    setInput("");setPending(true);setIssue("");setNotice("");setLast(question);
    setMessages(previous=>[...previous.slice(-7),{id:task.id,question}]);
    try{
      const turn=await request(`${api}/chat`,{conversation:current.conversation,revision:current.revision,requestId:task.id,message:question,editing:!!bridge},
        parseTurn,signal);
      if(job.current!==task||turn.conversation!==current.conversation||turn.revision!==current.revision+1)return;
      client.setQueryData(cache,{...current,revision:turn.revision});
      updateMessage(task.id,{turn});
      const samePage=locationRef.current.key===from;
      let canOpen=!turn.write;
      if(turn.write&&samePage) {
        if(bridge&&!bridge.canAsk)throw new ApiError("http",409);
        const snapshot=bridge?.document??prepared?.document??emptyDocument();
        const anchor=bridge?{...bridge.anchor,blockId:useBlock?bridge.anchor.blockId:null}:{version:"0",revision:String(turn.revision),blockId:null};
        task.content={post:bridge?.post??null,editor:editorId.current};
        bridge?.hold(anchor.revision);
        setSuggestion(null);
        updateMessage(task.id,{status:"Đang soạn đề xuất…"});
        const proposal=await ask(session.boundary,task.content.post,task.content.editor,task.id,anchor,question,snapshot,product,signal);
        if(job.current!==task || locationRef.current.key!==from){bridge?.hold(null);return;}
        setSuggestion({post:task.content.post,proposal});
        setConnection("READY");
        if(!bridge&&proposal.blocks.length+Number(!!proposal.title)+Number(!!proposal.excerpt)>0) {
          const draft=applyProposal(snapshot,proposal,"document",anchor);
          if(draft){setPrepared({proposal,document:draft});canOpen=true;}
        }
        updateMessage(task.id,{status:"Đã nhận đề xuất để xem trước."});
      }
      if(canOpen&&turn.action?.auto&&samePage&&locationRef.current.key===from)await follow(turn.action,turn,task.id,true,signal);
    } catch(failure) {
      if(!signal.aborted){
        bridge?.hold(null);
        updateMessage(task.id,{status:errorText(failure)});
        if(failure instanceof ApiError && (failure.status===401||failure.status===403||failure.status===409))void profile.refetch();
      }
    } finally {
      if(job.current===task){job.current=null;setPending(false);}
    }
  }

  async function abort(){
    const task=job.current;
    if(!task)return;
    task.controller.abort();
    editor.current?.hold(null);
    try{
      if(task.content)await cancelContent(session.boundary,task.content.post,task.content.editor,task.id);
      else await request(`${api}/cancel`,{conversation:task.session.conversation,revision:task.session.revision,requestId:task.id},()=>null,AbortSignal.timeout(5000),"POST",204,4500);
      updateMessage(task.id,{status:"Đã hủy yêu cầu."});
    }catch{updateMessage(task.id,{status:"Đã dừng chờ trong tab này."});}
    finally {if(job.current===task){job.current=null;setPending(false);void profile.refetch();}}
  }

  async function clear(){
    if(job.current)return;
    try{
      await request(api,undefined,()=>null,AbortSignal.timeout(5000),"DELETE",204,4500);
      editor.current?.hold(null);
      setMessages([]);setPrepared(null);setSuggestion(null);setInput("");setLast("");setIssue("");setNotice("Đã bắt đầu hội thoại mới.");
      handled.current.clear();editorId.current=crypto.randomUUID();
      await profile.refetch();
    }catch(failure){setIssue(errorText(failure));}
  }

  function apply(proposal:Proposal,operation:Application){
    const bridge=editor.current;
    if(proposal.anchor.blockId&&operation!=="block")return;
    if(!bridge||bridge.post!==suggestion?.post||!sameAnchor(proposal.anchor,bridge.anchor)||!bridge.canAsk){setIssue("Bài hoặc block đã thay đổi. Hãy tạo đề xuất mới.");return;}
    if((operation==="block"||operation==="document")&&!window.confirm("Thay nội dung đang chọn? Có thể hoàn tác trong trình chỉnh sửa."))return;
    if(!bridge.apply(proposal,operation)){setIssue("Chưa áp dụng được. Kiểm tra lại bài viết hoặc khối đang chọn.");return;}
    bridge.hold(null);setSuggestion(null);setNotice("Đã áp dụng vào bản nháp. Có thể hoàn tác.");
  }

  const visible=active&&open;
  const latest=messages.at(-1);
  const showSuggestion=visible&&suggestion;
  const bridge=editor.current;
  const stale=!!(suggestion?.post&&(!bridge||bridge.post!==suggestion.post||!sameAnchor(suggestion.proposal.anchor,bridge.anchor)));
  function submit(event:FormEvent){event.preventDefault();void send(input);}

  return <CopilotContext.Provider value={{active,show,register,prepared:active?prepared:null,discard:()=>{setPrepared(null);setSuggestion(null);}}}>
    <div className="copilot-layout" data-open={visible}>
      <div className="copilot-main">{children}</div>
      {visible&&<dialog ref={modal} className="copilot-panel" aria-labelledby={heading} onCancel={event=>{event.preventDefault();hide();}}
        onKeyDown={event=>{if(event.key==="Escape"){event.preventDefault();event.stopPropagation();hide();}}}>
        <header className="copilot-header">
          <Art id="A09-avatar-cat" eager/>
          <div><h2 id={heading}>Mèo Trợ Lý</h2><p role="status">{connections[connection]||"Đang kiểm tra kết nối…"}</p></div>
          <button type="button" onClick={hide}>Thu gọn</button>
        </header>
        <div className="copilot-thread" role="log" aria-label="Hội thoại nội bộ" ref={thread}>
          {!messages.length && !current?.history.length&&<p>Hỏi Mèo về thực đơn hoặc màn hình bạn được phép sử dụng.</p>}
          {!messages.length&&current?.history.map((text,index)=><p key={index}>{text}</p>)}
          {messages.map(message=><section key={message.id} className="copilot-turn">
            <p className="copilot-question">{message.question}</p>
            {message.turn&&<><p>{message.turn.reply}</p>
              {message.turn.cards.map((card,index)=><ResultCard key={index} card={card}/>)}
              {message===latest&&message.turn.cards.length>1&&message.turn.cards.every(card=>card.amountVnd!==null)&&
                <div className="copilot-actions">{message.turn.cards.slice(0,5).map((_,index)=><button type="button" key={index} disabled={pending}
                  onClick={()=>void send(`Mở món thứ ${index+1}`)}>Xem món {index+1}</button>)}</div>}
              {message===latest&&message.turn.cards.length>1&&message.turn.cards.every(card=>card.amountVnd===null&&["Bản nháp","Đang xuất bản","Đã lưu trữ","Đã lên lịch","Đã ẩn"].includes(card.detail))&&
                <div className="copilot-actions">{message.turn.cards.slice(0,5).map((_,index)=><button type="button" key={index} disabled={pending}
                  onClick={()=>void send(`Mở bài thứ ${index+1}`)}>Mở bài {index+1}</button>)}</div>}
              {message===latest&&message.turn.action&&(!message.turn.write||!!prepared)&&!handled.current.has(message.turn.action.token)&&
                <button type="button" disabled={pending} onClick={()=>void follow(message.turn!.action!,message.turn!,message.id,false,AbortSignal.timeout(10000))}>
                  Mở {targetLabels[message.turn.action.target.route]}
                </button>}
            </>}
            {message.status&&<p role="status">{message.status}</p>}
          </section>)}
          {showSuggestion&&<section className="copilot-proposal" aria-label="Đề xuất nội dung">
            <p>{showSuggestion.proposal.message}</p>
            {showSuggestion.proposal.title&&<strong>{showSuggestion.proposal.title}</strong>}
            {showSuggestion.proposal.excerpt&&<p>{showSuggestion.proposal.excerpt}</p>}
            <div className="news-document">{showSuggestion.proposal.blocks.map(block=><BlockContent key={block.id} block={block} preview/>)}</div>
          </section>}
          {pending&&<p role="status">Đang xử lý yêu cầu…</p>}
        </div>
        <div className="copilot-controls">
          {issue&&<p role="alert">{issue}</p>}
          {notice&&<p role="status">{notice}</p>}
          {showSuggestion&&<div className="copilot-actions">
            {showSuggestion.post&&showSuggestion.proposal.blocks.length>0&&<>
              {!showSuggestion.proposal.anchor.blockId&&<>
                <button disabled={stale||pending} onClick={()=>apply(showSuggestion.proposal,"insert")}>Chèn vào bài</button>
                <button disabled={stale||pending} onClick={()=>apply(showSuggestion.proposal,"append")}>Thêm cuối bài</button>
              </>}
              {showSuggestion.proposal.anchor.blockId&&bridge?.selected&&showSuggestion.proposal.blocks.length===1&&
                <button disabled={stale||pending} onClick={()=>apply(showSuggestion.proposal,"block")}>Thay block</button>}
            </>}
            {showSuggestion.post&&!showSuggestion.proposal.anchor.blockId&&<button disabled={stale||pending} onClick={()=>apply(showSuggestion.proposal,"document")}>Áp dụng cho toàn bài</button>}
            {!showSuggestion.post&&prepared&&<button onClick={()=>void navigate("/backoffice/news?copilot=compose")}>Mở bản soạn tạm</button>}
            <button onClick={()=>{
              if(!navigator.clipboard){setIssue("Trình duyệt chưa cho phép sao chép.");return;}
              void navigator.clipboard.writeText(proposalText(showSuggestion.proposal)).then(()=>setNotice("Đã sao chép."),()=>setIssue("Chưa sao chép được."));
            }}>Sao chép</button>
            <button disabled={pending} onClick={()=>void send("Viết lại đề xuất gần nhất, ngắn gọn hơn.")}>Viết lại</button>
            {stale&&<p>Đề xuất này thuộc phiên bản bài hoặc block đã thay đổi.</p>}
          </div>}
          <div className="copilot-actions">
            {current?.routes.includes("NEWS")&&<button disabled={pending} onClick={()=>void send("Mở bảng tin cửa hàng")}>Mở bảng tin</button>}
            {current?.routes.includes("NEWS")&&<button disabled={pending} onClick={()=>{setInput("Viết bài giới thiệu ");inputRef.current?.focus();}}>Soạn bài</button>}
            <button disabled={pending} onClick={()=>{setInput("Gợi ý món ");inputRef.current?.focus();}}>Gợi ý món</button>
            {current?.routes.includes("REPORTS")&&<button disabled={pending} onClick={()=>void send("Doanh thu hôm nay bao nhiêu?")}>Doanh thu hôm nay</button>}
          </div>
          {editorLabel&&<label className="copilot-scope"><input type="checkbox" checked={useBlock} disabled={pending||editorLabel==="article"}
            onChange={event=>setUseBlock(event.target.checked)}/> Dùng block đang chọn{editorLabel==="article"?" (chưa chọn block)":""}</label>}
          {current?.routes.includes("NEWS")&&<details><summary>Chọn món làm nguồn cho bài viết</summary><ProductPicker value={product} onChange={setProduct}/></details>}
          <form onSubmit={submit}>
            <label htmlFor={field}>Yêu cầu</label>
            <textarea id={field} ref={inputRef} rows={3} maxLength={600} value={input} onChange={event=>setInput(event.target.value)}
              onKeyDown={event=>{if(event.key==="Enter"&&!event.shiftKey&&!event.nativeEvent.isComposing){event.preventDefault();void send(input);}}}/>
            <div className="copilot-actions">
              <button type="submit" disabled={pending||!input.trim()}>Gửi</button>
              {pending?<button type="button" onClick={()=>void abort()}>Hủy</button>:<button type="button" onClick={()=>void clear()}>Hội thoại mới</button>}
              {!pending&&latest?.status&&last&&<button type="button" onClick={()=>void send(last)}>Thử lại</button>}
            </div>
          </form>
        </div>
      </dialog>}
    </div>
  </CopilotContext.Provider>;
}

function ResultCard({card}:{card:Card}) {
  const price=card.amountVnd===null?null:new Intl.NumberFormat("vi-VN").format(BigInt(card.amountVnd));
  return <article className="copilot-card">
    {card.image&&<img src={card.image} alt="" loading="lazy"/>}
    <div><strong>{card.title}</strong><p>{card.detail}</p>{price!==null&&<p>{price} đ</p>}</div>
  </article>;
}
