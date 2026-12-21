export function CafeLoadingOverlay({ closing = false }: { closing?: boolean }) {
  return (
    <div className={`cafe-loading${closing ? " cafe-loading--closing" : ""}`} role="status" aria-live="polite">
      <div className="cafe-loading__water" aria-hidden="true">
        <span className="cafe-loading__bubble cafe-loading__bubble--one" />
        <span className="cafe-loading__bubble cafe-loading__bubble--two" />
        <span className="cafe-loading__bubble cafe-loading__bubble--three" />
      </div>
      <div className="cafe-loading__message">
        <span className="cafe-loading__cup" aria-hidden="true">☕</span>
        <span>Đang pha trang…</span>
      </div>
    </div>
  );
}
