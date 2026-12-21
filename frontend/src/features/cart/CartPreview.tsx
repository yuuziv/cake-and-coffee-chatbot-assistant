import { CartLineTable } from "./CartLineTable";
import { Link } from "react-router";
import { useId } from "react";
import type { Cart, CartLine } from "./contracts";
import { formatVnd } from "../../shared/lib/vnd";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { useCart } from "./cartContext";

type Props = {
  cartOverride?: Cart;
  pending?: boolean;
  presentation?: "panel" | "page";
};
/** One server-backed cart, with separate presentation for the detail panel and cart page. */
export function CartPreview({
  cartOverride,
  pending = false,
  presentation = "panel",
}: Props = {}) {
  const { state, coordinator } = useCart();
  const cart = cartOverride ?? state.cart;
  const titleId = useId();
  const page = presentation === "page";
  const disabled = state.busy || state.uncertain;
  const itemCount =
    cart?.lines.reduce((count, line) => count + line.quantity, 0) ?? 0;
  function changeQuantity(line: CartLine, delta: -1 | 1) {
    if (!cart) return;
    void coordinator.mutate({
      path: `/cart/items/${line.lineId}`,
      method: "PATCH",
      body: { quantity: line.quantity + delta, choices: line.selection.choices, texts: line.selection.texts, expectedVersion: cart.version },
    });
  }
  return (
    <aside
      className={`shopping-cart pixel-cart-preview--${presentation}`}
      aria-labelledby={titleId}
      aria-busy={state.busy}
    >
      <header className={pending ? "shopping-pending-title" : "sr-only"}>
        <h2 id={titleId}>
          {pending ? "Giỏ khách đang chờ gộp" : "Giỏ hàng của bạn"}
        </h2>
      </header>
      {!page && state.error != null && (
        <p role="status" className="field-error">
          Giỏ cần được kiểm tra lại. Mở giỏ hàng để xem hướng dẫn khôi phục.
        </p>
      )}
      {!cart && !state.error && (
        <p role="status" className="pixel-cart-loading">
          Đang tải giỏ hàng…
        </p>
      )}
      {!page && !cart && state.error != null && (
        <Link to="/cart" className="text-link">
          Mở giỏ hàng →
        </Link>
      )}
      {cart && (
        <>
          {cart.state === "EXPIRED" && (
            <p role="status">
              Giỏ đã hết hạn. Hãy kiểm tra lại trước khi chọn món.
            </p>
          )}
          {cart.lines.length ? (
            <div className="shopping-cart-grid">
              <div className="shopping-box shopping-cart-items">
                <CartLineTable lines={cart.lines} label={pending ? "Các món trong giỏ khách" : "Các món trong giỏ"}
                  quantity={(line) => (
                    <div className="shopping-quantity" role="group" aria-label={`Số lượng trong giỏ: ${line.lastValidatedPricing.productName}`}>
                      <button type="button" disabled={disabled || line.quantity <= 1}
                        aria-label={`Giảm số lượng ${line.lastValidatedPricing.productName}`}
                        onClick={() => changeQuantity(line, -1)}>−</button>
                      <span>{line.quantity}<span className="sr-only"> sản phẩm</span></span>
                      <button type="button" disabled={disabled || line.quantity >= 10 || itemCount >= 50}
                        aria-label={`Tăng số lượng ${line.lastValidatedPricing.productName}`}
                        onClick={() => changeQuantity(line, 1)}>+</button>
                    </div>
                  )}
                  remove={(line) => (
                    <button type="button" className="shopping-remove" disabled={disabled}
                      aria-label={`Xóa ${line.lastValidatedPricing.productName} khỏi giỏ`}
                      onClick={() => {
                        void coordinator.mutate({ path: `/cart/items/${line.lineId}`, method: "DELETE", ifMatch: `"${cart.version}"` });
                      }}>
                      <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true">
                        <path d="M4 6h16M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7m4-7v7" />
                      </svg>
                    </button>
                  )}
                />
                {cart.issues.length > 0 && (
                  <p className="field-error">
                    Một số món cần được kiểm tra lại trong giỏ hàng.
                  </p>
                )}
              </div>
              <div className="shopping-box shopping-summary">
                {page && !pending && <img className="shopping-summary-cat" src="/images/cozy-decor/basket-cat.webp" alt="" />}
                <h3>Tóm tắt giỏ hàng</h3>
                <p className="shopping-summary-count"><PixelIcon name="cart" /> {itemCount} sản phẩm</p>
                <div className="shopping-summary-total">
                  <span>Tạm tính</span>
                  <strong>{cart.currentSubtotalVnd === null ? "Chưa thể xác nhận" : formatVnd(cart.currentSubtotalVnd)}</strong>
                </div>
                <p className="shopping-note">Giỏ chưa giữ hàng hoặc lịch làm bánh.</p>
                {!pending && (page ? (
                  <>
                    {!disabled && !state.error && cart.cartId && !cart.pendingGuestCart && cart.state === "ACTIVE" &&
                      !cart.issues.length && cart.currentSubtotalVnd !== null && cart.lines.length <= 20 && itemCount <= 50 && cart.lines.every((line) => line.currentPricing !== null) && (
                        <Link className="button button--primary" to="/checkout">Gửi yêu cầu đặt món <PixelIcon name="arrow" /></Link>
                      )}
                    <Link className="button button--secondary" to="/shop">Chọn thêm món</Link>
                  </>
                ) : <Link className="button button--primary" to="/cart">Xem và chỉnh giỏ hàng <PixelIcon name="arrow" /></Link>)}
              </div>
            </div>
          ) : (
            <div className="shopping-empty">
              {page && <img src="/images/cozy-decor/basket-cat.webp" alt="" />}
              <p>Giỏ đang chờ món bạn thích.</p>
              <small>Chọn một món và thêm vào giỏ nhé.</small>
              {page && !pending && (
                <Link className="button button--primary" to="/shop">
                  Khám phá thực đơn <PixelIcon name="arrow" />
                </Link>
              )}
              {!page && !pending && (
                <Link className="button button--primary" to="/cart">
                  Xem và chỉnh giỏ hàng <PixelIcon name="arrow" />
                </Link>
              )}
            </div>
          )}
          {cart.pendingGuestCart && !page && (
            <p className="option-note">
              Có giỏ khách đang chờ gộp. Mở giỏ hàng để kiểm tra và gộp.
            </p>
          )}
        </>
      )}
    </aside>
  );
}
