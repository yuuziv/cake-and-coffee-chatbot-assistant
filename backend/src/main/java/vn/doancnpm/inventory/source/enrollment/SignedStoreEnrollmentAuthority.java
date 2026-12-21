package vn.doancnpm.inventory.source.enrollment;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.doancnpm.inventory.source.StoreEnrollmentAuthority;
import vn.doancnpm.inventory.source.SourceTrustFacts.*;
import static vn.doancnpm.inventory.source.enrollment.EnrollmentProblem.Code.*;

/** V25 root adapter using committed import provenance plus independently controlled signed custody.
 * Not a bean: normal runtime remains unavailable. No local row or SYSTEM audit actor is a trust root. */
public final class SignedStoreEnrollmentAuthority implements StoreEnrollmentAuthority {
    private final JdbcTemplate jdbc;
    private final OfflineEnrollmentVerifier verifier;
    public SignedStoreEnrollmentAuthority(JdbcTemplate jdbc,OfflineEnrollmentVerifier verifier){this.jdbc=jdbc;this.verifier=verifier;}
    private static EnrollmentProblem denied(){return new EnrollmentProblem(PROOF_UNVERIFIED);}
    private void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Enrollment proof transaction required");}
    private OfflineEnrollmentVerifier.Verified imported(UUID occurrence,Instant at){
        transaction();var v=verifier.load(occurrence,at);
        var rows=jdbc.queryForList("SELECT reason FROM audit_events WHERE action=? AND resource_type=? AND resource_ref=? AND outcome='SUCCESS'",VerifiedEnrollmentImporter.IMPORT_ACTION,VerifiedEnrollmentImporter.IMPORT_RESOURCE,occurrence.toString());
        if(rows.size()!=1||!VerifiedEnrollmentImporter.digestReason(v).equals(rows.getFirst().get("reason")))throw denied();return v;
    }
    private UUID occurrence(UUID proof){
        var rows=jdbc.queryForList("SELECT reason FROM audit_events WHERE action='INVENTORY_ISSUER_PROOF_RECORDED' AND resource_type='INVENTORY_ISSUER_PROOF' AND resource_ref=? AND outcome='SUCCESS'",proof.toString());
        if(rows.size()!=1)throw denied();String reason=(String)rows.getFirst().get("reason");
        if(reason==null||!reason.matches("offline-enrollment-v1 [a-f0-9-]{36}"))throw denied();
        try{return UUID.fromString(reason.substring(VerifiedEnrollmentImporter.PROOF_PREFIX.length()));}catch(IllegalArgumentException failure){throw denied();}
    }
    private void currentHead(String table,UUID id){
        if(jdbc.queryForList("SELECT version_id FROM "+table+" WHERE version_id=? FOR SHARE",id).size()!=1)throw denied();
    }
    @Override public void requireOwner(Store store,Person owner,Instant at){
        transaction();var v=imported(store.id(),at);currentHead("inventory_issuer_store_heads",store.id());if(!v.manifest().store().equals(store)||!store.owner().equals(owner.account())||!store.ownerPerson().equals(owner.person()))throw denied();
        requirePerson(owner,at);
    }
    @Override public void requirePerson(Person person,Instant at){
        transaction();var v=imported(occurrence(person.id()),at);currentHead("inventory_issuer_person_heads",person.id());
        if(v.manifest().people().stream().noneMatch(p->p.fact().equals(person))
                ||!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE' AND security_epoch=?)",Boolean.class,person.account(),person.epoch())))throw denied();
    }
    @Override public void requireMembership(Membership member,Store store,Person person,Instant at){
        transaction();currentHead("inventory_issuer_store_heads",store.id());var v=imported(occurrence(member.id()),at);currentHead("inventory_issuer_membership_heads",member.id());
        if(!v.manifest().store().equals(store)||!member.personBinding().equals(person.id())||v.manifest().members().stream().noneMatch(m->m.fact().equals(member)))throw denied();
        requirePerson(person,at);
    }
}
