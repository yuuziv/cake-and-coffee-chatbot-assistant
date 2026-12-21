import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useSearchParams } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { ApiError, errorMessage, requestJson } from "../../shared/api/http";
import { csrf, sessionKey } from "../../shared/session/api";
import { useSession } from "../../shared/session/sessionContext";
import { Button } from "../../shared/ui/Button";
import { EmptyState, ErrorState, Skeleton } from "../../shared/ui/States";
import { managerCategoryPageQuery } from "./queries";
import { parseManagerCategoryPage, type ManagerCategory } from "./contracts";

const pageSize = 20;

function readPage(value: string | null) {
  const page = Number(value ?? "0");
  return Number.isSafeInteger(page) && page >= 0 && page * 20 <= 2147483647 ? page : 0;
}

function mutationMessage(error: unknown, action: "tạo" | "lưu") {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn không còn quyền quản lý danh mục.";
    if (error.status === 409) return "Danh mục đã tồn tại hoặc dữ liệu đã thay đổi.";
    if (error.kind === "timeout" || error.kind === "network" ||
        error.kind === "invalid-json" || error.kind === "invalid-data" || (error.status ?? 0) >= 500) {
      return `Không xác định được kết quả ${action}. Hãy tải lại dữ liệu để đối chiếu trạng thái máy chủ.`;
    }
  }
  return errorMessage(error);
}

function CategoryRow({ category }: { category: ManagerCategory }) {
  return (
    <article className="manager-category-row">
      <div>
        <h3>{category.name}</h3>
        <p className="manager-product-row__slug">{category.slug}</p>
      </div>
      <dl>
        <div>
          <dt>Trạng thái</dt>
          <dd>
            <span className={`manager-status manager-status--${category.active ? "active" : "inactive"}`}>
              {category.active ? "Đang hoạt động" : "Tạm tắt"}
            </span>
          </dd>
        </div>
        <div>
          <dt>Phiên bản</dt>
          <dd>{category.version}</dd>
        </div>
      </dl>
    </article>
  );
}

function parseCategoryResponse(value: unknown) {
  const page = parseManagerCategoryPage({
    items: [value],
    page: 0,
    size: 1,
    totalElements: 1,
    totalPages: 1,
  });
  const category = page.items[0];
  if (!category) throw new ApiError("invalid-data");
  return category;
}

function hasManagerPermission(session: ReturnType<typeof useSession>) {
  return (
    !!session.identity &&
    session.identity.status === "ACTIVE" &&
    session.identity.permissions.includes("CATALOG_MANAGE")
  );
}

