package vn.doancnpm.inventory.source.enrollment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.inventory.source.enrollment.EnrollmentManifest.*;
import static vn.doancnpm.inventory.source.enrollment.EnrollmentProblem.Code.*;

/** Explicit internal operator command, NOT a Spring bean, CLI bootstrap or public HTTP endpoint.
 * Only pinned externally authorized offline imports. No role, V24 grant, stock or activation writes.
 * User-first (including advisory previous owner) -> existing Inventory scope -> custody -> heads.
 * The external signer is not fabricated as an application User: audit SYSTEM identifies this
 * internal executor, while redacted grant/manifest digests identify the authenticated authority. */
public final class VerifiedEnrollmentImporter {
    public static final String IMPORT_RESOURCE="INVENTORY_ENROLLMENT_IMPORT",IMPORT_ACTION="ENROLLMENT_MANIFEST_IMPORTED",PROOF_PREFIX="offline-enrollment-v1 ";
    private final JdbcTemplate jdbc;
    private final OfflineEnrollmentVerifier verifier;
    private final BusinessAudit audit;
    private final SchemaCompatibility schema;
    private final TransactionTemplate write;
    private final Runnable targetGuard;
    private enum Operation { IMPORT, VALIDATE, STATUS }
    public record Result(UUID occurrence,long revision,boolean replay){}
    public VerifiedEnrollmentImporter(JdbcTemplate jdbc,OfflineEnrollmentVerifier verifier,BusinessAudit audit,SchemaCompatibility schema,PlatformTransactionManager manager){
        this(jdbc,verifier,audit,schema,manager,()->{throw problem(CONFIGURATION_UNAVAILABLE);});
    }
    public VerifiedEnrollmentImporter(JdbcTemplate jdbc,OfflineEnrollmentVerifier verifier,BusinessAudit audit,SchemaCompatibility schema,PlatformTransactionManager manager,Runnable independentlyAuthorizedTargetGuard){
        this.jdbc=jdbc;this.verifier=verifier;this.audit=audit;this.schema=schema;this.targetGuard=Objects.requireNonNull(independentlyAuthorizedTargetGuard);
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    public static String digestReason(OfflineEnrollmentVerifier.Verified v){return "v1 "+v.authorizationHash()+" "+v.manifestHash();}
    private Instant now(){return jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
    private static Timestamp ts(Instant at){return Timestamp.from(at);}
    private static EnrollmentProblem problem(EnrollmentProblem.Code code){return new EnrollmentProblem(code);}
    private void currentUsers(Manifest m){
        for(var entry:m.people())if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE' AND security_epoch=?)",Boolean.class,entry.fact().account(),entry.fact().epoch())))throw problem(IDENTITY_STALE);
    }
    private void next(String head,String where,Object[] keys,long revision){
        var rows=jdbc.queryForList("SELECT revision FROM "+head+" WHERE "+where,keys);
        long expected=rows.isEmpty()?1:((Number)rows.getFirst().get("revision")).longValue()+1;
        if(expected!=revision)throw problem(STALE_REVISION);
    }
    private void head(String table,String where,Object[] keys,UUID id,long revision){
        var rows=jdbc.queryForList("SELECT version_id,revision FROM "+table+" WHERE "+where,keys);
        if(rows.size()!=1||!id.equals(rows.getFirst().get("version_id"))||revision!=((Number)rows.getFirst().get("revision")).longValue())throw problem(STALE_REVISION);
    }
    private void heads(Manifest m){
        head("inventory_issuer_store_heads","scope_id=?",new Object[]{m.store().scope()},m.store().id(),m.store().revision());
        for(var p:m.people())head("inventory_issuer_person_heads","account_id=?",new Object[]{p.fact().account()},p.fact().id(),p.fact().revision());
        for(var e:m.members())head("inventory_issuer_membership_heads","scope_id=? AND account_id=? AND capability=?",new Object[]{e.fact().scope(),e.fact().account(),e.fact().capability()},e.fact().id(),e.fact().revision());
    }
    private void proof(UUID id,UUID occurrence){audit.record(new BusinessAudit.Actor("SYSTEM"),"INVENTORY_ISSUER_PROOF_RECORDED","INVENTORY_ISSUER_PROOF",id,PROOF_PREFIX+occurrence);}
    public Result importEnvelope(Envelope envelope){return execute(envelope,Operation.IMPORT);}
    public Result validateEnvelope(Envelope envelope){return execute(envelope,Operation.VALIDATE);}
    public Result statusEnvelope(Envelope envelope){return execute(envelope,Operation.STATUS);}
    private void eligible(Manifest m){
        var s=m.store();next("inventory_issuer_store_heads","scope_id=?",new Object[]{s.scope()},s.revision());
        for(var p:m.people())next("inventory_issuer_person_heads","account_id=?",new Object[]{p.fact().account()},p.fact().revision());
        for(var e:m.members())next("inventory_issuer_membership_heads","scope_id=? AND account_id=? AND capability=?",new Object[]{e.fact().scope(),e.fact().account(),e.fact().capability()},e.fact().revision());
        var identities=jdbc.queryForList("SELECT scope_id,store_ref FROM inventory_issuer_store_identities WHERE scope_id=? OR store_ref=?",s.scope(),s.store());
        for(var identity:identities)if(!s.scope().equals(identity.get("scope_id"))||!s.store().equals(identity.get("store_ref")))throw problem(SCOPE_DENIED);
        var ids=new ArrayList<UUID>();ids.add(s.id());for(var p:m.people())ids.add(p.fact().id());for(var e:m.members())ids.add(e.fact().id());
        for(var id:ids)if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM inventory_issuer_stores WHERE id=? UNION ALL SELECT 1 FROM inventory_issuer_people WHERE id=? UNION ALL SELECT 1 FROM inventory_issuer_memberships WHERE id=? UNION ALL SELECT 1 FROM audit_events WHERE resource_type='INVENTORY_ISSUER_PROOF' AND resource_ref=?)",Boolean.class,id,id,id,id.toString())))throw problem(INTEGRITY_CONFLICT);
    }
    private void recheck(OfflineEnrollmentVerifier.Verified verified,boolean expectPersisted){
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){
            targetGuard.run();currentUsers(verified.manifest());
            if(expectPersisted)heads(verified.manifest());else eligible(verified.manifest());
            verifier.requireCurrent(verified,now());
        }});
    }
    private Result execute(Envelope envelope,Operation operation){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Enrollment import requires outermost transaction");
        var verified=verifier.authenticate(envelope);var m=verified.manifest();
        schema.requireSourceTrust(jdbc);
        var fenced=new HashSet<UUID>();for(var p:m.people())fenced.add(p.fact().account());
        var prior=jdbc.queryForList("SELECT s.owner_account FROM inventory_issuer_store_heads h JOIN inventory_issuer_stores s ON s.id=h.version_id WHERE h.scope_id=?",m.store().scope());
        if(!prior.isEmpty())fenced.add((UUID)prior.getFirst().get("owner_account"));
        try{return write.execute(status->{
            jdbc.execute("SET LOCAL lock_timeout='5s'");jdbc.execute("SET LOCAL statement_timeout='15s'");
            // Same PostgreSQL UUID ordering as IdentityWriteFence, without inventing a local signer account.
            String placeholders=String.join(",",Collections.nCopies(fenced.size(),"?"));
            jdbc.queryForList("SELECT id FROM users WHERE id IN ("+placeholders+") ORDER BY id FOR UPDATE",fenced.toArray());
            if(jdbc.queryForList("SELECT id FROM inventory_scopes WHERE id=? FOR UPDATE",m.store().scope()).isEmpty())throw problem(REFERENCE_UNAVAILABLE);
            var previous=jdbc.queryForList("SELECT s.owner_account FROM inventory_issuer_store_heads h JOIN inventory_issuer_stores s ON s.id=h.version_id WHERE h.scope_id=?",m.store().scope());
            if(!previous.isEmpty()&&!fenced.contains(previous.getFirst().get("owner_account")))throw problem(STALE_REVISION);
            targetGuard.run();currentUsers(m);verifier.requireCurrent(verified,now());
            var receipts=jdbc.queryForList("SELECT reason FROM audit_events WHERE action=? AND resource_type=? AND resource_ref=? AND outcome='SUCCESS'",IMPORT_ACTION,IMPORT_RESOURCE,m.occurrence().toString());
            if(!receipts.isEmpty()){
                if(receipts.size()!=1||!digestReason(verified).equals(receipts.getFirst().get("reason")))throw problem(REPLAY_CONFLICT);
                heads(m);recheck(verified,true);return new Result(m.occurrence(),m.store().revision(),true);
            }
            if(operation==Operation.STATUS)throw problem(REFERENCE_UNAVAILABLE);
            eligible(m);recheck(verified,operation==Operation.IMPORT);
            if(operation==Operation.VALIDATE)return new Result(m.occurrence(),m.store().revision(),false);
            var s=m.store();
            var identity=jdbc.queryForList("SELECT store_ref FROM inventory_issuer_store_identities WHERE scope_id=?",s.scope());
            if(identity.isEmpty())jdbc.update("INSERT INTO inventory_issuer_store_identities VALUES (?,?)",s.scope(),s.store());
            else if(!s.store().equals(identity.getFirst().get("store_ref")))throw problem(SCOPE_DENIED);
            jdbc.update("INSERT INTO inventory_issuer_stores(id,scope_id,revision,store_ref,owner_account,owner_person,owner_epoch,root_ref,approval_ref,status,valid_from,valid_until) VALUES (?,?,?,?,?,?,?,?,?,'ACTIVE',?,?)",s.id(),s.scope(),s.revision(),s.store(),s.owner(),s.ownerPerson(),s.ownerEpoch(),s.root(),s.approval(),ts(m.validFrom()),ts(s.validUntil()));proof(s.id(),m.occurrence());
            if(s.revision()==1)jdbc.update("INSERT INTO inventory_issuer_store_heads VALUES (?,?,?)",s.scope(),s.id(),s.revision());
            else jdbc.update("UPDATE inventory_issuer_store_heads SET version_id=?,revision=? WHERE scope_id=?",s.id(),s.revision(),s.scope());
            for(var p:m.people()){
                var f=p.fact();jdbc.update("INSERT INTO inventory_issuer_people(id,account_id,revision,person_ref,issued_epoch,proof_ref,status,valid_from,valid_until) VALUES (?,?,?,?,?,?,'ACTIVE',?,?)",f.id(),f.account(),f.revision(),f.person(),f.epoch(),f.proof(),ts(p.validFrom()),ts(f.validUntil()));proof(f.id(),m.occurrence());
                if(f.revision()==1)jdbc.update("INSERT INTO inventory_issuer_person_heads VALUES (?,?,?)",f.account(),f.id(),f.revision());
                else jdbc.update("UPDATE inventory_issuer_person_heads SET version_id=?,revision=? WHERE account_id=?",f.id(),f.revision(),f.account());
            }
            for(var e:m.members()){
                var f=e.fact();jdbc.update("INSERT INTO inventory_issuer_memberships(id,scope_id,account_id,capability,revision,store_enrollment,person_binding,approved_by,approval_ref,status,valid_from,valid_until) VALUES (?,?,?,?,?,?,?,?,?,'ACTIVE',?,?)",f.id(),f.scope(),f.account(),f.capability(),f.revision(),f.storeEnrollment(),f.personBinding(),f.approvedBy(),f.approval(),ts(e.validFrom()),ts(f.validUntil()));proof(f.id(),m.occurrence());
                if(f.revision()==1)jdbc.update("INSERT INTO inventory_issuer_membership_heads VALUES (?,?,?,?,?)",f.scope(),f.account(),f.capability(),f.id(),f.revision());
                else jdbc.update("UPDATE inventory_issuer_membership_heads SET version_id=?,revision=? WHERE scope_id=? AND account_id=? AND capability=?",f.id(),f.revision(),f.scope(),f.account(),f.capability());
            }
            audit.record(new BusinessAudit.Actor("SYSTEM"),IMPORT_ACTION,IMPORT_RESOURCE,m.occurrence(),digestReason(verified));
            return new Result(m.occurrence(),s.revision(),false);
        });}catch(DataAccessException failure){throw problem(INTEGRITY_CONFLICT);}
    }
}
