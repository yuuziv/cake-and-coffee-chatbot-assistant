import { ApiError } from "../../shared/api/http";

export type DeliveryFee={freeMetres:number;maxMetres:number;stepMetres:number;feePerStepVnd:number};
export const defaultFee:DeliveryFee={freeMetres:2000,maxMetres:5000,stepMetres:1000,feePerStepVnd:5000};
export function checkedFee(value:unknown):DeliveryFee {
 if(!value||typeof value!=="object")throw new ApiError("invalid-data");
 const {freeMetres,maxMetres,stepMetres,feePerStepVnd}=value as DeliveryFee;
 if(![freeMetres,maxMetres,stepMetres,feePerStepVnd].every(Number.isSafeInteger)||freeMetres<0||maxMetres<freeMetres||
  maxMetres>100000||stepMetres<1||stepMetres>100000||feePerStepVnd<0||feePerStepVnd>1000000||
  Math.ceil((maxMetres-freeMetres)/stepMetres)>100)throw new ApiError("invalid-data");
 return {freeMetres,maxMetres,stepMetres,feePerStepVnd};
}
export function feeForDistance(policy:DeliveryFee,metres:number):number|null {
 if(!Number.isSafeInteger(metres)||metres<0||metres>policy.maxMetres)return null;
 return Math.max(0,Math.ceil((metres-policy.freeMetres)/policy.stepMetres))*policy.feePerStepVnd;
}
export function metresFromKm(value:string){
 const parts=/^(\d{1,3})(?:[.,](\d{1,3}))?$/.exec(value.trim());
 return parts?Number(parts[1])*1000+Number((parts[2]??"").padEnd(3,"0")):NaN;
}
