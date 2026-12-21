package vn.doancnpm.inventory.domain;

/** Internal errors only: no HTTP mapping or reflected SQL/body/source details. */
public final class InventoryProblem extends RuntimeException {
    public enum Code { INPUT_INVALID, FORBIDDEN, NOT_FOUND, REVISION_CONFLICT, IDEMPOTENCY_CONFLICT,
        SOURCE_ALREADY_POSTED, SOURCE_UNAVAILABLE, UNIT_MISMATCH, QUANTITY_OVERFLOW, QC_NOT_USABLE,
        ALLOCATION_CONFLICT, CONFIGURATION_UNAVAILABLE, RATE_LIMITED, RETRY_REQUIRED }
    private final Code code;
    public InventoryProblem(Code code) {super(code.name());this.code=code;}
    public Code code() {return code;}
    public static InventoryProblem invalid() {return new InventoryProblem(Code.INPUT_INVALID);}
    public static InventoryProblem stale() {return new InventoryProblem(Code.REVISION_CONFLICT);}
    public static InventoryProblem missing() {return new InventoryProblem(Code.NOT_FOUND);}
}
