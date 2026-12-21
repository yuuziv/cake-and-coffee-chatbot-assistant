import { useEffect, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useSession } from "../../shared/session/sessionContext";
import { productQuery } from "../catalog/queries";
import { initialFilters } from "../catalog/filters";
import { newsMediaUrl } from "./ArticleContent";
import { newsError, uploadImage } from "./adminApi";
import { blockLabels, slugPattern, type Block, type Media, type Run, type Target } from "./model";

export function ImageField({ label, value, onChange, disabled=false }: { label:string; value:Media|null; onChange:(media:Media|null)=>void; disabled?:boolean }) {
  const {boundary}=useSession();
  const controller=useRef<AbortController|null>(null);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const [credit,setCredit]=useState("");
  useEffect(()=>()=>controller.current?.abort(),[]);
  async function upload(file:File) {
    if (controller.current) return;
    const request=new AbortController(); controller.current=request;
    const off=boundary.subscribe(()=>request.abort());
    setBusy(true); setError("");
    try {
      const assetId=await uploadImage(boundary,file,credit,request.signal);
      if (!request.signal.aborted) onChange({assetId,alt:value?.alt??"",caption:value?.caption??"",decorative:value?.decorative??false});
    } catch (failure) { if(!request.signal.aborted)setError(newsError(failure)); }
    finally {off(); controller.current=null; if(!request.signal.aborted)setBusy(false);}
  }
  return <fieldset className="news-editor-image" disabled={disabled || busy}>
    <legend>{label}</legend>
    {value && <img src={newsMediaUrl(value.assetId,true)} alt="" loading="lazy"/>}
    <label>Ghi nguồn ảnh (tùy chọn)<input value={credit} onChange={e=>setCredit(e.target.value)} maxLength={180}/></label>
    <label>{value?"Thay ảnh PNG/JPEG":"Tải ảnh PNG/JPEG"}<input type="file" accept="image/png,image/jpeg" onChange={event=>{
      const file=event.target.files?.[0]; event.target.value="";
      if (file) void upload(file);
    }}/></label>
    {busy && <p role="status">Đang tải ảnh…</p>}
    {error && <p role="alert">{error}</p>}
    {value && <>
      <label className="news-check"><input type="checkbox" checked={value.decorative}
        onChange={e=>onChange({...value,decorative:e.target.checked})}/> Ảnh trang trí</label>
      {!value.decorative && <label>Mô tả ảnh<input maxLength={180} value={value.alt} onChange={e=>onChange({...value,alt:e.target.value})}/></label>}
      <label>Chú thích<input maxLength={240} value={value.caption} onChange={e=>onChange({...value,caption:e.target.value})}/></label>
      <button type="button" onClick={()=>onChange(null)}>Bỏ ảnh khỏi bài</button>
    </>}
  </fieldset>;
}

