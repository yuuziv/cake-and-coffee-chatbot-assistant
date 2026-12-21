import { PixelIcon } from "../../shared/ui/PixelIcon";
import { useEffect, useRef, useState } from "react";
import type { RefObject } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { ProductConfigurator } from "../cart/ProductConfigurator";
import { ImageWithFallback } from "../../shared/ui/ImageWithFallback";
import { ButtonLink } from "../../shared/ui/Button";
import { ApiError } from "../../shared/api/http";
import { isUuid, productTypes, type ProductDetail } from "./contracts";
import { detailQuery, productQuery } from "./queries";
import { CatalogError, CatalogLoading } from "./CatalogStates";
import { PriceLabel } from "../../shared/ui/PriceLabel";
import { formatVnd } from "../../shared/lib/vnd";
import { initialFilters } from "./filters";
import "./product-detail.css";

const decor = "/images/cozy-decor/";

function ProductGallery({ product }: { product: ProductDetail }) {
  const [selectedId, setSelectedId] = useState(product.images[0]?.id);
  const index = Math.max(0, product.images.findIndex((image) => image.id === selectedId));
  const current = product.images[index];
  const count = product.images.length;
  const firstThumb = Math.max(0, Math.min(index - 1, count - 3));

  return (
    <section className="product-detail__gallery" aria-label="Ảnh sản phẩm">
      <ImageWithFallback
        key={current?.id ?? "fallback"}
        className="product-detail__main-image"
        src={current?.url ?? null}
        alt={current?.altText || product.name}
        decoding="async"
        referrerPolicy="no-referrer"
      />
      {count > 1 && (
        <div className="product-detail__thumbnails" aria-label="Chọn ảnh">
          <button type="button" className="product-detail__previous" aria-label="Ảnh trước" onClick={() => setSelectedId(product.images[(index + count - 1) % count]?.id)}>
            <PixelIcon name="arrow" />
          </button>
          {product.images.slice(firstThumb, firstThumb + 3).map((image, offset) => (
            <button type="button" key={image.id} aria-label={`Xem ảnh ${firstThumb + offset + 1}`} aria-pressed={current?.id === image.id} onClick={() => setSelectedId(image.id)}>
              <ImageWithFallback src={image.url} alt="" decoding="async" referrerPolicy="no-referrer" />
            </button>
          ))}
          <button type="button" aria-label="Ảnh sau" onClick={() => setSelectedId(product.images[(index + 1) % count]?.id)}>
            <PixelIcon name="arrow" />
          </button>
          <span className="sr-only" role="status">Ảnh {index + 1} / {count}</span>
        </div>
      )}
    </section>
  );
}

function Recommendations({ product }: { product: ProductDetail }) {
  const category = useQuery(productQuery({ ...initialFilters, categoryId: product.categoryId, size: 5 }));
  const preferred = category.data?.items.filter((item) => item.id !== product.id) ?? [];
  const fallback = useQuery({
    ...productQuery({ ...initialFilters, size: 5 }),
    enabled: !category.isPending && preferred.length < 4,
  });
  const excluded = new Set([product.id, ...preferred.map((item) => item.id)]);
  const items = [...preferred, ...(fallback.data?.items.filter((item) => !excluded.has(item.id)) ?? [])].slice(0, 4);
  if (!items.length) return null;

  return (
    <section className="product-detail__related" aria-labelledby="related-products">
      <h2 id="related-products">Có thể bạn cũng thích</h2>
      <div className="product-detail__related-grid">
        {items.map((item) => (
          <Link key={item.id} to={`/shop/${item.id}`} className="product-detail__related-card">
            <ImageWithFallback src={item.cover?.url ?? null} alt="" loading="lazy" referrerPolicy="no-referrer" />
            <span>
              <strong>{item.name}</strong>
              <small>{formatVnd(item.minimumBasePriceBeforeOptionsVnd)}</small>
            </span>
            <PixelIcon name="arrow" />
          </Link>
        ))}
      </div>
    </section>
  );
}

