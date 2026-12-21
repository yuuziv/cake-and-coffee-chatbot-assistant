import { formatVnd } from "../lib/vnd";

export function PriceLabel({ basePriceVnd, compact = false }: { basePriceVnd: string; compact?: boolean }) {
  return (
    <div className="price">
      <span className="price__label">Giá gốc trước tùy chọn</span>
      <span className="price__amount">{formatVnd(basePriceVnd)}</span>
      {!compact && <span className="price__note">
        Tùy chọn bắt buộc và phụ phí có thể làm thay đổi giá.
      </span>}
    </div>
  );
}
