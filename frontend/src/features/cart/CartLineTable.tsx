import { useQueries, useQuery } from "@tanstack/react-query";
import { detailQuery, productQuery } from "../catalog/queries";
import { initialFilters } from "../catalog/filters";
import type { ReactNode } from "react";
import type { CartLine } from "./contracts";
import { ImageWithFallback } from "../../shared/ui/ImageWithFallback";
import { formatVnd } from "../../shared/lib/vnd";

function CartLinePhoto({ line }: { line: CartLine }) {
  const direct = useQuery(detailQuery(line.productId ?? ""));
  const name = (line.currentPricing ?? line.lastValidatedPricing).productName.trim();
  const legacy = useQuery({
    ...productQuery({ ...initialFilters, q: name.slice(0, 120) }),
    enabled: !line.productId && !!line.currentPricing && name.length > 0,
  });
  // A name narrows the legacy search. Only a matching catalog variant proves identity.
  const candidates = line.productId ? [] : legacy.data?.items.filter((item) =>
    item.name.toLocaleLowerCase("vi") === name.toLocaleLowerCase("vi"),
  ) ?? [];
  const details = useQueries({ queries: candidates.map((item) => detailQuery(item.id)) });
  const variantId = line.variantId.toLowerCase();
  const product = [direct.data, ...details.map((detail) => detail.data)].find((detail) =>
    detail?.variants.some((variant) => variant.id.toLowerCase() === variantId),
  );
  const image = product?.images.find((image) => image.primaryImage && image.url) ??
    product?.images.find((image) => image.url);
  const cover = candidates.find((item) => item.id === product?.id)?.cover;
  return <ImageWithFallback src={image?.url ?? cover?.url ?? null} alt="" className="shopping-line-photo" loading="lazy" decoding="async" referrerPolicy="no-referrer" />;
}

export function CartLineTable({ lines, label, quantity, remove, showPrices = true }: {
  lines: CartLine[]; label: string; showPrices?: boolean;
  quantity?: (line: CartLine) => ReactNode;
  remove?: (line: CartLine) => ReactNode;
}) {
  return (
    <table className="shopping-lines" aria-label={label} role="table">
      <thead role="rowgroup"><tr role="row">
        {["Món", "Đơn giá", "Số lượng", "Thành tiền", ...(remove ? ["Xóa"] : [])].map((column) =>
          <th key={column} scope="col" role="columnheader">{column}</th>)}
      </tr></thead>
      <tbody role="rowgroup">
        {lines.map((line) => {
          const saved = line.lastValidatedPricing;
          const current = line.currentPricing;
          const price = showPrices ? current : null;
          return (
            <tr key={line.lineId} role="row">
              <td className="shopping-line-product" role="cell">
                <div className="shopping-line-detail">
                  <CartLinePhoto line={line} />
                  <div>
                    <h3>{current?.productName ?? saved.productName}</h3>
                    <p className="shopping-variant">{current?.variantName ?? saved.variantName}</p>
                    {line.selection.choices.length > 0 && <p className="shopping-note">{line.selection.choices.reduce((total, choice) => total + choice.quantity, 0)} lựa chọn đã lưu</p>}
                    {line.selection.texts.map(({ groupId, text }) => <p key={groupId} className="shopping-note">Nội dung: {text}</p>)}
                    {price && price.unitPriceVnd !== saved.unitPriceVnd && <p className="shopping-note">Đơn giá đã thay đổi.</p>}
                  </div>
                </div>
              </td>
              <td role="cell"><span className="shopping-mobile-label">Đơn giá</span>{price ? formatVnd(price.unitPriceVnd) : <span className="field-error">Chưa có giá hiện tại.</span>}</td>
              <td role="cell"><span className="shopping-mobile-label">Số lượng</span>{quantity ? quantity(line) : line.quantity}</td>
              <td role="cell"><span className="shopping-mobile-label">Thành tiền</span>{price ? <strong>{formatVnd(price.lineTotalVnd)}</strong> : "—"}</td>
              {remove && <td className="shopping-line-delete" role="cell">{remove(line)}</td>}
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
