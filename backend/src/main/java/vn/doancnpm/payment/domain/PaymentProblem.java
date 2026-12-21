package vn.doancnpm.payment.domain;

/** Internal errors deliberately contain no order, banking or credential values. */
public class PaymentProblem extends RuntimeException {
    public enum Code {
        CONFIGURATION_UNAVAILABLE,
        FORBIDDEN,
        NOT_FOUND,
        INVALID_REQUEST,
        IDEMPOTENCY_CONFLICT,
        REVISION_CONFLICT,
        NOT_PAYABLE,
        INVALID_SOURCE,
        RETRY_REQUIRED,
        RATE_LIMITED
    }

    private final Code code;

    public PaymentProblem(Code code) {
        super(code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
