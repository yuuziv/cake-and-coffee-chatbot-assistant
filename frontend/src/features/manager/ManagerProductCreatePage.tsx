import { useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button, ButtonLink } from "../../shared/ui/Button";
import { ErrorState, Skeleton } from "../../shared/ui/States";
import { managerCategoriesQuery, managerProductDetailQuery } from "./queries";
import {
  parseManagerProductDetail,
  type ManagerCategory,
} from "./contracts";

type ProductType =
  | "MADE_TO_ORDER_DRINK"
  | "FINISHED_STOCK_CAKE"
  | "SCHEDULED_CUSTOM_CAKE";

const typeLabels: Record<ProductType, string> = {
  MADE_TO_ORDER_DRINK: "Đồ uống pha theo đơn",
  FINISHED_STOCK_CAKE: "Bánh thành phẩm",
  SCHEDULED_CUSTOM_CAKE: "Bánh đặt trước",
};

function mutationMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 409) return "Slug đã tồn tại hoặc dữ liệu đã thay đổi.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500) {
      return "Không xác định được kết quả tạo. Hãy tải lại dữ liệu để đối chiếu trạng thái máy chủ.";
    }
  }
  return errorMessage(error);
}

function hasManagerPermission(session: ReturnType<typeof useSession>) {
  return (
    !!session.identity &&
    session.identity.status === "ACTIVE" &&
    session.identity.permissions.includes("CATALOG_MANAGE")
  );
}

function CategoryOptions({
  categories,
}: {
  categories: ManagerCategory[];
}) {
  return (
    <>
      <option value="">Chọn danh mục</option>
      {categories.map((category) => (
        <option key={category.id} value={category.id}>
          {category.name}{category.active ? "" : " (tạm tắt)"}
        </option>
      ))}
    </>
  );
}

