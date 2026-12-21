import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useSearchParams } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button, ButtonLink } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { managerIngredientPageQuery, managerIngredientUnitsQuery, readManagerIngredients } from "./queries";
import {
  parseManagerIngredientPage,
  type ManagerIngredient,
  type ManagerIngredientPage,
  type ManagerUnit,
} from "./contracts";

const pageSize = 20;

function readPage(value: string | null) {
  const page = Number(value ?? "0");
  return Number.isSafeInteger(page) && page >= 0 && page * 20 <= 2147483647 ? page : 0;
}

function parseIngredient(value: unknown): ManagerIngredient {
  return parseManagerIngredientPage({
    items: [value], page: 0, size: 1, totalElements: 1, totalPages: 1,
  }).items[0]!;
}

function canManage(session: ReturnType<typeof useSession>) {
  return !!session.identity &&
    session.identity.status === "ACTIVE" &&
    session.identity.permissions.includes("CATALOG_MANAGE");
}

function errorText(error: unknown, action: string) {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 404) return "Đơn vị hoặc nguyên liệu không còn tồn tại.";
    if (error.status === 409) return "Dữ liệu nguyên liệu đã thay đổi hoặc mã đã tồn tại.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500)
      return `Không xác định được kết quả ${action}. Hãy tải lại dữ liệu để đối chiếu trạng thái máy chủ.`;
  }
  return errorMessage(error);
}

