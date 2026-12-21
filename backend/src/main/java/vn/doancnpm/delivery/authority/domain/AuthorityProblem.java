package vn.doancnpm.delivery.authority.domain;

/** Internal safe error algebra; never an HTTP or operational delivery contract. */
public final class AuthorityProblem extends RuntimeException {
    public enum Code { INVALID_INPUT, NOT_FOUND, EVIDENCE_NOT_READY, REVISION_CONFLICT,
        IDEMPOTENCY_CONFLICT, AUTHORITY_REQUIRED, CONFIGURATION_UNAVAILABLE, THROTTLED, RETRY_EXHAUSTED }
    private final Code code;
    public AuthorityProblem(Code code) { super(code.name()); this.code = code; }
    public Code code() { return code; }
    public static AuthorityProblem invalid() { return new AuthorityProblem(Code.INVALID_INPUT); }
    public static AuthorityProblem denied() { return new AuthorityProblem(Code.AUTHORITY_REQUIRED); }
    public static AuthorityProblem missing() { return new AuthorityProblem(Code.NOT_FOUND); }
    public static AuthorityProblem stale() { return new AuthorityProblem(Code.REVISION_CONFLICT); }
    public static AuthorityProblem unready() { return new AuthorityProblem(Code.EVIDENCE_NOT_READY); }
}
