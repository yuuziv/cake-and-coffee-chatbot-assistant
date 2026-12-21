import { ApiError } from "../../shared/api/http";
import { useCart } from "./cartContext";

function cartMessage(error: unknown) {
  if (!(error instanceof ApiError))
    return "Chưa thể cập nhật giỏ hàng. Vui lòng kiểm tra lại kết nối.";
  switch (error.code) {
    case "CHECKOUT_UNRESOLVED":
      return "Checkout đang xử lý hoặc chưa rõ kết quả ở thẻ này hay thẻ khác. Hãy khôi phục biên nhận gốc trước khi sửa hoặc gộp giỏ. Bạn vẫn có thể xem giỏ.";
    case "BROWSER_COORDINATION_UNAVAILABLE":
      return "Trình duyệt chưa hỗ trợ phối hợp phiên giữa các thẻ. Bạn vẫn có thể xem giỏ; hãy dùng trình duyệt hiện đại qua HTTPS để cập nhật an toàn.";
    case "CSRF_INVALID":
      return "Phiên biểu mẫu đã đổi. Hãy tải lại giỏ rồi thử lại; thao tác chưa được tự gửi lại.";
    case "MERGE_CONFLICT":
      return "Chưa thể gộp toàn bộ giỏ khách. Hai giỏ vẫn được giữ nguyên; hãy kiểm tra và sửa món trước khi gộp lại.";
    case "CART_PREVIEW_PRICE_CHANGED":
      return "Giá món đã thay đổi sau khi xem trước. Chưa thêm món; hãy kiểm tra lại giá và cấu hình.";
    case "CART_STALE":
      return "Giỏ đã thay đổi ở lượt thao tác khác. Hãy tải lại và kiểm tra trước khi thử lại.";
    case "LIMIT_EXCEEDED":
      return "Giỏ vượt giới hạn số món hoặc số lượng. Hãy giảm số lượng trước khi thử lại.";
    case "NOT_SELLABLE":
    case "INVALID_SELECTION":
      return "Món hoặc tùy chọn không còn hợp lệ. Hãy kiểm tra thực đơn và chọn lại.";
    case "PRICE_OVERFLOW":
      return "Giá trị giỏ hàng vượt mức cho phép. Hãy giảm số lượng và thử lại.";
    case "CONFIGURATION_CONFLICT":
      return "Cấu hình này đã có ở dòng khác. Hãy kiểm tra lại các món trong giỏ.";
    case "IDEMPOTENCY_CONFLICT":
      return "Không thể xác nhận lượt thao tác này. Hãy tải lại và kiểm tra giỏ trước khi tiếp tục.";
    case "CART_RATE_LIMITED":
      return "Giỏ tạm ngừng nhận thao tác mới do giới hạn truy cập. Vui lòng thử lại sau.";
  }
  if (error.status === 401)
    return "Phiên đã thay đổi hoặc hết hạn. Hãy kiểm tra đăng nhập và tải lại giỏ.";
  if (error.status === 403)
    return "Tài khoản hiện tại chưa được phép sử dụng giỏ này.";
  if (error.status === 404)
    return "Món không còn trong giỏ hoặc không khả dụng.";
  if (error.status === 426)
    return "Kết nối HTTPS chưa sẵn sàng. Vui lòng thử lại sau.";
  if (error.status === 413)
    return "Nội dung tùy chọn quá dài. Hãy rút gọn trước khi thử lại.";
  return "Chưa thể cập nhật hoặc tải lại giỏ. Hãy kiểm tra kết nối và thử lại theo hướng dẫn.";
}
export function CartFeedback() {
  const { state, coordinator } = useCart();
  return (
    <>
      {state.error != null && (
        <div className="pixel-notice" role="alert">
          <p>{cartMessage(state.error)}</p>
          {state.uncertain ? (
            <>
              <p>
                Kết quả trước chưa rõ. Chỉ thử lại đúng lượt cũ; không thêm món
                lần nữa. Đừng đóng trang trước khi kiểm tra xong.
              </p>
              <button
                type="button"
                disabled={state.busy}
                onClick={() => {
                  void coordinator.mutate();
                }}
              >
                Kiểm tra lại lượt thao tác
              </button>
            </>
          ) : (
            <button
              type="button"
              disabled={state.busy}
              onClick={() => {
                void coordinator.load();
              }}
            >
              Tải lại giỏ
            </button>
          )}
        </div>
      )}
      {state.notice && <p role="status">{state.notice}</p>}
    </>
  );
}