export function ProductPicker({value,onChange}:{value:string|null;onChange:(id:string|null)=>void}) {
  const [draft,setDraft]=useState("");
  const [term,setTerm]=useState("");
  const query=useQuery({...productQuery({...initialFilters,q:term,size:10}),enabled:!!term,retry:false});
  return <div className="news-product-picker">
    {value && <p>Món đã chọn: <a href={`/shop/${value}`} target="_blank" rel="noreferrer">Xem trong thực đơn</a></p>}
    <label>Tìm món<input type="search" value={draft} maxLength={120} onChange={e=>setDraft(e.target.value)}/></label>
    <button type="button" disabled={!draft.trim()} onClick={()=>{setTerm(draft.trim());if(term===draft.trim())void query.refetch();}}>Tìm trong thực đơn</button>
    {value && <button type="button" onClick={()=>onChange(null)}>Bỏ chọn món</button>}
    {term && query.isPending && <p role="status">Đang tìm…</p>}
    {query.isError && <p role="alert">Chưa tìm được món.</p>}
    {query.data && !query.data.items.length && <p>Không có món phù hợp.</p>}
    {query.data?.items.map(item=><button type="button" key={item.id} aria-pressed={item.id===value} onClick={()=>onChange(item.id)}>{item.name}</button>)}
  </div>;
}
function TargetField({ value, onChange }: { value:Target; onChange:(target:Target)=>void }) {
  const kind=value.kind==="route"?value.route:value.kind;
  const [slug,setSlug]=useState(value.kind==="news"?value.slug:"");
  return <div className="news-target">
    <label>Liên kết đến<select value={kind} onChange={event=>{
      const next=event.target.value;
      if(next==="news") onChange({kind:"news",slug:slugPattern.test(slug)?slug:""});
      else if (next==="product") onChange({kind:"product",productId:""});
      else if(next==="SHOP" || next==="NEWS" || next==="SPACE") onChange({kind:"route",route:next});
    }}>
      <option value="SHOP">Thực đơn</option><option value="NEWS">Bảng tin</option><option value="SPACE">Không gian</option>
      <option value="product">Món cụ thể</option><option value="news">Bài cụ thể</option>
    </select></label>
    {value.kind==="news" && <label>Slug bài public<input value={value.slug} maxLength={100} pattern="[a-z0-9]+(?:-[a-z0-9]+)*" onChange={e=>{setSlug(e.target.value);onChange({kind:"news",slug:e.target.value});}}/></label>}
    {value.kind==="product" && <ProductPicker value={value.productId || null} onChange={id=>onChange({kind:"product",productId:id??""})}/>}
  </div>;
}
type Option = readonly [string, string];
const align: Option[]=[["left","Trái"],["center","Giữa"],["right","Phải"]];
const size: Option[]=[["xs","Rất nhỏ"],["sm","Nhỏ"],["md","Vừa"],["lg","Lớn"],["xl","Rất lớn"],["2xl","Lớn nhất"]];
const tone: Option[]=[["primary","Xanh rêu"],["muted","Trầm"],["accent","Đất nung"]];
const aspect: Option[]=[["natural","Theo ảnh"],["1:1","1:1"],["4:3","4:3"],["16:9","16:9"]];
function Select({ label, value, items, change }: { label:string; value:string|number;items:Option[];change:(value:string)=>void }) {
  return <label>{label}<select value={value} onChange={e=>change(e.target.value)}>{items.map(([key,text])=><option key={key} value={key}>{text}</option>)}</select></label>;
}