export function ManagerProductCreatePage() {
  const session = useSession();
  const client = useQueryClient();
  const navigate = useNavigate();
  const categoryQuery = useQuery(managerCategoriesQuery());
  const submitting = useRef(false);
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [categoryId, setCategoryId] = useState("");
  const [type, setType] = useState<ProductType>("MADE_TO_ORDER_DRINK");
  const [description, setDescription] = useState("");
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [editEpoch] = useState(session.boundary.epoch);

  async function submit() {
    if (submitting.current) return;
    const trimmedName = name.trim();
    const trimmedSlug = slug.trim();
    const trimmedReason = reason.trim();
    if (!trimmedName || trimmedName.length > 160) {
      setError("Tên sản phẩm phải có từ 1 đến 160 ký tự.");
      return;
    }
    if (
      !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(trimmedSlug) ||
      trimmedSlug.length > 180
    ) {
      setError("Slug chỉ dùng chữ thường, số và dấu gạch nối.");
      return;
    }
    if (!categoryId) {
      setError("Vui lòng chọn danh mục.");
      return;
    }
    if (trimmedReason.length > 500) {
      setError("Ghi chú tạo tối đa 500 ký tự.");
      return;
    }
    if (!hasManagerPermission(session)) {
      setError("Bạn không còn quyền quản lý danh mục.");
      return;
    }

    submitting.current = true;
    setBusy(true);
    setError(null);
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    try {
      release = await session.boundary.enter(signal);
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session)) {
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      }
      const token = await csrf(signal);
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const created = await requestJson(
        "/staff/catalog/products",
        parseManagerProductDetail,
        signal,
        {
          method: "POST",
          expectedStatus: 201,
          csrf: token,
          body: {
            categoryId,
            name: trimmedName,
            slug: trimmedSlug,
            description: description.trim() || null,
            type,
            reason: trimmedReason,
          },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      client.setQueryData(
        managerProductDetailQuery(created.id).queryKey,
        created,
      );
      await client.invalidateQueries({
        queryKey: ["manager", "catalog", "products"],
      });
      await navigate(`/manager/products/${created.id}`);
    } catch (failure) {
      if (
        failure instanceof ApiError &&
        (failure.kind === "timeout" || failure.kind === "network")
      ) {
        await client.refetchQueries({
          queryKey: ["manager", "catalog", "products"],
        });
      }
      setError(mutationMessage(failure));
      if (
        failure instanceof ApiError &&
        (failure.status === 401 || failure.status === 403)
      ) {
        await client.invalidateQueries({ queryKey: sessionKey, exact: true });
      }
    } finally {
      release?.();
      submitting.current = false;
      setBusy(false);
    }
  }

  if (categoryQuery.isPending) {
    return (
      <div className="manager-products">
        <PageTitle title="Thêm sản phẩm · Quản lý" />
        <Skeleton label="Đang tải danh mục sản phẩm" />
      </div>
    );
  }
  if (categoryQuery.isError) {
    return (
      <div className="manager-products">
        <PageTitle title="Thêm sản phẩm · Quản lý" />
        <ErrorState onRetry={() => void categoryQuery.refetch()}>
          Không thể tải danh mục. {errorMessage(categoryQuery.error)}
        </ErrorState>
        <ButtonLink variant="secondary" to="/manager/products">
          Về danh sách
        </ButtonLink>
      </div>
    );
  }

  return (
    <div className="manager-products">
      <PageTitle title="Thêm sản phẩm · Quản lý" />
      <header className="manager-products__header">
        <div>
          <p className="manager-shell__eyebrow">Catalog</p>
          <h2>Thêm sản phẩm</h2>
          <p>Chỉ tạo metadata sản phẩm; giá, variants và hình ảnh là nghiệp vụ riêng.</p>
        </div>
        <ButtonLink variant="secondary" to="/manager/products">
          ← Danh sách
        </ButtonLink>
      </header>
      <form
        className="manager-category-form"
        aria-label="Thông tin sản phẩm mới"
        aria-describedby="product-create-help"
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          void submit();
        }}
      >
        <p id="product-create-help" className="workspace-form-help">Tên, slug, danh mục và loại sản phẩm là bắt buộc. Sản phẩm mới được lưu ở trạng thái nháp; chưa hiển thị trên thực đơn.</p>
        <label>
          Tên sản phẩm
          <input
            aria-required="true"
            value={name}
            maxLength={160}
            onChange={(event) => {
              setError(null);
              setName(event.target.value);
            }}
          />
        </label>
        <label>
          Slug
          <input
            aria-required="true"
            aria-describedby="product-slug-help"
            value={slug}
            maxLength={180}
            onChange={(event) => {
              setError(null);
              setSlug(event.target.value);
            }}
          />
        </label>
        <p id="product-slug-help" className="workspace-field-help">Slug dùng chữ thường, số và dấu gạch nối, ví dụ: ca-phe-sua.</p>
        <label htmlFor="product-create-category">Danh mục</label>
          <select
            id="product-create-category"
            aria-required="true"
            value={categoryId}
            onChange={(event) => {
              setError(null);
              setCategoryId(event.target.value);
            }}
          >
            <CategoryOptions categories={categoryQuery.data} />
          </select>
        <label htmlFor="product-create-type">Loại sản phẩm</label>
          <select
            id="product-create-type"
            aria-required="true"
            value={type}
            onChange={(event) => setType(event.target.value as ProductType)}
          >
            {(Object.keys(typeLabels) as ProductType[]).map((value) => (
              <option key={value} value={value}>
                {typeLabels[value]}
              </option>
            ))}
          </select>
        <label>
          Mô tả
          <textarea
            value={description}
            maxLength={4000}
            onChange={(event) => setDescription(event.target.value)}
          />
        </label>
        <label>
          Lý do tạo
          <textarea
            aria-required="true"
            value={reason}
            maxLength={500}
            onChange={(event) => {
              setError(null);
              setReason(event.target.value);
            }}
          />
        </label>
        {error && <p role="alert">{error}</p>}
        <div className="manager-edit-actions">
          <Button type="submit" busy={busy}>
            {busy ? "Đang tạo…" : "Lưu sản phẩm"}
          </Button>
          <ButtonLink variant="quiet" to="/manager/products">
            Hủy
          </ButtonLink>
        </div>
      </form>
    </div>
  );
}
