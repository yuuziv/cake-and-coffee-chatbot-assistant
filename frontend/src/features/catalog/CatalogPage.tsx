import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { PageTitle } from "../../app/PageTitle";
import { Button, ButtonLink } from "../../shared/ui/Button";
import { TextField } from "../../shared/ui/TextField";
import { EmptyState } from "../../shared/ui/States";
import {
  initialFilters,
  parseFilters,
  priceSortLabels,
  validPriceRange,
  filterParams,
  shopUrl,
  type Filters,
} from "./filters";
import { productQuery, useCategories } from "./queries";
import { ProductGrid } from "./ProductCard";
import { CatalogLoading, CatalogError } from "./CatalogStates";
import { MenuIntroduction } from "./MenuIntroduction";

const priceCeilingQuery = productQuery({ ...initialFilters, size: 1, sort: "priceDesc" });
const priceFormatter = new Intl.NumberFormat("vi-VN", { style: "currency", currency: "VND" });

function hasFilters(filters: Filters) {
  return Boolean(filters.q || filters.categoryId || filters.deliveryOnly || filters.minPriceVnd || filters.maxPriceVnd);
}

function PriceRangeFilters({
  min, max, apply,
}: {
  min: string;
  max: string;
  apply: (min: string, max: string) => void;
}) {
  const highest = useQuery(priceCeilingQuery).data?.items[0]?.minimumBasePriceBeforeOptionsVnd;
  const ceiling = Math.min(Number(highest ?? "300000"), Number.MAX_SAFE_INTEGER);
  const [draftMin, setDraftMin] = useState(min);
  const [draftMax, setDraftMax] = useState(max);
  const [error, setError] = useState(false);

  const sliderValue = (price: string, fallback: number) =>
    price && validPriceRange(price, "") ? Math.min(Number(price), ceiling) : fallback;
  const sliderMin = sliderValue(draftMin, 0);
  const sliderMax = sliderValue(draftMax, ceiling);

  return (
    <form
      className="menu-custom-price"
      aria-label="Khoảng giá"
      onSubmit={(event) => {
        event.preventDefault();
        const nextMin = draftMin.trim();
        const nextMax = draftMax.trim();
        const valid = validPriceRange(nextMin, nextMax);
        setError(!valid);
        if (valid) apply(nextMin, nextMax);
      }}
    >
      <label className="menu-price-slider">
        <span>Kéo giá tối thiểu</span>
        <input
          type="range"
          min={0}
          max={ceiling}
          value={sliderMin}
          aria-valuetext={priceFormatter.format(sliderMin)}
          onChange={(event) => {
            setDraftMin(String(Math.min(event.target.valueAsNumber, sliderMax)));
            setError(false);
          }}
        />
      </label>
      <label className="menu-price-slider">
        <span>Kéo giá tối đa</span>
        <input
          type="range"
          min={0}
          max={ceiling}
          value={sliderMax}
          aria-valuetext={priceFormatter.format(sliderMax)}
          onChange={(event) => {
            setDraftMax(String(Math.max(event.target.valueAsNumber, sliderMin)));
            setError(false);
          }}
        />
      </label>
      <TextField name="minPriceVnd" label="Giá tối thiểu (VND)" inputMode="numeric" value={draftMin} onChange={(event) => setDraftMin(event.target.value)} />
      <TextField name="maxPriceVnd" label="Giá tối đa (VND)" inputMode="numeric" value={draftMax} onChange={(event) => setDraftMax(event.target.value)} />
      {error && <p role="alert">Nhập số nguyên VND hợp lệ, giá tối thiểu không vượt giá tối đa.</p>}
      <Button type="submit">Áp dụng</Button>
    </form>
  );
}

