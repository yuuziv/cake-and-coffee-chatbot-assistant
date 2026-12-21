import { PixelIcon } from "./PixelIcon";
import { Button } from "./Button";
import type { ReactNode } from "react";

export function EmptyState({
  title,
  children,
}: {
  title: string;
  children: ReactNode;
}) {
  return (
    <section className="state">
      <span className="state__mark" aria-hidden="true">
        <PixelIcon name="spark" />
      </span>
      <h2>{title}</h2>
      <p>{children}</p>
    </section>
  );
}

export function ErrorState({
  title = "Chưa thể tải nội dung",
  children,
  onRetry,
}: {
  title?: string;
  children: ReactNode;
  onRetry: () => void;
}) {
  return (
    <section className="state state--error" role="alert">
      <h2>{title}</h2>
      <p>{children}</p>
      <Button onClick={onRetry}>Thử lại</Button>
    </section>
  );
}

export function Skeleton({ label = "Đang tải nội dung" }: { label?: string }) {
  return (
    <div className="loading-state" role="status">
      <span className="sr-only">{label}</span>
      <div className="skeleton" aria-hidden="true">
        <span />
        <span />
        <span />
      </div>
    </div>
  );
}
