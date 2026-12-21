import { storeDisplayName } from "./storeDisplayName";
import { checkedFee, defaultFee, feeForDistance, metresFromKm } from "../orderRequests/deliveryFee";
import { formatVnd } from "../../shared/lib/vnd";
import { AdministrativeAddressPicker } from "../customer/AdministrativeAddressPicker";
import { useState } from "react";
import { ApiError } from "../../shared/api/http";
import { isUuid } from "../../shared/lib/uuid";
import { useData } from "./hooks";
import { row, str, type Authority } from "./api";
import { Action, GridTable, KeyValueGrid, Notice, PageTitle, Panel } from "./ui";

const path="/backoffice/store-settings";
const fields=[
 ["provinceOrCity","Tỉnh / thành phố",120,true],
 ["wardOrCommune","Phường / xã",120,true],
 ["districtOrArea","Quận / khu vực",120,false],
 ["detailAddress","Địa chỉ đầy đủ",500,true],
 ["handoffNote","Ghi chú điểm nhận",500,false],
] as const;
type Address=Record<typeof fields[number][0],string>;
function settings(v:unknown) {
 const r=row(v);
 if(!isUuid(r.storeId)||typeof r.version!=="string"||!/^\d+$/.test(r.version)
   ||!["canEdit","ready","deliveryEnabled","codEnabled","vnpayDeliveryEnabled","sandboxAvailable"].every(key=>typeof r[key]==="boolean")
   ||!["ZONE_FIXED_V1","ROAD_DISTANCE_V1","MANUAL_DISTANCE_V1"].includes(str(r.feeMode)))throw new ApiError("invalid-data");
 const address=r.address===null?null:row(r.address);
 if(address&&fields.some(([key])=>typeof address[key]!=="string"))throw new ApiError("invalid-data");
 return {storeId:r.storeId,version:r.version,canEdit:r.canEdit===true,ready:r.ready===true,
  deliveryEnabled:r.deliveryEnabled===true,codEnabled:r.codEnabled===true,vnpayDeliveryEnabled:r.vnpayDeliveryEnabled===true,
  sandboxAvailable:r.sandboxAvailable===true,feeMode:str(r.feeMode),
  fee:r.fee===undefined?defaultFee:checkedFee(r.fee),reason:typeof r.reason==="string"?r.reason:null,address:address as Address|null};
}

type Settings=ReturnType<typeof settings>;

export function StoreSettings({authority}:{authority:Authority}) {
 const query=useData(path,settings);
 const [generation,reload]=useState(0);
 return <>
  <PageTitle title="Cấu hình cửa hàng"><p>{storeDisplayName(authority.storeName)}</p></PageTitle>
  <Notice error={query.error}/>
  {query.error&&<button className="bo-btn" onClick={()=>void query.refetch()}>Thử tải lại</button>}
  {query.isPending&&<p role="status">Đang tải cấu hình cửa hàng…</p>}
  {query.data?.storeId===authority.storeId&&(!query.error||!(query.error instanceof ApiError)||![401,403].includes(query.error.status??0))&&
   <SettingsEditor key={generation} server={query.data} owner={authority.owner}
    onReload={()=>void query.refetch().then(result=>{if(result.isSuccess)reload(x=>x+1);})}/>}
  <Panel title="Cấu hình vận hành hiện tại">
   {authority.settings.length?authority.settings.map((config,i)=><KeyValueGrid key={i} entries={[
    ["Nhận tiền mặt",config.cash_enabled===true?"Đã cấu hình":"Chưa bật"],
    ["Đơn hoạt động tối đa",str(config.max_active_orders)],
    ["Đồ uống hoạt động tối đa",str(config.max_active_drinks)],
   ]}/>):<p>Chưa có cấu hình vận hành.</p>}
  </Panel>
 </>;
}

