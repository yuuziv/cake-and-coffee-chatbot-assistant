/** Technical transport bound, not a strength/composition policy. Passwords are never normalized. */
const MAX_PASSWORD_BYTES = 4096;
export function validPassword(value: string) {
  return value.length > 0 && ![...value].some(c => c.length === 1 && c.charCodeAt(0) >= 0xd800 && c.charCodeAt(0) <= 0xdfff) && new TextEncoder().encode(value).length <= MAX_PASSWORD_BYTES;
}
export function passwordHint(value: string) {
  const n = [...value].length;
  return n === 0 ? "" : n < 12 ? "Gợi ý: mật khẩu ngắn dễ đoán; nên dùng cụm mật khẩu dài và riêng biệt." : n < 20 ? "Gợi ý: dùng cụm mật khẩu dài hơn để tăng độ khó đoán." : "Độ dài tốt; tránh cụm từ dễ đoán hoặc mật khẩu đã dùng nơi khác.";
}
