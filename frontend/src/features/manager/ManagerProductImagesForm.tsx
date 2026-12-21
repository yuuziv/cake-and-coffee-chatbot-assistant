import { useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import type { components } from "../../shared/api/generated";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button } from "../../shared/ui/Button";
import { managerProductDetailQuery } from "./queries";
import { parseManagerProductDetail, type ManagerProductDetail } from "./contracts";

type ImageView = components["schemas"]["CatalogImageView"];
type ImageDraft = Omit<ImageView, "id"> & { id?: string };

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

function validUrl(value: string) {
  if (/^\/images\/products\/[a-z0-9]+(?:-[a-z0-9]+)*\.webp$/.test(value))
    return true;
  try {
    const url = new URL(value);
    return (
      url.protocol === "https:" &&
      !url.username &&
      !url.password &&
      !url.search &&
      !url.hash &&
      (url.port === "" || Number(url.port) <= 65535)
    );
  } catch {
    return false;
  }
}

function validStorageKey(value: string) {
  return (
    /^[A-Za-z0-9][A-Za-z0-9_./-]{0,255}$/.test(value) &&
    !value.split("/").includes("..")
  );
}

function mutationMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 409)
      return "Danh sách ảnh đã thay đổi. Hãy tải lại dữ liệu trước khi lưu.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500)
      return "Không xác định được kết quả lưu. Hãy kiểm tra lại sản phẩm trên máy chủ trước khi thử lại.";
  }
  return errorMessage(error);
}

function draftFromProduct(product: ManagerProductDetail): ImageDraft[] {
  return product.images.map(({ id, ...image }) => ({ id, ...image }));
}

