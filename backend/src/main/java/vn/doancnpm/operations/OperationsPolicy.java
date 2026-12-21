package vn.doancnpm.operations;
import java.util.UUID;
/** Explicit additional demo authority; never inferred from a legacy no-execution scope. */
public interface OperationsPolicy {
    record Settings(UUID checkoutScope,UUID paymentScope,UUID inventoryScope,UUID resourceScope) {
        public Settings {if(checkoutScope==null||paymentScope==null||inventoryScope==null||resourceScope==null)throw new IllegalArgumentException("Missing demo operation binding");}
    }
    Settings require();
    String mac(String domain,String body);
}
