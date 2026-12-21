import { useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { ApiError, getJson, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { decodeRecipeJson } from "./recipeJson";
import { Button } from "../../shared/ui/Button";
import { parseManagerRecipe, parseManagerRecipeVersion, type ManagerRecipe, type ManagerRecipeVersion } from "./contracts";
import { managerRecipeVersionQuery, managerVariantRecipeQuery } from "./queries";

export function ManagerRecipePublish({ recipe, draft, onPublished }: {
  recipe: ManagerRecipe;
  draft: ManagerRecipeVersion;
  onPublished: (version: ManagerRecipeVersion) => void;
}) {
  const session = useSession();
  const client = useQueryClient();
  const latestSession = useRef(session);
  const mounted = useRef(true);
  useEffect(() => { latestSession.current = session; }, [session]);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  const [epoch] = useState(session.boundary.epoch);
  const [review, setReview] = useState<{ root: ManagerRecipe; draft: ManagerRecipeVersion } | null>(null);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const pending = useRef(false);
  const allowed = () => mounted.current && latestSession.current.boundary.epoch === epoch &&
    latestSession.current.identity?.status === "ACTIVE" &&
    latestSession.current.identity.permissions.includes("CATALOG_MANAGE");
  const checkSession = () => { if (!allowed()) throw new ApiError("http", 401); };

  async function act(publish: boolean) {
    if (pending.current) return;
    pending.current = true;
    setBusy(true);
    setError(null);
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    let sent = false;
    try {
      checkSession();
      release = await session.boundary.enter(signal);
      checkSession();
      if (!publish) {
        setReview(null);
        const root = await getJson(`/staff/catalog/recipes/${recipe.id}`, parseManagerRecipe, signal);
        const current = await requestJson(`/staff/catalog/recipe-versions/${draft.id}`, parseManagerRecipeVersion, signal, { decodeJson: decodeRecipeJson });
        checkSession();
        if (root.id !== recipe.id || root.variantId !== recipe.variantId || current.id !== draft.id ||
            current.recipeId !== root.id || current.recipeVersion !== root.version)
          throw new ApiError("invalid-data");
        client.setQueryData(managerVariantRecipeQuery(recipe.variantId).queryKey, root);
        client.setQueryData(managerRecipeVersionQuery(draft.id).queryKey, current);
        if (current.status === "PUBLISHED") {
          onPublished(current);
          setError(root.currentVersionId === current.id
            ? "Công thức đã xuất bản và đang được sử dụng."
            : "Phiên bản này đã được thay thế và không thể xuất bản lại.");
        } else if (!current.lines.length) {
          setError("Thêm nguyên liệu vào bản nháp trước khi xuất bản.");
        } else {
          setReason("");
          setReview({ root, draft: current });
        }
        return;
      }
      if (!review || reason.trim().length > 500) {
        setError("Ghi chú xuất bản tối đa 500 ký tự.");
        return;
      }
      const checkVersions = () => {
        const root = client.getQueryData<ManagerRecipe>(managerVariantRecipeQuery(recipe.variantId).queryKey);
        const current = client.getQueryData<ManagerRecipeVersion>(managerRecipeVersionQuery(draft.id).queryKey);
        if (!root || !current || root.version !== review.root.version ||
            current.version !== review.draft.version || current.status !== "DRAFT" ||
            draft.version !== review.draft.version) throw new ApiError("http", 409);
      };
      checkVersions();
      const token = await csrf(signal);
      checkSession();
      checkVersions();
      sent = true;
      const saved = await requestJson(`/staff/catalog/recipe-versions/${draft.id}/publish`, (value) => {
        const result = parseManagerRecipeVersion(value);
        if (result.id !== draft.id || result.recipeId !== recipe.id || result.status !== "PUBLISHED")
          throw new ApiError("invalid-data");
        return result;
      }, signal, { decodeJson: decodeRecipeJson, method: "POST", csrf: token, body: {
        recipeVersion: review.root.version, version: review.draft.version, reason: reason.trim(),
      } });
      checkSession();
      setReview(null);
      client.setQueryData(managerRecipeVersionQuery(saved.id).queryKey, saved);
      onPublished(saved);
      await client.invalidateQueries({ queryKey: ["manager", "catalog"] });
    } catch (failure) {
      setReview(null);
      if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
        setError("Phiên hoặc quyền quản lý đã thay đổi. Vui lòng đăng nhập lại.");
        await client.invalidateQueries({ queryKey: sessionKey, exact: true });
      } else if (failure instanceof ApiError && failure.status === 404) {
        setError("Công thức hoặc version không còn tồn tại. Hãy tải lại dữ liệu.");
      } else if (failure instanceof ApiError && failure.status === 409) {
        setError("Công thức đã thay đổi hoặc chưa đủ điều kiện xuất bản. Tải lại rồi kiểm tra.");
      } else {
        setError(sent
          ? "Chưa xác nhận được kết quả xuất bản. Tải lại công thức trước khi thử lại."
          : "Chưa kiểm tra được công thức. Tải lại trước khi xuất bản.");
      }
    } finally {
      release?.();
      pending.current = false;
      setBusy(false);
    }
  }

  return <section aria-label="Xuất bản công thức">
    <h3>Xuất bản công thức</h3>
    <p>Phiên bản đã lưu sẽ thay thế công thức hiện hành. Bạn không thể sửa phiên bản sau khi xuất bản.</p>
    {error && <p role="alert">{error}</p>}
    {!review ? <Button busy={busy} disabled={session.boundary.epoch !== epoch || session.identity?.status !== "ACTIVE" || !session.identity.permissions.includes("CATALOG_MANAGE")} onClick={() => void act(false)}>Kiểm tra trước khi xuất bản</Button> : <>
      <p>Recipe revision {review.root.version} · Draft revision {review.draft.version} · Version #{review.draft.number}</p>
      <p>Version hiện hành: {review.root.currentVersionId ?? "Chưa có"}</p>
      <ul>{review.draft.lines.map(line => <li key={line.ingredientId}>{line.ingredientName}: {line.quantity} {line.unitCode}</li>)}</ul>
      <label>Lý do xuất bản<textarea aria-label="Lý do xuất bản" maxLength={500} value={reason} disabled={busy} onChange={e => setReason(e.target.value)} /></label>
      <Button busy={busy} disabled={session.boundary.epoch !== epoch || session.identity?.status !== "ACTIVE" || !session.identity.permissions.includes("CATALOG_MANAGE")} onClick={() => void act(true)}>Xác nhận xuất bản</Button>
      <Button disabled={busy} variant="secondary" onClick={() => setReview(null)}>Hủy xuất bản</Button>
    </>}
  </section>;
}
