package vn.doancnpm.settlement;

import java.util.UUID;

/**
 * No runtime publisher/enable switch. Only an isolated test policy can attest this closed scope.
 */
public interface SettlementPolicy {
    record Settings(UUID paymentScope, UUID fixtureRef, UUID serviceId) {
        public Settings {
            if (paymentScope == null || fixtureRef == null || serviceId == null)
                throw new IllegalArgumentException("Missing synthetic isolation");
        }
    }

    Settings require();

    String mac(String domain, String value);
}
