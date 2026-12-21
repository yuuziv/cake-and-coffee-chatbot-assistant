package vn.doancnpm.identity.application;

public class IdentityProblem extends RuntimeException {
    public enum Code { INVALID_REQUEST, PASSWORD_TOO_LARGE, NOT_FOUND, CONFLICT, INVALID_TOKEN, DELIVERY_UNAVAILABLE, RATE_LIMITED, ROLE_APPROVAL_REQUIRED }
    private final Code code;
    public IdentityProblem(Code code) { super(code.name()); this.code = code; }
    public Code code() { return code; }
}
