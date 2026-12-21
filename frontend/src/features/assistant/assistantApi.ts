import { ApiError, requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { isUuid } from "../../shared/lib/uuid";
import { exactInteger } from "../cart/contracts";
export type CartPreview={productId:string;productName:string;variantId:string;variantName:string;quantity:number;
  choices:{valueId:string;groupName:string;valueName:string;quantity:number}[];unitPriceVnd:string;totalVnd:string};
type CartChange={cartId:string;version:string;lineId:string;productName:string;variantName:string;
  oldQuantity:number;quantity:number;unitPriceVnd:string;lineTotalVnd:string};
type Conversation={conversationId:string|null;revision:number;busy:boolean;turns:{question:string;answer:string}[];cartPreview?:CartPreview|null;cartChange?:CartChange|null};
export const emptyConversation:Conversation={conversationId:null,revision:0,busy:false,turns:[]};
function record(input:unknown,keys:string[]):Record<string,unknown>{
  if(!input||typeof input!=="object"||Array.isArray(input)||Object.keys(input).length!==keys.length||Object.keys(input).some(k=>!keys.includes(k)))throw new ApiError("invalid-data");
  return input as Record<string,unknown>;
}
export function parseConversation(input:unknown):Conversation{
  const keys=["conversationId","revision","busy","turns"];
  if(input&&typeof input==="object"&&Object.prototype.hasOwnProperty.call(input,"cartPreview"))keys.push("cartPreview");
  if(input&&typeof input==="object"&&Object.prototype.hasOwnProperty.call(input,"cartChange"))keys.push("cartChange");
  const v=record(input,keys);
  if(!(v.conversationId===null||isUuid(v.conversationId))||typeof v.revision!=="number"||!Number.isSafeInteger(v.revision)||v.revision<0||typeof v.busy!=="boolean"||!Array.isArray(v.turns)||v.turns.length!==Math.min(v.revision,8)||(v.conversationId===null&&(v.revision!==0||v.busy)))throw new ApiError("invalid-data");
  const turns=v.turns.map((input:unknown)=>{
    const t=record(input,["question","answer"]);
    if(typeof t.question!=="string"||!t.question.trim()||t.question.length>1000||typeof t.answer!=="string"||!t.answer.trim()||t.answer.length>4096)throw new ApiError("invalid-data");
    return {question:t.question,answer:t.answer};
  });
  const cartPreview=v.cartPreview==null?null:parsePreview(v.cartPreview);
  const cartChange=v.cartChange==null?null:parseChange(v.cartChange);
  if((cartPreview||cartChange)&&(v.conversationId===null||v.busy||v.revision===0)||cartPreview&&cartChange)throw new ApiError("invalid-data");
  return {conversationId:v.conversationId,revision:v.revision,busy:v.busy,turns,...(keys.includes("cartPreview")?{cartPreview}:{}),...(keys.includes("cartChange")?{cartChange}:{})};
}
function parsePreview(input:unknown):CartPreview{
  const p=record(input,["productId","productName","variantId","variantName","quantity","choices","unitPriceVnd","totalVnd"]);
  if(!isUuid(p.productId)||!isUuid(p.variantId)||typeof p.productName!=="string"||!p.productName.trim()||p.productName.length>160||
     typeof p.variantName!=="string"||!p.variantName.trim()||p.variantName.length>120||typeof p.quantity!=="number"||
     !Number.isInteger(p.quantity)||p.quantity<1||p.quantity>10||!Array.isArray(p.choices)||p.choices.length>100||
     !exactInteger(p.unitPriceVnd)||!exactInteger(p.totalVnd)||BigInt(p.unitPriceVnd)*BigInt(p.quantity)!==BigInt(p.totalVnd))
    throw new ApiError("invalid-data");
  const choices=p.choices.map((value:unknown)=>{
    const c=record(value,["valueId","groupName","valueName","quantity"]);
    if(!isUuid(c.valueId)||typeof c.groupName!=="string"||!c.groupName.trim()||c.groupName.length>120||
       typeof c.valueName!=="string"||!c.valueName.trim()||c.valueName.length>120||typeof c.quantity!=="number"||
       !Number.isInteger(c.quantity)||c.quantity<1||c.quantity>20)throw new ApiError("invalid-data");
    return {valueId:c.valueId,groupName:c.groupName,valueName:c.valueName,quantity:c.quantity};
  });
  if(new Set(choices.map(c=>c.valueId)).size!==choices.length)throw new ApiError("invalid-data");
  return {productId:p.productId,productName:p.productName,variantId:p.variantId,variantName:p.variantName,
    quantity:p.quantity,choices,unitPriceVnd:p.unitPriceVnd,totalVnd:p.totalVnd};
}
function parseChange(input:unknown):CartChange{
  const p=record(input,["cartId","version","lineId","productName","variantName","oldQuantity","quantity","unitPriceVnd","lineTotalVnd"]);
  if(!isUuid(p.cartId)||!isUuid(p.lineId)||!exactInteger(p.version)||typeof p.productName!=="string"||!p.productName.trim()||p.productName.length>160||
    typeof p.variantName!=="string"||!p.variantName.trim()||p.variantName.length>120||
    typeof p.oldQuantity!=="number"||!Number.isInteger(p.oldQuantity)||p.oldQuantity<1||p.oldQuantity>10||
    typeof p.quantity!=="number"||!Number.isInteger(p.quantity)||p.quantity<0||p.quantity>10||p.quantity===p.oldQuantity||
    !exactInteger(p.unitPriceVnd)||!exactInteger(p.lineTotalVnd)||BigInt(p.unitPriceVnd)*BigInt(p.quantity)!==BigInt(p.lineTotalVnd))
    throw new ApiError("invalid-data");
  return {cartId:p.cartId,version:p.version,lineId:p.lineId,productName:p.productName,variantName:p.variantName,
    oldQuantity:p.oldQuantity,quantity:p.quantity,unitPriceVnd:p.unitPriceVnd,lineTotalVnd:p.lineTotalVnd};
}
export const getConversation = (signal: AbortSignal) =>
  requestJson("/assistant/conversations/current", (input) => {
    const history = parseConversation(input);
    if (history.cartPreview || history.cartChange) throw new ApiError("invalid-data");
    return history;
  }, signal, {});
export async function askAssistant(message:string,conversation:Conversation,signal:AbortSignal){
  const token=await csrf(signal);
  const result=await requestJson("/assistant/chat",parseConversation,signal,{method:"POST",body:{message,conversationId:conversation.conversationId,revision:conversation.revision},csrf:token},35000);
  if(!result.conversationId||result.busy||result.revision!==conversation.revision+1||(conversation.conversationId!==null&&result.conversationId!==conversation.conversationId)||result.turns.at(-1)?.question!==message)throw new ApiError("invalid-data");
  return result;
}
export async function deleteConversation(id:string,signal:AbortSignal){
  const token=await csrf(signal);
  await requestJson(`/assistant/conversations/${id}`,()=>undefined,signal,{method:"DELETE",csrf:token,expectedStatus:204});
}
export function assistantError(error:unknown){
  if(error instanceof ApiError){
    if(error.status===409||error.status===404)return "Cuộc trò chuyện đã đổi hoặc hết hạn. Hãy tải lại chat.";
    if(error.status===400)return "Tin nhắn chưa hợp lệ hoặc quá dài. Hãy viết ngắn hơn.";
    if(error.status===429)return "Mèo đang bận hoặc bạn gửi quá nhiều tin. Tải lại chat rồi thử sau.";
    if(error.status===401||error.status===403)return "Phiên truy cập chưa hợp lệ. Hãy tải lại trang.";
    if(error.kind==="timeout")return "Mèo phản hồi quá lâu. Tải lại chat để kiểm tra kết quả.";
    if(error.code==="ASSISTANT_OUTPUT_LIMIT")return "Câu trả lời của Mèo bị giới hạn độ dài. Tải lại chat rồi thử hỏi ngắn hơn nhé.";
    if(error.code==="ASSISTANT_TIMEOUT")return "Mèo xử lý quá lâu. Tải lại chat để kiểm tra rồi thử lại.";
    if(error.code==="ASSISTANT_DISABLED")return "Mèo chưa được bật. Bạn vẫn có thể xem thực đơn.";
    if(error.status===503)return "Mèo tạm thời chưa phản hồi được. Tải lại chat rồi thử sau nhé.";
  }
  return "Chưa xác nhận được kết quả. Tải lại chat trước khi gửi tiếp.";
}
