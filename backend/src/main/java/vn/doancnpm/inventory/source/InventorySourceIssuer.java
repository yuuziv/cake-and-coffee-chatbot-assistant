package vn.doancnpm.inventory.source;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.inventory.domain.InventoryProblem;
import vn.doancnpm.inventory.infrastructure.InventoryCatalogWitness;
import static vn.doancnpm.inventory.domain.InventoryProblem.Code.*;

/** Internal only, no transport or enrollment writer. Users -> Inventory scope -> authority -> Catalog NOWAIT.
 * Source registration is NOT stock credit, receipt posting, QC or normal workflow activation. */
@Service
public class InventorySourceIssuer {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final IdentityWriteFence identities;
    private final InventoryCatalogWitness catalog;
    private final BusinessAudit audit;
    private final SourceIssuerTrust trust;
    private final SchemaCompatibility schema;
    private final TransactionTemplate write;
    public InventorySourceIssuer(JdbcTemplate jdbc,IdentityWriteFence identities,InventoryCatalogWitness catalog,
            BusinessAudit audit,SourceIssuerTrust trust,SchemaCompatibility schema,PlatformTransactionManager manager) {
        this.jdbc=jdbc;this.identities=identities;this.catalog=catalog;this.audit=audit;this.trust=trust;this.schema=schema;
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    private void outermost(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Source issuer requires outermost transaction");}
    private Instant now(){return jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
    private void scope(UUID scope){schema.requireSourceIssuer(jdbc);if(jdbc.queryForList("SELECT id FROM inventory_scopes WHERE id=? FOR UPDATE",scope).isEmpty())throw new InventoryProblem(CONFIGURATION_UNAVAILABLE);}
    private record Permit(long epoch,SourceIssuerTrust.Member member){}
    private void beforeCommit(Runnable check){TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
        @Override public void beforeCommit(boolean readOnly){check.run();}
    });}
    private Permit authority(UUID id,UUID scope,UUID subject,String capability,Set<UUID> fenced) {
        if(id==null)throw InventoryProblem.invalid();
        var rows=jdbc.queryForList("SELECT g.*,u.security_epoch FROM inventory_source_authorities g JOIN users u ON u.id=g.subject_id WHERE g.id=? AND g.scope_id=? AND g.subject_id=? AND g.capability=? AND u.status='ACTIVE' AND u.security_epoch=g.issued_epoch AND g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp() AND g.revoked_at IS NULL FOR UPDATE OF g",id,scope,subject,capability);
        if(rows.isEmpty())throw new AccessDeniedException("Source authority required");
        var row=rows.getFirst();long epoch=((Number)row.get("issued_epoch")).longValue();
        var member=trust.requireEnrollment(scope,subject,epoch,capability,(UUID)row.get("enrollment_ref"),fenced,now());
        if(!subject.equals(member.account()))throw new AccessDeniedException("Exact member required");
        return new Permit(epoch,member);
    }
    private void delivery(DeliveryClaim claim,SourceIssuerTrust.Member recorder,SourceIssuerTrust.Member verifier) {
        Instant at=now();
        if(claim.receivedAt().isAfter(at)||!claim.validUntil().isAfter(at)||!claim.expiresAt().isAfter(at))throw new InventoryProblem(SOURCE_UNAVAILABLE);
        var parents=catalog.prepare(List.of(Map.of("unit_id",claim.unit(),"ingredient_id",claim.ingredient())));
        catalog.lockAndMatch(parents);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM ingredients i JOIN inventory_locations l ON l.scope_id=? AND l.id=? WHERE i.id=? AND i.unit_id=? AND i.active)",Boolean.class,claim.scope(),claim.location(),claim.ingredient(),claim.unit())))throw new InventoryProblem(SOURCE_UNAVAILABLE);
        trust.requireDelivery(claim,recorder,verifier,now());
        // Evidence acquisition must not carry an elapsed witness into a new effect.
        Instant checkedAt=now();
        if(!claim.validUntil().isAfter(checkedAt)||!claim.expiresAt().isAfter(checkedAt))throw new InventoryProblem(SOURCE_UNAVAILABLE);
    }
    /** Idempotency domain is the evidenced scoped supplier occurrence, never an arbitrary request key. */
    public UUID record(Authentication auth,UUID authority,DeliveryClaim claim) {
        outermost();if(claim==null)throw InventoryProblem.invalid();
        var fenced=new HashSet<>(trust.additionalSubjects(claim.scope()));fenced.add(identities.actor(auth));
        return write.execute(tx->{
            identities.lock(auth,fenced);UUID actor=identities.actor(auth);scope(claim.scope());
            var recorder=authority(authority,claim.scope(),actor,"SOURCE_RECORD_V1",fenced);
            delivery(claim,recorder.member(),null);
            beforeCommit(()->{
                if(!recorder.equals(authority(authority,claim.scope(),actor,"SOURCE_RECORD_V1",fenced)))throw new AccessDeniedException("Member changed");
                delivery(claim,recorder.member(),null);
            });
            String body=JSON.writeValueAsString(claim);
            var rows=jdbc.queryForList("SELECT * FROM inventory_source_submissions WHERE scope_id=? AND party_ref=? AND occurrence_ref=?",claim.scope(),claim.party(),claim.occurrence());
            if(!rows.isEmpty()) {
                var row=rows.getFirst();
                if(!body.equals(row.get("body"))||!actor.equals(row.get("recorder_id"))||!authority.equals(row.get("recorder_authority")))throw new InventoryProblem(IDEMPOTENCY_CONFLICT);
                return (UUID)row.get("id");
            }
            if(!jdbc.queryForList("SELECT id FROM inventory_sources WHERE scope_id=? AND kind='EXTERNAL_DELIVERY' AND party_ref=? AND occurrence_ref=?",claim.scope(),claim.party(),claim.occurrence()).isEmpty()
                    || !jdbc.queryForList("SELECT id FROM inventory_source_lines WHERE scope_id=? AND physical_line_ref=?",claim.scope(),claim.physicalLine()).isEmpty()
                    || !jdbc.queryForList("SELECT id FROM inventory_source_submissions WHERE scope_id=? AND physical_line_ref=?",claim.scope(),claim.physicalLine()).isEmpty())throw new InventoryProblem(IDEMPOTENCY_CONFLICT);
            UUID id=UUID.randomUUID();
            jdbc.update("INSERT INTO inventory_source_submissions(id,scope_id,party_ref,occurrence_ref,physical_line_ref,body,recorder_id,recorder_epoch,recorder_authority) VALUES (?,?,?,?,?,?,?,?,?)",id,claim.scope(),claim.party(),claim.occurrence(),claim.physicalLine(),body,actor,recorder.epoch(),authority);
            audit.record(actor,"INVENTORY_SOURCE_RECORDED","INVENTORY_SOURCE_SUBMISSION",id,"Independently evidenced source recorded");return id;
        });
    }
    /** Caller must approve the exact frozen claim; stale or substituted evidence cannot be approved. */
    public UUID approve(Authentication auth,UUID authority,UUID submission,DeliveryClaim expected) {
        outermost();identities.actor(auth);if(submission==null||expected==null)throw InventoryProblem.invalid();
        // Advisory read collects the complete User-first fence. Submission identities are immutable.
        var found=jdbc.queryForList("SELECT recorder_id FROM inventory_source_submissions WHERE id=? AND scope_id=?",submission,expected.scope());
        if(found.isEmpty())throw InventoryProblem.missing();UUID recorder=(UUID)found.getFirst().get("recorder_id");
        var fenced=new HashSet<>(trust.additionalSubjects(expected.scope()));fenced.add(recorder);fenced.add(identities.actor(auth));
        return write.execute(tx->{
            identities.lock(auth,fenced);UUID actor=identities.actor(auth);scope(expected.scope());
            if(actor.equals(recorder))throw new AccessDeniedException("Distinct source verifier required");
            var rows=jdbc.queryForList("SELECT * FROM inventory_source_submissions WHERE id=? AND scope_id=?",submission,expected.scope());
            if(rows.isEmpty())throw InventoryProblem.missing();var row=rows.getFirst();
            if(!JSON.writeValueAsString(expected).equals(row.get("body")))throw new InventoryProblem(REVISION_CONFLICT);
            var recorded=authority((UUID)row.get("recorder_authority"),expected.scope(),recorder,"SOURCE_RECORD_V1",fenced);
            if(recorded.epoch()!=((Number)row.get("recorder_epoch")).longValue())throw new AccessDeniedException("Recorder epoch stale");
            var verified=authority(authority,expected.scope(),actor,"SOURCE_APPROVE_V1",fenced);
            if(recorded.member().person().equals(verified.member().person()))throw new AccessDeniedException("Distinct verified people required");
            delivery(expected,recorded.member(),verified.member());
            beforeCommit(()->{
                if(!recorded.equals(authority((UUID)row.get("recorder_authority"),expected.scope(),recorder,"SOURCE_RECORD_V1",fenced))
                        ||!verified.equals(authority(authority,expected.scope(),actor,"SOURCE_APPROVE_V1",fenced)))throw new AccessDeniedException("Member changed");
                delivery(expected,recorded.member(),verified.member());
            });
            var prior=jdbc.queryForList("SELECT source_id,verifier_id,verifier_authority FROM inventory_source_approvals WHERE submission_id=?",submission);
            if(!prior.isEmpty()) {
                var p=prior.getFirst();if(!actor.equals(p.get("verifier_id"))||!authority.equals(p.get("verifier_authority")))throw new InventoryProblem(IDEMPOTENCY_CONFLICT);
                return (UUID)p.get("source_id");
            }
            UUID source=UUID.randomUUID();
            jdbc.update("INSERT INTO inventory_sources(id,scope_id,kind,party_ref,occurrence_ref,evidence_ref,received_at,valid_until,line_count) VALUES (?,?,'EXTERNAL_DELIVERY',?,?,?,?,?,1)",source,expected.scope(),expected.party(),expected.occurrence(),expected.evidence(),Timestamp.from(expected.receivedAt()),Timestamp.from(expected.validUntil()));
            jdbc.update("INSERT INTO inventory_source_documents(scope_id,source_id,document_ref) VALUES (?,?,?)",expected.scope(),source,expected.document());
            jdbc.update("INSERT INTO inventory_source_lines(id,scope_id,source_id,line_ref,physical_line_ref,location_id,ingredient_id,unit_id,quantity,batch_ref,evidence_ref,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),expected.scope(),source,expected.line(),expected.physicalLine(),expected.location(),expected.ingredient(),expected.unit(),expected.quantity(),expected.batch(),expected.evidence(),Timestamp.from(expected.expiresAt()));
            jdbc.update("INSERT INTO inventory_source_approvals(submission_id,scope_id,recorder_id,verifier_id,verifier_epoch,verifier_authority,source_id) VALUES (?,?,?,?,?,?,?)",submission,expected.scope(),recorder,actor,verified.epoch(),authority,source);
            audit.record(actor,"INVENTORY_SOURCE_APPROVED","INVENTORY_SOURCE_SUBMISSION",submission,"Distinct verifier approved exact delivery witness");return source;
        });
    }
}
