package vn.doancnpm.payment.application;

import java.util.UUID;

/**
 * No runtime signer, provider, enable flag or provisioning endpoint. Test fixtures alone supply it.
 */
public interface PaymentPolicy {
    record Settings(
            UUID scope,
            UUID checkoutScope,
            UUID inventoryScope,
            UUID resourceScope,
            UUID intakeService,
            UUID matchService) {
        public Settings {
            if (scope == null
                    || checkoutScope == null
                    || inventoryScope == null
                    || resourceScope == null
                    || intakeService == null
                    || matchService == null)
                throw new IllegalArgumentException("Missing payment configuration");
        }
    }

    Settings require();

    String mac(String domain, String canonical);

    boolean verify(UUID keyRef, byte[] signedBytes, String signature);
}
