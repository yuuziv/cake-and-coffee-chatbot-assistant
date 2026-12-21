import { Link } from "react-router";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { IllustratedBanner } from "../backoffice/IllustratedBanner";
import { ShellIcon } from "../../app/ShellIcon";

const shortcuts = [
  { to: "/manager/products", title: "Sản phẩm", description: "Tạo, chỉnh sửa và mở chi tiết để cấu hình sản phẩm.", action: "Mở sản phẩm", icon: <PixelIcon name="cup" /> },
  { to: "/manager/categories", title: "Danh mục", description: "Sắp xếp nhóm sản phẩm và quản lý trạng thái danh mục.", action: "Mở danh mục", icon: <PixelIcon name="menu" /> },
  { to: "/manager/ingredients", title: "Nguyên liệu", description: "Quản lý định nghĩa nguyên liệu dùng trong công thức.", action: "Mở nguyên liệu", icon: <PixelIcon name="spark" /> },
  { to: "/manager/measurement-units", title: "Đơn vị đo", description: "Tra cứu và tạo định nghĩa khối lượng, thể tích hoặc số lượng.", action: "Mở đơn vị đo", icon: <ShellIcon name="space" /> },
];
const workflow = [
  { title: "Tạo hoặc chỉnh sửa sản phẩm", description: "Chọn sản phẩm trong danh sách, hoặc tạo mới với thông tin và danh mục phù hợp." },
  { title: "Cấu hình biến thể và giá", description: "Trong chi tiết sản phẩm, quản lý biến thể, giá gốc và trạng thái hoạt động." },
  { title: "Thiết lập tùy chọn, loại trừ và ảnh", description: "Mở tùy chọn từ từng biến thể; quản lý ảnh tại chi tiết sản phẩm." },
  { title: "Chuẩn bị công thức khi cần", description: "Mở công thức từ từng biến thể. P01/P03 cần công thức đã công bố khi công bố sản phẩm; P02 không bắt buộc điều kiện này. Công bố công thức là thao tác riêng." },
  { title: "Rà soát điều kiện công bố sản phẩm", description: "Kiểm tra danh mục, biến thể, tùy chọn và công thức liên quan. Máy chủ quyết định sản phẩm có đủ điều kiện hay không." },
  { title: "Công bố qua chi tiết sản phẩm", description: "Mở phần công bố sản phẩm, xem lại dữ liệu hiện tại và xác nhận với lý do. Công bố công thức không tự công bố sản phẩm." },
];

export function ManagerHomePage() {
  return (
    <div className="manager-overview">
      <IllustratedBanner title="Tổng quan quản lý" image="coffee-cake-banner.webp">
        <p>Quản lý sản phẩm, danh mục và công thức của cửa hàng.</p>
        <Link className="bo-btn bo-primary" to="/manager/products">Quản lý sản phẩm</Link>
      </IllustratedBanner>

      <section aria-labelledby="manager-tools-title">
        <h2 id="manager-tools-title">Quản lý danh mục</h2>
        <div className="manager-overview__shortcuts">
          {shortcuts.map(item => (
            <article className="manager-overview__shortcut" key={item.to}>
              <span className="manager-overview__icon">{item.icon}</span>
              <h3>{item.title}</h3>
              <p>{item.description}</p>
              <Link to={item.to}>{item.action}<PixelIcon name="arrow" /></Link>
            </article>
          ))}
        </div>
      </section>

      <section className="manager-card" aria-labelledby="manager-workflow-title">
        <h2 id="manager-workflow-title">Từ bản nháp đến công bố</h2>

        <ol className="manager-overview__workflow">
          {workflow.map(step => <li key={step.title}><h3>{step.title}</h3><p>{step.description}</p></li>)}
        </ol>
        <Link className="button button--secondary" to="/manager/products">Chọn sản phẩm để cấu hình</Link>
      </section>

      <section aria-labelledby="manager-notes-title">
        <h2 id="manager-notes-title">Lưu ý khi quản lý</h2>
        <dl className="manager-overview__notes">
          <div><dt>Bản nháp và đã công bố</dt><dd>Bản nháp chưa hiển thị trong danh mục công khai. Sản phẩm đã công bố còn chịu các điều kiện hiển thị của hệ thống.</dd></div>
          <div><dt>Định nghĩa đơn vị đo</dt><dd>Chỉ tra cứu và tạo mới; không sửa, xóa hay chuyển đổi đơn vị.</dd></div>
          <div><dt>Nguyên liệu là dữ liệu danh mục</dt><dd>Danh mục nguyên liệu không phải kho vật lý và không thể hiện số lượng tồn.</dd></div>
          <div><dt>Công bố và khả năng phục vụ</dt><dd>Công bố không bảo đảm tồn kho, năng lực phục vụ hay việc chấp nhận đơn hàng.</dd></div>
        </dl>
      </section>
    </div>
  );
}