function Unavailable() {
  return (
    <div className="pixel-route-state container">
      <PageTitle title="Sản phẩm không khả dụng" />
      <p className="eyebrow">MỘT MÓN TẠM VẮNG</p>
      <h1 data-route-heading tabIndex={-1}>
        Món này chưa
        <br />
        <em>có trên thực đơn.</em>
      </h1>
      <p>Sản phẩm không tồn tại hoặc không còn được hiển thị.</p>
      <ButtonLink to="/shop">Trở lại thực đơn</ButtonLink>
    </div>
  );
}
function ProductContent({
  product,
  focusAfterLoad,
}: {
  product: ProductDetail;
  focusAfterLoad: RefObject<boolean>;
}) {
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (focusAfterLoad.current && document.activeElement === document.body)
      heading.current?.focus({ preventScroll: true });
  }, [focusAfterLoad]);
  const [selectedId, setSelectedId] = useState(product.variants[0]?.id);
  const variant =
    product.variants.find((v) => v.id === selectedId) ?? product.variants[0];
  const sizes = product.variants.every(({ name }) =>
    /^(ly|cỡ|size|đường kính)\s/i.test(name.trim()),
  );
  return (
    <div className="product-detail container">
      <PageTitle title={product.name} />
      <nav className="breadcrumbs" aria-label="Đường dẫn">
        <Link to="/shop">Thực đơn</Link>
        <span aria-hidden="true">›</span>
        <Link to={`/shop?categoryId=${product.categoryId}`}>{product.categoryName}</Link>
        <span aria-hidden="true">›</span>
        <span aria-current="page">{product.name}</span>
      </nav>
      <div className="product-detail__panel">
        {["top-left", "top-right", "bottom-left", "bottom-right"].map((corner) => (
          <img key={corner} className={`product-detail__floral product-detail__floral--${corner}`} src={`${decor}floral-${corner}.webp`} alt="" decoding="async" />
        ))}
        <img className="product-detail__ribbon" src={`${decor}ribbon.webp`} alt="" decoding="async" />
        <ProductGallery product={product} />
        <div className="product-detail__copy">
          <p className="eyebrow"><PixelIcon name="cup" /> {productTypes[product.type]}</p>
          <h1 ref={heading} data-route-heading tabIndex={-1}>{product.name}</h1>
          {variant && <PriceLabel basePriceVnd={variant.priceVnd} compact />}
          <p className="product-detail__description">{product.description || "Sản phẩm hiện chưa có mô tả bổ sung."}</p>
          {variant && (
            <fieldset className="product-detail__variants">
              <legend>{sizes ? "Kích thước" : "Chọn loại"}</legend>
              {product.variants.map((v) => (
                <label key={v.id}>
                  <input type="radio" name="variant" value={v.id} checked={variant?.id === v.id} onChange={() => setSelectedId(v.id)} />
                  {v.name}
                </label>
              ))}
            </fieldset>
          )}
          {product.deliveryEnabled === true ? variant && <ProductConfigurator key={variant.id} variant={variant} showBasePrice={false} /> : <p>Phục vụ tại quán</p>}
          {product.deliveryEnabled === true && <p className="product-detail__disclosure">Giỏ chưa giữ hàng hay lịch làm bánh, chưa xác nhận giao ngay hoặc thanh toán.</p>}
        </div>
        <aside className="product-detail__tip" aria-labelledby="shop-tip">
          <img src={`${decor}basket-cat.webp`} alt="" decoding="async" />
          <h2 id="shop-tip">Mẹo nhỏ từ quán</h2>
          <p>{product.deliveryEnabled === true ? "Bạn có thể xem lại số lượng và tùy chọn của món trong giỏ hàng." : "Chọn loại hoặc kích thước để xem giá phục vụ tại quán."}</p>
        </aside>
      </div>
      <Recommendations product={product} />
    </div>
  );
}
export function ProductDetailPage() {
  const { productId = "" } = useParams();
  const loadingFocused = useRef(false);
  const query = useQuery(detailQuery(productId));
  if (
    !isUuid(productId) ||
    (query.error instanceof ApiError && query.error.status === 404)
  )
    return <Unavailable />;
  if (query.isPending)
    return (
      <div className="container detail-page">
        <PageTitle title="Đang tải sản phẩm" />
        <h1
          className="pending-title"
          data-route-heading
          tabIndex={-1}
          onFocus={() => {
            loadingFocused.current = true;
          }}
          onBlur={() => {
            loadingFocused.current = false;
          }}
        >
          Một chút chờ đợi…
        </h1>
        <CatalogLoading />
      </div>
    );
  if (query.isError)
    return (
      <div className="container detail-page">
        <PageTitle title="Chưa thể tải sản phẩm" />
        <h1 data-route-heading tabIndex={-1}>
          Chưa thể xem món này
        </h1>
        <CatalogError
          error={query.error}
          retry={() => {
            void query.refetch();
          }}
        />
      </div>
    );
  return (
    <ProductContent
      key={query.data.id}
      product={query.data}
      focusAfterLoad={loadingFocused}
    />
  );
}