function CatalogFilters({
  filters,
  update,
}: {
  filters: Filters;
  update: (filters: Filters) => void;
}) {
  const categories = useCategories();
  const [priceReset, setPriceReset] = useState(0);
  const options = categories.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <form
        aria-label="Tìm và lọc sản phẩm"
        onSubmit={(event) => {
          event.preventDefault();
          const data = new FormData(event.currentTarget);
          update({
            ...filters,
            page: 0,
            q: String(data.get("q") ?? "").trim(),
          });
        }}
      >
        <div className="catalog-search" key={filters.q}>
          <img className="menu-search-icon" src="/images/menu-pixel/menu-search.svg" alt="" width="24" height="24" aria-hidden="true" />
          <TextField
            name="q"
            label="Tìm theo tên"
            placeholder="Tìm kiếm sản phẩm..."
            defaultValue={filters.q}
            maxLength={120}
            type="search"
          />
          <Button type="submit">Tìm kiếm</Button>
        </div>
      </form>
      <section className="menu-filter-section" aria-labelledby="menu-categories-heading">
        <h2 id="menu-categories-heading">Danh mục</h2>
        <div className="pixel-category-tabs" role="group" aria-labelledby="menu-categories-heading">
          <button type="button" aria-pressed={!filters.categoryId && !filters.deliveryOnly} onClick={() => update({ ...filters, page: 0, categoryId: "", deliveryOnly: false })}>
            <PixelIcon name="cup" />Tất cả các món
          </button>
          <button type="button" aria-pressed={!!filters.deliveryOnly}
            onClick={() => update({ ...filters, page: 0, categoryId: "", deliveryOnly: true })}>
            <PixelIcon name="delivery" />Đặt giao hàng
          </button>
          {options.map((category) => (
            <button
              type="button"
              key={category.id}
              aria-pressed={!filters.deliveryOnly && filters.categoryId === category.id}
              onClick={() => update({ ...filters, page: 0, categoryId: category.id, deliveryOnly: false })}
            >
              <img src="/images/menu-pixel/price-sprig.svg" alt="" width="24" height="24" />{category.name}
            </button>
          ))}
        </div>
        {categories.isPending && <p role="status">Đang tải danh mục…</p>}
        {categories.isError && (
          <CatalogError
            error={categories.error}
            retry={() => {
              void categories.refetch();
            }}
          />
        )}
        {categories.hasNextPage && (
          <Button
            variant="quiet"
            busy={categories.isFetchingNextPage}
            onClick={() => {
              void categories.fetchNextPage();
            }}
          >
            Tải thêm danh mục
          </Button>
        )}
      </section>
      <section className="menu-filter-section menu-filter-section--price" aria-labelledby="menu-filters-heading">
        <h2 id="menu-filters-heading">Khoảng giá</h2>
        <PriceRangeFilters
          key={`${priceReset}:${filters.minPriceVnd}:${filters.maxPriceVnd}`}
          min={filters.minPriceVnd}
          max={filters.maxPriceVnd}
          apply={(minPriceVnd, maxPriceVnd) => update({ ...filters, page: 0, minPriceVnd, maxPriceVnd })}
        />
        {(hasFilters(filters) || filters.sort !== "default") && (
          <Button
            variant="quiet"
            onClick={() => {
              setPriceReset((count) => count + 1);
              update({ ...initialFilters, size: filters.size });
            }}
          >
            Xóa bộ lọc
          </Button>
        )}
      </section>
    </>
  );
}

