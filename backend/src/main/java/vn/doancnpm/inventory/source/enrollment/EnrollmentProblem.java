package vn.doancnpm.inventory.source.enrollment;

/** Redacted internal operator failure. No reflected manifest, signature, SQL or private evidence. */
public final class EnrollmentProblem extends RuntimeException {
    public enum Code { CONFIGURATION_UNAVAILABLE, TARGET_UNAUTHORIZED, TARGET_UNAVAILABLE, INPUT_INVALID, SIGNATURE_INVALID, PURPOSE_DENIED,
        SCOPE_DENIED, ENROLLMENT_EXPIRED, REVOKED, REVOCATION_UNAVAILABLE, CUSTODY_UNAVAILABLE,
        PROOF_UNVERIFIED, IDENTITY_STALE, REFERENCE_UNAVAILABLE, STALE_REVISION, REPLAY_CONFLICT, INTEGRITY_CONFLICT }
    private final Code code;
    public EnrollmentProblem(Code code){super(code.name());this.code=code;}
    public Code code(){return code;}
}
