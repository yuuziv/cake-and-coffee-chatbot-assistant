package vn.doancnpm.identity.application;

import java.util.UUID;

/** Synchronous in-transaction boundary; listeners must follow User -> module guard order. */
public interface IdentityEligibilityListener {
    void eligibilityChanged(UUID actor, UUID subject);
}
