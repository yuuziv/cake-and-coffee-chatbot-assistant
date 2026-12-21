import {useSyncExternalStore} from "react";
import {useQuery} from "@tanstack/react-query";
import {useSession} from "../../shared/session/sessionContext";
import {ApiError} from "../../shared/api/http";
import {read} from "./api";
export function useBoundaryEpoch(){const {boundary}=useSession();return useSyncExternalStore(boundary.subscribe,()=>boundary.epoch,()=>boundary.epoch);}
export function useData<T>(path:string,parse:(v:unknown)=>T,enabled=true,refetchInterval:number|false|((data:T|undefined)=>number|false)=false) {const s=useSession(),epoch=useBoundaryEpoch();return useQuery({queryKey:["backoffice",s.identity?.id,epoch,path],enabled,queryFn:async({signal})=>{if(epoch!==s.boundary.epoch)throw new DOMException("Session changed","AbortError");try{const value=await read(path,parse,signal);if(epoch!==s.boundary.epoch)throw new DOMException("Session changed","AbortError");return value;}catch(e){if(e instanceof ApiError&&e.status===401)s.boundary.confirm(null);throw e;}},retry:false,staleTime:0,refetchOnWindowFocus:true,refetchInterval:query=>query.state.error instanceof ApiError&&[401,403,404].includes(query.state.error.status??0)?false:typeof refetchInterval==="function"?refetchInterval(query.state.data):refetchInterval,refetchIntervalInBackground:false});}
