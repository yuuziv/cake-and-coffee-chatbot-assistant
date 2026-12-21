package vn.doancnpm.reports;
import java.util.UUID;
/** Explicit demo read scope, independent of operations/dispatch authority. */
public interface OwnerReportPolicy {
    record Settings(UUID checkoutScope,UUID paymentScope,UUID inventoryScope){public Settings{if(checkoutScope==null||paymentScope==null||inventoryScope==null)throw new IllegalArgumentException("Missing report scope");}}
    Settings require();
}
