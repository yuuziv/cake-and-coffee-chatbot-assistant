import { useEffect, useRef, useState } from "react";
import { requestJson, ApiError } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { parseInboxRequest, type InboxRequest } from "./inboxApi";
export function DeclineAction({value,reconcile}:{value:InboxRequest;reconcile:()=>void}){
 const{boundary,identity}=useSession(),[confirm,setConfirm]=useState(false),[reason,setReason]=useState(""),[busy,setBusy]=useState(false),[error,setError]=useState(""),[uncertain,setUncertain]=useState(false),active=useRef(false),controller=useRef(new AbortController());
 const epoch=boundary.epoch,owner=identity?.id;
 useEffect(()=>{controller.current=new AbortController();const off=boundary.subscribe(()=>controller.current.abort());return()=>{off();controller.current.abort();};},[boundary]);
 const valid=!reason.trim()||Array.from(reason.trim()).length>=3&&Array.from(reason.trim()).length<=240&&Array.from(reason.trim()).filter(c=>/[\p{L}\p{N}]/u.test(c)).length>=3&&!Array.from(reason).some(c=>{const n=c.codePointAt(0)!;return n<32||n>=127&&n<=159;});
 async function decline(){
  if(active.current||!valid||!value.canDecline||value.state!=="UNADMITTED"||uncertain)return;active.current=true;setBusy(true);setError("");let release:(()=>void)|undefined;const signal=controller.current.signal;
  const current=()=>{signal.throwIfAborted();if(boundary.epoch!==epoch||boundary.owner!==owner)throw new DOMException("Session changed","AbortError");};
  try{release=await boundary.enter(signal);current();const token=await csrf(signal);current();
   const result=await requestJson(`/staff/order-requests/${value.id}/decline`,parseInboxRequest,signal,{method:"POST",csrf:token,body:{expectedVersion:value.version,...(reason.trim()?{reason:reason.trim()}:{})}});current();
   if(result.id!==value.id||result.state!=="STORE_DECLINED")throw new ApiError("invalid-data");reconcile();
  }catch(e){if(!signal.aborted){
   if(e instanceof ApiError&&e.kind==="http"&&e.status&&e.status<500){if([401,403,409].includes(e.status))setUncertain(true);setError(e.status===409?"Yêu cầu đã thay đổi hoặc đã kết thúc. Kiểm tra trạng thái mới nhất.":e.status===403?"Quyền từ chối hoặc phân công cửa hàng đã bị thu hồi.":e.status===401?"Phiên đã hết hạn. Vui lòng đăng nhập lại.":"Chưa thể từ chối. Kiểm tra lý do và trạng thái yêu cầu.");}
   else{setUncertain(true);setError("Chưa rõ kết quả từ chối. Không gửi lại; hãy kiểm tra trạng thái máy chủ trước.");}
  }}finally{release?.();active.current=false;setBusy(false);}
 }
 if(!value.canDecline||value.state!=="UNADMITTED")return null;
 return <section className="bo-action" aria-label="Quyết định từ chối">{!confirm?<button className="bo-btn bo-danger" onClick={()=>setConfirm(true)}>Từ chối yêu cầu</button>:<form onSubmit={e=>{e.preventDefault();void decline();}}>
  <p>Chỉ từ chối yêu cầu chưa được quán nhận. Ghi chú sẽ hiển thị cho khách; không ghi thông tin nội bộ.</p><label className="bo-field">Ghi chú gửi khách (tùy chọn)<input autoFocus value={reason} onChange={e=>setReason(e.target.value)} minLength={3} maxLength={240} disabled={busy||uncertain}/></label>
  <div className="bo-request-decision-buttons"><button className="bo-btn bo-danger" disabled={!valid||busy||uncertain}>{busy?"Đang gửi quyết định…":"Xác nhận từ chối"}</button><button className="bo-btn" type="button" disabled={busy} onClick={()=>setConfirm(false)}>Giữ yêu cầu</button></div></form>}
  {error&&<p className="bo-notice bo-danger" role="alert">{error}</p>}{error&&<button className="bo-btn" disabled={busy} onClick={reconcile}>Kiểm tra kết quả từ chối</button>}</section>;
}
