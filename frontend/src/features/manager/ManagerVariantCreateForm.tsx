import { useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button } from "../../shared/ui/Button";
import { managerProductDetailQuery } from "./queries";
import { parseManagerProductDetail, type ManagerProductDetail } from "./contracts";

type Props = {
  product: ManagerProductDetail;
  onCancel: () => void;
  onSaved: (product: ManagerProductDetail) => void;
};

function hasManagerPermission(session: ReturnType<typeof useSession>) {
  return (
    !!session.identity &&
    session.identity.status === "ACTIVE" &&
    session.identity.permissions.includes("CATALOG_MANAGE")
  );
}

function mutationMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 400) return "Thông tin biến thể chưa hợp lệ. Hãy kiểm tra SKU, tên, giá và lý do.";
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 409)
      return "Không thể tạo variant: sản phẩm đã thay đổi hoặc chưa đủ điều kiện nghiệp vụ.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500)
      return "Không xác định được kết quả tạo. Hãy kiểm tra lại sản phẩm trên máy chủ trước khi thử lại.";
  }
  return errorMessage(error);
}

export function ManagerVariantCreateForm({ product, onCancel, onSaved }: Props) {
  const session = useSession();
  const client = useQueryClient();
  const submitting = useRef(false);
  const [sku, setSku] = useState("");
  const [name, setName] = useState("");
  const [priceVnd, setPriceVnd] = useState("");
  const [active, setActive] = useState(false);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [editEpoch] = useState(session.boundary.epoch);

  useEffect(
    () =>
      session.boundary.subscribe((hard) => {
        if (hard && session.boundary.epoch !== editEpoch)
          setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
      }),
    [editEpoch, session.boundary],
  );

  async function submit() {
    if (submitting.current) return;
    const trimmedSku = sku.trim();
    const trimmedName = name.trim();
    const trimmedPrice = priceVnd.trim();
    const trimmedReason = reason.trim();
    if (
      !/^[A-Z0-9]+(?:-[A-Z0-9]+)*$/.test(trimmedSku) ||
      trimmedSku.length > 80
    ) {
      setError("SKU chỉ dùng chữ in hoa, số và dấu gạch nối.");
      return;
    }
    if (!trimmedName || trimmedName.length > 120) {
      setError("Tên variant phải có từ 1 đến 120 ký tự.");
      return;
    }
    if (!/^(0|[1-9][0-9]{0,18})$/.test(trimmedPrice) || BigInt(trimmedPrice) > 9223372036854775807n) {
      setError("Giá VND phải là chuỗi số nguyên từ 0 đến 9223372036854775807.");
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
    const latest = client.getQueryData<ManagerProductDetail>(
      managerProductDetailQuery(product.id).queryKey,
    );
    if (latest && latest.version !== product.version) {
      setError("Dữ liệu sản phẩm đã thay đổi. Hãy hủy và mở lại biểu mẫu.");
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
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session)) {
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      }
      const saved = await requestJson(
        `/staff/catalog/products/${encodeURIComponent(product.id)}/variants`,
        parseManagerProductDetail,
        signal,
        {
          method: "POST",
          expectedStatus: 201,
          csrf: token,
          body: {
            sku: trimmedSku,
            name: trimmedName,
            priceVnd: trimmedPrice,
            active,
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
      onSaved(saved);
    } catch (failure) {
      if (
        failure instanceof ApiError &&
        (failure.kind === "timeout" || failure.kind === "network" ||
          failure.kind === "invalid-json" || failure.kind === "invalid-data" || (failure.status ?? 0) >= 500)
      ) {
        try {
          await client.refetchQueries(managerProductDetailQuery(product.id), { throwOnError: true });
        } catch {
          setError(`${mutationMessage(failure)} Chưa thể xác minh trạng thái trên máy chủ.`);
          return;
        }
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

  return (
    <form
      className="manager-product-edit"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        void submit();
      }}
    >
      <h3>Thêm biến thể</h3>
      <p className="manager-detail-muted">
        Variant mới mặc định tạm tắt. Chỉ đưa vào bán khi sản phẩm đáp ứng đủ
        điều kiện nghiệp vụ phía máy chủ.
      </p>
      <label>
        SKU
        <input
          value={sku}
          maxLength={80}
          onChange={(event) => setSku(event.target.value)}
        />
      </label>
      <label>
        Tên biến thể
        <input
          value={name}
          maxLength={120}
          onChange={(event) => setName(event.target.value)}
        />
      </label>
      <label>
        Giá VND
        <input
          value={priceVnd}
          inputMode="numeric"
          onChange={(event) => setPriceVnd(event.target.value)}
        />
      </label>
      <label>
        <input
          type="checkbox"
          checked={active}
          onChange={(event) => setActive(event.target.checked)}
        />
        Hoạt động ngay
      </label>
      <label>
        Lý do tạo
        <textarea
          value={reason}
          maxLength={500}
          onChange={(event) => setReason(event.target.value)}
        />
      </label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>
          {busy ? "Đang tạo…" : "Tạo biến thể"}
        </Button>
        <Button variant="secondary" type="button" onClick={onCancel} disabled={busy}>
          Hủy
        </Button>
      </div>
    </form>
  );
}
