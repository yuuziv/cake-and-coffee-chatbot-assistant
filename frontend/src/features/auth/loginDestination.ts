import {safeNext} from "./safeNext";
import type {Identity} from "../../shared/session/contracts";
import {ApiError} from "../../shared/api/http";
import {authority,read} from "../backoffice/api";
const workspace=(path:string)=>/^\/(?:backoffice|manager|staff|admin)(?:\/|\?|$)/.test(path);
/** Routing preference only. Never grants business authority or supplies a store ID. */
export function employeeEntry(identity:Identity){return identity.roles.some(r=>r!=="CUSTOMER")||identity.permissions.some(p=>/^(?:CATALOG_MANAGE|ORDER_STORE_READ|ORDER_CONFIRM|PICKUP_HANDOVER|PRODUCTION_ASSIGNED_UPDATE|DELIVERY_ASSIGNED_UPDATE|INVENTORY_MANAGE|INVENTORY_ADJUSTMENT_REQUEST|INVENTORY_ADJUSTMENT_APPROVE|IDENTITY_USERS_READ|AUDIT_SYSTEM_READ|AUDIT_BUSINESS_READ)$/.test(p));}
export async function loginDestination(identity:Identity|null,requestedNext:string|null,signal:AbortSignal){
 const next=safeNext(requestedNext);
 let operational=identity?employeeEntry(identity):false;
 if(identity)try{const c=await read("/backoffice/context",authority,signal);signal.throwIfAborted();if(c.actorId===identity.id)operational=operational||c.owner||c.manager||c.catalog||Object.values(c.capabilities).some(Boolean);}catch(e){signal.throwIfAborted();if(e instanceof ApiError&&e.code==="OWNER_EMAIL_ENROLLMENT_REQUIRED")return "/backoffice/security";/* Missing config cannot grant authority; destination shows a diagnostic workspace. */}
 return operational?(next&&workspace(next)?next:"/backoffice"):(next&&!workspace(next)?next:"/");
}
