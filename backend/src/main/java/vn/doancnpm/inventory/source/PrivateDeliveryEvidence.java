package vn.doancnpm.inventory.source;

import java.time.Instant;
import vn.doancnpm.inventory.source.SourceTrustFacts.Evidence;

/** Missing approved private custody/verification provider. Hashes/signatures do not prove receipt.
 * Must authenticate custody, supplier, canonical physical occurrence, every exact claim field,
 * accountable recorder observation and (for approval) distinct-person independent receiving
 * verification. Revisions must retain the original observation; no substitution of facts.
 * Current authoritative local reads/fences until commit, no network, uploads, raw-document logs
 * or writes. Neither checksum equality nor two test accounts is operational evidence. */
public interface PrivateDeliveryEvidence {
    void requireVerified(DeliveryClaim claim,Evidence evidence,SourceIssuerTrust.Member recorder,
            SourceIssuerTrust.Member verifier,Instant at);
}
