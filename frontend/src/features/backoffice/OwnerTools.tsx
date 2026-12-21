import { useEffect, useRef, useState } from "react";
import { Link } from "react-router";
import { useSession } from "../../shared/session/sessionContext";
import { Action, Panel } from "./ui";
import { row, rows, str, type Row } from "./api";

export function AccountingExport({ from, through }: { from: string; through: string }) {
  const session = useSession();
  const active = useRef<AbortController | null>(null);
  const [format,setFormat]=useState("zip");
  const [groups,setGroups]=useState(["sales","stock","exceptions","sandbox"]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  useEffect(() => {
    const off = session.boundary.subscribe(() => active.current?.abort());
    return () => { off(); active.current?.abort(); };
  }, [session.boundary]);
  async function download() {
    if (active.current||groups.length===0) return;
    const controller = new AbortController();
    active.current = controller;
    const epoch = session.boundary.epoch;
    setBusy(true); setError("");
    const timer = setTimeout(() => controller.abort(), 30_000);
    try {
      const params = new URLSearchParams({ from, through,format,groups:groups.join(",") });
      const mime=format==="xlsx"?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"application/zip";
      const response = await fetch(`/api/v1/backoffice/accounting-export?${params}`, {
        credentials: "include", cache: "no-store", redirect: "error", signal: controller.signal,
        headers: { Accept: mime },
      });
      if (response.status === 401) session.boundary.confirm(null);
      if (!response.ok || !response.headers.get("content-type")?.startsWith(mime))
        throw new Error("Export failed");
      const data = await response.blob();
      if (controller.signal.aborted || session.boundary.epoch !== epoch) return;
      const url = URL.createObjectURL(data);
      const link = document.createElement("a");
      link.href = url; link.download = `cafe-accounting-${from}-${through}.${format}`;
      document.body.append(link); link.click(); link.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch {
      if (session.boundary.epoch === epoch)
        setError("Chưa xuất được dữ liệu. Kiểm tra phiên, thử kỳ ngắn hơn hoặc thử lại sau.");
    } finally {
      clearTimeout(timer);
      if (active.current === controller) { active.current = null; setBusy(false); }
    }
  }
  return <Panel title="Xuất dữ liệu kế toán">
    <fieldset disabled={busy}>
      <legend>Nhóm dữ liệu</legend>
      {([["sales","Thực thu, chi tiết món và phí giao"],["stock","Kho và biến động"],["exceptions","Đơn hủy và ngoại lệ"],["sandbox","VNPay thử nghiệm"]] as const).map(([key,label])=>
        <label className="bo-field" key={key}><span>{label}</span><input type="checkbox" checked={groups.includes(key)}
          onChange={e=>setGroups(selected=>e.target.checked?[...selected,key]:selected.filter(v=>v!==key))}/></label>)}
      <label className="bo-field">Định dạng<select value={format} onChange={e=>setFormat(e.target.value)}>
        <option value="zip">ZIP · CSV UTF-8</option><option value="xlsx">Excel · XLSX</option>
      </select></label>
    </fieldset>
    <p>Biên nhận thực thu, chi tiết món, phí giao, biến động kho và ngoại lệ. VNPay thử nghiệm tách riêng.</p>
    <p>Kỳ {from} đến {through} · Tồn kho được ghi tại thời điểm xuất.</p>
    <button type="button" className="bo-btn bo-primary" disabled={busy||groups.length===0} onClick={() => void download()}>
      {busy ? "Đang xuất dữ liệu…" : "Tải dữ liệu kế toán"}
    </button>
    {error && <p role="alert" className="bo-notice bo-danger">{error}</p>}
  </Panel>;
}

export function OperationsBrief({ owner = false }: { owner?: boolean }) {
  const today = new Intl.DateTimeFormat("sv-SE",{timeZone:"Asia/Ho_Chi_Minh"}).format(new Date());
  const [from,setFrom]=useState(today);
  const [through,setThrough]=useState(today);
  const period=owner?("?" + new URLSearchParams({from,through})):"";
  const [reply, setReply] = useState<Row | null>(null);
  const [attempt, setAttempt] = useState(0);
  const recommendations = reply && Array.isArray(reply.recommendations) ? rows(reply.recommendations) : [];
  const revenue=reply?.revenue ? row(reply.revenue) : null;
  const money=(amount:unknown)=>new Intl.NumberFormat("vi-VN",{style:"currency",currency:"VND"}).format((typeof amount==="bigint"?amount:BigInt(str(amount))));
  return <Panel title="Trợ lý vận hành">
    <p>Gợi ý việc cần xem trước từ trạng thái thực tế. AI không tự thay đổi đơn, kho hoặc thanh toán.</p>
    {owner && <div className="bo-filters">
      <label className="bo-field">Từ ngày<input type="date" value={from} onChange={e=>{setFrom(e.target.value);setReply(null);}} /></label>
      <label className="bo-field">Đến ngày<input type="date" value={through} onChange={e=>{setThrough(e.target.value);setReply(null);}} /></label>
    </div>}
    <Action key={attempt+period} path={"/backoffice/operations-advice"+period} label="Phân tích công việc hiện tại"
      idempotent={false} build={() => ({})} onSuccess={setReply}/>
    {reply && <>
      <p role="status">{reply.source === "AI_LOCAL" ? "Đề xuất của Mèo Trợ Lý" : "Gợi ý theo tình trạng hiện tại"}</p>
      {revenue && <dl className="bo-staff-queue">
        <div><dt>Thực thu trong kỳ</dt><dd>{money(revenue.receivedVnd)}</dd></div>
        <div><dt>Kỳ liền trước cùng số ngày</dt><dd>{money(revenue.previousVnd)}</dd></div>
        <div><dt>Chênh lệch thực thu</dt><dd>{money(BigInt(str(revenue.receivedVnd))-BigInt(str(revenue.previousVnd)))}</dd></div>
      </dl>}
      {reply.codVnd != null && <p>COD còn phải thu trên các đơn đang giao được phân công <strong>{money(reply.codVnd)}</strong></p>}
      {recommendations.length ? recommendations.map(item => <div className="bo-flow" key={str(item.code)}>
        <Link to={str(item.href)}>{str(item.label)}</Link><b>{str(item.count)}</b>
      </div>) : <p>Không có nhóm công việc đang chờ trong phạm vi kiểm tra.</p>}
      <button type="button" className="bo-btn" onClick={() => { setReply(null); setAttempt(n => n + 1); }}>Phân tích lại</button>
    </>}
  </Panel>;
}
