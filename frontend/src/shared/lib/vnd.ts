const maximumVnd = 9223372036854775807n;
const formatter = new Intl.NumberFormat("vi-VN", {
  style: "currency",
  currency: "VND",
  maximumFractionDigits: 0,
});

/** Display only; authoritative prices and calculations stay on the backend. */
export function formatVnd(value: string): string {
  if (
    typeof value !== "string" ||
    !/^(0|[1-9][0-9]{0,18})$/.test(value) ||
    BigInt(value) > maximumVnd
  ) {
    throw new RangeError("Invalid VND digit string");
  }
  return formatter.format(BigInt(value));
}
