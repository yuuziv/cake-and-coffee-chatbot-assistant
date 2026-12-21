import { ShoppingFrame } from "../cozyV2/ShoppingFrame";
import { useCart } from "./cartContext";
import { CartPreview } from "./CartPreview";
import { CartFeedback } from "./CartFeedback";
export function CartPage() {
  const { state, coordinator } = useCart();
  const pending = state.cart?.pendingGuestCart;
  return (
    <ShoppingFrame current="cart" title="Giỏ hàng nhà mình" subtitle="Kiểm tra món và số lượng trước khi tiếp tục.">
      <CartFeedback />
      <div className="shopping-cart-panels">
        <CartPreview presentation="page" />
        {pending && (
          <CartPreview cartOverride={pending} pending presentation="page" />
        )}
      </div>
      {pending && (
        <section className="shopping-box shopping-merge">
          <h2>Gộp giỏ khách</h2>
          <p>
            Hai giỏ vẫn được giữ riêng cho đến khi máy chủ xác nhận gộp thành
            công.
          </p>
          <button
            className="button button--primary"
            disabled={state.busy || state.uncertain}
            onClick={() => {
              if (state.cart)
                void coordinator.mutate({
                  path: "/cart/merge",
                  method: "POST",
                  body: { expectedVersion: state.cart.version },
                });
            }}
          >
            Gộp lại giỏ khách
          </button>
        </section>
      )}
    </ShoppingFrame>
  );
}
