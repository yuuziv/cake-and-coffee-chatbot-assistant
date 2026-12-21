package vn.doancnpm.staff;

import java.util.UUID;

/** Independently configured shop boundary; configuring it never issues personnel or IAM grants. */
public interface StaffPolicy {
    record Settings(UUID resourceScope) {
        public Settings { if (resourceScope == null) throw new IllegalArgumentException("Missing shop scope"); }
    }
    Settings require();
}
