package vn.doancnpm.inventory.source;

import java.time.Instant;
import java.util.UUID;

/** Minimized immutable references for independently verified private proof chains. No raw documents. */
public final class SourceTrustFacts {
    private SourceTrustFacts(){}
    public record Store(UUID id,UUID scope,long revision,UUID store,UUID owner,UUID ownerPerson,long ownerEpoch,UUID root,UUID approval,Instant validUntil){
        @Override public String toString(){return "StoreProof[restricted]";}
    }
    public record Person(UUID id,UUID account,long revision,UUID person,long epoch,UUID proof,Instant validUntil){
        @Override public String toString(){return "PersonProof[restricted]";}
    }
    public record Membership(UUID id,UUID scope,UUID account,String capability,long revision,UUID storeEnrollment,UUID personBinding,UUID approvedBy,UUID approval,Instant validUntil){
        @Override public String toString(){return "MembershipProof[restricted]";}
    }
    public record Evidence(UUID id,UUID reference,long revision,UUID custody,String integritySha256,UUID recorderMembership,
            UUID observation,Instant observedAt,UUID verifierMembership,UUID verification,Instant verifiedAt,Instant validUntil){
        @Override public String toString(){return "DeliveryProof[restricted]";}
    }
}