function SettingsEditor({server,owner,onReload}:{server:Settings;owner:boolean;onReload:()=>void}) {
 const [base,setBase]=useState(server);
 const [address,setAddress]=useState(()=>Object.fromEntries(fields.map(([key])=>[key,server.address?.[key]??""])) as Address);
 const [enabled,setEnabled]=useState(server.deliveryEnabled===true);
 const [cod,setCod]=useState(server.codEnabled);
 const [online,setOnline]=useState(server.vnpayDeliveryEnabled);
 const [feeInput,setFeeInput]=useState([server.fee.freeMetres/1000,server.fee.maxMetres/1000,server.fee.stepMetres/1000,server.fee.feePerStepVnd].map(String));
 const [example,setExample]=useState("");
 let fee:ReturnType<typeof checkedFee>|null=null;
 try{fee=checkedFee({freeMetres:metresFromKm(feeInput[0]??""),maxMetres:metresFromKm(feeInput[1]??""),
  stepMetres:metresFromKm(feeInput[2]??""),feePerStepVnd:/^\d+$/.test(feeInput[3]??"")?Number(feeInput[3]):NaN});}catch{/* form feedback below */}
 const [saved,setSaved]=useState(false);
 const editable=owner&&base.canEdit;
 const stale=BigInt(server.version)>BigInt(base.version);
 const readyToEnable=!enabled||(cod||online)&&(!online||server.sandboxAvailable)
  &&fields.every(([key,,,required])=>!required||!!address[key].trim());
 const dirty=fields.some(([key])=>address[key]!==(base.address?.[key]??""))||enabled!==base.deliveryEnabled
  ||base.feeMode!=="MANUAL_DISTANCE_V1"||cod!==base.codEnabled||online!==base.vnpayDeliveryEnabled||JSON.stringify(fee)!==JSON.stringify(base.fee);

 const destination=[address.detailAddress,address.wardOrCommune,address.districtOrArea,address.provinceOrCity].filter(Boolean).join(", ");
 const panels=<><div className="journey-columns">
  <Panel title="Thông tin cửa hàng">
   <AdministrativeAddressPicker city={address.provinceOrCity} ward={address.wardOrCommune}
     onChange={(provinceOrCity,wardOrCommune)=>setAddress({...address,provinceOrCity,wardOrCommune})} disabled={!editable}/>
   {fields.slice(2).map(([key,label,max,required])=><label className="bo-field" key={key}>{label}
    <input value={address[key]} required={required} maxLength={max} readOnly={!editable}
     onChange={event=>setAddress({...address,[key]:event.target.value})}/>
   </label>)}
   <p>Địa chỉ quán là điểm đi để nhân viên kiểm tra tuyến giao.</p>
   {destination&&<a href={`https://www.google.com/maps/search/?${new URLSearchParams({api:"1",query:destination})}`} target="_blank"
    rel="noopener noreferrer" referrerPolicy="no-referrer">Mở địa chỉ quán trên Google Maps</a>}
  </Panel>
  <Panel title="Giao hàng nội bộ">
   <p>{server.ready?"Giao hàng sẵn sàng theo cấu hình đã lưu.":"Giao hàng chưa sẵn sàng theo cấu hình đã lưu."}</p>
   {server.reason&&<Notice error={new ApiError("http",503,server.reason)}/>}
   <fieldset disabled={!editable}>
    <label><input type="checkbox" checked={enabled} onChange={event=>setEnabled(event.target.checked)}/> Nhận giao hàng</label>
    <label><input type="checkbox" checked={cod} onChange={event=>setCod(event.target.checked)}/> COD</label>
    <label><input type="checkbox" checked={online} disabled={!online&&server.sandboxAvailable!==true}
     onChange={event=>setOnline(event.target.checked)}/> VNPay thử nghiệm giao hàng</label>
   </fieldset>
   {base.feeMode!=="MANUAL_DISTANCE_V1"&&<p>Cần Owner lưu cấu hình để chuyển sang báo phí thủ công.</p>}
   <p>Nhân viên xác nhận quãng đường xe máy trước khi gửi báo giá.</p>
   {!readyToEnable&&<p role="status">Kiểm tra địa chỉ quán và phương thức thanh toán trước khi bật giao hàng.</p>}
  </Panel></div>
  <Panel title="Chính sách phí giao hàng">
    <div className="journey-columns">{["Miễn phí trong (km)","Phạm vi tối đa (km)","Mỗi bậc thêm (km)","Phí mỗi bậc (đ)"].map((label,index)=>
      <label className="bo-field" key={label}>{label}
       <input value={feeInput[index]} readOnly={!editable} inputMode={index===3?"numeric":"decimal"}
        onChange={event=>setFeeInput(values=>values.map((value,i)=>i===index?event.target.value:value))}/>
      </label>)}</div>
    {fee?<GridTable headers={["Phạm vi","Phí giao"]}>
      <tr><td>Đến {fee.freeMetres/1000} km</td><td>{formatVnd("0")}</td></tr>
      {Array.from({length:Math.ceil((fee.maxMetres-fee.freeMetres)/fee.stepMetres)},(_,index)=>{
        const start=fee.freeMetres+index*fee.stepMetres,end=Math.min(fee.maxMetres,start+fee.stepMetres);
        return <tr key={end}><td>Trên {start/1000} đến {end/1000} km</td><td>{formatVnd(String(feeForDistance(fee,end)))}</td></tr>;
      })}
     </GridTable>:<p role="alert">Kiểm tra bán kính, bước tăng và phí. Hỗ trợ tối đa 100 km, 100 bậc và 1.000.000 đ mỗi bậc.</p>}
    <label className="bo-field">Thử quãng đường (km)<input value={example} inputMode="decimal" onChange={event=>setExample(event.target.value)}/></label>
    {fee&&example&&<output>{feeForDistance(fee,metresFromKm(example))===null?"Ngoài phạm vi hoặc sai định dạng":formatVnd(String(feeForDistance(fee,metresFromKm(example))))}</output>}
  </Panel>
 </>;

 if(!editable)return <>{panels}<p>Chỉ Owner được thay đổi cấu hình giao hàng.</p></>;
 return <>
  {stale&&<p role="alert">Cấu hình máy chủ đã đổi. Bản nhập được giữ để đối chiếu.</p>}
  {dirty&&<p role="status">Có thay đổi chưa lưu.</p>}
  <button type="button" className="bo-btn" onClick={onReload}>Tải cấu hình đã lưu (bỏ bản nhập)</button>
  <Action key={base.version} path={path} method="PUT" label="Lưu cấu hình cửa hàng" disabled={stale||!dirty||!readyToEnable||!fee}
   build={()=>{
    if(stale||!dirty||!readyToEnable||!fee)throw new ApiError("invalid-data");
    return {expectedVersion:base.version,address,deliveryEnabled:enabled,feeMode:"MANUAL_DISTANCE_V1",codEnabled:cod,
     vnpayDeliveryEnabled:online,fee};
   }}
   onSuccess={value=>{
    const next=settings(value);setBase(next);setAddress(next.address??address);setSaved(true);
   }}>
   {panels}
   <p>Thay đổi cấu hình có thể làm báo giá và đơn chưa tiếp nhận cần xác nhận lại. Đơn đã tiếp nhận giữ giá đã chốt.</p>
   <label><input type="checkbox" required/> Tôi xác nhận cấu hình giao hàng.</label>
  </Action>
  {saved&&<p role="status">Đã lưu cấu hình cửa hàng.</p>}
 </>;
}
