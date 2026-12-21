import { lazy, Suspense, useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { PixelCafeHero } from "../catalog/PixelCafeHero";
import { initialFilters } from "../catalog/filters";
import { productQuery, detailQuery } from "../catalog/queries";
import { CatalogError } from "../catalog/CatalogStates";
import type { ProductSummary } from "../catalog/contracts";
import { ImageWithFallback } from "../../shared/ui/ImageWithFallback";
import { PriceLabel } from "../../shared/ui/PriceLabel";
import { PixelIcon } from "../../shared/ui/PixelIcon";
import { useCart } from "../cart/cartContext";
import { configurationErrors } from "../cart/configuration";
import { CartFeedback } from "../cart/CartFeedback";

function FeaturedCard({ product }: { product: ProductSummary }) {
  const detail = useQuery(detailQuery(product.id));
  const { state, coordinator } = useCart();
  const navigate = useNavigate();
  const [added, setAdded] = useState(false);
  const variant = detail.data?.variants.length === 1 ? detail.data.variants[0] : undefined;
  const quick = variant && Object.keys(configurationErrors(variant, { quantity: 1, choices: [], texts: [] })).length === 0;
  const full = (state.cart?.lines.reduce((sum, line) => sum + line.quantity, 0) ?? 0) >= 50;
  return <article className="home-product vintage-frame">
    <Link className="home-product__photo" to={`/shop/${product.id}`}><ImageWithFallback src={product.cover?.url ?? null} alt={product.cover?.altText ?? product.name} width="150" height="150" loading="lazy" decoding="async" referrerPolicy="no-referrer" /></Link>
    <h3><Link to={`/shop/${product.id}`}>{product.name}</Link></h3>
    <p className="home-product__description">{detail.data?.description || product.categoryName}</p>
    <PriceLabel basePriceVnd={product.minimumBasePriceBeforeOptionsVnd} compact />
    <button className="home-add" aria-label={quick ? `Thêm ${product.name} vào giỏ` : `Chọn tùy chọn cho ${product.name}`} disabled={detail.isPending || (quick && (state.busy || state.uncertain || !state.cart || full))} onClick={() => {
      setAdded(false);
      if (!quick || !variant) { void navigate(`/shop/${product.id}`); return; }
      if (!state.cart || state.busy || state.uncertain || full) return;
      void coordinator.mutate({ path: "/cart/items", method: "POST", body: { variantId: variant.id, quantity: 1, choices: [], texts: [], expectedVersion: state.cart.version } }).then(setAdded);
    }}><PixelIcon name="cart" /></button>
    {added && <p className="home-added" role="status">Đã thêm vào giỏ.</p>}
  </article>;
}
function Featured() {
  const query = useQuery(productQuery({ ...initialFilters, size: 3 }));
  useEffect(() => {
    if (query.isPending) return;
    window.dispatchEvent(new Event("cafe-loading-ready"));
  }, [query.isPending]);
  return <section className="home-featured" aria-labelledby="featured-title">
    <div className="home-featured__products">
      <div className="home-section-heading"><img src="/images/homepage/leaf.svg" alt="" width="31" height="31" /><h2 id="featured-title">Món nổi bật</h2><span className="home-rule" aria-hidden="true" /></div>
      {query.isPending ? <div className="home-products" role="status" aria-label="Đang tải món nổi bật">{[0,1,2].map(i => <div className="home-product home-skeleton vintage-frame" key={i}><span /><span /><span /></div>)}</div> : query.isError ? <CatalogError error={query.error} retry={() => { void query.refetch(); }} /> : query.data.items.length ? <div className="home-products">{query.data.items.map(product => <FeaturedCard key={product.id} product={product} />)}</div> : <div className="home-empty" role="status"><h3>Chưa có món nổi bật</h3><Link to="/shop">Xem thực đơn</Link></div>}
      <CartFeedback />
    </div>
  </section>;
}
const NewsFeatured = lazy(() => import("../news/NewsPages").then(module => ({ default: module.NewsFeatured })));
export function HomePage() {
  return <div className="homepage"><PageTitle title="Một góc nhỏ thân quen" /><PixelCafeHero homepage /><Featured /><Suspense fallback={null}><NewsFeatured /></Suspense></div>;
}
