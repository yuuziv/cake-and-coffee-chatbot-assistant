import { ErrorState, Skeleton } from "../../shared/ui/States";
import { errorMessage } from "../../shared/api/http";

export function CatalogError({
  error,
  retry,
}: {
  error: unknown;
  retry: () => void;
}) {
  return <ErrorState onRetry={retry}>{errorMessage(error)}</ErrorState>;
}
export function CatalogLoading() {
  return (
    <div className="catalog-loading" aria-busy="true">
      <Skeleton label="Đang tải thực đơn" />
      <div className="skeleton-extra" aria-hidden="true">
        <Skeleton />
        <Skeleton />
      </div>
    </div>
  );
}
