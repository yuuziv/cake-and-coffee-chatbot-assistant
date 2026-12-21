import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { IllustratedBanner } from "../backoffice/IllustratedBanner";
import { GridTable, Panel } from "../backoffice/ui";
import { errorMessage } from "../../shared/api/http";
import { Button } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { managerProductsQuery } from "./queries";
import type { ManagerProduct } from "./contracts";

const typeLabels: Record<ManagerProduct["type"], string> = {
  MADE_TO_ORDER_DRINK: "Đồ uống pha theo đơn",
  FINISHED_STOCK_CAKE: "Bánh thành phẩm",
  SCHEDULED_CUSTOM_CAKE: "Bánh đặt trước",
};
const statusLabels: Record<ManagerProduct["status"], string> = {
  DRAFT: "Bản nháp",
  PUBLISHED: "Đang bán",
  UNPUBLISHED: "Tạm ẩn",
};

function readPage(value: string | null): number {
  const page = Number(value ?? "0");
  return Number.isSafeInteger(page) && page >= 0 && page * 20 <= 2147483647 ? page : 0;
}

function ProductRow({ product }: { product: ManagerProduct }) {
  return (
    <tr>
      <th scope="row"><Link to={`/manager/products/${product.id}`}>{product.name}</Link><small>{product.slug}</small></th>
      <td>{typeLabels[product.type]}</td>
      <td><span className={`manager-status manager-status--${product.status.toLowerCase()}`}>
        {statusLabels[product.status]}
      </span></td>
      <td>v{product.version}</td>
      <td><Link className="bo-btn" to={`/manager/products/${product.id}`}
        aria-label={`Xem chi tiết ${product.name}`}>Xem chi tiết</Link></td>
    </tr>
  );
}

export function ManagerProductListPage() {
  const [params, setParams] = useSearchParams();
  const page = readPage(params.get("page"));
  const size = 20;
  const query = useQuery(managerProductsQuery(page, size));

  return (
    <div>
      <IllustratedBanner title="Quản lý sản phẩm" image="manager-cat-ingredients.webp">
        <p>Tạo, chỉnh sửa và cấu hình món trong thực đơn.</p>
      </IllustratedBanner>
      <Panel title="Danh sách sản phẩm" action={<Link className="bo-btn bo-primary" to="/manager/products/new">
        ＋ Thêm sản phẩm
      </Link>}>
        {query.isPending ? (
          <Skeleton label="Đang tải sản phẩm quản lý" />
        ) : query.isError ? (
          <ErrorState onRetry={() => void query.refetch()}>
            {errorMessage(query.error)}
          </ErrorState>
        ) : (
          <>
            {query.data.items.length ? <div aria-busy={query.isFetching}>
              <GridTable headers={["Sản phẩm", "Loại", "Trạng thái", "Phiên bản", "Chi tiết"]}>
                {query.data.items.map(product => <ProductRow key={product.id} product={product} />)}
              </GridTable>
            </div> : <EmptyState title="Chưa có sản phẩm">Trang này chưa có sản phẩm.</EmptyState>}
            <p className="bo-footnote" role="status">
              {query.data.totalElements.toLocaleString("vi-VN")} sản phẩm · Trang {query.data.page + 1}
              {query.data.totalPages > 0 ? ` / ${query.data.totalPages}` : ""}
            </p>
            <nav className="manager-pagination" aria-label="Phân trang danh mục">
              <Button
                variant="quiet"
                disabled={page === 0 || query.isFetching}
                onClick={() => setParams(page > 0 ? { page: String(page - 1) } : {})}
              >
                ← Trang trước
              </Button>
              <span aria-current="page">{page + 1}</span>
              <Button
                variant="quiet"
                disabled={
                  query.isFetching || page + 1 >= query.data.totalPages ||
                  (page + 1) * size > 2147483647
                }
                onClick={() => setParams({ page: String(page + 1) })}
              >
                Trang sau →
              </Button>
            </nav>
          </>
        )}
      </Panel>
    </div>
  );
}
