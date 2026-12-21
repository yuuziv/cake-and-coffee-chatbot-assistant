import { storeDisplayName } from "./storeDisplayName";
import {CopilotLauncher} from "../copilot/CopilotShell";
import {useEffect,useRef,useState,type ReactNode} from "react";
import {Link,NavLink,useLocation,useNavigate} from "react-router";
import {useQueryClient} from "@tanstack/react-query";
import {useSession} from "../../shared/session/sessionContext";
import {csrf,me,sessionKey} from "../../shared/session/api";
import {requestJson} from "../../shared/api/http";
import {useAdminAccess} from "../admin/access";
import {useAuditAccess} from "../audit/access";
import {authority,type Authority} from "./api";
import {useData} from "./hooks";
import {Notice} from "./ui";
import { ShellIcon } from "../../app/ShellIcon";
import { staffWorkspace } from "../staff/staffNavigation";
import "./staff-workspace.css";
import "./backoffice.css";
import "./workspace-content.css";
import "./management-workspace.css";
type WorkspaceEntry={to:string;label:string;group:string;icon?:string};
export function WorkspaceFrame({children,entries,title,context}:{children:ReactNode;entries?:WorkspaceEntry[];title?:string;context?:Authority|null}){
 const s=useSession(),client=useQueryClient(),location=useLocation(),navigate=useNavigate();const dialog=useRef<HTMLDialogElement>(null),opener=useRef<HTMLButtonElement>(null);const [busy,setBusy]=useState(false),[error,setError]=useState<unknown>(null);const admin=useAdminAccess(),audit=useAuditAccess();
 const current=s.status==="success"&&!s.busy&&s.identity?.status==="ACTIVE";
 const q=useData("/backoffice/context",authority,context===undefined&&!!current);const resolved=context===undefined?q.data:context;const c=current&&resolved?.actorId===s.identity?.id?resolved:null;
 const links:WorkspaceEntry[]=entries??[
  ...(c?[{to:"/backoffice",label:"Tổng quan",group:"GIÁM SÁT / HOẠT ĐỘNG",icon:"▦"},...(!c.owner&&c.pos?[{to:"/backoffice/pos",label:"Mua mang đi",group:"GIÁM SÁT / HOẠT ĐỘNG",icon:"＋"}]:[]),...(c.owner||c.capabilities.can_accept||c.capabilities.can_cash||c.capabilities.can_manage_queue||c.capabilities.can_handover||c.capabilities.can_prepare?[{to:"/backoffice/orders",label:"Đơn hàng",group:"GIÁM SÁT / HOẠT ĐỘNG",icon:"▤"}]:[]),...(c.owner||c.capabilities.can_stock_read||c.capabilities.can_stock_write?[{to:"/backoffice/inventory",label:"Kho & nguyên liệu",group:"VẬN HÀNH",icon:"▧"}]:[]),...(c.owner||c.manager?[{to:"/backoffice/staff",label:"Nhân viên & phân quyền",group:"NHÂN SỰ",icon:"♧"}]:[]),...(c.owner?[{to:"/backoffice/reports",label:"Báo cáo & thống kê",group:"QUẢN TRỊ",icon:"▥"},{to:"/backoffice/security",label:"Bảo mật Owner",group:"QUẢN TRỊ",icon:"⌘"}]:[])]:[]),
  ...(c?.owner||c?.catalog&&!s.identity?.permissions.includes("CATALOG_MANAGE")?[{to:"/backoffice/catalog",label:"Thực đơn",group:"VẬN HÀNH"}]:[]),
  ...(c?.owner||c?.manager?[{to:"/backoffice/settings",label:"Cấu hình",group:"QUẢN TRỊ"}]:[]),
  ...(current&&s.identity?.permissions.includes("CATALOG_MANAGE")?[{to:"/manager",label:"Quản lý thực đơn",group:"VẬN HÀNH",icon:"☷"}]:[])
 ];
 if(!entries&&c){
   const cflags=c.capabilities;
   const canReadOrders=c.owner||cflags.can_accept||cflags.can_cash||cflags.can_manage_queue||cflags.can_handover||cflags.can_prepare;
   const canSeeTables=c.owner||!!s.identity?.permissions.includes("ORDER_STORE_READ")&&(cflags.can_accept||cflags.can_manage_queue||cflags.can_cash);
   if(canSeeTables)links.push({to:"/backoffice/reservations",label:"Phục vụ tại bàn",group:"BÁN HÀNG"});
   if(canReadOrders)links.push({to:"/backoffice/pickup",label:"Đặt trước",group:"BÁN HÀNG"});
   if(canReadOrders||cflags.can_deliver)links.push({to:"/backoffice/delivery",label:"Giao hàng",group:"BÁN HÀNG"});
 }
 const technical:WorkspaceEntry[]=[...(admin.allowed?[{to:"/admin/users",label:"Tài khoản hệ thống",group:"QUẢN TRỊ KỸ THUẬT",icon:"♧"}]:[]),...(audit.domains.length?[{to:"/admin/audit",label:"Nhật ký",group:"QUẢN TRỊ KỸ THUẬT",icon:"▤"}]:[])];
 const inbox:WorkspaceEntry[]=c&&!c.owner&&(!c.manager||s.identity?.permissions.includes("ORDER_STORE_READ"))&&(c.capabilities.can_accept||c.capabilities.can_decline||c.capabilities.can_manage_queue)?[{to:"/staff/order-requests",label:"Yêu cầu đặt món",group:"GIÁM SÁT / HOẠT ĐỘNG",icon:"▤"}]:[];
 const all=current?[...links,...inbox.filter(e=>!links.some(x=>x.to===e.to)),...technical.filter(e=>!links.some(x=>x.to===e.to))]:entries?.filter(e=>e.to==="/backoffice/security")??[];
 function close(){dialog.current?.close();opener.current?.focus();}
 useEffect(()=>{dialog.current?.close();},[location.key]);
 const management = !!(c?.owner||c?.manager)||!!(current&&location.pathname.startsWith("/manager")&&s.identity?.permissions.includes("CATALOG_MANAGE"));
 const staff = staffWorkspace(c) || !!(current && location.pathname.startsWith("/staff") && s.identity?.roles.includes("SALES_STAFF"));
 const cozy = staff||management;
 useEffect(()=>{
   if(!cozy)return;
   const frame=requestAnimationFrame(()=>{
     const main=document.getElementById("bo-main");
     const focused=document.activeElement;
     // An async authority response must not interrupt a user already editing the page.
     if(focused!==main && main?.contains(focused))return;
     main?.querySelector<HTMLElement>("[data-route-heading]")?.focus({preventScroll:true});
   });
   return()=>cancelAnimationFrame(frame);
 },[cozy,location.pathname]);
 async function logout() {
   if (busy) return;
   setBusy(true);setError(null);
   let release: (()=>void) | undefined;
   let confirmed = false;
   const signal = new AbortController().signal;
   try {
     release = await s.boundary.enter();
     await requestJson("/auth/logout",()=>null,signal,{method:"POST",csrf:await csrf(signal),expectedStatus:204});
     confirmed = true;
     s.boundary.confirm(null);
     client.setQueryData(sessionKey,null);
     client.removeQueries({queryKey:["backoffice"]});
   } catch (e) {
     setError(e);
     try {
       const identity=await me(signal);
       s.boundary.confirm(identity);client.setQueryData(sessionKey,identity);
       confirmed = identity === null;
     } catch { /* Wait for a verified session before returning private data. */ }
   } finally {
     release?.();
     if(typeof BroadcastChannel!=="undefined"){
       const channel=new BroadcastChannel("doancnpm-session");channel.postMessage("changed");channel.close();
     }
     setBusy(false);
   }
   if (confirmed) void navigate("/login",{replace:true});
 }
 function navigation(){return <><Link className="bo-brand" to="/backoffice"><span aria-hidden="true">{cozy ? <ShellIcon name="cup" /> : "☕"}</span><div><strong>Cake &amp; Coffee</strong></div></Link><p className="bo-store">KHÔNG GIAN LÀM VIỆC<strong>{c ? storeDisplayName(c.storeName) : "Không gian làm việc"}</strong></p><nav aria-label="Điều hướng Back-office">{[...new Set(all.map(e=>e.group))].map(group=><div key={group}><p className="bo-nav-group">{group}</p>{all.filter(e=>e.group===group).map(e=><NavLink className={({isActive})=>`bo-nav ${isActive?"active":""}`} key={e.to} to={e.to} end={e.to==="/backoffice"} onClick={close}><span aria-hidden="true">{cozy ? <ShellIcon name={workspaceNavIcon(e.to)} /> : e.icon??"▧"}</span>{e.label}</NavLink>)}</div>)}</nav><div className="bo-sidebar-foot">{cozy&&<img className="bo-sidebar-art" src="/images/cozy-backoffice/sidebar-table.webp" alt="" />}{!staff&&<Link to="/">← Website khách hàng</Link>}{current&&<button className="bo-btn" onClick={()=>void logout()} disabled={busy}>Đăng xuất</button>}</div></>;}
 return <div className={`backoffice bo-screen${cozy ? " bo-cozy-theme" : ""}${staff ? " bo-staff-theme" : ""}${management ? " bo-management" : ""}`}><a className="bo-skip" href="#bo-main">Đến nội dung chính</a><aside className="bo-sidebar">{navigation()}</aside><dialog ref={dialog} className="bo-mobile-sidebar" aria-label="Menu Back-office"><button className="bo-btn" onClick={close}>Đóng menu</button>{navigation()}</dialog><div className="bo-main"><header className="bo-topbar"><button ref={opener} className="bo-btn bo-mobile-toggle" aria-label="Mở menu Back-office" onClick={()=>dialog.current?.showModal()}><ShellIcon name="menu"/></button><span className="bo-breadcrumb"><span className="bo-hide-small">Không gian làm việc / </span><strong>{title??(location.pathname.startsWith("/manager")?"Quản lý thực đơn":location.pathname.startsWith("/admin")?"Quản trị kỹ thuật":location.pathname.startsWith("/staff/order-requests")?"Yêu cầu đặt món":"Không gian làm việc")}</strong></span><span className="bo-top-spacer"/><CopilotLauncher/>{c&&<span className="bo-badge">{c.owner?"Chủ cửa hàng":c.manager?"Quản lý":"Nhân viên"}</span>}<span className="bo-identity">{cozy && <ShellIcon name="account" />}<span>{current?s.identity?.displayName:""}</span></span></header><main id="bo-main" className="bo-content" tabIndex={-1} key={location.pathname}><Notice error={error}/>{children}</main></div></div>;
}

function workspaceNavIcon(path: string) {
  switch (path) {
    case "/backoffice": return "home";
    case "/backoffice/pos": return "cup";
    case "/backoffice/orders":
    case "/backoffice/pickup":
    case "/backoffice/delivery": return "cart";
    case "/backoffice/news": return "orders";
    case "/staff/order-requests": return "info";
    case "/manager":
    case "/backoffice/catalog":
    case "/backoffice/reports": return "menu";
    case "/backoffice/staff":
    case "/admin/users": return "account";
    case "/backoffice/security": return "shield";
    default: return "space";
  }
}
