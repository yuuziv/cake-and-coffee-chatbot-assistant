import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { useSession } from "../session/sessionContext";
import { csrf } from "../session/api";
import { ApiError, requestJson } from "../api/http";

type Qr = { qrPng: string; expiresAt: string };
function parseQr(value: unknown): Qr {
  const r = value as Partial<Qr> | null;
  if (!r || typeof r.qrPng !== "string" || r.qrPng.length > 100000 ||
      !/^iVBORw0KGgo[A-Za-z0-9+/]*={0,2}$/.test(r.qrPng) ||
      typeof r.expiresAt !== "string" || !Number.isFinite(Date.parse(r.expiresAt)))
    throw new ApiError("invalid-data");
  return {qrPng:r.qrPng,expiresAt:r.expiresAt};
}

export function VnpayEmbeddedQr({ path, queryScope }: { path: string; queryScope: "backoffice" | "order-requests" }) {
  const {identity,boundary,busy:sessionBusy}=useSession();
  const epoch=useSyncExternalStore(boundary.subscribe,()=>boundary.epoch,()=>boundary.epoch);
  const client=useQueryClient();
  const [qr,setQr]=useState<{scope:string;value:Qr}|null>(null);
  const [busy,setBusy]=useState(false),[message,setMessage]=useState("");
  const [now,setNow]=useState(()=>Date.now());
  const active=useRef(false), controller=useRef(new AbortController());
  const scope=path+":"+identity?.id+":"+epoch;
  const shown=qr?.scope===scope ? qr.value : null;
  useEffect(()=>{
    const c=new AbortController();
    controller.current=c;
    return ()=>c.abort();
  },[scope]);
  useEffect(()=>{
    if(!shown) return;
    const timer=setInterval(()=>{
      setNow(Date.now());
      void client.invalidateQueries({queryKey:[queryScope]});
    },3000);
    return ()=>clearInterval(timer);
  },[shown,client,queryScope]);

  async function generate() {
    if(active.current || !identity || sessionBusy) return;
    active.current=true;setBusy(true);setMessage("");
    const signal=controller.current.signal;
    let release:(()=>void)|undefined;
    try {
      release=await boundary.enter(signal);
      if(boundary.epoch!==epoch || boundary.owner!==identity.id) return;
      const token=await csrf(signal);
      const result=await requestJson(path,parseQr,signal,{method:"POST",csrf:token},22000);
      if(!signal.aborted && boundary.epoch===epoch && boundary.owner===identity.id) {
        setNow(Date.now());setQr({scope,value:result});
      }
    } catch(error) {
      if(!signal.aborted) {
        if(error instanceof ApiError && error.status===401) boundary.confirm(null);
        setMessage(error instanceof ApiError && error.code==="VNPAY_QR_MODE_CONFLICT"
          ? "Đơn đã có luồng thanh toán khác. Dùng lại phương thức đã mở, không tạo giao dịch mới."
          : error instanceof ApiError && error.code==="VNPAY_QR_EXPIRED"
            ? "QR đã hết hạn. Kiểm tra trạng thái đơn trước khi hủy hoặc đặt lại."
            : error instanceof ApiError && error.status===403
              ? "Không đủ quyền mở QR cho đơn này."
              : "Chưa lấy được mã QR. Kiểm tra trạng thái đơn; nếu vẫn chờ, có thể tải lại mã đã tạo. Không thanh toán hai lần.");
      }
    } finally {
      release?.();active.current=false;setBusy(false);
    }
  }
  const live=shown && Date.parse(shown.expiresAt)>now;
  return <section aria-label="Mã QR VNPay Sandbox">
    {live ? <div style={{display:"grid",justifyItems:"center",gap:8,padding:12}}>
      <strong>Quét mã VNPay Sandbox</strong>
      <img src={"data:image/png;base64,"+shown.qrPng} width={320} height={320}
           style={{maxWidth:"100%",height:"auto",background:"#fff"}} alt="Mã QR thanh toán thử nghiệm VNPay"/>
      <span>Hết hạn: {new Date(shown.expiresAt).toLocaleTimeString("vi-VN",{timeZone:"Asia/Ho_Chi_Minh"})}</span>
      <p role="status">Chờ xác nhận từ máy chủ; không dùng tiền thật.</p>
    </div> : shown ? <p role="status">Mã QR đã hết hạn. Kiểm tra trạng thái đơn.</p>
      : <button type="button" className="button button--primary bo-btn" disabled={busy||sessionBusy||!identity}
          onClick={()=>void generate()}>{busy?"Đang lấy mã…":"Hiển thị mã QR VNPay Sandbox"}</button>}
    {message && <p role="alert">{message}</p>}
    <p>Chọn QR hoặc link thanh toán, không dùng cả hai cho cùng đơn.</p>
  </section>;
}
