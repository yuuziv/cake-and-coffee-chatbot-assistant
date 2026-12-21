package vn.doancnpm.orderrequest;

import java.util.Objects;
import java.util.UUID;

/** Server-only normal store source, not a client/configured UUID trust root.
 * Implementations must resolve exactly one independently approved current store/scope,
 * validate their source's validity/revocation and retain the necessary DB fences until
 * caller commit. Called after the Customer fence; no late User locks/network/writes.
 * Normal singleton operator configuration is supported; existing V24/V25 is not activated.
 */
@FunctionalInterface
public interface OrderRequestStoreAuthority {
    record Store(UUID storeId,UUID scopeId) {
        public Store { Objects.requireNonNull(storeId);Objects.requireNonNull(scopeId); }
    }
    Store requireCurrentStore();
}
