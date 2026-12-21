package vn.doancnpm.resources.domain;

/** Internal closed failures; never reflect SQL, source, personnel, key or body details. */
public final class ResourceProblem extends RuntimeException {
    public enum Code {INPUT_INVALID,FORBIDDEN,NOT_FOUND,REVISION_CONFLICT,IDEMPOTENCY_CONFLICT,
        SOURCE_ALREADY_POSTED,SOURCE_UNAVAILABLE,ALLOCATION_CONFLICT,CONFIGURATION_UNAVAILABLE,RATE_LIMITED,RETRY_REQUIRED}
    private final Code code;
    public ResourceProblem(Code code){super(code.name());this.code=code;}
    public Code code(){return code;}
    public static ResourceProblem invalid(){return new ResourceProblem(Code.INPUT_INVALID);}
    public static ResourceProblem stale(){return new ResourceProblem(Code.REVISION_CONFLICT);}
    public static ResourceProblem missing(){return new ResourceProblem(Code.NOT_FOUND);}
}
