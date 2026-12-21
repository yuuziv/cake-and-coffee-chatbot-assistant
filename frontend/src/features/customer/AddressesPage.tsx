import { AddressPickerFields } from "./AdministrativeAddressPicker";
import { type FormEvent, useEffect, useRef, useState } from "react";
import { Link } from "react-router";
import { ApiError, requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { ShellIcon } from "../../app/ShellIcon";
import { parseAddress, type Address } from "./addressesApi";
import { useAddresses } from "./useAddresses";
import { Art, Frame, Paper, Title } from "../cozyV2/Art";
import { CustomerRedesignAside, CustomerSkeleton } from "../cozyV2/CustomerRedesignAside";
import { CustomerAccountLayout } from "../cozyV2/CustomerAccountNav";
import { CustomerGate } from "../cozyV2/CustomerGate";
const fields=[['recipientName','Tên người nhận',120,true],['recipientPhone','Điện thoại Việt Nam',13,true],['provinceOrCity','Tỉnh / thành phố',120,true],['wardOrCommune','Phường / xã',120,true],['districtOrArea','Quận / khu vực (không bắt buộc)',120,false],['detailAddress','Số nhà, đường và địa chỉ chi tiết',500,true],['note','Ghi chú giao hàng (không bắt buộc)',500,false]] as const;
export function AddressBook({startAdding=false,standalone=false,onSaved}:{startAdding?:boolean;standalone?:boolean;onSaved?:(address:Address)=>void}={}){const s=useSession();return <AddressBookForOwner key={`${s.identity?.id}:${s.boundary.epoch}`} startAdding={startAdding} standalone={standalone} {...(onSaved?{onSaved}:{})}/>;}
function AddressBookForOwner({startAdding,standalone,onSaved}:{startAdding:boolean;standalone:boolean;onSaved?:(address:Address)=>void}){
 const s=useAddresses(),[editing,setEditing]=useState<Address|null|undefined>(startAdding?null:undefined),[busy,setBusy]=useState(false),[message,setMessage]=useState<{text:string;error:boolean}|null>(null),active=useRef(false);
 const [formError, setFormError] = useState("");
 const formRef = useRef<HTMLFormElement>(null);
 useEffect(() => {
  if (standalone && editing !== undefined) formRef.current?.querySelector('input')?.focus();
 }, [editing, standalone]);
 function openForm(address: Address | null) {
  setFormError("");
  setEditing(address);
 }

 async function write(method: "POST" | "PUT" | "DELETE", id: string | undefined, body: object, suffix = "") {
  if (active.current || !s.allowed) return;
  active.current = true;
  setBusy(true);
  setMessage(null);
  setFormError("");
  const controller = new AbortController();
  const unsubscribe = s.session.boundary.subscribe(() => controller.abort());
  let release: (() => void) | undefined;
  try {
   release = await s.session.boundary.enter(controller.signal);
   s.assert();
   const token = await csrf(controller.signal);
   s.assert();
   const result=await requestJson(`/customer/addresses${id ? "/" + id : ""}${suffix}`, parseAddress, controller.signal, {
    method, body, csrf: token, expectedStatus: method === "POST" ? [201] : [200],
   });
   s.assert();
   setEditing(undefined);
   await s.client.invalidateQueries({ queryKey: ["customer-addresses"] });
   setMessage({text:"Đã xác nhận thay đổi địa chỉ.",error:false});
   if(method!=="DELETE"&&!suffix)onSaved?.(result);
  } catch (error) {
   if (controller.signal.aborted) return;
   const apiError = error instanceof ApiError ? error : undefined;
   if (apiError?.status === 400 && standalone && method !== "DELETE" && !suffix) {
    setFormError("Địa chỉ chưa hợp lệ. Kiểm tra tên, số điện thoại, tỉnh/phường và độ dài của các trường.");
    return;
   }
   setMessage({error:true,text:apiError?.code === "ADDRESS_LIMIT_EXCEEDED"
    ? "Đã đạt giới hạn 20 địa chỉ. Xóa địa chỉ không còn dùng trước khi thêm."
    : apiError?.status === 409 ? "Địa chỉ đã thay đổi. Tải lại trước khi sửa tiếp."
    : apiError?.status === 400 ? "Địa chỉ chưa hợp lệ. Kiểm tra tên, số điện thoại, tỉnh/phường và độ dài; không dùng ký tự điều khiển."
    : apiError?.status === 403 ? "Không có quyền thực hiện hoặc phiên bảo mật đã thay đổi."
    : "Chưa xác nhận kết quả. Tải lại danh sách để kiểm tra trước khi thử lại."});
   if (apiError?.status === 401) s.session.boundary.confirm(null);
   setEditing(undefined);
  } finally {
   unsubscribe();
   release?.();
   active.current = false;
   setBusy(false);
  }
 }

 function save(event: FormEvent<HTMLFormElement>) {
  event.preventDefault();
  const form = new FormData(event.currentTarget);
  const body = {
   ...Object.fromEntries(fields.map(([key]) => [key, String(form.get(key) ?? "")])),
   isDefault: form.get("isDefault") === "on",
   ...(editing ? { expectedVersion: editing.version } : {}),
  };
  void write(editing ? "PUT" : "POST", editing?.id, body);
 }

 const addresses = s.allowed && !s.query.error ? s.query.data : undefined;
 const pageActions = <>
  <button className={standalone ? "cr-primary" : undefined} disabled={!s.allowed || busy || !!s.query.error} onClick={() => openForm(null)}>Thêm địa chỉ</button>
  <button disabled={!s.allowed || busy || s.query.isFetching} onClick={() => void s.query.refetch()}>Tải lại địa chỉ</button>
 </>;
 const addressFields = editing !== undefined && <>
  {fields.filter(([key])=>key!=="provinceOrCity"&&key!=="wardOrCommune").map(([key, label, maxLength, required]) => <label key={key}>
   {label}
   <input name={key} maxLength={maxLength} required={required} disabled={busy}
    type={standalone && key === "recipientPhone" ? "tel" : "text"}
    defaultValue={editing?.[key] ?? ""}
    pattern={key === "recipientPhone" ? "(0[35789][0-9]{8}|02[0-9]{9}|\\+84[35789][0-9]{8}|\\+842[0-9]{9})" : undefined}
    autoComplete={key === "recipientPhone" ? "tel" : key === "recipientName" ? "name" : "off"}/>
  </label>)}
  <AddressPickerFields initialCity={editing?.provinceOrCity??""} initialWard={editing?.wardOrCommune??""} disabled={busy}/>
  <label><input type="checkbox" name="isDefault" defaultChecked={editing?.isDefault ?? false} disabled={busy}/> Địa chỉ mặc định</label>
 </>;
 const editor = editing !== undefined && s.allowed && !s.query.error && <form
   ref={formRef} className={standalone ? "cr-form address-editor" : undefined} key={editing?.id ?? "new"} onSubmit={save}>
   <h3>{editing ? "Sửa địa chỉ" : "Thêm địa chỉ"}</h3>
   {formError && <p className="field-error" role="alert">{formError}</p>}
   {standalone ? <div className="cr-fields">{addressFields}</div> : addressFields}
   <button disabled={busy}>{standalone && busy ? "Đang lưu…" : "Lưu địa chỉ"}</button>
   <button type="button" disabled={busy} onClick={() => setEditing(undefined)}>Đóng</button>
 </form>;

 return <section aria-label="Sổ địa chỉ" className={standalone ? "address-book" : undefined} style={{overflowWrap:"anywhere"}}>
  <h2 className={standalone ? "cr-section-title" : undefined}>{standalone && <ShellIcon name="location"/>} Địa chỉ giao hàng</h2>
  <p className={standalone ? "address-intro" : undefined}>Nhập số nhà, tên đường, phường/xã và tỉnh/thành phố để quán kiểm tra tuyến giao. Quận hoặc khu vực là tùy chọn.</p>
  {standalone && <div className="cr-actions address-toolbar">{pageActions}</div>}
  {s.query.isFetching && (standalone && !addresses
    ? <CustomerSkeleton label="Đang tải địa chỉ…"/>
    : <p role="status">Đang tải địa chỉ…</p>)}
  {s.query.error && <p className={standalone ? "customer-form-feedback" : undefined} data-error="true" role="alert">Chưa tải được địa chỉ. Kiểm tra phiên đăng nhập và thử lại.</p>}
  {message && <p className={standalone ? "customer-form-feedback" : undefined} data-error={message.error}
    role={standalone && message.error ? "alert" : "status"}>{message.text}</p>}
  {standalone && editor}
  {addresses?.length === 0 && !(standalone && editor) &&
    <p className={standalone ? "address-empty" : undefined}>Chưa có địa chỉ. Bạn có thể thêm địa chỉ hoặc chọn nhận tại quán.</p>}
  {!!addresses?.length && <ul className={standalone ? "address-list" : undefined}>{addresses.map(address => {
   const actions = <>
    <button disabled={busy} onClick={() => openForm(address)}>Sửa địa chỉ</button>
    {!address.isDefault && <button disabled={busy} onClick={() => void write("PUT", address.id, {expectedVersion: address.version}, "/default")}>Đặt mặc định</button>}
    <button className={standalone ? "cr-danger" : undefined} disabled={busy} onClick={() => {
     if (window.confirm("Ngừng sử dụng địa chỉ này? Địa chỉ trong đơn cũ được giữ nguyên.")) void write("DELETE", address.id, {expectedVersion: address.version});
    }}>Xóa địa chỉ</button>
   </>;
   if (!standalone) return <li key={address.id}>
    <strong>{address.recipientName}{address.isDefault && " · Mặc định"}</strong>
    <p>{address.recipientPhone} · {address.detailAddress}, {address.wardOrCommune}, {address.provinceOrCity}</p>
    {actions}
   </li>;
   return <li key={address.id} className="address-card" data-default={address.isDefault}>
    <div className="address-card-header">
     <span className="cr-thumb"><Art id="I01-window"/></span>
     <h3>{address.recipientName}</h3>
     {address.isDefault && <span className="cr-badge">Mặc định</span>}
    </div>
    <dl className="address-card-details">
     <div><dt>Điện thoại</dt><dd>{address.recipientPhone}</dd></div>
     <div><dt>Địa chỉ</dt><dd>{[address.detailAddress, address.wardOrCommune, address.districtOrArea, address.provinceOrCity].filter(Boolean).join(", ")}</dd></div>
     {address.note && <div><dt>Ghi chú</dt><dd>{address.note}</dd></div>}
    </dl>
    <div className="cr-actions address-card-actions">{actions}</div>
   </li>;
  })}</ul>}
  {!standalone && <>{pageActions}{editor}</>}
 </section>;
}
export function AddressesPage() {
 return <Frame page={9}>
  <Title text="Sổ địa chỉ" art="S08-flower-divider"/>
  <CustomerGate>
   <CustomerAccountLayout>
   <Paper className="customer-redesign customer-addresses">
    <nav className="cr-breadcrumb" aria-label="Sổ địa chỉ">
     <Link to="/account">Tài khoản</Link>
     <span aria-hidden="true">/</span>
     <Link to="/checkout">Thanh toán</Link>
    </nav>
    <div className="cr-grid">
     <div className="cr-main"><AddressBook standalone/></div>
     <CustomerRedesignAside kind="address"/>
    </div>
   </Paper>
   </CustomerAccountLayout>
  </CustomerGate>
 </Frame>;
}
