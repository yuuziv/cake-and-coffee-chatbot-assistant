import {ApiError} from "../../shared/api/http";
import {isUuid} from "../../shared/lib/uuid";
export type Address={id:string;recipientName:string;recipientPhone:string;provinceOrCity:string;wardOrCommune:string;districtOrArea:string;detailAddress:string;note:string;isDefault:boolean;active:boolean;version:string};
export function parseAddress(input:unknown):Address{
 const a=input as Address;
 if(!a||!isUuid(a.id)||typeof a.version!=="string"||!/^\d+$/.test(a.version)||typeof a.isDefault!=="boolean"||typeof a.active!=="boolean"||![a.recipientName,a.recipientPhone,a.provinceOrCity,a.wardOrCommune,a.districtOrArea,a.detailAddress,a.note].every(x=>typeof x==="string")||!a.recipientName||!a.provinceOrCity||!a.wardOrCommune||!a.detailAddress)throw new ApiError("invalid-data");return a;
}
