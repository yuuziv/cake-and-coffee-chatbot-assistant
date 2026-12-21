package vn.doancnpm.staff;

import java.util.*;

/** Server-side current assignment lookup supplied by a future task/delivery owner, never request DTOs. */
public interface StaffAssignments {
    record Assignment(UUID shop, UUID employee, UUID account, UUID membershipEvent,
                      long issuedEpoch, long revision, boolean active) {
        public Assignment {
            Objects.requireNonNull(shop); Objects.requireNonNull(employee);
            Objects.requireNonNull(account); Objects.requireNonNull(membershipEvent);
            if (issuedEpoch<0 || revision<0) throw new IllegalArgumentException("Invalid assignment witness");
        }
    }
    Optional<Assignment> current(UUID shop, UUID assignmentId);
}
