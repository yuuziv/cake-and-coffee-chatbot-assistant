import { artDimensions } from "./artDimensions";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { PageTitle } from "../../app/PageTitle";
export function Art({
  id,
  className = "",
  eager = false,
}: {
  id: string;
  className?: string;
  eager?: boolean;
}) {
  return (
    <img
      className={`cozy-v2-art ${className}`}
      src={`/images/cozy-pixel-v2/${id}.${id.startsWith("I") ? "svg" : "webp"}`}
      width={artDimensions[id]?.[0]}
      height={artDimensions[id]?.[1]}
      alt=""
      aria-hidden="true"
      loading={eager ? "eager" : "lazy"}
      decoding="async"
    />
  );
}
export function Paper({
  children,
  className = "",
  kind = "notebook",
}: {
  children: ReactNode;
  className?: string;
  kind?: string;
}) {
  return (
    <section className={`cozy-v2-paper cozy-v2-paper--${kind} ${className}`}>
      {children}
    </section>
  );
}
export function Frame({
  page,
  children,
}: {
  page: 3 | 4 | 6 | 7 | 9 | 10;
  children: ReactNode;
}) {
  const left = page <= 4 ? "S03-floral-left" : "S01-ivy-left";
  const right = page <= 4 ? "S04-floral-right" : "S02-ivy-right";
  return (
    <div className={`cozy-v2-page cozy-v2-page--${page}`}>
      <Art id={left} className="cozy-v2-corner cozy-v2-corner--left" eager />
      <Art id={right} className="cozy-v2-corner cozy-v2-corner--right" eager />
      {children}
    </div>
  );
}
export function Title({
  text,
  art,
  subtitle,
}: {
  text: string;
  art?: string;
  subtitle?: string;
}) {
  return (
    <header className="cozy-v2-title">
      <PageTitle title={text} />
      {art && <Art id={art} eager />}
      <h1 data-route-heading tabIndex={-1}>
        {text}
      </h1>
      {subtitle && <p>{subtitle}</p>}
    </header>
  );
}
export function GateNotice() {
  return (
    <p className="cozy-v2-notice" role="status">
      Tính năng đặt hàng chưa được mở. Chưa có đơn hàng hoặc thanh toán được xác
      nhận.
    </p>
  );
}
export function BackShop() {
  return (
    <Link className="button" to="/shop">
      Khám phá thực đơn →
    </Link>
  );
}
