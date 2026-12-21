import { useEffect, useMemo, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useParams } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button, ButtonLink } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { isUuid } from "../catalog/contracts";
import {
  managerIngredientPageQuery,
  managerProductDetailQuery,
  managerRecipeVersionQuery,
  managerVariantRecipeQuery,
} from "./queries";
import {
  parseManagerRecipe,
  parseManagerRecipeVersion,
  type ManagerIngredient,
  type ManagerProductDetail,
  type ManagerRecipe,
  type ManagerRecipeVersion,
} from "./contracts";

import { decodeRecipeJson } from "./recipeJson";
import { ManagerRecipePublish } from "./ManagerRecipePublish";

type LineDraft = { ingredientId: string; quantity: string };

function canManage(session: ReturnType<typeof useSession>) {
  return !!session.identity &&
    session.identity.status === "ACTIVE" &&
    session.identity.permissions.includes("CATALOG_MANAGE");
}

function errorText(error: unknown, action: string) {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 404) return "Công thức hoặc nguyên liệu không còn tồn tại.";
    if (error.status === 409) return "Dữ liệu công thức đã thay đổi hoặc vi phạm quy tắc nghiệp vụ.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500)
      return `Không xác định được kết quả ${action}. Hãy tải lại để đối chiếu trạng thái máy chủ.`;
  }
  return errorMessage(error);
}

function linesFromVersion(version: ManagerRecipeVersion | undefined): LineDraft[] {
  return version?.lines.map((line) => ({
    ingredientId: line.ingredientId,
    quantity: String(line.quantity),
  })) ?? [];
}

function validQuantity(value: string) {
  return /^[0-9]{1,12}(?:\.[0-9]{1,6})?$/.test(value) && /[1-9]/.test(value);
}

