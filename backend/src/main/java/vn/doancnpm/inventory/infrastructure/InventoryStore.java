package vn.doancnpm.inventory.infrastructure;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.doancnpm.inventory.application.*;
import vn.doancnpm.inventory.application.InventoryViews.*;
import vn.doancnpm.inventory.domain.*;
import static vn.doancnpm.inventory.domain.InventoryProblem.Code.*;

/** Scoped SQL only; all mutable Inventory roots are closed behind the User-first scope guard. */
@Repository
public class InventoryStore {
    public record Plan(UUID scope,UUID source,UUID receipt,UUID lot,UUID approval,Set<UUID> users,List<Map<String,Object>> lines,List<InventoryCatalogWitness.Parent> parents) {
        public boolean sameIdentity(Plan p){return Objects.equals(source,p.source)&&Objects.equals(receipt,p.receipt)&&Objects.equals(lot,p.lot)&&Objects.equals(approval,p.approval)&&users.equals(p.users);}
        @Override public String toString(){return "InventoryPlan[restricted]";}
    }
    private final JdbcTemplate jdbc;
    private final InventoryCatalogWitness catalog;
    private final InventoryPolicy policy;
    public InventoryStore(JdbcTemplate jdbc,InventoryCatalogWitness catalog,InventoryPolicy policy){this.jdbc=jdbc;this.catalog=catalog;this.policy=policy;}
    public JdbcTemplate jdbc(){return jdbc;}
    public Instant now(){return jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
    public static Timestamp ts(Instant instant){return instant==null?null:Timestamp.from(instant);}
    public static Instant time(Object value){return value==null?null:((Timestamp)value).toInstant();}
    public Map<String,Object> one(String sql,Object... args){var rows=jdbc.queryForList(sql,args);if(rows.isEmpty())throw InventoryProblem.missing();return rows.getFirst();}
    public void requireGrant(UUID actor,UUID scope,String capability) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM inventory_grants g JOIN users u ON u.id=g.subject_id WHERE g.scope_id=? AND g.subject_id=? AND g.capability=? AND u.status='ACTIVE' AND u.security_epoch=g.issued_epoch AND g.revoked_at IS NULL AND g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp())",Boolean.class,scope,actor,capability)))throw new InventoryProblem(FORBIDDEN);
    }
    public void lockScope(UUID scope){if(jdbc.queryForList("SELECT id FROM inventory_scopes WHERE id=? FOR UPDATE",scope).isEmpty())throw new InventoryProblem(CONFIGURATION_UNAVAILABLE);}
    public Map<String,Object> receipt(UUID id,UUID scope){return one("SELECT * FROM inventory_receipts WHERE id=? AND scope_id=?",id,scope);}
    public Map<String,Object> lot(UUID id,UUID scope){return one("SELECT * FROM inventory_lots WHERE id=? AND scope_id=?",id,scope);}
    public Map<String,Object> balance(UUID id,UUID scope){return one("SELECT * FROM inventory_balances WHERE lot_id=? AND scope_id=?",id,scope);}
    public Plan prepare(InventoryCommand c,UUID scope,boolean collectCatalog) {
        UUID source=null,receipt=c.id("receiptId"),lot=c.id("lotId"),approval=c.id("approvalRef");Set<UUID> users=new HashSet<>();
        if(c.operation()==InventoryCommand.Operation.CREATE_RECEIPT||c.operation()==InventoryCommand.Operation.REVISE_RECEIPT) {
            if(c.text("sourceKind").equals("INTERNAL_FINISHED_BATCH"))throw new InventoryProblem(SOURCE_UNAVAILABLE);
            var rows=jdbc.queryForList("SELECT s.* FROM inventory_sources s JOIN inventory_source_documents d ON d.source_id=s.id AND d.scope_id=s.scope_id WHERE s.scope_id=? AND s.kind=? AND s.party_ref=? AND s.occurrence_ref=? AND d.document_ref=?",scope,c.text("sourceKind"),c.id("sourcePartyRef"),c.id("occurrenceRef"),c.id("documentRef"));
            if(rows.isEmpty())throw new InventoryProblem(SOURCE_UNAVAILABLE);var s=rows.getFirst();source=(UUID)s.get("id");
            if(!Objects.equals(c.time("receivedAt"),time(s.get("received_at")))||!Objects.equals(c.time("cutoffAt"),time(s.get("cutoff_at"))))throw new InventoryProblem(SOURCE_UNAVAILABLE);
        }
        if(c.operation()==InventoryCommand.Operation.CORRECT_SOURCE) {
            var movement=one("SELECT * FROM inventory_movements WHERE id=? AND scope_id=?",c.id("originalMovementId"),scope);lot=(UUID)movement.get("lot_id");
            var a=one("SELECT * FROM inventory_correction_approvals WHERE id=? AND scope_id=?",approval,scope);users.add((UUID)a.get("approver_id"));users.add((UUID)a.get("requester_id"));
        }
        if(lot!=null){var l=lot(lot,scope);receipt=(UUID)l.get("receipt_id");users.add((UUID)l.get("posted_by"));}
        if(receipt!=null){var r=receipt(receipt,scope);users.add((UUID)r.get("maker_id"));if(r.get("posted_by")!=null)users.add((UUID)r.get("posted_by"));if(source==null)source=(UUID)r.get("source_id");}
        if(source==null)throw InventoryProblem.missing();
        var lines=jdbc.queryForList("SELECT * FROM inventory_source_lines WHERE source_id=? AND scope_id=? ORDER BY line_ref",source,scope);
        if(lines.isEmpty()||lines.size()>20||lines.size()!=jdbc.queryForObject("SELECT line_count FROM inventory_sources WHERE id=?",Integer.class,source))throw new InventoryProblem(SOURCE_UNAVAILABLE);
        if(c.lines()!=null) {
            var attested=lines.stream().map(this::line).sorted(Comparator.comparing(l->l.lineRef().toString())).toList();
            if(!attested.equals(c.lines()))throw new InventoryProblem(SOURCE_UNAVAILABLE);
        }
        return new Plan(scope,source,receipt,lot,approval,Set.copyOf(users),List.copyOf(lines),collectCatalog?catalog.prepare(lines):List.of());
    }
    private InventoryCommand.Line line(Map<String,Object> l){return new InventoryCommand.Line((UUID)l.get("line_ref"),l.get("ingredient_id")==null?"FINISHED":"INGREDIENT",(UUID)l.get("ingredient_id"),(UUID)l.get("variant_id"),(UUID)l.get("location_id"),((BigDecimal)l.get("quantity")).stripTrailingZeros().toPlainString(),(UUID)l.get("unit_id"),(UUID)l.get("batch_ref"),time(l.get("expires_at")),(UUID)l.get("evidence_ref"));}
    public void lockCatalog(Plan prepared){catalog.lockAndMatch(prepared.parents());}
    public void validateMasters(Plan p,InventoryPolicy.Settings settings,boolean requireActive) {
        for(var l:p.lines()) {
            if(l.get("ingredient_id")!=null) {
                var ingredient=one("SELECT unit_id,active FROM ingredients WHERE id=?",l.get("ingredient_id"));
                if(!l.get("unit_id").equals(ingredient.get("unit_id")))throw new InventoryProblem(UNIT_MISMATCH);
                if(requireActive&&!Boolean.TRUE.equals(ingredient.get("active")))throw InventoryProblem.stale();
            } else {
                var v=one("SELECT v.active,p.type FROM product_variants v JOIN products p ON p.id=v.product_id WHERE v.id=?",l.get("variant_id"));
                if(!"FINISHED_STOCK_CAKE".equals(v.get("type"))||!settings.finishedUnitId().equals(l.get("unit_id"))||!"COUNT".equals(one("SELECT dimension FROM measurement_units WHERE id=?",l.get("unit_id")).get("dimension")))throw new InventoryProblem(UNIT_MISMATCH);
                BigDecimal q=(BigDecimal)l.get("quantity");if(q.stripTrailingZeros().scale()>0||q.compareTo(new BigDecimal("1000000000"))>0)throw new InventoryProblem(QUANTITY_OVERFLOW);
                if(requireActive&&!Boolean.TRUE.equals(v.get("active")))throw InventoryProblem.stale();
            }
        }
    }
    private String keyDomain(UUID actor,UUID scope,String op){return "b2:key:v1:"+actor+":"+scope+":"+op;}
    public Optional<Effect> replay(UUID actor,UUID scope,String key,InventoryCommand c) {
        String domain=keyDomain(actor,scope,c.operation().kind());
        var rows=jdbc.queryForList("SELECT * FROM inventory_command_receipts WHERE actor_id=? AND scope_id=? AND operation=? AND key_mac=?",actor,scope,c.operation().kind(),policy.mac(domain,key));
        if(rows.isEmpty())return Optional.empty();var r=rows.getFirst();
        if(!policy.mac(domain+":check",key).equals(r.get("key_check_mac"))||!policy.mac("b2:request:v1",c.canonical()).equals(r.get("request_mac"))||!policy.mac("b2:body-check:v1",c.canonical()).equals(r.get("body_mac")))throw new InventoryProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(effect((UUID)r.get("effect_id"),scope));
    }
    public void quota(UUID actor,UUID scope) {
        var r=jdbc.queryForMap("SELECT count(*) total,count(*) FILTER(WHERE completed_at>clock_timestamp()-interval '1 minute') recent FROM inventory_effects WHERE actor_id=? AND scope_id=?",actor,scope);
        if(((Number)r.get("total")).longValue()>=1000||((Number)r.get("recent")).longValue()>=30)throw new InventoryProblem(RATE_LIMITED);
    }
    public Effect effect(UUID id,UUID scope){var e=one("SELECT * FROM inventory_effects WHERE id=? AND scope_id=?",id,scope);return new Effect("1",id,(String)e.get("kind"),(UUID)(e.get("receipt_id")==null?e.get("lot_id"):e.get("receipt_id")),e.get("result_version").toString(),time(e.get("completed_at")));}
    public Effect complete(UUID id,UUID actor,UUID scope,String key,InventoryCommand c,UUID resource,long version,Instant now) {
        boolean receipt=c.operation().kind().startsWith("RECEIPT_");
        jdbc.update("INSERT INTO inventory_effects(id,actor_id,scope_id,kind,receipt_id,lot_id,result_version,completed_at) VALUES (?,?,?,?,?,?,?,?)",id,actor,scope,c.operation().kind(),receipt?resource:null,receipt?null:resource,version,ts(now));
        String domain=keyDomain(actor,scope,c.operation().kind());
        jdbc.update("INSERT INTO inventory_command_receipts(actor_id,scope_id,operation,key_mac,key_check_mac,request_mac,body_mac,canonical_version,effect_id) VALUES (?,?,?,?,?,?,?,1,?)",actor,scope,c.operation().kind(),policy.mac(domain,key),policy.mac(domain+":check",key),policy.mac("b2:request:v1",c.canonical()),policy.mac("b2:body-check:v1",c.canonical()),id);
        return effect(id,scope);
    }
}
