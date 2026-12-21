package vn.doancnpm.inventory.source;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Current store/person/authority and physical evidence boundary. No client UUID is proof.
 * All authoritative checks run in the issuer transaction and fence revocation until commit.
 * Preparation only collects advisory User-first subjects; it never authorizes a request. */
public interface SourceIssuerTrust {
    record Member(UUID account,UUID person,UUID storeEnrollment,UUID membership){
        public Member {
            if(account==null||person==null||storeEnrollment==null||membership==null)throw new IllegalArgumentException("Verified member required");
        }
        @Override public String toString(){return "VerifiedSourceMember[restricted]";}
    }
    default Set<UUID> additionalSubjects(UUID scope){return Set.of();}
    Member requireEnrollment(UUID scope,UUID subject,long epoch,String capability,UUID enrollment,
            Set<UUID> fencedSubjects,Instant at);
    void requireDelivery(DeliveryClaim claim,Member recorder,Member verifier,Instant at);
}
