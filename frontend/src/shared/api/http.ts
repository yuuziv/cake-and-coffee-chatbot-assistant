type ApiFailure =
  | "http"
  | "network"
  | "timeout"
  | "invalid-json"
  | "invalid-data";

export class ApiError extends Error {
  constructor(
    public readonly kind: ApiFailure,
    public readonly status?: number,
    public readonly code?: string,
    public readonly retryAfterSeconds?: number,
  ) {
    super(kind);
    this.name = "ApiError";
  }
}

export async function getJson<T>(
  path: string,
  validate: (input: unknown) => T,
  signal: AbortSignal,
  timeoutMs = 10_000,
): Promise<T> {
  return requestJson(path, validate, signal, {}, timeoutMs);
}

const safeCodes = new Set([
  "CART_PREVIEW_PRICE_CHANGED",
  "ASSISTANT_DISABLED",
  "ASSISTANT_OUTPUT_LIMIT",
  "ASSISTANT_UNAVAILABLE", "ASSISTANT_BUSY",
  "COPILOT_STALE", "COPILOT_BUSY", "COPILOT_CANCELLED", "COPILOT_PRIVATE_INPUT", "COPILOT_TARGET_UNAVAILABLE",
  "CONTENT_AI_BUSY", "CONTENT_AI_RATE_LIMITED", "CONTENT_AI_STALE", "CONTENT_AI_CANCELLED",
  "CONTENT_AI_INVALID_PROPOSAL", "CONTENT_AI_PRIVATE_INPUT", "CONTENT_AI_PRODUCT_UNAVAILABLE",
  "ASSISTANT_TIMEOUT",

  "VNPAY_QR_MODE_CONFLICT","VNPAY_QR_PENDING","VNPAY_QR_EXPIRED","VNPAY_QR_UNAVAILABLE",
  "OWNER_OTP_INVALID","OWNER_OTP_EXPIRED","OWNER_OTP_LOCKED","OWNER_MAIL_UNAVAILABLE","OWNER_MAIL_DELIVERY_FAILED","OWNER_OPERATOR_PROVISIONING_REQUIRED","OWNER_STRONG_PASSWORD_REQUIRED","OWNER_STEP_UP_REQUIRED","OWNER_EMAIL_UNAVAILABLE","OWNER_RECOVERY_EXPIRED","OWNER_STALE_VERSION","OWNER_EMAIL_ENROLLMENT_REQUIRED","OWNER_RECOVERY_INVALID","OWNER_RECOVERY_NOT_FOUND","OWNER_RATE_LIMITED","OWNER_RESEND_COOLDOWN","OWNER_SCHEMA_UPGRADE_REQUIRED","OWNER_FORBIDDEN","OWNER_STATE_CONFLICT","OWNER_RETRY_REQUIRED","POS_QUOTE_EXPIRED","POS_QUOTE_USED","POS_RATE_LIMITED",
  "ADDRESS_REQUIRED","ADDRESS_LOCATION_REQUIRED","GOOGLE_LOCATION_REQUIRED","ADDRESS_LOCATION_STALE","DELIVERY_ROUTE_UNAVAILABLE","DELIVERY_OUT_OF_RANGE","DELIVERY_DISTANCE_UNAVAILABLE","DELIVERY_DISABLED","DELIVERY_PAYMENT_UNAVAILABLE","STORE_DELIVERY_NOT_CONFIGURED","DELIVERY_DISTANCE_RATE_LIMITED","ADDRESS_STALE","ADDRESS_LIMIT_EXCEEDED","CHECKOUT_QUOTE_STALE","CHECKOUT_QUOTE_ALREADY_USED","CHECKOUT_QUOTE_EXPIRED","CHECKOUT_QUOTE_RATE_LIMITED","DELIVERY_CONFIGURATION_UNAVAILABLE","MVP_WORK_INCOMPLETE","MVP_WORK_ALREADY_COMPLETE",
  "MVP_INVALID_REQUEST","MVP_NOT_FOUND","MVP_STALE","MVP_KEY_REUSED","MVP_CONFLICT","MVP_RETRY_REQUIRED","MVP_CONFIGURATION_UNAVAILABLE","MVP_SCOPE_MUST_BE_NORMAL","MVP_INGREDIENT_INACTIVE","MVP_UNIT_CONVERSION_UNAVAILABLE","MVP_UNIT_PRECISION","MVP_COUNT_BELOW_RESERVED","MVP_QC_SEPARATE_REVIEWER","MVP_QC_NOT_USABLE","MVP_CASH_NOT_CONFIGURED","MVP_REQUEST_EXPIRED","MVP_UNSUPPORTED_BOM","MVP_RECIPE_UNAVAILABLE","MVP_RECIPE_UNIT_DRIFT","MVP_CAPACITY_FULL","MVP_INSUFFICIENT_USABLE_STOCK","MVP_ORDER_STATE","MVP_CASH_AMOUNT_MISMATCH","TABLE_DISCOUNT_INVALID","CASH_TENDER_INVALID","MVP_ALREADY_ASSIGNED","MVP_STOCK_NOT_USABLE","MVP_PAID_OR_STARTED_MANUAL_REVIEW","MVP_CATALOG_UNAVAILABLE",
  "CATALOG_CHANGED", "STORE_CONFIGURATION_UNAVAILABLE", "IDEMPOTENCY_KEY_REUSED", "CART_ALREADY_SUBMITTED", "REQUEST_STALE", "REQUEST_RETRY_REQUIRED", "CART_EXPIRED", "CART_MERGE_REQUIRED", "P01_CART_REQUIRED",
  "OP_DELIVERY_INDETERMINATE", "OP_DELIVERY_OUT_OF_RANGE", "OP_CHECKOUT_INVALID_INPUT", "OP_CHECKOUT_FORBIDDEN", "OP_CHECKOUT_NOT_FOUND", "OP_CHECKOUT_CONFIGURATION_UNAVAILABLE", "OP_CHECKOUT_DATA_UNAVAILABLE", "OP_CHECKOUT_RETRY_REQUIRED", "OP_CHECKOUT_RATE_LIMITED", "OP_CHECKOUT_REVISION_CONFLICT", "OP_CHECKOUT_CONSENT_REQUIRED", "OP_CHECKOUT_SOURCE_CHANGED", "OP_CHECKOUT_NO_CAPACITY", "OP_CHECKOUT_SEARCH_LIMIT", "OP_CHECKOUT_IDEMPOTENCY_CONFLICT", "OP_CHECKOUT_UNSUPPORTED_PRODUCT",
  "OP_RATE_LIMITED", "OP_WORK_NOT_DUE", "OP_INVALID_SOURCE",
  "OP_FORBIDDEN", "OP_NOT_FOUND", "OP_CONFIGURATION_UNAVAILABLE", "OP_INVALID_REQUEST",
  "OP_REVISION_CONFLICT", "OP_IDEMPOTENCY_CONFLICT", "OP_NOT_PAYABLE", "OP_RETRY_REQUIRED",
  "C2_INVALID_INPUT",
  "C2_FORBIDDEN",
  "C2_NOT_FOUND",
  "C2_CONFIGURATION_UNAVAILABLE",
  "C2_POLICY_BLOCKED",
  "C2_DATA_UNAVAILABLE",
  "C2_RETRY_REQUIRED",
  "C2_REVISION_CONFLICT",
  "C2_CONSENT_REQUIRED",
  "C2_NO_CAPACITY",
  "C2_SEARCH_LIMIT",
  "C2_IDEMPOTENCY_CONFLICT",
  "C2_RATE_LIMITED",
  "C2_SOURCE_CHANGED",
  "C2_NOT_PAYABLE",
  "C2_INVALID_SOURCE",
  "C2_BODY_TOO_LARGE",
  "INVALID_REQUEST",
  "INVALID_CREDENTIALS",
  "AUTHENTICATION_REQUIRED",
  "CSRF_INVALID",
  "FORBIDDEN",
  "CONFLICT",
  "RATE_LIMITED",
  "DELIVERY_UNAVAILABLE",
  "HTTPS_REQUIRED",
  "INTERNAL_ERROR",
  "INVALID_SELECTION",
  "PRICE_OVERFLOW",
  "NOT_FOUND",
  "CART_STALE",
  "MERGE_CONFLICT",
  "LIMIT_EXCEEDED",
  "IDEMPOTENCY_CONFLICT",
  "CONFIGURATION_CONFLICT",
  "SELECTION_HASH_CONFLICT",
  "NOT_SELLABLE",
  "PAYLOAD_TOO_LARGE", "PASSWORD_TOO_LARGE",
  "CART_RATE_LIMITED",
  "CART_RETRY_REQUIRED",
]);
function retryAfter(value: string | null, now = Date.now()) {
  if (!value) return undefined;
  const seconds = /^\d+$/.test(value)
    ? Number(value)
    : Math.ceil((Date.parse(value) - now) / 1000);
  return Number.isSafeInteger(seconds) && seconds >= 0 && seconds <= 2147483
    ? seconds
    : undefined;
}
export async function requestJson<T>(
  path: string,
  validate: (input: unknown) => T,
  signal: AbortSignal,
  options: {
    method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
    idempotencyKey?: string;
    ifMatch?: string;
    body?: object;
    csrf?: string;
    expectedStatus?: number | readonly number[];
    decodeJson?: (source: string) => unknown;
  },
  timeoutMs = 10_000,
): Promise<T> {
  const deadline = new AbortController();
  const timer = setTimeout(() => deadline.abort(), timeoutMs);
  const combined = AbortSignal.any([signal, deadline.signal]);
  try {
    const response = await fetch(`/api/v1${path}`, {
      method: options.method ?? "GET",
      credentials: "include",
      headers: {
        Accept: "application/json",
        ...(options.idempotencyKey
          ? { "Idempotency-Key": options.idempotencyKey }
          : {}),
        ...(options.ifMatch ? { "If-Match": options.ifMatch } : {}),
        ...(options.body ? { "Content-Type": "application/json" } : {}),
        ...(options.csrf ? { "X-CSRF-TOKEN": options.csrf } : {}),
      },
      ...(options.body ? { body: JSON.stringify(options.body) } : {}),
      redirect: "error",
      cache: "no-store",
      signal: combined,
    });
    combined.throwIfAborted();
    if (!response.ok) {
      let code: string | undefined;
      try {
        const body: unknown = await response.json();
        if (
          body &&
          typeof body === "object" &&
          "code" in body &&
          typeof body.code === "string" &&
          safeCodes.has(body.code)
        )
          code = body.code;
      } catch {
        /* Never reflect raw error bodies, HTML or rejected credential values. */
      }
      combined.throwIfAborted();
      throw new ApiError(
        "http",
        response.status,
        code,
        response.status === 429
          ? retryAfter(response.headers.get("Retry-After"))
          : undefined,
      );
    }
    if (!(Array.isArray(options.expectedStatus) ? options.expectedStatus.includes(response.status) : response.status === (options.expectedStatus ?? 200)))
      throw new ApiError("invalid-data");
    if (response.status === 204) return validate(undefined);
    let input: unknown;
    try {
      input = options.decodeJson
        ? options.decodeJson(await response.text())
        : await response.json();
    } catch (error) {
      if (combined.aborted) throw error;
      if (error instanceof ApiError) throw error;
      throw new ApiError("invalid-json");
    }
    combined.throwIfAborted();
    return validate(input);
  } catch (error) {
    // Route/query cancellation belongs to the caller; it is not an offline error.
    if (signal.aborted) throw signal.reason;
    if (deadline.signal.aborted) throw new ApiError("timeout");
    if (error instanceof ApiError) throw error;
    throw new ApiError("network");
  } finally {
    clearTimeout(timer);
  }
}