export function ManagerProductImagesForm({
  product,
  onCancel,
  onSaved,
}: Props) {
  const session = useSession();
  const client = useQueryClient();
  const submitting = useRef(false);
  const [images, setImages] = useState(() => draftFromProduct(product));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [reloadRequired, setReloadRequired] = useState(false);
  const [reason, setReason] = useState("");
  const [editEpoch] = useState(session.boundary.epoch);

  useEffect(
    () =>
      session.boundary.subscribe((hard) => {
        if (hard && session.boundary.epoch !== editEpoch)
          setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
      }),
    [editEpoch, session.boundary],
  );

  function updateImage(index: number, patch: Partial<ImageDraft>) {
    setImages((current) =>
      current.map((image, imageIndex) =>
        imageIndex === index ? { ...image, ...patch } : image,
      ),
    );
  }

  function removeImage(index: number) {
    if (!window.confirm("Loại ảnh này khỏi danh sách dự kiến?")) return;
    setImages((current) => current.filter((_, imageIndex) => imageIndex !== index));
  }

  function addImage() {
    if (images.length >= 10) {
      setError("Danh sách ảnh tối đa 10 ảnh.");
      return;
    }
    setImages((current) => [
      ...current,
      {
        url: "",
        storageKey: null,
        altText: "",
        sortOrder: current.length,
        primaryImage: current.length === 0,
      },
    ]);
  }

  async function save() {
    if (submitting.current) return;
    if (session.boundary.epoch !== editEpoch) {
      setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
      return;
    }
    if (reloadRequired) {
      setError("Hãy hủy, tải lại dữ liệu sản phẩm và mở lại biểu mẫu trước khi lưu.");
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
    if (images.length === 0 && !window.confirm("Xóa toàn bộ ảnh khỏi sản phẩm?")) return;
    if (images.length > 10) {
      setError("Danh sách ảnh tối đa 10 ảnh.");
      return;
    }
    if (images.length > 0 && images.filter((image) => image.primaryImage).length !== 1) {
      setError("Danh sách ảnh phải có chính xác một ảnh chính.");
      return;
    }
    for (const [index, image] of images.entries()) {
      const hasUrl = (image.url ?? "").trim() !== "";
      const hasStorageKey = image.storageKey !== null && image.storageKey.trim() !== "";
      if (hasUrl === hasStorageKey) {
        setError(`Ảnh ${index + 1} phải có đúng một URL hoặc storage key.`);
        return;
      }
      if (hasUrl && !validUrl((image.url ?? "").trim())) {
        setError(`URL ảnh ${index + 1} không hợp lệ.`);
        return;
      }
      if (hasStorageKey && !validStorageKey(image.storageKey!.trim())) {
        setError(`Storage key ảnh ${index + 1} không hợp lệ.`);
        return;
      }
      if (!image.altText.trim() || image.altText.trim().length > 240) {
        setError(`Mô tả ảnh ${index + 1} là bắt buộc và tối đa 240 ký tự.`);
        return;
      }
      if (!Number.isSafeInteger(image.sortOrder) || image.sortOrder < 0 || image.sortOrder > 10000) {
        setError(`Thứ tự ảnh ${index + 1} không hợp lệ.`);
        return;
      }
    }
    if (reason.trim().length > 500) {
      setError("Ghi chú thay đổi tối đa 500 ký tự.");
      return;
    }

    submitting.current = true;
    setBusy(true);
    setError(null);
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    try {
      release = await session.boundary.enter(signal);
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const token = await csrf(signal);
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const saved = await requestJson(
        `/staff/catalog/products/${encodeURIComponent(product.id)}/images`,
        parseManagerProductDetail,
        signal,
        {
          method: "PUT",
          expectedStatus: 200,
          csrf: token,
          body: {
            images: images.map(({ url, storageKey, altText, sortOrder, primaryImage }) => ({
              url: url?.trim() || null,
              storageKey: storageKey?.trim() || null,
              altText: altText.trim(),
              sortOrder,
              primaryImage,
            })),
            version: product.version,
            reason: reason.trim(),
          },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      client.setQueryData(managerProductDetailQuery(product.id).queryKey, saved);
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "products"] });
      onSaved(saved);
    } catch (failure) {
      const uncertain = failure instanceof ApiError && (
        failure.kind === "timeout" || failure.kind === "network" ||
        failure.kind === "invalid-json" || failure.kind === "invalid-data" ||
        (failure.status ?? 0) >= 500
      );
      if (session.boundary.epoch !== editEpoch) {
        setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
      } else if (uncertain) {
        setReloadRequired(true);
        try {
          // A direct GET also verifies state when the detail query has no observer.
          // Keep the original edit revision and draft; reconciliation is never a replay.
          const current = await requestJson(
            `/staff/catalog/products/${encodeURIComponent(product.id)}`,
            parseManagerProductDetail, signal, {},
          );
          if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session))
            throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
          if (current.id.toLowerCase() !== product.id.toLowerCase())
            throw new ApiError("invalid-data");
          client.setQueryData(managerProductDetailQuery(product.id).queryKey, current);
          await client.invalidateQueries({ queryKey: ["manager", "catalog", "products"] });
          setError(`${mutationMessage(failure)} Đã tải lại dữ liệu để bạn kiểm tra. Hãy hủy và mở lại biểu mẫu.`);
        } catch {
          setError(session.boundary.epoch !== editEpoch
            ? "Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu."
            : `${mutationMessage(failure)} Chưa thể xác minh trạng thái trên máy chủ. Hãy hủy và tải lại dữ liệu.`);
        }
      } else {
        if (failure instanceof ApiError && failure.status === 409)
          setReloadRequired(true);
        setError(mutationMessage(failure));
      }
      if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403))
        await client.invalidateQueries({ queryKey: sessionKey, exact: true });
    } finally {
      release?.();
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <form className="manager-product-edit" noValidate onSubmit={(event) => {
      event.preventDefault();
      void save();
    }}>
      <h3>Quản lý ảnh sản phẩm</h3>
      <p className="manager-detail-muted">
        Lưu sẽ thay thế danh sách ảnh hiện tại trên máy chủ.
      </p>
      {images.map((image, index) => (
        <fieldset key={image.id ?? `new-${index}`}>
          <legend>Ảnh {index + 1}</legend>
          {image.url ? (
            <img src={image.url} alt={image.altText || `Ảnh ${index + 1}`} />
          ) : (
            <p className="manager-detail-muted">
              {image.storageKey ? `Ảnh lưu trữ: ${image.storageKey}` : "Ảnh mới chưa có URL"}
            </p>
          )}
          <label>
            URL ảnh
            <input
              aria-label={`URL ảnh ${index + 1}`}
              value={image.url ?? ""}
              disabled={image.storageKey !== null}
              onChange={(event) => updateImage(index, { url: event.target.value, storageKey: null })}
            />
          </label>
          <label>
            Alt text
            <input
              aria-label={`Mô tả ảnh ${index + 1}`}
              maxLength={240}
              value={image.altText}
              onChange={(event) => updateImage(index, { altText: event.target.value })}
            />
          </label>
          <label>
            Thứ tự
            <input
              aria-label={`Thứ tự ảnh ${index + 1}`}
              type="number"
              min={0}
              max={10000}
              value={image.sortOrder}
              onChange={(event) => updateImage(index, { sortOrder: Number(event.target.value) })}
            />
          </label>
          <label>
            <input
              type="checkbox"
              aria-label={`Ảnh chính ${index + 1}`}
              checked={image.primaryImage}
              onChange={() =>
                setImages((current) =>
                  current.map((item, imageIndex) => ({
                    ...item,
                    primaryImage: imageIndex === index,
                  })),
                )
              }
            />
            Ảnh chính
          </label>
          <Button type="button" variant="secondary" onClick={() => removeImage(index)} disabled={busy}>
            Loại ảnh
          </Button>
        </fieldset>
      ))}
      <Button type="button" variant="secondary" onClick={addImage} disabled={busy || images.length >= 10}>
        Thêm ảnh bằng URL
      </Button>
      <label>
        Lý do thay đổi
        <textarea
          aria-label="Lý do thay đổi"
          maxLength={500}
          value={reason}
          onChange={(event) => setReason(event.target.value)}
        />
      </label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>{busy ? "Đang lưu…" : "Lưu ảnh"}</Button>
        <Button type="button" variant="secondary" onClick={onCancel} disabled={busy}>Hủy</Button>
      </div>
    </form>
  );
}
