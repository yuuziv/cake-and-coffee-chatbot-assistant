import { type Row, str, paymentMethodNames } from "./api";
import { Money, Stamp } from "./ui";

const receiptNames: Record<string, string> = {
  CASH: "Tiền mặt",
  COD: "COD",
  VNPAY_SANDBOX: "VNPay thử nghiệm",
};

export function OrderPaymentDetail({ order }: { order: Row }) {
  const method = str(order.intendedPaymentMethod);
  const receipt = order.receipt && typeof order.receipt === "object" && !Array.isArray(order.receipt)
    ? order.receipt as Row : null;
  const sandbox = method === "VNPAY_SANDBOX";
  const expectedKind = method === "CASH_AT_COUNTER" ? "CASH" :
    method === "CASH_ON_DELIVERY" ? "COD" : sandbox ? "VNPAY_SANDBOX" : undefined;
  const confirmed = order.paymentConfirmed === true && receipt !== null &&
    expectedKind !== undefined && receipt.kind === expectedKind &&
    typeof receipt.id === "string" && typeof receipt.amount === "string" &&
    /^\d+$/.test(receipt.amount) && receipt.amount === (order.netPayableVnd ?? order.totalVnd) &&
    receipt.currency === "VND" && typeof receipt.received_at === "string" &&
    Number.isFinite(Date.parse(receipt.received_at));
  const inconsistent = (order.paymentConfirmed === true && !confirmed) ||
    (receipt !== null && order.paymentConfirmed !== true);
  const closed = order.state === "CANCELLED" || order.state === "EXPIRED";
  const state = inconsistent ? "Cần đối soát biên nhận" :
    confirmed ? (sandbox ? "Đã xác nhận thanh toán thử nghiệm" : "Đã thanh toán") :
    order.sandboxReconciliation === true ? "Đang đối soát VNPay" :
    closed ? "Đã hủy hoặc hết hạn — chưa thu tiền" :
    order.sandboxDeclined === true ? "Giao dịch thử nghiệm chưa thành công" :
    order.paymentConfirmed === false ? "Chưa xác nhận thanh toán" : "Chưa có dữ liệu thanh toán";

  return <section className="bo-detail journey-card" aria-label="Thông tin thanh toán">
    <h3>Thông tin thanh toán</h3>
    <p role="status"><strong>{state}</strong></p>
    <div className="journey-facts">
      <div><span>Phương thức</span><strong>{paymentMethodNames[method] ?? "Chưa xác định"}</strong></div>
      <div><span>Tổng giá trị</span><strong><Money value={order.totalVnd}/></strong></div>
      {confirmed && receipt && <>
        {typeof order.discountVnd==="string"&&order.discountVnd!=="0"&&<div><span>Giảm giá</span><strong><Money value={order.discountVnd}/></strong></div>}
        <div><span>{sandbox ? "Tiền thử nghiệm" : "Đã thu"}</span><strong><Money value={receipt.amount}/></strong></div>
        <div><span>Biên nhận</span><strong>{receiptNames[str(receipt.kind)]} · #{str(receipt.id).slice(0,8)}</strong></div>
        <div><span>Thời gian</span><strong><Stamp value={receipt.received_at}/></strong></div>
      </>}
    </div>
    {inconsistent && <p role="alert">Biên nhận không khớp. Tải lại hoặc nhờ quản lý đối soát. Không xác nhận thu tiền lần nữa.</p>}
    {sandbox && <p className="bo-footnote">Giao dịch thử nghiệm không tính vào doanh thu thực thu.</p>}
    {order.sandboxReconciliation === true && confirmed && <p role="alert">Giao dịch VNPay đang chờ chủ cửa hàng đối soát.</p>}
    {!confirmed && !inconsistent && <p>Chưa có biên nhận được xác nhận.</p>}
  </section>;
}
