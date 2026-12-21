import type { Variant } from "../catalog/contracts";
import type { Configuration } from "./contracts";

// Java Character.isWhitespace/strip excludes NBSP, figure space and narrow NBSP.
function javaWhitespace(char: string) {
  const c = char.codePointAt(0)!;
  return (
    (c >= 9 && c <= 13) ||
    (c >= 28 && c <= 32) ||
    c === 0x1680 ||
    (c >= 0x2000 && c <= 0x2006) ||
    (c >= 0x2008 && c <= 0x200a) ||
    c === 0x2028 ||
    c === 0x2029 ||
    c === 0x205f ||
    c === 0x3000
  );
}
export function stripJava(text: string) {
  const chars = [...text];
  let start = 0,
    end = chars.length;
  while (start < end && javaWhitespace(chars[start]!)) start++;
  while (end > start && javaWhitespace(chars[end - 1]!)) end--;
  return chars.slice(start, end).join("");
}
export function configurationErrors(variant: Variant, config: Configuration) {
  const errors: Record<string, string> = {};
  if (
    !Number.isInteger(config.quantity) ||
    config.quantity < 1 ||
    config.quantity > 10
  )
    errors.quantity = "Chọn từ 1 đến 10 sản phẩm.";
  for (const group of variant.groups) {
    if (group.mode === "TEXT") {
      const text = stripJava(
        config.texts.find((t) => t.groupId === group.id)?.text ?? "",
      );
      if (
        (group.minSelections > 0 && !text) ||
        [...text].length > (group.maxTextLength ?? 0) ||
        [...text].some(
          (c) =>
            c.codePointAt(0)! <= 31 ||
            (c.codePointAt(0)! >= 127 && c.codePointAt(0)! <= 159),
        )
      )
        errors[group.id] =
          `Nội dung ${group.minSelections ? "bắt buộc, " : ""}tối đa ${group.maxTextLength} ký tự, không xuống dòng hoặc chứa ký tự điều khiển.`;
    } else {
      const selections = config.choices.filter((c) =>
        group.values.some((v) => v.id === c.valueId),
      );
      const count = selections.reduce((sum, c) => sum + c.quantity, 0);
      if (
        count < group.minSelections ||
        count > group.maxSelections ||
        selections.some(
          (c) =>
            !Number.isInteger(c.quantity) ||
            c.quantity < 1 ||
            c.quantity >
              (group.values.find((v) => v.id === c.valueId)?.maxQuantity ?? 0),
        )
      )
        errors[group.id] =
          `Chọn từ ${group.minSelections} đến ${group.maxSelections} đơn vị, trong giới hạn mỗi tùy chọn.`;
    }
  }
  if (
    variant.exclusions.some(
      (p) =>
        config.choices.some((c) => c.valueId === p.firstValueId) &&
        config.choices.some((c) => c.valueId === p.secondValueId),
    )
  )
    errors.exclusions = "Các tùy chọn đã chọn không thể kết hợp cùng nhau.";
  return errors;
}
