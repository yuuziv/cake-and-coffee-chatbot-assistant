import { Link } from "react-router";

export function ShoppingSteps({ current }: { current: "cart" | "checkout" | "tracking" }) {
  return <nav className="shopping-steps" aria-label="Hành trình chọn món">
    <ol>
      <li><Link to="/shop"><span aria-hidden="true">1</span> Chọn món</Link></li>
      <li>{current === "cart" ? <span aria-current="step"><span aria-hidden="true">2</span> Giỏ hàng</span> : <Link to="/cart"><span aria-hidden="true">2</span> Giỏ hàng</Link>}</li>
      <li><span aria-current={current === "checkout" ? "step" : undefined}><span aria-hidden="true">3</span> Gửi yêu cầu</span></li>
      <li>{current==="tracking"?<span aria-current="step"><span aria-hidden="true">4</span> Theo dõi đơn</span>:
        <Link to="/orders"><span aria-hidden="true">4</span> Theo dõi đơn</Link>}</li>
    </ol>
  </nav>;
}
