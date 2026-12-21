import {useSession} from "../../shared/session/sessionContext";
import {authority} from "../backoffice/api";
import {useData} from "../backoffice/hooks";
import {Dashboard} from "../backoffice/Operations";
import {Notice,Panel} from "../backoffice/ui";
export function StaffHomePage(){
 const s=useSession(),q=useData("/backoffice/context",authority);
 if(q.isPending)return <p role="status">Đang mở không gian làm việc…</p>;
 if(q.error)return <Panel title="Chưa thể mở không gian làm việc"><Notice error={q.error}/></Panel>;
 if(!q.data||q.data.actorId!==s.identity?.id)return <p role="alert">Chưa xác nhận được quyền truy cập cửa hàng.</p>;
 return <section className="staff-shell"><Dashboard authority={q.data}/></section>;
}
