type Name = "cup" | "menu" | "cart" | "arrow" | "spark" | "delivery";
/** New stepped pixel silhouettes. Decorative; the adjacent HTML supplies labels. */
export function PixelIcon({ name }: { name: Name }) {
  const shapes: Record<Name, string> = {
    cup: "M5 9h12v2h4v8h-4v2H7v-2H5V9Zm12 4v4h2v-4h-2ZM3 23h18v2H3v-2ZM7 1h2v4H7V1Zm6 2h2v4h-2V3Z",
    menu: "M2 3h9v9H2V3Zm13 0h9v9h-9V3ZM2 16h9v9H2v-9Zm13 0h9v9h-9v-9Z",
    cart: "M1 3h6v4h18v4h-2v8H9v-4H7v-4H5V5H1V3Zm10 8v4h10v-4H11Zm-2 10h4v4H9v-4Zm10 0h4v4h-4v-4Z",
    arrow: "M14 3h3v3h3v3h3v3h3v3h-3v3h-3v3h-3v3h-3v-4h3v-3h3v-2H1v-3h19v-2h-3V7h-3V3Z",
    delivery: "M2 5h14v4h5v2h2v3h2v6h-4v3h-5v-3h-5v3H6v-3H2V5Zm14 6v4h6v-2h-2v-2h-4ZM8 19v2h1v-2H8Zm10 0v2h1v-2h-1Z",
    spark: "M11 1h4v7h3v3h7v4h-7v3h-3v7h-4v-7H8v-3H1v-4h7V8h3V1Z",
  };
  return <svg width="24" height="24" viewBox="0 0 27 27" fill="currentColor" shapeRendering="crispEdges" aria-hidden="true" focusable="false"><path d={shapes[name]} /></svg>;
}
