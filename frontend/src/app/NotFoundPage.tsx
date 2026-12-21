import { PageTitle } from "./PageTitle";
import { ButtonLink } from "../shared/ui/Button";
export function NotFoundPage() {
  return <section className="pixel-route-state container"><PageTitle title="Không tìm thấy trang" /><h1 data-route-heading tabIndex={-1}>Trang này không còn ở đây.</h1><p>Đường dẫn có thể đã thay đổi.</p><ButtonLink to="/shop">Về thực đơn</ButtonLink></section>;
}
