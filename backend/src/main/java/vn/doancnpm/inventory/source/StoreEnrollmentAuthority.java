package vn.doancnpm.inventory.source;

import java.time.Instant;
import vn.doancnpm.inventory.source.SourceTrustFacts.*;

/** Missing real-world trust root. No role, UUID or local proof row establishes this authority.
 * Implementations authenticate durable store ownership, canonical real-person identity across
 * accounts, and accountable owner-approved membership. Reject self-enrollment/aliases.
 * Validate ALL witness fields and underlying proof validity, not only their references.
 * Called in the issuer transaction; local authoritative reads and revocation fences through commit
 * only, no network or side effects. Initial deployment admits one explicitly enrolled store.
 * Proof import/re-enrollment commands must use User-first -> scope -> proof/head lock order,
 * audited monotonic revisions and independent authorized approval. No such command is exposed. */
public interface StoreEnrollmentAuthority {
    void requireOwner(Store store,Person owner,Instant at);
    void requirePerson(Person person,Instant at);
    void requireMembership(Membership membership,Store store,Person person,Instant at);
}
