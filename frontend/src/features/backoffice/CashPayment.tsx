import { useEffect, useState } from "react";
import { ApiError } from "../../shared/api/http";
import { row, str } from "./api";
import { useData } from "./hooks";
import { Action, Money, Notice } from "./ui";
import "./table-service.css";

function cashAmounts(value:unknown) {
  const amounts=row(value);
  if(![amounts.gross,amounts.discount,amounts.net].every(amount=>typeof amount==="string"&&/^\d+$/.test(amount)))
    throw new ApiError("invalid-data");
  return amounts;
}

export function CashPayment({quotePath,collectPath,version,billId,onPaid}:{quotePath:string;collectPath:string;version:string;billId?:string;onPaid?:()=>void}) {
  const [mode,setMode]=useState<"AMOUNT"|"PERCENT">("AMOUNT");
  const [value,setValue]=useState("");
  const [quoted,setQuoted]=useState(value);
  const [tender,setTender]=useState("");
  const [quotedTender,setQuotedTender]=useState("");
  const [frozen,setFrozen]=useState(false);
  const valid=(!value || (mode==="AMOUNT"?/^\d{1,19}$/:/^\d{1,3}(?:\.\d{1,2})?$/).test(value))
    && (!tender||/^\d{1,19}$/.test(tender));
  useEffect(()=>{
    const timer=setTimeout(()=>{setQuoted(value);setQuotedTender(tender);},250);
    return ()=>clearTimeout(timer);
  },[value,tender]);
  const params=new URLSearchParams({version});
  if(billId)params.set("billId",billId);
  if(quoted){params.set("mode",mode);params.set("value",quoted);}
  if(quotedTender)params.set("tender",quotedTender);
  const ready=valid&&quoted===value&&quotedTender===tender;
  const quote=useData(`${quotePath}?${params}`,cashAmounts,ready);
  const total=ready&&!quote.error&&!quote.isFetching?quote.data:undefined;
  return <section className="table-cash" aria-label="Thu tiền mặt">
    <fieldset disabled={frozen}>
      <legend>Giảm giá</legend>
      <div className="bo-filters">
        <label>Đơn vị<select value={mode} onChange={event=>{
          setMode(event.target.value==="PERCENT"?"PERCENT":"AMOUNT");setValue("");setQuoted("");
        }}><option value="AMOUNT">Số tiền (₫)</option><option value="PERCENT">Phần trăm (%)</option></select></label>
        <label>Mức giảm<input inputMode={mode==="PERCENT"?"decimal":"numeric"} maxLength={19}
          value={value} onChange={event=>setValue(event.target.value.replace(",", "."))}/></label>
        {value&&<button className="bo-btn" type="button" onClick={()=>{setValue("");setQuoted("");}}>Xóa giảm giá</button>}
      </div>
      <label className="bo-field">Khách đưa (không bắt buộc)
        <input inputMode="numeric" maxLength={19} value={tender} onChange={event=>setTender(event.target.value)}/>
      </label>
    </fieldset>
    {!valid&&<p role="alert">Nhập số tiền nguyên hoặc phần trăm có tối đa hai chữ số thập phân.</p>}
    {ready&&!frozen&&quote.error&&<Notice error={quote.error}/>}
    {valid&&(!ready||quote.isFetching)&&<p role="status">Đang kiểm tra hóa đơn…</p>}
    {total&&<>
      <dl className="table-cash-totals">
        <div><dt>Tạm tính</dt><dd><Money value={total.gross}/></dd></div>
        <div><dt>Giảm giá</dt><dd><Money value={total.discount}/></dd></div>
        <div><dt>Phải thu</dt><dd><strong><Money value={total.net}/></strong></dd></div>
        {total.change!=null&&<div><dt>Tiền thối</dt><dd><Money value={total.change}/></dd></div>}
      </dl>
      <Action key={`${mode}:${quoted}`} path={collectPath}
        label={`Thu ${new Intl.NumberFormat("vi-VN").format(BigInt(str(total.net)))} ₫ tiền mặt`}
        build={()=>({expectedVersion:version,...(billId?{billId}:{}),receivedAmountVnd:total.net,confirmedReceived:true,
          discountMode:quoted?mode:"AMOUNT",discountValue:quoted||"0"})}
        onAttempt={()=>setFrozen(true)} onDefiniteFailure={()=>setFrozen(false)} onSuccess={()=>onPaid?.()}>
        <p>Bấm thu sau khi đã nhận đủ tiền.</p>
      </Action>
    </>}
  </section>;
}

