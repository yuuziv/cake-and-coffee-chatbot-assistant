import { useEffect,useState } from "react";
import { useQuery,useQueryClient } from "@tanstack/react-query";
import { getJson } from "../../shared/api/http";
import { useSession } from "../../shared/session/sessionContext";
export function useMvp<T>(path:string,parse:(v:unknown)=>T,enabled=true){const session=useSession(),client=useQueryClient(),[epoch,setEpoch]=useState(session.boundary.epoch);const owner=session.identity?.id;
 useEffect(()=>session.boundary.subscribe(()=>{void client.cancelQueries({queryKey:["mvp"]});client.removeQueries({queryKey:["mvp"]});setEpoch(session.boundary.epoch);}),[session.boundary,client]);
 return useQuery({queryKey:["mvp",owner,epoch,path],enabled:enabled&&!!owner&&session.status==="success"&&!session.busy&&epoch===session.boundary.epoch,queryFn:async({signal})=>{const current=()=>{if(session.boundary.epoch!==epoch||session.boundary.owner!==owner)throw new DOMException("Session changed","AbortError");};current();const result=await getJson(path,parse,signal);current();return result;},retry:false,gcTime:0,staleTime:0,refetchOnWindowFocus:false});}
