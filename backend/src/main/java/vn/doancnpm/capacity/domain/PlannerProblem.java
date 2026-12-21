package vn.doancnpm.capacity.domain;

/** Internal errors only. No HTTP contract or personnel/source diagnostics. */
public final class PlannerProblem extends RuntimeException {
    public enum Code { INVALID_INPUT, INVALID_EVIDENCE, FORBIDDEN, NOT_FOUND, SOURCE_LIMIT }
    private final Code code;
    public PlannerProblem(Code code) { super(code.name()); this.code=code; }
    public Code code() { return code; }
    public static PlannerProblem evidence() { return new PlannerProblem(Code.INVALID_EVIDENCE); }
}
