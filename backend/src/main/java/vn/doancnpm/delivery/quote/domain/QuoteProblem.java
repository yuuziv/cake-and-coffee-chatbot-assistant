package vn.doancnpm.delivery.quote.domain;

/** Internal stable outcomes; no HTTP mapping is published by Q-E. */
public final class QuoteProblem extends RuntimeException {
    public enum Code { INPUT_INVALID, NOT_FOUND, FORBIDDEN, EVIDENCE_NOT_READY, REVISION_CONFLICT,
        IDEMPOTENCY_CONFLICT, CONFIGURATION_UNAVAILABLE, RATE_LIMITED, RETRY_REQUIRED }
    private final Code code;
    public QuoteProblem(Code code) { super(code.name()); this.code=code; }
    public Code code() { return code; }
    public static QuoteProblem invalid() { return new QuoteProblem(Code.INPUT_INVALID); }
    public static QuoteProblem missing() { return new QuoteProblem(Code.NOT_FOUND); }
    public static QuoteProblem stale() { return new QuoteProblem(Code.REVISION_CONFLICT); }
    public static QuoteProblem unavailable() { return new QuoteProblem(Code.CONFIGURATION_UNAVAILABLE); }
}