function ManagerCategoryEditForm({
  category,
  onSaved,
  onCancel,
}: {
  category: ManagerCategory;
  onSaved: (category: ManagerCategory) => void;
  onCancel: () => void;
}) {
  const session = useSession();
  const client = useQueryClient();
  const submitting = useRef(false);
  const [name, setName] = useState(category.name);
  const [slug, setSlug] = useState(category.slug);
  const [active, setActive] = useState(category.active);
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

  function changeActive(next: boolean) {
    if (category.active && !next && !window.confirm("Ngừng sử dụng danh mục này? Sản phẩm thuộc danh mục sẽ không bị xóa.")) {
      return;
    }
    setActive(next);
    setError(null);
  }

  async function submit() {
    if (submitting.current) return;
    const trimmedName = name.trim();
    const trimmedSlug = slug.trim();
    const trimmedReason = reason.trim();
    if (!trimmedName || trimmedName.length > 120) {
      setError("Tên danh mục phải có từ 1 đến 120 ký tự.");
      return;
    }
    if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(trimmedSlug) || trimmedSlug.length > 160) {
      setError("Slug chỉ dùng chữ thường, số và dấu gạch nối.");
      return;
    }
    if (trimmedReason.length > 500) {
      setError("Ghi chú chỉnh sửa tối đa 500 ký tự.");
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
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session))
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      if (session.boundary.epoch !== editEpoch) {
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      }
      const token = await csrf(signal);
      if (session.boundary.epoch !== editEpoch || !hasManagerPermission(session)) {
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      }
      const saved = await requestJson(
        `/staff/catalog/categories/${encodeURIComponent(category.id)}`,
        parseCategoryResponse,
        signal,
        {
          method: "PUT",
          csrf: token,
          body: {
            name: trimmedName,
            slug: trimmedSlug,
            active,
            version: category.version,
            reason: trimmedReason,
          },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "categories"] });
      onSaved(saved);
    } catch (failure) {
      if (failure instanceof ApiError && (failure.kind === "timeout" || failure.kind === "network")) {
        await client.refetchQueries({ queryKey: ["manager", "catalog", "categories"] });
      }
      setError(mutationMessage(failure, "lưu"));
      if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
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
      className="manager-category-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        void submit();
      }}
    >
      <h3>Chỉnh sửa danh mục</h3>
      <label>
        Tên danh mục
        <input value={name} maxLength={120} onChange={(event) => { setError(null); setName(event.target.value); }} />
      </label>
      <label>
        Slug
        <input value={slug} maxLength={160} onChange={(event) => { setError(null); setSlug(event.target.value); }} />
      </label>
      <label className="manager-category-form__checkbox">
        <input type="checkbox" checked={active} onChange={(event) => changeActive(event.target.checked)} />
        {active ? "Đang hoạt động" : "Tạm tắt"}
      </label>
      <label>
        Lý do chỉnh sửa
        <textarea value={reason} maxLength={500} onChange={(event) => { setError(null); setReason(event.target.value); }} />
      </label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>{busy ? "Đang lưu…" : "Lưu thay đổi"}</Button>
        <Button type="button" variant="quiet" onClick={onCancel} disabled={busy}>Hủy</Button>
      </div>
    </form>
  );
}

function ManagerCategoryCreateForm({
  onCreated,
  onCancel,
}: {
  onCreated: (category: ManagerCategory) => void;
  onCancel: () => void;
}) {
  const session = useSession();
  const client = useQueryClient();
  const submitting = useRef(false);
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [active, setActive] = useState(true);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [editEpoch] = useState(session.boundary.epoch);

  async function submit() {
    if (submitting.current) return;
    const trimmedName = name.trim();
    const trimmedSlug = slug.trim();
    const trimmedReason = reason.trim();
    if (!trimmedName || trimmedName.length > 120) {
      setError("Tên danh mục phải có từ 1 đến 120 ký tự.");
      return;
    }
    if (
      !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(trimmedSlug) ||
      trimmedSlug.length > 160
    ) {
      setError("Slug chỉ dùng chữ thường, số và dấu gạch nối.");
      return;
    }
    if (trimmedReason.length > 500) {
      setError("Ghi chú tạo tối đa 500 ký tự.");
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
      const created = await requestJson(
        "/staff/catalog/categories",
        parseCategoryResponse,
        signal,
        {
          method: "POST",
          expectedStatus: 201,
          csrf: token,
          body: {
            name: trimmedName,
            slug: trimmedSlug,
            active,
            reason: trimmedReason,
          },
        },
      );
      if (session.boundary.epoch !== editEpoch)
        throw new ApiError("http", 401, "AUTHENTICATION_REQUIRED");
      await client.invalidateQueries({ queryKey: ["manager", "catalog", "categories"] });
      onCreated(created);
    } catch (failure) {
      if (failure instanceof ApiError && (failure.kind === "timeout" || failure.kind === "network")) {
        await client.refetchQueries({ queryKey: ["manager", "catalog", "categories"] });
      }
      setError(mutationMessage(failure, "tạo"));
      if (failure instanceof ApiError && (failure.status === 401 || failure.status === 403)) {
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
      className="manager-category-form"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        void submit();
      }}
    >
      <h3>Tạo danh mục</h3>
      <label>
        Tên danh mục
        <input value={name} maxLength={120} onChange={(event) => { setError(null); setName(event.target.value); }} />
      </label>
      <label>
        Slug
        <input value={slug} maxLength={160} onChange={(event) => { setError(null); setSlug(event.target.value); }} />
      </label>
      <label className="manager-category-form__checkbox">
        <input type="checkbox" checked={active} onChange={(event) => { setError(null); setActive(event.target.checked); }} />
        Đang hoạt động
      </label>
      <label>
        Lý do tạo
        <textarea value={reason} maxLength={500} onChange={(event) => { setError(null); setReason(event.target.value); }} />
      </label>
      {error && <p role="alert">{error}</p>}
      <div className="manager-edit-actions">
        <Button type="submit" busy={busy}>
          {busy ? "Đang tạo…" : "Lưu danh mục"}
        </Button>
        <Button type="button" variant="quiet" onClick={onCancel} disabled={busy}>
          Hủy
        </Button>
      </div>
    </form>
  );
}

