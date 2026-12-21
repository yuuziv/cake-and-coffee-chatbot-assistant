package vn.doancnpm.checkout.domain;

public class CheckoutProblem extends RuntimeException {
    public enum Code {
        INVALID_INPUT,
        CONFIGURATION_UNAVAILABLE,
        FORBIDDEN,
        NOT_FOUND,
        REVISION_CONFLICT,
        CONSENT_REQUIRED,
        DATA_UNAVAILABLE,
        NO_CAPACITY,
        SEARCH_LIMIT,
        IDEMPOTENCY_CONFLICT,
        RATE_LIMITED,
        RETRY_REQUIRED,
        SOURCE_CHANGED,
        UNSUPPORTED_PRODUCT
    }

    private final Code code;

    public CheckoutProblem(Code code) {
        super(code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }

    public static CheckoutProblem invalid() {
        return new CheckoutProblem(Code.INVALID_INPUT);
    }
}
