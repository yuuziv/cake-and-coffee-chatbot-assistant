import { PixelIcon } from "../../shared/ui/PixelIcon";
import { Link } from "react-router";
import { ImageWithFallback } from "../../shared/ui/ImageWithFallback";
import { PriceLabel } from "../../shared/ui/PriceLabel";
import { productTypes, type ProductSummary, type ProductType } from "./contracts";

// Contractual broad type only: these are labelled decorative examples, never
// inferred product photographs or a mapping based on business names/slugs.
const fallbackByType: Record<ProductType, { src: string; width: number; height: number }> = {
  MADE_TO_ORDER_DRINK: { src: "/images/menu-pixel/item-cafe-latte.webp", width: 155, height: 123 },
  FINISHED_STOCK_CAKE: { src: "/images/menu-pixel/item-strawberry-slice.webp", width: 163, height: 126 },
  SCHEDULED_CUSTOM_CAKE: { src: "/images/menu-pixel/item-celebration-cake.webp", width: 179, height: 186 },
};

export function ProductCard({ product }: { product: ProductSummary }) {
  return (
    <article className="product-card">
      <Link className="product-card__image-link" to={`/shop/${product.id}`}>
        <ImageWithFallback
          illustration={fallbackByType[product.type]}
          src={product.cover?.url ?? null}
          alt={product.cover?.altText ?? product.name}
          loading="lazy"
          decoding="async"
          referrerPolicy="no-referrer"
        />
      </Link>
      <p className="product-card__category">
        {product.categoryName}{product.deliveryEnabled && " · Hỗ trợ giao hàng"}
      </p>
      <h3>
        <Link to={`/shop/${product.id}`}>{product.name}</Link>
      </h3>
      <p className="product-card__type">{productTypes[product.type]}</p>
      <div className="product-card__price">
        <img src="/images/menu-pixel/price-sprig.svg" alt="" width="24" height="24" loading="lazy" aria-hidden="true" />
        <PriceLabel basePriceVnd={product.minimumBasePriceBeforeOptionsVnd} compact />
        <img src="/images/menu-pixel/price-sprig.svg" alt="" width="24" height="24" loading="lazy" aria-hidden="true" />
      </div>
      <Link className="pixel-product-link" to={`/shop/${product.id}`}>Xem món <PixelIcon name="arrow" /></Link>
    </article>
  );
}
export function ProductGrid({ products }: { products: ProductSummary[] }) {
  return (
    <div className="product-grid">
      {products.map((product) => (
        <ProductCard key={product.id} product={product} />
      ))}
    </div>
  );
}