function IngredientForm({
  units,
  ingredient,
  onSaved,
  onCancel,
}: {
  units: ManagerUnit[];
  ingredient?: ManagerIngredient;
  onSaved: (value: ManagerIngredient) => void;
  onCancel: () => void;
}) {
  const session = useSession();
  const client = useQueryClient();
  const submitting = useRef(false);
  const [unitId, setUnitId] = useState(ingredient?.unitId ?? units[0]?.id ?? "");
  const [code, setCode] = useState(ingredient?.code ?? "");
  const [name, setName] = useState(ingredient?.name ?? "");
  const [active, setActive] = useState(ingredient?.active ?? true);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [reloadRequired, setReloadRequired] = useState(false);
  const [editEpoch] = useState(session.boundary.epoch);

  useEffect(
    () => session.boundary.subscribe((hard) => {
      if (hard && session.boundary.epoch !== editEpoch)
        setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
    }),
    [editEpoch, session.boundary],
  );

  async function submit() {
    if (submitting.current) return;
    if (session.boundary.epoch !== editEpoch)
      return setError("Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu.");
    if (reloadRequired)
      return setError("Hãy hủy, tải lại dữ liệu và mở lại biểu mẫu trước khi lưu.");
    const trimmedCode = code.trim();
    const trimmedName = name.trim();
    const trimmedReason = reason.trim();
    if (!unitId) return setError("Vui lòng chọn đơn vị đo.");
    if (!/^[A-Z][A-Z0-9_]*$/.test(trimmedCode) || trimmedCode.length > 40)
      return setError("Mã nguyên liệu chỉ dùng chữ in hoa, số và dấu gạch dưới.");
    if (!trimmedName || trimmedName.length > 120)
      return setError("Tên nguyên liệu phải có từ 1 đến 120 ký tự.");
    if (trimmedReason.length > 500)
      return setError(`Lý do ${ingredient ? "chỉnh sửa" : "tạo"} là bắt buộc và tối đa 500 ký tự.`);
    if (!canManage(session)) return setError("Bạn không còn quyền quản lý danh mục.");
    if (ingredient) {
      const cached = client.getQueriesData<ManagerIngredientPage>({
        queryKey: ["manager", "catalog", "ingredients"],
      }).flatMap(([, value]) => value?.items ?? []).find((item) => item.id === ingredient.id);
      if (cached && cached.version !== ingredient.version) {
        setError("Dữ liệu nguyên liệu đã thay đổi. Hãy hủy và mở lại biểu mẫu.");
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
        ingredient
          ? `/staff/catalog/ingredients/${encodeURIComponent(ingredient.id)}`
          : "/staff/catalog/ingredients",
        (value) => {
          const result = parseIngredient(value);
          if (ingredient ? result.id !== ingredient.id || result.code !== ingredient.code || result.unitId !== ingredient.unitId
              : result.code !== trimmedCode || result.unitId !== unitId)
            throw new ApiError("invalid-data");
          return result;
        },
        signal,
        {
          method: ingredient ? "PUT" : "POST",
          expectedStatus: ingredient ? 200 : 201,
          csrf: token,
          body: ingredient
            ? { name: trimmedName, active, version: ingredient.version, reason: trimmedReason }
            : { unitId, code: trimmedCode, name: trimmedName, active, reason: trimmedReason },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      client.setQueryData(
        ["manager", "catalog", "ingredient", saved.id],
        saved,
      );
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "ingredients"] });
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
          const current = await readManagerIngredients(signal);
          if (session.boundary.epoch !== editEpoch || !canManage(session))
            throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
          const found = current.find(item => ingredient ? item.id === ingredient.id : item.code === trimmedCode);
          if (found) client.setQueryData(["manager", "catalog", "ingredient", found.id], found);
          await client.invalidateQueries({ queryKey: ["manager", "catalog", "ingredients"] }, { throwOnError: true });
          if (session.boundary.epoch !== editEpoch)
            throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
          setError(`${errorText(failure, ingredient ? "chỉnh sửa" : "tạo")} Đã tải lại dữ liệu để bạn kiểm tra. Hãy hủy và mở lại biểu mẫu.`);
        } catch {
          setError(session.boundary.epoch !== editEpoch
            ? "Phiên đăng nhập đã thay đổi. Vui lòng tải lại dữ liệu."
            : `${errorText(failure, ingredient ? "chỉnh sửa" : "tạo")} Chưa thể xác minh trạng thái trên máy chủ.`);
        }
      } else {
        if (ingredient && failure instanceof ApiError && failure.status === 409) setReloadRequired(true);
        setError(errorText(failure, ingredient ? "chỉnh sửa" : "tạo"));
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
    <form className="manager-category-form" noValidate onSubmit={(event) => {
      event.preventDefault();
      void submit();
    }}>
      <h3>{ingredient ? "Chỉnh sửa nguyên liệu" : "Tạo nguyên liệu"}</h3>
      {!ingredient && (
        <>
          <label>
            Mã nguyên liệu
            <input aria-label="Mã nguyên liệu" maxLength={40} value={code}
              onChange={(event) => setCode(event.target.value)} />
          </label>
          <label>
            Đơn vị đo
            <select aria-label="Đơn vị đo" value={unitId} onChange={(event) => setUnitId(event.target.value)}>
              <option value="">Chọn đơn vị</option>
              {units.map((unit) => <option key={unit.id} value={unit.id}>{unit.code} · {unit.name}</option>)}
            </select>
          </label>
        </>
      )}
      <label>
        Tên nguyên liệu
        <input aria-label="Tên nguyên liệu" maxLength={120} value={name}
          onChange={(event) => setName(event.target.value)} />
      </label>
      <label className="manager-category-form__checkbox">
        <input type="checkbox" checked={active} onChange={(event) => setActive(event.target.checked)} />
        {active ? "Đang hoạt động" : "Tạm tắt"}
      </label>
      <label>
        Lý do {ingredient ? "chỉnh sửa" : "tạo"}
        <textarea aria-label={`Lý do ${ingredient ? "chỉnh sửa" : "tạo"}`} maxLength={500}
          value={reason} onChange={(event) => setReason(event.target.value)} />
      </label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>{busy ? "Đang lưu…" : "Lưu nguyên liệu"}</Button>
        <Button type="button" variant="quiet" onClick={onCancel} disabled={busy}>Hủy</Button>
      </div>
    </form>
  );
}

