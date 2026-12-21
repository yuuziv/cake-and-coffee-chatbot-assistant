package vn.doancnpm.identity.application;

import org.springframework.stereotype.Component;
import vn.doancnpm.identity.domain.Role;
import java.util.*;
import java.util.stream.Stream;

/** Interim fail-closed boundary, not an implementation of the still-OPEN approval workflow. */
@Component
public class RoleAssignmentPolicy {
    // A ceiling on assignable capabilities, not the source of runtime authorization grants (the DB is).
    // New roles/capabilities require review instead of silently inheriting provisioning authority.
    private static final Map<String, Set<String>> ORDINARY_CAPABILITIES = Map.of(
        "CUSTOMER", Set.of("IDENTITY_SELF_READ", "ORDER_OWN_READ", "CHECKOUT_OWN_CREATE", "REFUND_REQUEST"),
        "SALES_STAFF", Set.of("IDENTITY_SELF_READ", "ORDER_STORE_READ", "ORDER_CONFIRM", "PICKUP_HANDOVER", "REFUND_REQUEST"),
        "BARISTA", Set.of("IDENTITY_SELF_READ", "PRODUCTION_ASSIGNED_UPDATE"),
        "BAKER", Set.of("IDENTITY_SELF_READ", "PRODUCTION_ASSIGNED_UPDATE"),
        "DELIVERY_STAFF", Set.of("IDENTITY_SELF_READ", "DELIVERY_ASSIGNED_UPDATE"),
        "SYSTEM_ADMIN", Set.of("IDENTITY_SELF_READ", "IDENTITY_USERS_READ", "IDENTITY_USERS_CREATE",
            "IDENTITY_USERS_STATUS", "IDENTITY_ROLES_ASSIGN", "AUDIT_SYSTEM_READ")
    );

    public boolean permits(Set<Role> before, Set<Role> after) {
        // Check grants AND revocations. Retaining an existing sensitive role is not a new assignment.
        return Stream.concat(after.stream().filter(role -> !before.contains(role)),
            before.stream().filter(role -> !after.contains(role))).allMatch(this::ordinary);
    }

    private boolean ordinary(Role role) {
        Set<String> ceiling = ORDINARY_CAPABILITIES.get(role.getCode());
        return ceiling != null && role.getPermissions().stream().allMatch(permission -> ceiling.contains(permission.getCode()));
    }
}