export function ManagerCategoryPage() {
  const [params, setParams] = useSearchParams();
  const page = readPage(params.get("page"));
  const query = useQuery(managerCategoryPageQuery(page, pageSize));
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<ManagerCategory | null>(null);
  const [success, setSuccess] = useState("");

  return (
    <div className="manager-products">
      <PageTitle title="Danh mục · Quản lý" />
      <header className="manager-products__header">
        <div>
          <p className="manager-shell__eyebrow">Catalog</p>
          <h2>Danh sách danh mục</h2>

        </div>
        <Button onClick={() => { setSuccess(""); setEditing(null); setCreating(true); }}>
          Tạo danh mục
        </Button>
      </header>
      {creating && (
        <ManagerCategoryCreateForm
          onCancel={() => setCreating(false)}
          onCreated={(category) => {
            setCreating(false);
            setSuccess(`Đã tạo danh mục “${category.name}”.`);
          }}
        />
      )}
      {editing && (
        <ManagerCategoryEditForm
          key={editing.id}
          category={editing}
          onCancel={() => setEditing(null)}
          onSaved={(category) => {
            setEditing(null);
            setSuccess(`Đã lưu danh mục “${category.name}”.`);
          }}
        />
      )}
      {success && <p role="status">{success}</p>}
      {query.isPending ? (
        <Skeleton label="Đang tải danh mục quản lý" />
      ) : query.isError ? (
        <ErrorState onRetry={() => void query.refetch()}>
          {errorMessage(query.error)}
        </ErrorState>
      ) : query.data.items.length === 0 ? (
        <EmptyState title="Chưa có danh mục">
          Catalog chưa trả về danh mục nào trong trang này.
        </EmptyState>
      ) : (
        <>
          <p className="manager-products__count" role="status">
            {query.data.totalElements.toLocaleString("vi-VN")} danh mục · Trang{" "}
            {query.data.page + 1}
            {query.data.totalPages > 0 ? ` / ${query.data.totalPages}` : ""}
          </p>
          <div className="manager-category-list" aria-busy={query.isFetching}>
            {query.data.items.map((category) => (
              <div key={category.id}>
                <CategoryRow category={category} />
                <Button
                  variant="quiet"
                  onClick={() => { setCreating(false); setSuccess(""); setEditing(category); }}
                >
                  Chỉnh sửa
                </Button>
              </div>
            ))}
          </div>
          <nav className="manager-pagination" aria-label="Phân trang danh mục">
            <Button
              variant="quiet"
              disabled={page === 0}
              onClick={() => setParams(page > 0 ? { page: String(page - 1) } : {})}
            >
              ← Trang trước
            </Button>
            <span aria-current="page">{page + 1}</span>
            <Button
              variant="quiet"
              disabled={page + 1 >= query.data.totalPages || (page + 1) * pageSize > 2147483647}
              onClick={() => setParams({ page: String(page + 1) })}
            >
              Trang sau →
            </Button>
          </nav>
        </>
      )}
    </div>
  );
}
