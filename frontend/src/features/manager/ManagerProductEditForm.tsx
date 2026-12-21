import { useEffect, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button } from "../../shared/ui/Button";
import { ErrorState, Skeleton } from "../../shared/ui/States";
import {
  managerCategoriesQuery,
  managerProductDetailQuery,
} from "./queries";
import {
  parseManagerProductDetail,
  type ManagerCategory,
  type ManagerProductDetail,
} from "./contracts";

type Props = {
  product: ManagerProductDetail;
  onCancel: () => void;
  onSaved: (product: ManagerProductDetail) => void;
};

function validSlug(value: string) {
  return /^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(value);
}

function mutationMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 409)
      return "Sản phẩm đã thay đổi. Hãy tải lại dữ liệu trước khi lưu.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500)
      return "Không xác định được kết quả lưu. Hãy kiểm tra dữ liệu trên máy chủ trước khi thử lại.";
  }
  return errorMessage(error);
}

function CategoryOptions({
  categories,
  selected,
}: {
  categories: ManagerCategory[];
  selected: string;
}) {
  return (
    <>
      <option value="">Chọn danh mục</option>
      {categories.map((category) => (
        <option key={category.id} value={category.id}>
          {category.name}{category.active ? "" : " (tạm tắt)"}
        </option>
      ))}
      {!categories.some((category) => category.id === selected) && selected && (
        <option value={selected}>Danh mục hiện tại</option>
      )}
    </>
  );
}

