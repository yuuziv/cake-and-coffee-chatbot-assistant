import { ApiError, requestJson } from "../../shared/api/http";
export type RecoveryAction = "email-verification/request" | "email-verification/confirm" | "password-reset/request" | "password-reset/confirm";
export function parseRecoveryAccepted(input: unknown) {
  if (!input || typeof input !== "object" || Array.isArray(input) || Object.keys(input).length !== 1 || !("code" in input) || input.code !== "REQUEST_ACCEPTED") throw new ApiError("invalid-data");
  return null;
}
export const acceptedMessage = "Yêu cầu đã được tiếp nhận. Nếu tài khoản đủ điều kiện, hệ thống sẽ xử lý qua email. Phản hồi này không xác nhận email đã được gửi hay địa chỉ có tài khoản.";
export function postRecovery(action: RecoveryAction, body: object, csrf: string, signal: AbortSignal) {
  const confirm = action.endsWith("/confirm");
  return requestJson(`/auth/${action}`, confirm ? () => null : parseRecoveryAccepted, signal, { method: "POST", body, csrf, expectedStatus: confirm ? 204 : 202 });
}
export function recoveryFailure(error: unknown, dispatched: boolean, confirm: boolean) {
  if (!(error instanceof ApiError) || error.kind !== "http" || (error.status ?? 0) >= 500 && error.status !== 503) {
    return dispatched
      ? confirm ? "Chưa xác định được kết quả xác nhận. Liên kết có thể đã được sử dụng; không gửi lại thao tác này. Hãy thử đăng nhập hoặc yêu cầu liên kết mới." : "Chưa xác định được yêu cầu đã được tiếp nhận hay chưa. Không tự gửi lại; hãy chờ và kiểm tra email trước khi yêu cầu mới."
      : "Chưa thể kết nối để chuẩn bị yêu cầu. Vui lòng thử lại sau.";
  }
  switch (error.status) {
    case 413: return "Dữ liệu vượt giới hạn kỹ thuật: mật khẩu tối đa 4096 byte UTF-8, JSON tối đa 64 KiB. Liên kết chưa được xác nhận; hãy kiểm tra dữ liệu trước khi thử lại.";
    case 400: return confirm ? "Dữ liệu hoặc liên kết không hợp lệ, đã hết hạn hoặc đã được sử dụng. Vui lòng yêu cầu liên kết mới." : "Dữ liệu chưa hợp lệ. Vui lòng kiểm tra email.";
    case 401: case 403: return "Phiên hoặc mã bảo vệ chưa hợp lệ. Vui lòng tải lại trang và yêu cầu liên kết mới nếu cần.";
    case 409: return confirm ? "Dữ liệu đang xung đột. Chưa xác nhận được thao tác; không gửi lại liên kết này. Vui lòng yêu cầu liên kết mới." : "Chưa thể hoàn tất do dữ liệu xung đột. Vui lòng thử lại sau.";
    case 429: return "Có quá nhiều yêu cầu. Vui lòng chờ trước khi thử lại; hệ thống không tự gửi lại.";
    case 503: return confirm ? "Dịch vụ tạm thời chưa sẵn sàng. Vui lòng thử lại sau với liên kết mới." : "Dịch vụ email tạm thời chưa sẵn sàng. Vui lòng thử lại sau; chưa thể xác nhận gửi email.";
    default: return "Chưa thể hoàn tất yêu cầu. Vui lòng thử lại sau.";
  }
}