function Results({
  filters,
  update,
}: {
  filters: Filters;
  update: (filters: Filters) => void;
}) {
  const query = useQuery(productQuery(filters));
  const page = query.data;
  return (
    <div aria-busy={query.isFetching}>
      <div className="results-toolbar">
        {page && (
          <p role="status">
            {page.totalElements.toLocaleString("vi-VN")} sản phẩm{" "}
            <span className="muted">
              · Trang {page.page + 1}
              {page.totalPages > 0 ? ` / ${page.totalPages}` : ""}
            </span>
          </p>
        )}
        <div className="field results-sort">
          <label htmlFor="product-sort">Sắp xếp</label>
          <select
            id="product-sort"
            value={filters.sort}
            onChange={(event) => update({ ...filters, page: 0, sort: event.target.value as Filters["sort"] })}
          >
            {Object.entries(priceSortLabels).map(([code, label]) => (
              <option key={code} value={code}>{label}</option>
            ))}
          </select>
        </div>
        <div className="field results-page-size">
          <label htmlFor="page-size">Mỗi trang</label>
          <select
            id="page-size"
            value={filters.size}
            onChange={(event) =>
              update({ ...filters, page: 0, size: Number(event.target.value) })
            }
          >
            {Array.from(new Set([12, 24, 48, filters.size]))
              .sort((a, b) => a - b)
              .map((size) => (
                <option key={size} value={size}>
                  {size} sản phẩm
                </option>
              ))}
          </select>
        </div>
      </div>
      {query.isError ? (
        <CatalogError
          error={query.error}
          retry={() => {
            void query.refetch();
          }}
        />
      ) : page ? (
        <>
          {page.items.length ? (
            <ProductGrid products={page.items} />
          ) : (
            <div className="filtered-empty">
              <EmptyState
                title={
                  hasFilters(filters)
                    ? "Chưa tìm thấy món phù hợp"
                    : "Thực đơn đang đợi một chút"
                }
              >
                {hasFilters(filters)
                  ? "Bạn thử một tên hoặc danh mục khác nhé."
                  : "Hiện chưa có sản phẩm được hiển thị."}
              </EmptyState>
              {filters.page > 0 && (
                <ButtonLink
                  variant="secondary"
                  to={shopUrl({ ...filters, page: 0 })}
                >
                  Về trang đầu
                </ButtonLink>
              )}
            </div>
          )}
          <nav className="pagination" aria-label="Phân trang sản phẩm">
            {filters.page > 0 ? (
              <Link to={shopUrl({ ...filters, page: filters.page - 1 })} rel="prev">
                ← Trang trước
              </Link>
            ) : (
              <span aria-disabled="true">← Trang trước</span>
            )}
            <span aria-current="page">{filters.page + 1}</span>
            {filters.page + 1 < page.totalPages &&
            (filters.page + 1) * filters.size <= 2147483647 ? (
              <Link to={shopUrl({ ...filters, page: filters.page + 1 })} rel="next">
                Trang sau →
              </Link>
            ) : (
              <span aria-disabled="true">Trang sau →</span>
            )}
          </nav>
        </>
      ) : (
        <CatalogLoading />
      )}
    </div>
  );
}

export function CatalogPage() {
  const [params, setParams] = useSearchParams();
  const shopParams = new URLSearchParams(params);
  shopParams.delete("type");
  const filters = parseFilters(shopParams);
  const [filtersOpen, setFiltersOpen] = useState(false);
  return (
    <div className="pixel-catalog cozy-menu">
      <PageTitle title="Thực đơn" />
      <MenuIntroduction />
      <div className="catalog-page container" id="thuc-don">
        {filters ? (
          <div className="menu-catalog-layout">
            <div className="menu-filter-column">
              <aside className="menu-filter-sidebar" aria-label="Bộ lọc thực đơn">
                <button
                  type="button"
                  className="menu-filter-toggle"
                  aria-controls="menu-filter-panel"
                  aria-expanded={filtersOpen}
                  onClick={() => setFiltersOpen(!filtersOpen)}
                >
                  Bộ lọc sản phẩm
                </button>
                <div id="menu-filter-panel" className="menu-controls" data-open={filtersOpen}>
                  <CatalogFilters
                    filters={filters}
                    update={(next) => setParams(filterParams(next))}
                  />
                </div>
              </aside>
            </div>
            <section className="catalog-results" aria-label="Kết quả thực đơn">
              <h2 className="sr-only">Sản phẩm trên thực đơn</h2>
              <Results
                filters={filters}
                update={(next) => setParams(filterParams(next))}
              />
            </section>
          </div>
        ) : (
          <div className="invalid-filters">
            <EmptyState title="Đường dẫn bộ lọc chưa hợp lệ">
              Vui lòng chọn lại bộ lọc hoặc bắt đầu từ trang đầu.
            </EmptyState>
            <ButtonLink to="/shop">Xóa bộ lọc và xem thực đơn</ButtonLink>
          </div>
        )}
      </div>
    </div>
  );
}
