package vn.doancnpm.checkout.application;

import java.util.UUID;

/** Default unavailable; only disposable tests provision scopes/grants/keys. No enable flag. */
public interface CheckoutPolicy {
    record Settings(
            UUID scope,
            UUID inventoryScope,
            UUID resourceScope,
            UUID finishedUnit,
            UUID expiryService) {
        public Settings {
            if (scope == null
                    || inventoryScope == null
                    || resourceScope == null
                    || finishedUnit == null
                    || expiryService == null)
                throw new IllegalArgumentException("Missing C1 scope");
        }
    }

    /** Optional isolated caller restriction; evaluated on the captured authoritative frame. */
    default void validateAdmission(
            vn.doancnpm.checkout.domain.CheckoutModel.Request request,
            vn.doancnpm.checkout.infrastructure.CheckoutSnapshot.Frame frame) {}

    Settings require();

    String mac(String domain, String canonical);
}