export function ManagerProductEditForm({
  product,
  onCancel,
  onSaved,
}: Props) {
  const session = useSession();
  const client = useQueryClient();
  const categoryQuery = useQuery(managerCategoriesQuery());
  const [name, setName] = useState(product.name);
  const [slug, setSlug] = useState(product.slug);
  const [categoryId, setCategoryId] = useState(product.categoryId);
  const [deliveryEnabled, setDeliveryEnabled] = useState(product.deliveryEnabled === true);
  const [description, setDescription] = useState(product.description ?? "");
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState("");
  const [busy, setBusy] = useState(false);
  const [editEpoch] = useState(session.boundary.epoch);
  const dirty =
    name !== product.name ||
    slug !== product.slug ||
    categoryId !== product.categoryId ||
    deliveryEnabled !== (product.deliveryEnabled === true) ||
    description !== (product.description ?? "") ||
    reason !== "";

  const categoryState = categoryQuery.data ?? [];

  useEffect(() => {
    const beforeUnload = (event: BeforeUnloadEvent) => {
      if (!dirty) return;
      event.preventDefault();
      event.returnValue = "";
    };
    window.addEventListener("beforeunload", beforeUnload);
    return () => window.removeEventListener("beforeunload", beforeUnload);
  }, [dirty]);

  useEffect(
    () =>
      session.boundary.subscribe((hard) => {
        if (hard && session.boundary.epoch !== editEpoch)
          setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
      }),
    [editEpoch, session.boundary],
  );

  async function save() {
    if (busy) return;
    setError(null);
    setSuccess("");
    const trimmedName = name.trim();
    const trimmedSlug = slug.trim();
    const trimmedReason = reason.trim();
    if (!trimmedName || trimmedName.length > 160) {
      setError("Tên sản phẩm phải có từ 1 đến 160 ký tự.");
      return;
    }
    if (!validSlug(trimmedSlug) || trimmedSlug.length > 180) {
      setError("Slug chỉ dùng chữ thường, số và dấu gạch nối.");
      return;
    }
    if (!categoryId) {
      setError("Vui lòng chọn danh mục.");
      return;
    }
    if (trimmedReason.length > 500) {
      setError("Ghi chú chỉnh sửa tối đa 500 ký tự.");
      return;
    }
    if (
      !session.identity ||
      session.identity.status !== "ACTIVE" ||
      !session.identity.permissions.includes("CATALOG_MANAGE")
    ) {
      setError("Bạn không còn quyền quản lý danh mục.");
      return;
    }
    const latest = client.getQueryData<ManagerProductDetail>(
      managerProductDetailQuery(product.id).queryKey,
    );
    if (latest && latest.version !== product.version) {
      setError("Dữ liệu sản phẩm đã thay đổi. Hãy hủy và mở lại biểu mẫu.");
      return;
    }
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    setBusy(true);
    try {
      release = await session.boundary.enter(signal);
      if (
        session.boundary.epoch !== editEpoch ||
        !session.identity ||
        session.identity.status !== "ACTIVE" ||
        !session.identity.permissions.includes("CATALOG_MANAGE")
      ) {
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      }
      const token = await csrf(signal);
      if (session.boundary.epoch !== editEpoch) {
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      }
      const saved = await requestJson(
        `/staff/catalog/products/${encodeURIComponent(product.id)}`,
        parseManagerProductDetail,
        signal,
        {
          method: "PUT",
          csrf: token,
          body: {
            categoryId,
            name: trimmedName,
            slug: trimmedSlug,
            description: description.trim() || null,
            ...(deliveryEnabled !== (product.deliveryEnabled === true) ? { deliveryEnabled } : {}),
            version: product.version,
            reason: trimmedReason,
          },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      client.setQueryData(managerProductDetailQuery(product.id).queryKey, saved);
      await client.invalidateQueries({
        queryKey: ["manager", "catalog", "products"],
      });
      setSuccess("Đã lưu thay đổi từ dữ liệu máy chủ.");
      setReason("");
      onSaved(saved);
    } catch (failure) {
      setError(mutationMessage(failure));
      if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
        await client.invalidateQueries({ queryKey: sessionKey, exact: true });
      }
    } finally {
      release?.();
      setBusy(false);
    }
  }

  function cancel() {
    if (dirty && !window.confirm("Bạn có thay đổi chưa lưu. Hủy chỉnh sửa?")) return;
    onCancel();
  }

  if (categoryQuery.isPending) {
    return <Skeleton label="Đang tải danh mục chỉnh sửa" />;
  }
  if (categoryQuery.isError) {
    return (
      <ErrorState onRetry={() => void client.invalidateQueries({ queryKey: managerCategoriesQuery().queryKey })}>
        Không thể tải danh mục. {errorMessage(categoryQuery.error)}
      </ErrorState>
    );
  }

  return (
    <form
      className="manager-product-edit"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        void save();
      }}
    >
      <h3>Chỉnh sửa thông tin sản phẩm</h3>
      <label>
        Tên sản phẩm
        <input value={name} maxLength={160} onChange={(event) => setName(event.target.value)} />
      </label>
      <label>
        Danh mục
        <select value={categoryId} onChange={(event) => setCategoryId(event.target.value)}>
          <CategoryOptions categories={categoryState} selected={categoryId} />
        </select>
      </label>
      <label>
        Slug
        <input value={slug} maxLength={180} onChange={(event) => setSlug(event.target.value)} />
      </label>
      <label>
        Mô tả
        <textarea value={description} maxLength={4000} onChange={(event) => setDescription(event.target.value)} />
      </label>
      {product.type === "MADE_TO_ORDER_DRINK" && (product.status === "PUBLISHED" || deliveryEnabled) && (
        <label>
          <input type="checkbox" checked={deliveryEnabled} onChange={event => setDeliveryEnabled(event.target.checked)} />
          Cho phép đặt giao hàng online
        </label>
      )}
      <label>
        Lý do chỉnh sửa
        <textarea
          value={reason}
          maxLength={500}
          onChange={(event) => setReason(event.target.value)}
        />
      </label>
      {error && <p role="alert">{error}</p>}
      {success && <p role="status">{success}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>
          {busy ? "Đang lưu…" : "Lưu thay đổi"}
        </Button>
        <Button type="button" variant="secondary" disabled={busy} onClick={cancel}>
          Hủy
        </Button>
      </div>
    </form>
  );
}
