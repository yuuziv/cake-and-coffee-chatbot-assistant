import { useState } from "react";
import source from "./address-data/administrative-units.json";

type Unit=[code:string,name:string];
const provinces=source as [code:string,name:string,wards:Unit[]][];
const plain=(value:string)=>value.normalize("NFD").replace(/\p{M}/gu,"").toLowerCase().replaceAll("đ","d").trim();

function UnitSelect({label,units,selected,onSelect}:{label:string;units:Unit[];selected:string;onSelect:(name:string)=>void}){
 const [search,setSearch]=useState("");
 const choices=units.filter(([,name])=>name===selected||plain(name).includes(plain(search)));
 return <div className="bo-field">
  <label>Tìm {label.toLowerCase()}<input value={search} maxLength={120} onChange={e=>setSearch(e.target.value)}/></label>
  <label>{label}<select value={selected} onChange={e=>onSelect(e.target.value)} required>
   <option value="">{choices.length?"Chọn "+label.toLowerCase():"Không có kết quả"}</option>
   {choices.map(([code,name])=><option key={code} value={name}>{name}</option>)}
  </select></label>
 </div>;
}

export function AdministrativeAddressPicker({city,ward,onChange,disabled=false}:{
 city:string;ward:string;onChange:(city:string,ward:string)=>void;disabled?:boolean;
}){
 const province=provinces.find(([,name])=>name===city);
 const legacy=!!city&&(!province||!!ward&&!province[2].some(([,name])=>name===ward));
 const [manual,setManual]=useState(legacy);
 if(disabled)return <div className="journey-card"><p>Tỉnh / thành phố <strong>{city||"Chưa lưu"}</strong></p>
  <p>Phường / xã <strong>{ward||"Chưa lưu"}</strong></p></div>;
 return <fieldset className="administrative-picker"><legend>Đơn vị hành chính</legend>
  {legacy&&<small>Địa chỉ cũ — kiểm tra khi chỉnh sửa.</small>}
  {manual?<><label className="bo-field">Tỉnh / thành phố<input value={city} required maxLength={120} onChange={e=>onChange(e.target.value,"")}/></label>
   <label className="bo-field">Phường / xã<input value={ward} required maxLength={120} onChange={e=>onChange(city,e.target.value)}/></label></>:<>
   <UnitSelect label="Tỉnh / thành phố" units={provinces.map(([code,name])=>[code,name])} selected={province?.[1]??""}
    onSelect={name=>onChange(name,"")}/>
   {province?<UnitSelect key={province[0]} label="Phường / xã" units={province[2]} selected={ward} onSelect={name=>onChange(city,name)}/>:
    <p>Chọn tỉnh hoặc thành phố để xem phường, xã.</p>}
  </>}
  <button type="button" className="bo-btn" onClick={()=>{setManual(!manual);if(legacy&&manual)onChange("","");}}>
   {manual?"Chọn từ danh mục":"Không tìm thấy · nhập thủ công"}
  </button>
 </fieldset>;
}

export function AddressPickerFields({initialCity,initialWard,disabled}:{initialCity:string;initialWard:string;disabled:boolean}){
 const [city,setCity]=useState(initialCity),[ward,setWard]=useState(initialWard);
 return <>
  <AdministrativeAddressPicker city={city} ward={ward} disabled={disabled} onChange={(nextCity,nextWard)=>{setCity(nextCity);setWard(nextWard);}}/>
  <input type="hidden" name="provinceOrCity" value={city}/>
  <input type="hidden" name="wardOrCommune" value={ward}/>
 </>;
}
