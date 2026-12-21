import { useEffect, useId, useRef, useState } from "react";
import { CustomerAccountNav } from "../features/cozyV2/CustomerAccountNav";
import { Art } from "../features/cozyV2/Art";
import { ShellIcon } from "./ShellIcon";

export function AccountDisclosure({ name, onLogout }: { name: string; onLogout: () => void }) {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const panelId = useId();

  useEffect(() => {
    if (!open) return;
    function dismissOutside(event: Event) {
      if (event.target instanceof Node && !root.current?.contains(event.target)) setOpen(false);
    }
    document.addEventListener("pointerdown", dismissOutside);
    document.addEventListener("focusin", dismissOutside);
    return () => {
      document.removeEventListener("pointerdown", dismissOutside);
      document.removeEventListener("focusin", dismissOutside);
    };
  }, [open]);

  return <div className="header-account" ref={root} onKeyDown={event => {
    if (event.key !== "Escape" || !open) return;
    event.preventDefault();
    event.stopPropagation();
    setOpen(false);
    button.current?.focus();
  }}>
    <button ref={button} type="button" className="home-user header-action" aria-expanded={open}
      aria-controls={open ? panelId : undefined} onClick={() => setOpen(value => !value)}>
      <Art id="A09-avatar-cat" eager />
      <span className="header-account-name">{name}</span>
      <ShellIcon name="chevron" />
    </button>
    {open && <div className="header-account-panel" id={panelId}>
      <CustomerAccountNav onNavigate={() => setOpen(false)} />
      <button type="button" className="header-account-logout" onClick={onLogout}>
        <ShellIcon name="logout" />
        Đăng xuất
      </button>
    </div>}
  </div>;
}