function RecipeLinesEditor({
  recipe,
  draft,
  initialVersion,
  ingredients,
  product,
  onSaved,
}: {
  recipe: ManagerRecipe;
  draft?: ManagerRecipeVersion;
  initialVersion?: ManagerRecipeVersion;
  ingredients: ManagerIngredient[];
  product: ManagerProductDetail;
  onSaved: (version: ManagerRecipeVersion) => void;
}) {
  const session = useSession();
  const client = useQueryClient();
  const submitting = useRef(false);
  const [lines, setLines] = useState<LineDraft[]>(() => linesFromVersion(initialVersion ?? draft));
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [editEpoch] = useState(session.boundary.epoch);
  const availableIngredients = useMemo(
    () => ingredients.filter((ingredient) => ingredient.active),
    [ingredients],
  );

  useEffect(
    () => session.boundary.subscribe((hard) => {
      if (hard && session.boundary.epoch !== editEpoch)
        setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
    }),
    [editEpoch, session.boundary],
  );

  function addLine() {
    const first = availableIngredients.find(
      (ingredient) => !lines.some((line) => line.ingredientId === ingredient.id),
    );
    if (!first) {
      setError("Không còn nguyên liệu hoạt động chưa được chọn.");
      return;
    }
    setLines((current) => [...current, { ingredientId: first.id, quantity: "" }]);
  }

  function updateLine(index: number, patch: Partial<LineDraft>) {
    setLines((current) => current.map((line, lineIndex) =>
      lineIndex === index ? { ...line, ...patch } : line,
    ));
  }

  function removeLine(index: number) {
    setLines((current) => current.filter((_, lineIndex) => lineIndex !== index));
  }

  async function save() {
    if (submitting.current) return;
    if (!canManage(session)) {
      setError("Bạn không còn quyền quản lý danh mục.");
      return;
    }
    const latestProduct = client.getQueryData<ManagerProductDetail>(
      managerProductDetailQuery(product.id).queryKey,
    );
    if (latestProduct && latestProduct.version !== product.version) {
      setError("Sản phẩm đã thay đổi. Hãy tải lại trước khi chỉnh sửa công thức.");
      return;
    }
    const trimmedReason = reason.trim();
    if (trimmedReason.length > 500) {
      setError("Ghi chú thay đổi tối đa 500 ký tự.");
      return;
    }
    if (lines.length < 1 || lines.length > 200) {
      setError("Công thức phải có từ 1 đến 200 nguyên liệu.");
      return;
    }
    const ids = new Set<string>();
    for (const line of lines) {
      if (ids.has(line.ingredientId) || !validQuantity(line.quantity)) {
        setError("Mỗi nguyên liệu chỉ dùng một lần và số lượng phải lớn hơn 0, tối đa 12 số nguyên và 6 số lẻ.");
        return;
      }
      ids.add(line.ingredientId);
      if (!availableIngredients.some((ingredient) => ingredient.id === line.ingredientId)) {
        setError("Chỉ được chọn ingredient đang hoạt động.");
        return;
      }
    }

    submitting.current = true;
    setBusy(true);
    setError(null);
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    try {
      release = await session.boundary.enter(signal);
      if (session.boundary.epoch !== editEpoch || !canManage(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const token = await csrf(signal);
      if (session.boundary.epoch !== editEpoch || !canManage(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const saved = await requestJson(
        draft
          ? `/staff/catalog/recipe-versions/${encodeURIComponent(draft.id)}`
          : `/staff/catalog/recipes/${encodeURIComponent(recipe.id)}/versions`,
        parseManagerRecipeVersion,
        signal,
        {
          decodeJson: decodeRecipeJson,
          method: draft ? "PUT" : "POST",
          expectedStatus: draft ? 200 : 201,
          csrf: token,
          body: {
            lines: lines.map((line) => ({
              ingredientId: line.ingredientId,
              quantity: line.quantity,
            })),
            version: draft?.version ?? recipe.version,
            reason: trimmedReason,
          },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      client.setQueryData(managerRecipeVersionQuery(saved.id).queryKey, saved);
      client.setQueryData(managerVariantRecipeQuery(recipe.variantId).queryKey,
        { ...recipe, version: saved.recipeVersion });
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "recipe-version"] });
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "recipe-versions"] });
      setReason("");
      onSaved(saved);
    } catch (failure) {
      if (failure instanceof ApiError && (failure.kind === "timeout" || failure.kind === "network")) {
        try {
          if (draft) await client.refetchQueries(managerRecipeVersionQuery(draft.id));
        } catch {
          // Keep the uncertainty explicit in the visible error.
        }
      }
      setError(errorText(failure, draft ? "cập nhật draft" : "tạo draft"));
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
      <h3>{draft ? "Chỉnh sửa draft công thức" : "Tạo draft công thức"}</h3>
      <p className="manager-detail-muted">
        Khi lưu, danh sách này sẽ thay thế toàn bộ nguyên liệu của bản nháp.
      </p>
      {lines.map((line, index) => (
        <fieldset key={`${line.ingredientId}-${index}`}>
          <legend>Ingredient line {index + 1}</legend>
          <label>
            Ingredient
            <select
              aria-label={`Ingredient line ${index + 1}`}
              value={line.ingredientId}
              onChange={(event) => updateLine(index, { ingredientId: event.target.value })}
            >
              {availableIngredients.map((ingredient) => (
                <option
                  key={ingredient.id}
                  value={ingredient.id}
                  disabled={lines.some((other, otherIndex) =>
                    otherIndex !== index && other.ingredientId === ingredient.id)}
                >
                  {ingredient.name} · {ingredient.unitCode}
                </option>
              ))}
            </select>
          </label>
          <label>
            Quantity
            <input
              aria-label={`Quantity line ${index + 1}`}
              inputMode="decimal"
              value={line.quantity}
              onChange={(event) => updateLine(index, { quantity: event.target.value })}
            />
          </label>
          <Button type="button" variant="secondary" onClick={() => removeLine(index)} disabled={busy}>
            Loại line
          </Button>
        </fieldset>
      ))}
      <Button type="button" variant="secondary" onClick={addLine} disabled={busy || lines.length >= 200}>
        Thêm ingredient
      </Button>
      <label>
        Lý do thay đổi
        <textarea aria-label="Lý do thay đổi" maxLength={500} value={reason}
          onChange={(event) => setReason(event.target.value)} />
      </label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>{busy ? "Đang lưu…" : "Lưu draft"}</Button>
      </div>
    </form>
  );
}

export function ManagerRecipePage() {
  const { productId = "", variantId = "" } = useParams();
  return <ManagerRecipeContent key={`${productId}:${variantId}`} />;
}

function ManagerRecipeContent() {
  const { productId = "", variantId = "" } = useParams();
  const productQuery = useQuery({
    ...managerProductDetailQuery(productId),
    enabled: isUuid(productId),
  });
  const recipeQuery = useQuery({
    ...managerVariantRecipeQuery(variantId),
    enabled: isUuid(variantId),
    retry: false,
  });
  const ingredientQuery = useQuery({
    ...managerIngredientPageQuery(0, 100),
    enabled: isUuid(variantId),
  });
  const [createdRecipe, setCreatedRecipe] = useState<ManagerRecipe | null>(null);
  const [savedDraft, setSavedDraft] = useState<ManagerRecipeVersion | null>(null);
  const [creatingDraft, setCreatingDraft] = useState(false);
  const knownRecipe = recipeQuery.data ?? createdRecipe;
  const knownVersionId = savedDraft?.id ?? knownRecipe?.currentVersionId ?? "";
  const versionQuery = useQuery({
    ...managerRecipeVersionQuery(knownVersionId),
    enabled: isUuid(knownVersionId),
    retry: false,
  });

  if (!isUuid(productId) || !isUuid(variantId)) {
    return <div className="manager-product-detail"><h2>Công thức không hợp lệ</h2></div>;
  }
  if (productQuery.isPending || recipeQuery.isPending || ingredientQuery.isPending) {
    return <Skeleton label="Đang tải công thức" />;
  }
  if (productQuery.isError || ingredientQuery.isError) {
    return <ErrorState onRetry={() => {
      void productQuery.refetch();
      void ingredientQuery.refetch();
    }}>Không thể tải dữ liệu công thức.</ErrorState>;
  }
  if (recipeQuery.isError && !(recipeQuery.error instanceof ApiError && recipeQuery.error.status === 404)) {
    return <ErrorState onRetry={() => void recipeQuery.refetch()}>Không thể tải công thức.</ErrorState>;
  }
  const product = productQuery.data;
  const variant = product.variants.find((item) => item.id === variantId);
  if (!variant) return <ErrorState onRetry={() => void productQuery.refetch()}>Variant không tồn tại trong sản phẩm.</ErrorState>;
  const recipe = knownRecipe;
  const draftId = knownVersionId || null;
  const draft = versionQuery.data ?? savedDraft;
  const published = draft?.status === "PUBLISHED";
  const draftForEdit = creatingDraft && published ? undefined : draft;

  return (
    <div className="manager-product-detail">
      <PageTitle title={`Công thức · ${variant.name}`} />
      <header className="manager-detail-header">
        <div>
          <p className="manager-shell__eyebrow">Recipe master</p>
          <h2>{variant.name} · Công thức</h2>
          <p>SKU: {variant.sku} · Giá gốc không thuộc phạm vi công thức.</p>
        </div>
        <ButtonLink variant="secondary" to={`/manager/products/${product.id}`}>Về sản phẩm</ButtonLink>
      </header>
      {!recipe ? (
        <RecipeCreateForm
          product={product}
          variantId={variant.id}
          onCreated={setCreatedRecipe}
        />
      ) : (
        <>
          <section>
            <h3>{recipe.name}</h3>
            <p className="manager-detail-muted">Recipe version: {recipe.version}</p>
            {published && <p role="status">Version hiện tại đã publish và không thể chỉnh sửa.</p>}
          </section>
          {versionQuery.isError ? (
            <ErrorState onRetry={() => void versionQuery.refetch()}>Không thể tải recipe version.</ErrorState>
          ) : versionQuery.isPending && draftId ? (
            <Skeleton label="Đang tải recipe version" />
          ) : published && !creatingDraft ? (
            <RecipeLinesReadOnly version={draft} />
          ) : (
            <RecipeLinesEditor
              key={`${draftForEdit?.id ?? "new"}:${draftForEdit?.version ?? recipe.version}`}
              recipe={recipe}
              {...(draftForEdit ? { draft: draftForEdit } : {})}
              {...(published && creatingDraft && draft ? { initialVersion: draft } : {})}
              ingredients={ingredientQuery.data.items}
              product={product}
              onSaved={setSavedDraft}
            />
          )}
          {draft?.status === "DRAFT" && !versionQuery.isError && (
            <ManagerRecipePublish key={draft.id} recipe={recipe} draft={draft}
              onPublished={(version) => { setSavedDraft(version); setCreatingDraft(false); }} />
          )}
          {published && !creatingDraft && (
            <Button onClick={() => setCreatingDraft(true)}>
              Tạo draft mới
            </Button>
          )}
        </>
      )}
    </div>
  );
}

function RecipeCreateForm({
  product,
  variantId,
  onCreated,
}: {
  product: ManagerProductDetail;
  variantId: string;
  onCreated: (recipe: ManagerRecipe) => void;
}) {
  const session = useSession();
  const client = useQueryClient();
  const [name, setName] = useState("");
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  const [editEpoch] = useState(session.boundary.epoch);

  async function create() {
    if (submitting.current) return;
    if (!name.trim() || name.trim().length > 160 || reason.trim().length > 500)
      return setError("Tên công thức và lý do là bắt buộc.");
    if (!canManage(session)) return setError("Bạn không còn quyền quản lý danh mục.");
    const latest = client.getQueryData<ManagerProductDetail>(
      managerProductDetailQuery(product.id).queryKey,
    );
    if (latest && latest.version !== product.version)
      return setError("Sản phẩm đã thay đổi. Hãy tải lại trước khi tạo công thức.");
    submitting.current = true;
    setBusy(true);
    setError(null);
    const signal = new AbortController().signal;
    let release: (() => void) | undefined;
    try {
      release = await session.boundary.enter(signal);
      if (session.boundary.epoch !== editEpoch || !canManage(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const token = await csrf(signal);
      if (session.boundary.epoch !== editEpoch || !canManage(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      const recipe = await requestJson(
        `/staff/catalog/variants/${encodeURIComponent(variantId)}/recipe`,
        parseManagerRecipe,
        signal,
        {
          method: "POST",
          expectedStatus: 201,
          csrf: token,
          body: { name: name.trim(), version: product.version, reason: reason.trim() },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      client.setQueryData(managerVariantRecipeQuery(variantId).queryKey, recipe);
      onCreated(recipe);
    } catch (failure) {
      if (failure instanceof ApiError && (failure.kind === "timeout" || failure.kind === "network")) {
        try {
          await client.refetchQueries(managerVariantRecipeQuery(variantId));
        } catch {
          // Keep the uncertainty explicit in the visible error.
        }
      }
      setError(errorText(failure, "tạo công thức"));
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
      void create();
    }}>
      <h3>Variant chưa có công thức</h3>
      <label>Tên công thức<input value={name} onChange={(event) => setName(event.target.value)} /></label>
      <label>Lý do tạo<textarea value={reason} onChange={(event) => setReason(event.target.value)} /></label>
      {error && <p role="alert">{error}</p>}
      <Button type="submit" busy={busy}>{busy ? "Đang tạo…" : "Tạo công thức"}</Button>
    </form>
  );
}

function RecipeLinesReadOnly({ version }: { version?: ManagerRecipeVersion }) {
  if (!version || version.lines.length === 0)
    return <EmptyState title="Chưa có nguyên liệu">Phiên bản này chưa có nguyên liệu.</EmptyState>;
  return (
    <ul>
      {version.lines.map((line) => (
        <li key={line.ingredientId}>{line.ingredientName}: {line.quantity} {line.unitCode}</li>
      ))}
    </ul>
  );
}
