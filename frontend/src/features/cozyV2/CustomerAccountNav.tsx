import type { ReactNode } from "react";
import { NavLink } from "react-router";
import { ShellIcon } from "../../app/ShellIcon";
import "./customer-account.css";

const links = [
  { path: "/account", label: "Thông tin tài khoản", icon: "account" },
  { path: "/orders", label: "Đơn hàng của tôi", icon: "orders" },
  { path: "/account/addresses", label: "Địa chỉ giao hàng", icon: "location" },
] as const;

export function CustomerAccountNav({ onNavigate }: { onNavigate?: () => void }) {
  return <nav className="customer-account-nav" aria-label="Tài khoản khách hàng">
    {links.map(({ path, label, icon }) => (
      <NavLink key={path} to={path} end={path === "/account"} onClick={onNavigate}>
        <ShellIcon name={icon} />
        <span>{label}</span>
      </NavLink>
    ))}
  </nav>;
}

export function CustomerAccountLayout({ children }: { children: ReactNode }) {
  return <div className="customer-account-layout">
    <CustomerAccountNav />
    <div className="customer-account-content">{children}</div>
  </div>;
}
