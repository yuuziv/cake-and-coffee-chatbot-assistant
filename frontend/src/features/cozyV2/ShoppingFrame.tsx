import type { ReactNode } from "react";
import { Link } from "react-router";
import { Title } from "./Art";
import { ShoppingSteps } from "./ShoppingSteps";
import "./shopping-frame.css";

export function ShoppingFrame({ current, title, subtitle, children }: {
  current: "cart" | "checkout"; title: string; subtitle: string; children: ReactNode;
}) {
  return (
    <div className={`shopping-frame shopping-frame--${current} container`}>
      {["top-left", "top-right", "bottom-left", "bottom-right"].map((corner) => (
        <img className={`shopping-floral shopping-floral--${corner}`} key={corner} src={`/images/cozy-decor/floral-${corner}.webp`} alt="" />
      ))}
      <nav className="shopping-breadcrumb" aria-label="Đường dẫn">
        <Link to="/shop">Thực đơn</Link><span aria-hidden="true">›</span>
        {current === "checkout" ? <><Link to="/cart">Giỏ hàng</Link><span aria-hidden="true">›</span><span aria-current="page">Gửi yêu cầu</span></> : <span aria-current="page">Giỏ hàng</span>}
      </nav>
      <Title text={title} subtitle={subtitle} art="A02-cat-ribbon" />
      <ShoppingSteps current={current} />
      {children}
    </div>
  );
}
