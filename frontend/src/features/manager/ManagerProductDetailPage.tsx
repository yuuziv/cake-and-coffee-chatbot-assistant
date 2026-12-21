import { KeyValueGrid } from "../backoffice/ui";
import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { useNavigate, useParams } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { errorMessage, ApiError } from "../../shared/api/http";
import { formatVnd } from "../../shared/lib/vnd";
import { Button, ButtonLink } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { isUuid } from "../catalog/contracts";
import { managerProductDetailQuery } from "./queries";
import { ManagerProductEditForm } from "./ManagerProductEditForm";
import { ManagerVariantCreateForm } from "./ManagerVariantCreateForm";
import { ManagerVariantEditForm } from "./ManagerVariantEditForm";
import { ManagerProductPublication } from "./ManagerProductPublication";
import { ManagerProductImagesForm } from "./ManagerProductImagesForm";
import type {
  ManagerProductDetail,
  ManagerProduct,
} from "./contracts";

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
const modeLabels: Record<
  ManagerProductDetail["variants"][number]["groups"][number]["mode"],
  string
> = {
  SINGLE_CHOICE: "Chọn một",
  MULTI_CHOICE: "Chọn nhiều",
  TEXT: "Nhập nội dung",
};

function ProductMetadata({ product }: { product: ManagerProductDetail }) {
  return <KeyValueGrid entries={[
    ["Trạng thái",statusLabels[product.status]],
    ["Loại",typeLabels[product.type]],
    ["Phiên bản",product.version],
    ["Slug",product.slug],
    ["Cập nhật",new Date(product.updatedAt).toLocaleString("vi-VN")],
  ]}/>;
}

function VariantCard({
  variant,
  onEdit,
  onRecipe,
  onOptions,
  disabled,
}: {
  variant: ManagerProductDetail["variants"][number];
  onEdit: () => void;
  onRecipe: () => void;
  onOptions: () => void;
  disabled: boolean;
}) {
  return (
    <article className="manager-variant-card">
      <header>
        <div>
          <h3>{variant.name}</h3>
          <p>SKU: {variant.sku}</p>
        </div>
        <strong>{formatVnd(variant.priceVnd)}</strong>
      </header>
      <p className="manager-detail-muted">
        Giá gốc trước tùy chọn · Phiên bản {variant.version} ·{" "}
        {variant.active ? "Đang hoạt động" : "Tạm tắt"}
      </p>
      <Button
        variant="secondary"
        disabled={disabled}
        onClick={onEdit}
        aria-label={`Chỉnh sửa biến thể ${variant.sku}`}
      >
        Chỉnh sửa
      </Button>
      <Button variant="secondary" disabled={disabled} onClick={onRecipe}>
        Công thức
      </Button>
      <Button variant="secondary" disabled={disabled} onClick={onOptions}>Quản lý tùy chọn</Button>
      {variant.groups.length === 0 ? (
        <p className="manager-detail-muted">Chưa có nhóm tùy chọn.</p>
      ) : (
        <div className="manager-option-groups">
          {variant.groups.map((group) => (
            <section key={group.id}>
              <h4>{group.name}</h4>
              <p className="manager-detail-muted">
                {modeLabels[group.mode]} · {group.minSelections}–
                {group.maxSelections} lựa chọn
                {group.textSurchargeVnd !== "0"
                  ? ` · +${formatVnd(group.textSurchargeVnd)}`
                  : ""}
              </p>
              {group.values.length > 0 && (
                <ul>
                  {group.values.map((value) => (
                    <li key={value.id}>
                      {value.name} · +{formatVnd(value.surchargeVnd)}
                      {!value.active ? " · Tạm tắt" : ""}
                    </li>
                  ))}
                </ul>
              )}
            </section>
          ))}
        </div>
      )}
    </article>
  );
}

function VariantList({ product }: { product: ManagerProductDetail }) {
  if (product.variants.length === 0) {
    return (
      <EmptyState title="Chưa có variant">
        Thêm phiên bản để thiết lập giá bán.
      </EmptyState>
    );
  }
  return null;
}

function ProductImages({ product }: { product: ManagerProductDetail }) {
  if (product.images.length === 0) {
    return <EmptyState title="Chưa có hình ảnh">Thêm ảnh để khách dễ nhận biết sản phẩm.</EmptyState>;
  }
  return (
    <div className="manager-detail-images">
      {product.images.map((image) => (
        <figure key={image.id}>
          {image.url ? (
            <img src={image.url} alt={image.altText} />
          ) : (
            <div className="manager-detail-image-placeholder" role="img" aria-label={image.altText}>
              Ảnh lưu trữ chưa có URL hiển thị
            </div>
          )}
          <figcaption>
            {image.altText} · {image.primaryImage ? "Ảnh chính" : "Ảnh phụ"}
          </figcaption>
        </figure>
      ))}
    </div>
  );
}

