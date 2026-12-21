package vn.doancnpm.inventory.application;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.inventory.domain.*;
import vn.doancnpm.inventory.infrastructure.InventoryStore;
import vn.doancnpm.inventory.application.InventoryViews.*;
import static vn.doancnpm.inventory.domain.InventoryProblem.Code.*;
import static vn.doancnpm.inventory.infrastructure.InventoryStore.*;

/** B2-E only. No HTTP, provisioning, holds, consumption, resource calendars or activation. */
@Service
public class InventoryCore {
    private final InventoryStore store;
    private final InventoryPolicy policy;
    private final IdentityWriteFence identities;
    private final BusinessAudit audit;
    private final AuditWriter security;
    private final TransactionTemplate read,write;
    public InventoryCore(InventoryStore store,InventoryPolicy policy,IdentityWriteFence identities,BusinessAudit audit,AuditWriter security,PlatformTransactionManager manager) {
        this.store=store;this.policy=policy;this.identities=identities;this.audit=audit;this.security=security;
        read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    public boolean operationallyActivated(){return false;}
    private void outermost(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Inventory requires an outermost transaction");}
    private UUID authorize(Authentication auth,UUID scope,String capability){identities.requireCurrent(auth);UUID actor=identities.actor(auth);store.requireGrant(actor,scope,capability);return actor;}
    private UUID authorizeCommand(Authentication auth,UUID scope,InventoryCommand c) {
        UUID actor=authorize(auth,scope,c.operation().capability());
        if(c.operation()==InventoryCommand.Operation.RECORD_INCIDENT)store.requireGrant(actor,scope,"B2_SAFETY_FREEZE");
        return actor;
    }
    public Effect execute(Authentication auth,String key,String body) {
        outermost();InventoryCommand.key(key);InventoryCommand c=InventoryCommand.parse(body);
        return guarded(()->{
            identities.actor(auth);var settings=policy.require();UUID scope=settings.fixedScope();
            var replay=read.execute(s->{UUID actor=authorizeCommand(auth,scope,c);return store.replay(actor,scope,key,c);});
            if(replay.isPresent())return replay.get();
            for(int attempt=0;;attempt++) {
                try {
                    InventoryStore.Plan prepared=null;InventoryProblem failure=null;
                    try {prepared=read.execute(s->{authorizeCommand(auth,scope,c);return store.prepare(c,scope,true);});}
                    catch(InventoryProblem unavailable){failure=unavailable;}
                    final var plan=prepared;final var advisoryFailure=failure;
                    return write.execute(s->{
                        identities.lock(auth,plan==null?Set.of():plan.users());
                        store.lockScope(scope);UUID actor=authorizeCommand(auth,scope,c);
                        // Scope guard serializes first insertion too. Replay precedes live sources/quota/versions.
                        var winner=store.replay(actor,scope,key,c);if(winner.isPresent())return winner.get();
                        if(plan==null)throw advisoryFailure;
                        var current=store.prepare(c,scope,false);if(!plan.sameIdentity(current))throw InventoryProblem.stale();
                        store.lockCatalog(plan);
                        boolean intake=Set.of(InventoryCommand.Operation.CREATE_RECEIPT,InventoryCommand.Operation.REVISE_RECEIPT,InventoryCommand.Operation.POST_RECEIPT).contains(c.operation());
                        store.validateMasters(plan,settings,intake);store.quota(actor,scope);
                        if(intake)sourceCurrent(plan);
                        UUID effect=UUID.randomUUID();Instant at=store.now();Mutation result=mutate(actor,c,plan,effect,at);
                        Effect completed=store.complete(effect,actor,scope,key,c,result.id(),result.version(),at);
                        audit.record(actor,"B2_"+c.operation().kind(),"B2_COMMAND_EFFECT",effect,"Internal engineering inventory command");
                        store.jdbc().execute("SET CONSTRAINTS ALL IMMEDIATE");
                        authorizeCommand(auth,scope,c);
                        if(intake)sourceCurrent(plan);
                        if(c.operation()==InventoryCommand.Operation.REVIEW_QC&&c.time("validUntil")!=null&&!c.time("validUntil").isAfter(store.now()))throw new InventoryProblem(QC_NOT_USABLE);
                        if(c.operation()==InventoryCommand.Operation.CORRECT_SOURCE)approval(actor,c,plan);
                        return completed;
                    });
                } catch(RuntimeException failure) {
                    String state=sqlState(failure);
                    if(Set.of("40P01","40001").contains(state)){if(attempt<2)continue;throw new InventoryProblem(RETRY_REQUIRED);}
                    if(Set.of("55P03","57014").contains(state))throw new InventoryProblem(RETRY_REQUIRED);
                    if("23505".equals(state))throw new InventoryProblem(SOURCE_ALREADY_POSTED);
                    if(Set.of("23503","23514","P0002").contains(state))throw InventoryProblem.stale();
                    if(!state.isEmpty()||failure instanceof org.springframework.dao.DataAccessException||failure instanceof TransactionException)throw new InventoryProblem(RETRY_REQUIRED);
                    throw failure;
                }
            }
        });
    }
    private void sourceCurrent(InventoryStore.Plan p){var s=store.one("SELECT * FROM inventory_sources WHERE id=? AND scope_id=?",p.source(),p.scope());Instant now=store.now();if(time(s.get("received_at")).isAfter(now)||!time(s.get("valid_until")).isAfter(now))throw new InventoryProblem(SOURCE_UNAVAILABLE);}
    private record Mutation(UUID id,long version) {}
    private void expected(Map<String,Object> root,long version) {
        if (((Number) root.get("version")).longValue() != version) throw InventoryProblem.stale();
    }
    private Mutation mutate(UUID actor,InventoryCommand c,InventoryStore.Plan p,UUID effect,Instant at) {
        var jdbc=store.jdbc();UUID scope=p.scope();
        switch(c.operation()) {
            case CREATE_RECEIPT -> {
                UUID id=UUID.randomUUID();jdbc.update("INSERT INTO inventory_receipts(id,scope_id,source_id,maker_id,state) VALUES (?,?,?,?,'DRAFT')",id,scope,p.source(),actor);return new Mutation(id,0);
            }
            case REVISE_RECEIPT,VOID_RECEIPT,POST_RECEIPT -> {
                var r=store.receipt(p.receipt(),scope);expected(r,c.expected());if(!"DRAFT".equals(r.get("state")))throw InventoryProblem.stale();
                if(c.operation()==InventoryCommand.Operation.POST_RECEIPT) {
                    if(!jdbc.queryForList("SELECT receipt_id FROM inventory_posted_sources WHERE source_id=? AND scope_id=?",p.source(),scope).isEmpty())throw new InventoryProblem(SOURCE_ALREADY_POSTED);
                    jdbc.update("INSERT INTO inventory_posted_sources VALUES (?,?,?)",p.source(),scope,p.receipt());
                    for(var line:p.lines()) {
                        UUID lot=UUID.randomUUID(),qc=UUID.randomUUID();
                        jdbc.update("INSERT INTO inventory_lots(id,scope_id,receipt_id,source_line_id,location_id,unit_id,posted_by) VALUES (?,?,?,?,?,?,?)",lot,scope,p.receipt(),line.get("id"),line.get("location_id"),line.get("unit_id"),actor);
                        jdbc.update("INSERT INTO inventory_balances(lot_id,scope_id,location_id,unit_id,on_hand) VALUES (?,?,?,?,?)",lot,scope,line.get("location_id"),line.get("unit_id"),line.get("quantity"));
                        jdbc.update("INSERT INTO inventory_movements(id,scope_id,lot_id,effect_id,kind,quantity) VALUES (?,?,?,?,'CREDIT',?)",UUID.randomUUID(),scope,lot,effect,line.get("quantity"));
                        jdbc.update("INSERT INTO inventory_qc_events(id,lot_id,scope_id,version,actor_id,outcome,evidence_ref,effect_id) VALUES (?,?,?,0,?,'PENDING',?,?)",qc,lot,scope,actor,line.get("evidence_ref"),effect);
                        jdbc.update("INSERT INTO inventory_qc VALUES (?,?,0,?)",lot,scope,qc);
                    }
                }
                String state=c.operation()==InventoryCommand.Operation.POST_RECEIPT?"POSTED":c.operation()==InventoryCommand.Operation.VOID_RECEIPT?"VOID":"DRAFT";
                jdbc.update("UPDATE inventory_receipts SET source_id=?,state=?,version=version+1,posted_by=?,posted_at=? WHERE id=? AND scope_id=?",p.source(),state,state.equals("POSTED")?actor:null,state.equals("POSTED")?ts(at):null,p.receipt(),scope);
                return new Mutation(p.receipt(),c.expected()+1);
            }
            case REVIEW_QC -> {
                var lot=store.lot(p.lot(),scope);var receipt=store.receipt(p.receipt(),scope);
                if(actor.equals(lot.get("posted_by"))||actor.equals(receipt.get("maker_id")))throw new InventoryProblem(FORBIDDEN);
                var q=store.one("SELECT q.*,e.outcome FROM inventory_qc q JOIN inventory_qc_events e ON e.id=q.event_id WHERE q.lot_id=? AND q.scope_id=?",p.lot(),scope);expected(q,c.expected());
                String outcome=c.text("outcome");if("REJECTED".equals(q.get("outcome"))||outcome.equals(q.get("outcome")))throw new InventoryProblem(QC_NOT_USABLE);
                var line=store.one("SELECT * FROM inventory_source_lines WHERE id=?",lot.get("source_line_id"));
                if(outcome.equals("ACCEPTED")&&(!c.time("validUntil").isAfter(at)||c.time("validUntil").isAfter(time(line.get("expires_at")))))throw new InventoryProblem(QC_NOT_USABLE);
                UUID id=UUID.randomUUID();jdbc.update("INSERT INTO inventory_qc_events(id,lot_id,scope_id,version,actor_id,outcome,evidence_ref,valid_until,effect_id) VALUES (?,?,?,?,?,?,?,?,?)",id,p.lot(),scope,c.expected()+1,actor,outcome,c.id("evidenceRef"),ts(c.time("validUntil")),effect);
                jdbc.update("UPDATE inventory_qc SET event_id=?,version=version+1 WHERE lot_id=?",id,p.lot());
                var b=store.balance(p.lot(),scope);
                if(!outcome.equals("ACCEPTED")&&((BigDecimal)b.get("held")).add((BigDecimal)b.get("committed")).signum()>0) {
                    jdbc.update("UPDATE inventory_balances SET frozen=true,version=version+1 WHERE lot_id=?",p.lot());
                    incident(p,effect,"QUALITY_LOSS",null,at,c.id("evidenceRef"));
                }
                return new Mutation(p.lot(),c.expected()+1);
            }
            case RECORD_INCIDENT -> {
                var b=store.balance(p.lot(),scope);expected(b,c.expected());
                if(!c.id("locationId").equals(b.get("location_id"))||c.time("cutoffAt").isAfter(at))throw InventoryProblem.invalid();
                BigDecimal observed=c.quantity("observedQty");lotQuantity(p,observed);
                if(c.text("kind").equals("COUNT_SHORTAGE")&&observed.compareTo((BigDecimal)b.get("on_hand"))>=0||c.text("kind").equals("MISSING_GOODS")&&observed.signum()!=0)throw InventoryProblem.invalid();
                jdbc.update("UPDATE inventory_balances SET frozen=true,version=version+1 WHERE lot_id=?",p.lot());
                incident(p,effect,c.text("kind"),observed,c.time("cutoffAt"),c.id("evidenceRef"));return new Mutation(p.lot(),c.expected()+1);
            }
            case CORRECT_SOURCE -> {
                approval(actor,c,p);var b=store.balance(p.lot(),scope);expected(b,c.expected());
                var original=store.one("SELECT * FROM inventory_movements WHERE id=? AND scope_id=?",c.id("originalMovementId"),scope);
                if(!"CREDIT".equals(original.get("kind")))throw InventoryProblem.invalid();
                BigDecimal reversed=jdbc.queryForObject("SELECT coalesce(-sum(quantity),0) FROM inventory_movements WHERE original_id=?",BigDecimal.class,c.id("originalMovementId"));
                BigDecimal quantity=c.quantity("quantity");lotQuantity(p,quantity);BigDecimal remaining=((BigDecimal)b.get("on_hand")).subtract(quantity);
                if(reversed.add(quantity).compareTo((BigDecimal)original.get("quantity"))>0)throw new InventoryProblem(ALLOCATION_CONFLICT);
                if(remaining.compareTo(((BigDecimal)b.get("held")).add((BigDecimal)b.get("committed")))<0)throw new InventoryProblem(ALLOCATION_CONFLICT);
                jdbc.update("INSERT INTO inventory_movements(id,scope_id,lot_id,effect_id,kind,quantity,original_id,approval_id) VALUES (?,?,?,?,'REVERSAL',?,?,?)",UUID.randomUUID(),scope,p.lot(),effect,quantity.negate(),c.id("originalMovementId"),p.approval());
                jdbc.update("UPDATE inventory_balances SET on_hand=?,version=version+1 WHERE lot_id=?",remaining,p.lot());return new Mutation(p.lot(),c.expected()+1);
            }
        }
        throw new IllegalStateException("Unknown operation");
    }
    private void lotQuantity(InventoryStore.Plan p,BigDecimal quantity) {
        var line=store.one("SELECT sl.variant_id FROM inventory_lots l JOIN inventory_source_lines sl ON sl.id=l.source_line_id WHERE l.id=? AND l.scope_id=?",p.lot(),p.scope());
        if(line.get("variant_id")!=null&&(quantity.stripTrailingZeros().scale()>0||quantity.compareTo(new BigDecimal("1000000000"))>0))throw new InventoryProblem(QUANTITY_OVERFLOW);
    }
    private void incident(InventoryStore.Plan p,UUID effect,String kind,BigDecimal observed,Instant cutoff,UUID evidence){store.jdbc().update("INSERT INTO inventory_incidents VALUES (?,?,?,?,?,?,?,?)",UUID.randomUUID(),p.lot(),p.scope(),effect,kind,observed,ts(cutoff),evidence);}
    private void approval(UUID actor,InventoryCommand c,InventoryStore.Plan p) {
        var a=store.one("SELECT * FROM inventory_correction_approvals WHERE id=? AND scope_id=?",p.approval(),p.scope());UUID approver=(UUID)a.get("approver_id");
        var lot=store.lot(p.lot(),p.scope());var receipt=store.receipt(p.receipt(),p.scope());
        if(!actor.equals(a.get("requester_id"))||approver.equals(actor)||approver.equals(lot.get("posted_by"))||approver.equals(receipt.get("maker_id")))throw new InventoryProblem(FORBIDDEN);
        if(!c.id("originalMovementId").equals(a.get("original_movement_id"))||!c.id("correctionOccurrenceRef").equals(a.get("occurrence_ref"))||!c.id("evidenceRef").equals(a.get("evidence_ref"))||c.quantity("quantity").compareTo((BigDecimal)a.get("quantity"))!=0)throw new InventoryProblem(FORBIDDEN);
        var user=store.one("SELECT status,security_epoch FROM users WHERE id=?",approver);
        if(!"ACTIVE".equals(user.get("status"))||!a.get("approver_epoch").equals(user.get("security_epoch"))||!time(a.get("valid_until")).isAfter(store.now()))throw new InventoryProblem(FORBIDDEN);
        store.requireGrant(approver,p.scope(),"B2_CORRECTION_APPROVE");
    }
    public Envelope readEffect(Authentication auth,UUID effectId) {
        outermost();if(effectId==null)throw InventoryProblem.invalid();return guarded(()->{
            UUID scope=policy.require().fixedScope();return read.execute(s->{Instant at=store.now();authorize(auth,scope,"B2_RECEIPT_READ");Effect e=store.effect(effectId,scope);String usability="CURRENT_AS_OF";
                if(e.kind().startsWith("RECEIPT_")){if(!e.resultVersion().equals(store.receipt(e.resourceId(),scope).get("version").toString()))usability="STALE";}
                else {var b=store.balance(e.resourceId(),scope);Object version=e.kind().equals("QC_REVIEWED")?store.one("SELECT version FROM inventory_qc WHERE lot_id=?",e.resourceId()).get("version"):b.get("version");if(Boolean.TRUE.equals(b.get("frozen")))usability="FROZEN";else if(!e.resultVersion().equals(version.toString()))usability="STALE";}
                return new Envelope(e,new Observation(at,usability));
            });
        });
    }
    public Availability readAvailability(Authentication auth,String body) {
        outermost();var request=InventoryCommand.ReadRequest.parse(body);return guarded(()->{
            var settings=policy.require();UUID scope=settings.fixedScope();return read.execute(s->{
                Instant at=store.now();authorize(auth,scope,"B2_AVAILABILITY_READ");var result=new ArrayList<Map<String,Object>>();
                for(UUID id:request.lots())result.add(store.one("""
                    SELECT l.id,l.unit_id,b.on_hand,b.held,b.committed,b.frozen,q.version qc_version,e.outcome,e.valid_until,
                           sl.expires_at,src.received_at,i.active ingredient_active,i.unit_id ingredient_unit,sl.ingredient_id,
                           sl.variant_id,v.active variant_active,p.type,mu.dimension
                    FROM inventory_lots l JOIN inventory_source_lines sl ON sl.id=l.source_line_id
                    JOIN inventory_sources src ON src.id=sl.source_id
                    LEFT JOIN inventory_balances b ON b.lot_id=l.id LEFT JOIN inventory_qc q ON q.lot_id=l.id
                    LEFT JOIN inventory_qc_events e ON e.id=q.event_id LEFT JOIN ingredients i ON i.id=sl.ingredient_id
                    LEFT JOIN product_variants v ON v.id=sl.variant_id LEFT JOIN products p ON p.id=v.product_id
                    LEFT JOIN measurement_units mu ON mu.id=l.unit_id WHERE l.id=? AND l.scope_id=?
                    """,id,scope));
                result.sort(Comparator.comparing((Map<String,Object> r)->time(r.get("expires_at"))).thenComparing(r->time(r.get("received_at"))).thenComparing(r->r.get("id").toString()));
                var lots=new ArrayList<Lot>();
                for(var r:result) {
                    String status="INELIGIBLE";
                    if(r.get("on_hand")==null||r.get("qc_version")==null)status="UNKNOWN";
                    else if(Boolean.TRUE.equals(r.get("frozen")))status="FROZEN";
                    else if("ACCEPTED".equals(r.get("outcome"))&&time(r.get("expires_at")).isAfter(request.until())&&time(r.get("valid_until")).isAfter(request.until())&&request.until().isAfter(at)) {
                        boolean master=r.get("ingredient_id")!=null?Boolean.TRUE.equals(r.get("ingredient_active"))&&r.get("unit_id").equals(r.get("ingredient_unit")):
                            Boolean.TRUE.equals(r.get("variant_active"))&&"FINISHED_STOCK_CAKE".equals(r.get("type"))&&"COUNT".equals(r.get("dimension"))&&settings.finishedUnitId().equals(r.get("unit_id"));
                        if(master)status="ELIGIBLE";
                    }
                    String available=status.equals("ELIGIBLE")?plain(((BigDecimal)r.get("on_hand")).subtract((BigDecimal)r.get("held")).subtract((BigDecimal)r.get("committed"))):null;
                    lots.add(new Lot((UUID)r.get("id"),(UUID)r.get("unit_id"),plain(r.get("on_hand")),plain(r.get("held")),plain(r.get("committed")),available,status,r.get("qc_version")==null?null:r.get("qc_version").toString(),time(r.get("expires_at"))));
                }
                return new Availability("1",at,lots,List.of(),false);
            });
        });
    }
    private static String plain(Object v){return v==null?null:((BigDecimal)v).stripTrailingZeros().toPlainString();}
    private <T>T guarded(Supplier<T> call) {
        try{return call.get();}catch(AccessDeniedException denied){security.security(null,"B2_INVENTORY_DENIED","DENIED");throw new InventoryProblem(FORBIDDEN);}
        catch(InventoryProblem failure){if(failure.code()==FORBIDDEN||failure.code()==NOT_FOUND)security.security(null,"B2_INVENTORY_DENIED","DENIED");throw failure;}
        catch(org.springframework.dao.DataAccessException|TransactionException failure){throw new InventoryProblem(RETRY_REQUIRED);}
    }
    private static String sqlState(Throwable e){for(Throwable c=e;c!=null;c=c.getCause())if(c instanceof SQLException s)return s.getSQLState()==null?"":s.getSQLState();return "";}
}
