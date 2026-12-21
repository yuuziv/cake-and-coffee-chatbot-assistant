type Name = "home" | "menu" | "space" | "info" | "cart" | "account" | "flower" | "cup" | "location" | "phone" | "shield" | "bell" | "login" | "logout" | "orders" | "chevron";
export function ShellIcon({ name }: { name: Name }) {
  return (
    <svg
      width="24"
      height="24"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="square"
      strokeLinejoin="miter"
      aria-hidden="true"
      focusable="false"
    >
      {name === "home" && <path d="m3 10 9-8 9 8v2h-3v9h-5v-6H9v6H4v-9H2" />}
      {name === "menu" && (
        <path d="M3 3h6v6H3zm12 0h6v6h-6zM3 15h6v6H3zm12 0h6v6h-6z" />
      )}
      {name === "space" && (
        <path d="M7 3h12l2 2v12H7zM7 7H3v12l2 2h12v-4M11 7h6v5h-6z" />
      )}
      {name === "info" && (
        <>
          <circle cx="12" cy="12" r="9" />
          <path d="M12 11v6m0-10v1" />
        </>
      )}
      {name === "cart" && (
        <>
          <path d="M2 3h3l3 12h11l3-9H6M9 18h10" />
          <circle cx="9" cy="21" r="1" />
          <circle cx="18" cy="21" r="1" />
        </>
      )}
      {name === "bell" && <path d="M5 17h14l-2-3V9a5 5 0 0 0-10 0v5zm5 3a2 2 0 0 0 4 0" />}
      {name === "login" && <path d="M14 4h6v16h-6M3 12h12m-4-4 4 4-4 4" />}
      {name === "logout" && <path d="M10 4H4v16h6m-1-8h12m-4-4 4 4-4 4" />}
      {name === "orders" && <path d="M6 3h12v18l-3-2-3 2-3-2-3 2zm3 5h6m-6 4h6" />}
      {name === "chevron" && <path d="m6 9 6 6 6-6" />}
      {name === "account" && (
        <>
          <circle cx="12" cy="7" r="4" />
          <path d="M4 21v-4l3-3h10l3 3v4M8 13v2m8-2v2" />
        </>
      )}
      {name === "cup" && <path d="M4 10h13v5a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5zm13 1h2a2.5 2.5 0 0 1 0 5h-2M3 22h16M8 7c3-2-2-3 0-5m5 5c3-2-2-3 0-5" />}
      {name === "location" && <path d="M12 22s7-8 7-13a7 7 0 0 0-14 0c0 5 7 13 7 13Zm0-10a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z" />}
      {name === "phone" && <path d="M4 3h5l2 5-3 2a14 14 0 0 0 6 6l2-3 5 2v5c-8 4-21-9-17-17Z" />}
      {name === "shield" && <path d="m12 2 8 4v5c0 5-3 8-8 11-5-3-8-6-8-11V6Z" />}
      {name === "flower" && (
        <g stroke="none">
          <path fill="#f7e6bd" d="M9 1h6v7h7v6h-7v8H9v-8H1V8h8z" />
          <path fill="#c88b58" d="M8 8h8v7H8z" />
          <path fill="#fff4d5" d="M10 9h3v3h-3z" />
        </g>
      )}
    </svg>
  );
}