export function BlockInspector({ block, update, canvas=false }: { block:Block; update:(value:Block)=>void; canvas?:boolean }) {
  function attribute(key:string,value:string|number) { update({...block,attrs:{...block.attrs,[key]:value}} as Block); }
  const style = (key:string,label:string,value:string|number,items:Option[]) =>
    <Select label={label} value={value} items={items} change={next=>attribute(key,typeof value==="number"?Number(next):next)}/>;
  const text = (label:string,value:string,limit:number,change:(value:string)=>void) =>
    <label>{label}<textarea rows={3} maxLength={limit} value={value} onChange={e=>change(e.target.value)}/></label>;

  if (canvas) {
    if(block.type==="heading" || block.type==="quote") return text(blockLabels[block.type],block.text,block.type==="heading"?200:1200,value=>update({...block,text:value}));
    if(block.type==="paragraph") return <label>Đoạn đầu<textarea rows={3} maxLength={4000} value={block.runs[0]?.text??""} onChange={e=>{
      const runs=[...block.runs]; runs[0]={...(runs[0]??{marks:[],target:null}),text:e.target.value}; update({...block,runs});
    }}/></label>;
    return null;
  }

  switch(block.type) {
    case "heading": return <>
      {style("level","Cấp tiêu đề",block.attrs.level,[["2","H2"],["3","H3"],["4","H4"]])}
      {style("size","Cỡ chữ",block.attrs.size,size)}{style("align","Căn lề",block.attrs.align,align)}{style("tone","Màu chữ",block.attrs.tone,tone)}
    </>;
    case "paragraph": {
      const paragraph=block;
      function change(index:number,run:Run){update({...paragraph,runs:paragraph.runs.map((current,i)=>i===index?run:current)});}
      return <>
        {style("align","Căn lề",block.attrs.align,align)}
        {style("size","Cỡ chữ",block.attrs.size,size)}
        {style("lineHeight","Dãn dòng",block.attrs.lineHeight,[["compact","Gọn"],["normal","Chuẩn"],["relaxed","Thoáng"]])}
        {block.runs.map((run,index)=><fieldset key={index}>
          <legend>Đoạn chữ {index+1}</legend>
          {text("Nội dung",run.text,4000,value=>change(index,{...run,text:value}))}
          <div className="news-editor-actions">{(["bold","italic","underline"] as const).map((mark,i)=>
            <button type="button" key={mark} aria-pressed={run.marks.includes(mark)} onClick={()=>change(index,{...run,
              marks:run.marks.includes(mark)?run.marks.filter(value=>value!==mark):[...run.marks,mark]})}>{["Đậm","Nghiêng","Gạch chân"][i]}</button>)}</div>
          {run.target ? <>
            <TargetField value={run.target} onChange={target=>change(index,{...run,target})}/>
            <button type="button" onClick={()=>change(index,{...run,target:null})}>Bỏ liên kết</button>
          </>:<button type="button" onClick={()=>change(index,{...run,target:{kind:"route",route:"SHOP"}})}>Thêm liên kết</button>}
          {block.runs.length>1 && <button type="button" onClick={()=>update({...block,runs:block.runs.filter((_,i)=>i!==index)})}>Bỏ đoạn chữ</button>}
        </fieldset>)}
        <button type="button" disabled={block.runs.length>=40} onClick={()=>update({...block,runs:[...block.runs,{text:"",marks:[],target:null}]})}>Thêm đoạn chữ</button>
      </>;
    }
    case "list": return <>
      {style("kind","Kiểu danh sách",block.attrs.kind,[["unordered","Dấu đầu dòng"],["ordered","Đánh số"]])}
      {style("spacing","Khoảng cách",block.attrs.spacing,[["compact","Gọn"],["normal","Thoáng"]])}
      {block.items.map((item,index)=><div key={index}>{text(`Mục ${index+1}`,item,300,value=>update({...block,items:block.items.map((entry,i)=>i===index?value:entry)}))}
        {block.items.length>1 && <button type="button" onClick={()=>update({...block,items:block.items.filter((_,i)=>i!==index)})}>Bỏ mục</button>}
      </div>)}
      <button type="button" disabled={block.items.length>=20} onClick={()=>update({...block,items:[...block.items,""]})}>Thêm mục</button>
    </>;
    case "quote": return <>{text("Nguồn trích dẫn",block.attribution,120,value=>update({...block,attribution:value}))}
      {style("tone","Màu",block.attrs.tone,tone)}{style("align","Căn lề",block.attrs.align,align)}</>;
    case "image": return <>
      <ImageField label="Ảnh trong bài" value={block.image} onChange={image=>update({...block,image})}/>
      {style("width","Chiều rộng",block.attrs.width,[["narrow","Hẹp"],["normal","Vừa"],["wide","Rộng"],["full","Toàn chiều rộng"]])}
      {style("ratio","Tỷ lệ ảnh",block.attrs.ratio,aspect)}{style("fit","Khung ảnh",block.attrs.fit,[["cover","Lấp đầy"],["contain","Giữ nguyên ảnh"]])}
      {style("align","Căn lề",block.attrs.align,align)}
    </>;
    case "gallery": return <>
      {style("columns","Số cột",block.attrs.columns,[["2","Hai"],["3","Ba"]])}
      {style("ratio","Tỷ lệ",block.attrs.ratio,aspect)}
      {block.images.map((image,index)=><ImageField key={`${image.assetId}:${index}`} label={`Ảnh ${index+1}`} value={image}
        onChange={value=>update({...block,images:value?block.images.map((old,i)=>i===index?value:old):block.images.filter((_,i)=>i!==index)})}/>)}
      {block.images.length<6 && <ImageField key={block.images.length} label="Thêm ảnh" value={null}
        onChange={value=>{if(value)update({...block,images:[...block.images,value]});}}/>}
    </>;
    case "button": return <>{text("Nhãn nút",block.label,80,label=>update({...block,label}))}
      <TargetField value={block.target} onChange={target=>update({...block,target})}/>
      {style("style","Kiểu nút",block.attrs.style,[["primary","Nổi bật"],["secondary","Nhẹ"],["outline","Viền"]])}
      {style("size","Cỡ nút",block.attrs.size,size.slice(1,4))}{style("align","Căn lề",block.attrs.align,align)}</>;
    case "product": return <><ProductPicker value={block.productId} onChange={productId=>update({...block,productId})}/>
      {style("layout","Kiểu thẻ",block.attrs.layout,[["compact","Gọn"],["card","Ảnh lớn"]])}</>;
    case "divider": return style("style","Kiểu phân cách",block.attrs.style,[["subtle","Đường mảnh"],["ornament","Hoa lá"]]);
    case "spacer": return style("size","Khoảng cách",block.attrs.size,[8,16,24,32,48].map(value=>[String(value),`${value} px`]));
    case "columns": return style("ratio","Tỷ lệ cột",block.attrs.ratio,[["1:1","Cân bằng"],["1:2","Phải rộng hơn"],["2:1","Trái rộng hơn"]]);
  }
}
