package vn.doancnpm.inventory.source;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.inventory.source.SourceTrustFacts.*;

/** Explicitly constructed internal binding, NOT a normal Spring bean or provider activation.
 * Only exact V11+V24+V25; trusted ownership/custody roots are independently required.
 * Issuer already fences Users and Inventory scope before these SHARE-locked proof heads. */
public final class StoreBoundSourceIssuerTrust implements SourceIssuerTrust {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final UUID enrolledScope;
    private final JdbcTemplate jdbc;
    private final SchemaCompatibility schema;
    private final StoreEnrollmentAuthority authority;
    private final PrivateDeliveryEvidence evidence;
    public StoreBoundSourceIssuerTrust(UUID enrolledScope,JdbcTemplate jdbc,SchemaCompatibility schema,StoreEnrollmentAuthority authority,PrivateDeliveryEvidence evidence){
        this.enrolledScope=Objects.requireNonNull(enrolledScope);this.jdbc=jdbc;this.schema=schema;this.authority=authority;this.evidence=evidence;
    }
    private static AccessDeniedException denied(){return new AccessDeniedException("Current store source proof required");}
    private static UUID id(Map<String,Object> r,String k){return (UUID)r.get(k);}
    private static long number(Map<String,Object> r,String k){return ((Number)r.get(k)).longValue();}
    private static Instant time(Map<String,Object> r,String k){return r.get(k)==null?null:((Timestamp)r.get(k)).toInstant();}
    private Map<String,Object> one(String sql,Object...args){var rows=jdbc.queryForList(sql,args);if(rows.size()!=1)throw denied();return rows.getFirst();}
    private void transaction(){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw new IllegalStateException("Source proof write transaction required");
        schema.requireSourceTrust(jdbc);
    }
    @Override public Set<UUID> additionalSubjects(UUID scope){
        schema.requireSourceTrust(jdbc);
        if(!enrolledScope.equals(scope))throw denied();
        var r=one("SELECT v.owner_account FROM inventory_issuer_store_heads h JOIN inventory_issuer_stores v ON v.id=h.version_id WHERE h.scope_id=?",scope);
        return Set.of(id(r,"owner_account"));
    }
    private Store store(UUID scope){
        if(!enrolledScope.equals(scope))throw denied();
        var r=one("SELECT v.* FROM inventory_issuer_store_heads h JOIN inventory_issuer_stores v ON v.id=h.version_id WHERE h.scope_id=? AND v.status='ACTIVE' AND v.valid_from<=clock_timestamp() AND v.valid_until>clock_timestamp() FOR SHARE OF h,v",scope);
        return new Store(id(r,"id"),scope,number(r,"revision"),id(r,"store_ref"),id(r,"owner_account"),id(r,"owner_person"),number(r,"owner_epoch"),id(r,"root_ref"),id(r,"approval_ref"),time(r,"valid_until"));
    }
    private Person person(UUID account){
        var r=one("SELECT v.* FROM inventory_issuer_person_heads h JOIN inventory_issuer_people v ON v.id=h.version_id JOIN users u ON u.id=v.account_id WHERE h.account_id=? AND v.status='ACTIVE' AND u.status='ACTIVE' AND u.security_epoch=v.issued_epoch AND v.valid_from<=clock_timestamp() AND v.valid_until>clock_timestamp() FOR SHARE OF h,v",account);
        return new Person(id(r,"id"),account,number(r,"revision"),id(r,"person_ref"),number(r,"issued_epoch"),id(r,"proof_ref"),time(r,"valid_until"));
    }
    @Override public Member requireEnrollment(UUID scope,UUID subject,long epoch,String capability,UUID enrollment,Set<UUID> fencedSubjects,Instant at){
        transaction();Store store=store(scope);
        // A scope/owner replacement during advisory preparation must deny, never lock a late User.
        if(!fencedSubjects.contains(subject)||!fencedSubjects.contains(store.owner()))throw denied();
        Person owner=person(store.owner()),person=person(subject);
        if(owner.epoch()!=store.ownerEpoch()||!owner.person().equals(store.ownerPerson())||person.epoch()!=epoch
                ||store.owner().equals(subject)||store.ownerPerson().equals(person.person()))throw denied();
        authority.requirePerson(owner,at);authority.requireOwner(store,owner,at);authority.requirePerson(person,at);
        var r=one("SELECT v.* FROM inventory_issuer_membership_heads h JOIN inventory_issuer_memberships v ON v.id=h.version_id WHERE h.scope_id=? AND h.account_id=? AND h.capability=? AND v.id=? AND v.status='ACTIVE' AND v.valid_from<=clock_timestamp() AND v.valid_until>clock_timestamp() FOR SHARE OF h,v",scope,subject,capability,enrollment);
        Membership member=new Membership(id(r,"id"),scope,subject,(String)r.get("capability"),number(r,"revision"),id(r,"store_enrollment"),id(r,"person_binding"),id(r,"approved_by"),id(r,"approval_ref"),time(r,"valid_until"));
        if(!member.storeEnrollment().equals(store.id())||!member.personBinding().equals(person.id())||!member.approvedBy().equals(store.owner()))throw denied();
        authority.requireMembership(member,store,person,at);
        return new Member(subject,person.person(),store.id(),member.id());
    }
    @Override public void requireDelivery(DeliveryClaim claim,Member recorder,Member verifier,Instant at){
        transaction();Store store=store(claim.scope());
        if(recorder==null||!recorder.storeEnrollment().equals(store.id())
                ||verifier!=null&&(!verifier.storeEnrollment().equals(store.id())||verifier.person().equals(recorder.person())))throw denied();
        var r=one("SELECT v.* FROM inventory_issuer_evidence_heads h JOIN inventory_issuer_evidence v ON v.id=h.version_id WHERE h.evidence_ref=? AND v.scope_id=? AND v.status IN ('OBSERVED','VERIFIED') AND v.valid_from<=clock_timestamp() AND v.valid_until>clock_timestamp() FOR SHARE OF h,v",claim.evidence(),claim.scope());
        if(!JSON.writeValueAsString(claim).equals(r.get("body"))||!store.id().equals(id(r,"store_enrollment"))
                ||!recorder.membership().equals(id(r,"recorder_membership"))||claim.validUntil().isAfter(time(r,"valid_until")))throw denied();
        Evidence proof=new Evidence(id(r,"id"),claim.evidence(),number(r,"revision"),id(r,"custody_ref"),(String)r.get("integrity_sha256"),id(r,"recorder_membership"),id(r,"observation_ref"),time(r,"observed_at"),id(r,"verifier_membership"),id(r,"verification_ref"),time(r,"verified_at"),time(r,"valid_until"));
        if(proof.observedAt().isBefore(claim.receivedAt())||proof.observedAt().isAfter(at)
                ||verifier!=null&&(!"VERIFIED".equals(r.get("status"))||!verifier.membership().equals(proof.verifierMembership())||proof.verifiedAt()==null||proof.verifiedAt().isAfter(at)))throw denied();
        evidence.requireVerified(claim,proof,recorder,verifier,at);
    }
}
