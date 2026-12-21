import {useEffect} from "react";
import {useQuery,useQueryClient} from "@tanstack/react-query";
import {ApiError,getJson} from "../../shared/api/http";
import {useSession} from "../../shared/session/sessionContext";
import {parseAddress} from "./addressesApi";
export function useAddresses(enabled=true){
 const session=useSession(),client=useQueryClient(),owner=session.identity?.id,epoch=session.boundary.epoch;
 const allowed=enabled&&!!owner&&!session.busy&&!!session.identity?.permissions.includes("CHECKOUT_OWN_CREATE")&&session.identity.permissions.includes("ORDER_OWN_READ");
 useEffect(()=>session.boundary.subscribe(()=>{void client.cancelQueries({queryKey:["customer-addresses"]});client.removeQueries({queryKey:["customer-addresses"]});}),[session.boundary,client]);
 const assert=()=>{if(!allowed||session.boundary.epoch!==epoch||session.boundary.owner!==owner)throw new DOMException("Session changed","AbortError");};
 const query=useQuery({queryKey:["customer-addresses",owner,epoch],enabled:allowed,retry:false,gcTime:0,queryFn:async({signal})=>{assert();const value=await getJson("/customer/addresses",v=>{if(!Array.isArray(v)||v.length>20)throw new ApiError("invalid-data");return v.map(parseAddress);},signal);assert();return value;}});
 return{session,client,owner,epoch,allowed,assert,query};
}