function IngredientWorkspace() {
  const [params, setParams] = useSearchParams();
  const page = readPage(params.get("page"));
  const query = useQuery(managerIngredientPageQuery(page, pageSize));
  const session = useSession();
  const unitsQuery = useQuery(managerIngredientUnitsQuery({ identityId: session.identity?.id, epoch: session.boundary.epoch }));
  const [form, setForm] = useState<"create" | ManagerIngredient | null>(null);

  const unavailable = query.isPending || unitsQuery.isPending || !query.data || !unitsQuery.data || query.isError;
  const ingredients = query.data?.items ?? [];
  return (
    <div className="manager-products manager-ingredients">
      <PageTitle title="Nguyên liệu · Quản lý" />
      <header className="manager-products__header" hidden={unavailable}>
        <div>
          <p className="manager-shell__eyebrow">Nguyên liệu chuẩn</p>
          <h2>Danh sách nguyên liệu</h2>
          <p>Quản lý nguyên liệu và đơn vị chuẩn. Số dư thực tế được theo dõi riêng tại Kho & nguyên liệu.</p>
        </div>
        <Button onClick={() => setForm("create")} disabled={!unitsQuery.data?.length}>Tạo nguyên liệu</Button>
      </header>
      {(query.isPending || unitsQuery.isPending) && <Skeleton label="Đang tải nguyên liệu" />}
      {(query.isError || unitsQuery.isError && !unitsQuery.data) && <ErrorState onRetry={() => { void query.refetch(); void unitsQuery.refetch(); }}>Không thể tải dữ liệu nguyên liệu.</ErrorState>}
      {unitsQuery.isError && unitsQuery.data && <p role="alert">Chưa cập nhật được danh sách đơn vị đo. Bản nhập và lựa chọn hiện tại được giữ; hãy tải lại đơn vị đo.</p>}
      <div className="manager-edit-actions" hidden={unavailable}>
        <Button variant="secondary" busy={unitsQuery.isFetching} onClick={() => void unitsQuery.refetch()}>Tải lại đơn vị đo</Button>
        <ButtonLink variant="secondary" to="/manager/measurement-units" target="_blank" rel="noopener noreferrer">Quản lý đơn vị (tab mới)</ButtonLink>
      </div>
      <div hidden={unavailable || session.busy}>
      {form && (
        <IngredientForm
          key={form === "create" ? "create" : form.id}
          units={unitsQuery.data ?? []}
          {...(form !== "create" ? { ingredient: form } : {})}
          onCancel={() => setForm(null)}
          onSaved={() => setForm(null)}
        />
      )}
      </div>
      {!unavailable && <>
      {ingredients.length === 0 ? (
        <EmptyState title="Chưa có nguyên liệu">Thêm nguyên liệu để lập công thức.</EmptyState>
      ) : (
        <div className="manager-category-list">
          {ingredients.map((ingredient) => (
            <article className="manager-category-row" key={ingredient.id}>
              <div>
                <h3>{ingredient.name}</h3>
                <p className="manager-product-row__slug">{ingredient.code} · {ingredient.unitCode}</p>
              </div>
              <dl>
                <div><dt>Trạng thái</dt><dd>{ingredient.active ? "Đang hoạt động" : "Tạm tắt"}</dd></div>
                <div><dt>Phiên bản</dt><dd>{ingredient.version}</dd></div>
              </dl>
              <Button variant="secondary" onClick={() => setForm(ingredient)}>Chỉnh sửa</Button>
            </article>
          ))}
        </div>
      )}
      <nav className="manager-pagination" aria-label="Phân trang nguyên liệu">
        <Button variant="quiet" disabled={page === 0} onClick={() => setParams({ page: String(page - 1) })}>Trước</Button>
        <span>Trang {page + 1} / {Math.max(query.data?.totalPages ?? 0, 1)}</span>
        <Button variant="quiet" disabled={page + 1 >= (query.data?.totalPages ?? 0) || (page + 1) * pageSize > 2147483647} onClick={() => setParams({ page: String(page + 1) })}>Sau</Button>
      </nav>
      </>}
    </div>
  );
}

export function ManagerIngredientPage() {
  const session = useSession();
  return <IngredientWorkspace key={session.identity?.id ?? "anonymous"} />;
}