export function errorMessage(error: unknown): string {
  if (!(error instanceof ApiError))
    return "Có chút gián đoạn. Vui lòng thử lại.";
  if (error.kind === "timeout")
    return "Kết nối mất nhiều thời gian. Bạn có thể thử lại.";
  if (error.kind === "network")
    return "Không thể kết nối. Vui lòng kiểm tra mạng và thử lại.";
  if (error.kind === "invalid-json" || error.kind === "invalid-data")
    return "Dữ liệu nhận được chưa đúng định dạng. Vui lòng thử lại sau.";
  switch (error.status) {
    case 400:
      return "Bộ lọc chưa hợp lệ. Vui lòng kiểm tra hoặc xóa bộ lọc.";
    case 401:
      return "Phiên truy cập không còn hiệu lực. Vui lòng tải lại trang.";
    case 403:
      return "Bạn chưa được phép truy cập nội dung này.";
    case 404:
      return "Nội dung không còn được hiển thị.";
    case 409:
      return "Nội dung đã thay đổi. Vui lòng tải lại.";
    case 429:
      return "Có nhiều lượt truy cập. Vui lòng đợi một chút rồi thử lại.";
    case 426:
      return "Kết nối an toàn chưa sẵn sàng. Vui lòng thử lại sau.";
    case 503:
      return "Thực đơn tạm thời chưa sẵn sàng. Vui lòng thử lại sau.";
    default:
      return "Chưa thể tải thực đơn. Vui lòng thử lại.";
  }
}
