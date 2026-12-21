import { useEffect, type ReactNode } from "react";
import { Link } from "react-router";
import { sessionKey } from "../../shared/session/api";
import { clearAudit, useAuditAccess } from "./access";
import { AuditScope } from "./auditContext";
export function AuditGate({ children }: { children: ReactNode }) {
  const { session,client,scope,domains,assertCurrent }=useAuditAccess();
  useEffect(()=>{if(!domains.length)clearAudit(client);return()=>clearAudit(client,scope);},[client,scope,domains.length]);
  const retry=()=>void client.invalidateQueries({queryKey:sessionKey,exact:true});
  if(session.status==="error")return <div className="admin-gate" role="alert"><p>Chưa xác nhận được phiên xem nhật ký.</p><button className="button" onClick={retry}>Thử lại phiên</button></div>;
  if(session.status==="pending"||session.busy)return <p className="admin-gate" role="status">Đang kiểm tra quyền xem nhật ký…</p>;
  if(!session.identity)return <p className="admin-gate">Vui lòng <Link to="/login">đăng nhập</Link> để xem nhật ký.</p>;
  if(session.identity.status!=="ACTIVE")return <p className="admin-gate" role="alert">Tài khoản chưa ở trạng thái hoạt động.</p>;
  if(!session.identity.permissions.some(p=>p==="AUDIT_SYSTEM_READ"||p==="AUDIT_BUSINESS_READ"))return <p className="admin-gate" role="alert">Bạn không có quyền đọc nhật ký.</p>;
  if(!domains.length)return <div className="admin-gate" role="status"><p>Đang chờ xác minh lại quyền nhật ký.</p><button className="button" onClick={retry}>Kiểm tra lại phiên</button></div>;
  return <AuditScope value={{key:scope,domains,assertCurrent}}>{children}</AuditScope>;
}
