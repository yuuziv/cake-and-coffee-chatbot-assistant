import { PageTitle } from "./PageTitle";
import { ErrorState } from "../shared/ui/States";
export function RouteErrorPage() {
  return <main id="main" className="pixel-theme pixel-route-state"><div className="container"><PageTitle title="Chưa thể mở trang" /><h1 data-route-heading tabIndex={-1}>Chưa thể mở trang</h1><ErrorState onRetry={() => window.location.reload()}>Bạn có thể thử tải lại hoặc trở về thực đơn.</ErrorState><a href="/shop">Về thực đơn</a></div></main>;
}
