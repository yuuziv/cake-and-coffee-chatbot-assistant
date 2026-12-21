import {Link} from "react-router";
import {useSession} from "../../shared/session/sessionContext";
import {ApiError} from "../../shared/api/http";
import {WorkspaceFrame} from "./WorkspaceFrame";
import {PageTitle,Panel} from "./ui";

export function UnavailableDashboard({error,retry}:{error:unknown;retry:()=>void}) {
 const session=useSession();
 const failure=error instanceof ApiError?error:null;
 const canManageMenu=!failure?.code?.startsWith("OWNER_")&&session.identity?.permissions.includes("CATALOG_MANAGE");
 const message=failure?.code==="STORE_CONFIGURATION_UNAVAILABLE"?"Cửa hàng chưa sẵn sàng. Liên hệ quản lý cửa hàng."
  :failure?.code==="OWNER_SCHEMA_UPGRADE_REQUIRED"?"Tính năng bảo mật chưa sẵn sàng. Liên hệ bộ phận hỗ trợ."
  :failure?.status===403||failure?.status===404?"Chưa xác nhận được quyền truy cập cửa hàng của bạn."
  :"Không tải được không gian làm việc. Vui lòng thử lại.";
 return <WorkspaceFrame context={null} title="Tổng quan" entries={canManageMenu?[{to:"/manager",label:"Quản lý thực đơn",group:"VẬN HÀNH",icon:"☷"}]:[]}>
  <PageTitle title="Tổng quan"/>
  <Panel title="Chưa mở được không gian làm việc">
   <p role="alert">{message}</p>
   <button className="bo-btn" onClick={retry}>Thử lại</button>
   {failure?.code&&<details><summary>Mã hỗ trợ</summary><code>{failure.code}</code></details>}
  </Panel>
  {canManageMenu&&<Link className="bo-btn" to="/manager">Mở quản lý thực đơn</Link>}
 </WorkspaceFrame>;
}
