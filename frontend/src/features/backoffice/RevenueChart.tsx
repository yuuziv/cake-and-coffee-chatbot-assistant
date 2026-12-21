import { str, type Row } from "./api";
import { Empty } from "./ui";

const currency = new Intl.NumberFormat("vi-VN");
const left = 18;
const right = 572;
const baseline = 142;
const height = 128;

export function RevenueChart({ daily }: { daily: Row[] }) {
  const amounts = daily.map(day => BigInt(str(day.collected_vnd)));
  const max = amounts.reduce((highest, amount) => amount > highest ? amount : highest, 0n);
  if (max === 0n) return <Empty>Chưa có doanh thu thực thu trong kỳ.</Empty>;
  const step = (right - left) / daily.length;
  const labelEvery = Math.ceil(daily.length / 6);

  return (
    <figure className="bo-revenue">
      <figcaption>Doanh thu thực thu (VND)</figcaption>
      <div className="bo-revenue-plot">
        <div className="bo-revenue-scale" aria-hidden="true">
          {[max, max / 2n, 0n].map((value, index) => <span key={index}>{currency.format(value)}</span>)}
        </div>
        <svg viewBox="0 0 590 170" role="img" aria-label="Doanh thu thực thu theo ngày. Giá trị chính xác có trong bảng bên dưới.">
          {[baseline - height, baseline - height / 2, baseline].map(y =>
            <line key={y} x1={left} x2={right} y1={y} y2={y} stroke="#cfb899" />)}
          {daily.map((day, index) => {
            const date = str(day.report_day);
            const amount = amounts[index]!;
            const bar = Number(amount * BigInt(height * 100) / max) / 100;
            const x = left + (index + 0.5) * step;
            const width = Math.min(32, step * 0.7);
            return <g key={date}>
              <rect x={x - width / 2} y={baseline - bar} width={width} height={bar} rx={2} fill="#b34e3e">
                <title>{date} · {currency.format(amount)} VND</title>
              </rect>
              {index % labelEvery === 0 && <text x={x} y={161} textAnchor="middle" fontSize={17} fill="#22394d">
                {date.slice(8)}/{date.slice(5, 7)}
              </text>}
            </g>;
          })}
        </svg>
      </div>
    </figure>
  );
}