function DetailContent({ product }: { product: ManagerProductDetail }) {
  const navigate = useNavigate();
  const [publicationLocked, setPublicationLocked] = useState(false);
  const [editing, setEditing] = useState(false);
  const [creatingVariant, setCreatingVariant] = useState(false);
  const [editingVariant, setEditingVariant] = useState<string | null>(null);
  const [editingImages, setEditingImages] = useState(false);
  const [current, setCurrent] = useState(product);
  const formOpen = editing || creatingVariant || editingVariant !== null || editingImages;
  const displayed = formOpen ? current : product;
  return (
    <div className="manager-product-detail">
      <PageTitle title={`${displayed.name} · Quản lý`} />
      <header className="manager-detail-header">
        <div>
          <p className="manager-shell__eyebrow">Chi tiết sản phẩm</p>
          <h2>{displayed.name}</h2>
          <p>{displayed.description || "Sản phẩm chưa có mô tả."}</p>
        </div>
        <div className="manager-detail-actions">
          {!editing && (
            <Button disabled={publicationLocked} onClick={() => { setCurrent(product); setEditing(true); }}>
              Chỉnh sửa
            </Button>
          )}
          {!editing && !creatingVariant && !editingVariant && (
            <Button disabled={publicationLocked} onClick={() => { setCurrent(product); setCreatingVariant(true); }}>
              Thêm biến thể
            </Button>
          )}
          {!formOpen && (
            <Button disabled={publicationLocked} onClick={() => { setCurrent(product); setEditingImages(true); }}>
              Quản lý ảnh
            </Button>
          )}
          <ButtonLink variant="secondary" to="/manager/products">
            ← Danh sách
          </ButtonLink>
        </div>
      </header>
      <ManagerProductPublication product={displayed} hasUnsavedEdits={formOpen} onLockChange={setPublicationLocked} />
      {editing ? (
        <ManagerProductEditForm
          key={`${current.id}:${current.version}`}
          product={current}
          onCancel={() => setEditing(false)}
          onSaved={(saved) => {
            setCurrent(saved);
            setEditing(false);
          }}
        />
      ) : creatingVariant ? (
        <ManagerVariantCreateForm
          product={current}
          onCancel={() => setCreatingVariant(false)}
          onSaved={(saved) => {
            setCurrent(saved);
            setCreatingVariant(false);
          }}
        />
      ) : editingVariant ? (
        (() => {
          const variant = current.variants.find((item) => item.id === editingVariant);
          return variant ? (
            <ManagerVariantEditForm
              product={current}
              variant={variant}
              onCancel={() => setEditingVariant(null)}
              onSaved={(saved) => {
                setCurrent(saved);
                setEditingVariant(null);
              }}
            />
          ) : null;
        })()
      ) : editingImages ? (
        <ManagerProductImagesForm
          product={current}
          onCancel={() => setEditingImages(false)}
          onSaved={(saved) => {
            setCurrent(saved);
            setEditingImages(false);
          }}
        />
      ) : (
        <>
          <ProductMetadata product={displayed} />
          <section>
            <h3>Danh sách variants và tùy chọn</h3>
            {displayed.variants.length === 0 ? (
              <VariantList product={displayed} />
            ) : (
              <div aria-label="Danh sách variants">
                {displayed.variants.map((variant) => (
                  <VariantCard
                    disabled={publicationLocked}
                    key={variant.id}
                    variant={variant}
                    onEdit={() => {
                      setCurrent(product);
                      setEditingVariant(variant.id);
                    }}
                    onOptions={() => navigate(`/manager/products/${product.id}/variants/${variant.id}/options`)}
                    onRecipe={() => {
                      navigate(`/manager/products/${product.id}/variants/${variant.id}/recipe`);
                    }}
                  />
                ))}
              </div>
            )}
          </section>
          <section>
            <h3>Hình ảnh</h3>
            <ProductImages product={displayed} />
          </section>
        </>
      )}
    </div>
  );
}

export function ManagerProductDetailPage() {
  const { productId = "" } = useParams();
  const query = useQuery({
    ...managerProductDetailQuery(productId),
    enabled: isUuid(productId),
  });

  if (!isUuid(productId)) {
    return (
      <div className="manager-product-detail">
        <PageTitle title="Sản phẩm không hợp lệ" />
        <h2>Sản phẩm không hợp lệ</h2>
        <p>Định danh sản phẩm không đúng định dạng.</p>
        <ButtonLink to="/manager/products">Về danh sách</ButtonLink>
      </div>
    );
  }
  if (query.isPending) {
    return (
      <div className="manager-product-detail">
        <PageTitle title="Đang tải sản phẩm · Quản lý" />
        <Skeleton label="Đang tải chi tiết sản phẩm quản lý" />
      </div>
    );
  }
  if (query.isError) {
    const notFound = query.error instanceof ApiError && query.error.status === 404;
    return (
      <div className="manager-product-detail">
        <PageTitle title={notFound ? "Sản phẩm không còn tồn tại" : "Chưa thể tải sản phẩm"} />
        <h2>{notFound ? "Sản phẩm không còn tồn tại" : "Chưa thể tải chi tiết sản phẩm"}</h2>
        <ErrorState onRetry={() => void query.refetch()}>
          {errorMessage(query.error)}
        </ErrorState>
        <ButtonLink variant="secondary" to="/manager/products">
          Về danh sách
        </ButtonLink>
      </div>
    );
  }
  return <DetailContent key={productId} product={query.data} />;
}
