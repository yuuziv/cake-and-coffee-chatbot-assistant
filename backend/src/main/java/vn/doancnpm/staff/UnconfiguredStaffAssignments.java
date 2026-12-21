package vn.doancnpm.staff;

import java.util.*;
import org.springframework.stereotype.Component;

/** There is no operational assignment writer yet. Missing domain ownership always denies. */
@Component
public final class UnconfiguredStaffAssignments implements StaffAssignments {
    public Optional<Assignment> current(UUID shop, UUID assignmentId) { return Optional.empty(); }
}
