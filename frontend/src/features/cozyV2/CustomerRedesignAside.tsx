import { Art } from "./Art";
import "./customerRedesign.css";

/** Decorative illustration; all guidance remains real, selectable HTML. */
export function CustomerRedesignAside({ kind }: { kind: "history" | "address" }) {
  return <aside className="cr-side" aria-label={kind === "history" ? "Thông tin lịch sử" : "Mẹo giao hàng"}>
    <Art id={kind === "history" ? "A11-request-window" : "A12-address-cat"} />
    {kind === "history" ? <><h3>Sổ tay đặt món</h3><p>Theo dõi từng yêu cầu và mở chi tiết để kiểm tra trạng thái mới nhất của quán.</p></> : <><h3>Mẹo giao hàng thuận tiện</h3><ul><li>Chọn đúng tỉnh/thành phố và phường/xã trong vùng phục vụ.</li><li>Kiểm tra số điện thoại người nhận.</li><li>Đặt địa chỉ thường dùng làm mặc định.</li></ul></>}
  </aside>;
}

export function CustomerSkeleton({ label }: { label: string }) {
  return <div role="status">
    <p>{label}</p>
    <div className="cr-skeleton" aria-hidden="true"/>
    <div className="cr-skeleton" aria-hidden="true"/>
  </div>;
}
