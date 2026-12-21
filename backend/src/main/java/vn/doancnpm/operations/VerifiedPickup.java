package vn.doancnpm.operations;
import static vn.doancnpm.operations.OperationsStore.*;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.checkout.infrastructure.CheckoutOccupancy;
import vn.doancnpm.payment.domain.*;

/** Approved DEMO_PICKUP_1. Customer possession proof never substitutes for current staff authority. */
@Service
public class VerifiedPickup {
    public record Result(UUID commandId,UUID orderId,String state,String version,boolean simulation) {}
    public record Proof(UUID proofId,UUID orderId,String token,Instant expiresAt,String revision,boolean simulation) {}
    public record Status(UUID orderId,String state,String version,boolean ready,boolean simulation) {}
    record Grant(UUID id,Member member) {}
    final OperationsStore store;final MaterialWork materials;final CheckoutOccupancy occupancy;
    public VerifiedPickup(OperationsStore store,MaterialWork materials,CheckoutOccupancy occupancy){this.store=store;this.materials=materials;this.occupancy=occupancy;}
    public boolean operationallyActivated(){return false;}
    OperationsPolicy.Settings settings(){var s=materials.settings();try{store.schema.requirePickup(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}return s;}
    static Instant instant(Object value){return ((java.sql.Timestamp)value).toInstant();}
    void owned(Authentication auth,UUID order,OperationsPolicy.Settings s){
        store.identity.requirePermission(auth,"IDENTITY_SELF_READ");UUID actor=store.identity.actor(auth);
        if(store.jdbc.queryForList("SELECT o.id FROM checkout_orders o JOIN users u ON u.id=o.owner_id AND u.email_verified_at IS NOT NULL WHERE o.id=? AND o.scope_id=? AND o.owner_id=?",order,s.checkoutScope(),actor).isEmpty())throw new PaymentProblem(NOT_FOUND);
    }
    Grant authority(Authentication auth,OperationsPolicy.Settings s,UUID exact){
        store.identity.requirePermission(auth,"PICKUP_HANDOVER");UUID actor=store.identity.actor(auth);
        var rows=store.jdbc.queryForList("SELECT * FROM fulfillment_grants WHERE scope_id=? AND subject_id=? AND revoked_at IS NULL AND created_at<=clock_timestamp() AND valid_until>clock_timestamp()"+(exact==null?"":" AND id=?")+" ORDER BY id LIMIT 1"+(org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()?"":" FOR SHARE"),exact==null?new Object[]{s.checkoutScope(),actor}:new Object[]{s.checkoutScope(),actor,exact});
        if(rows.isEmpty())throw new PaymentProblem(FORBIDDEN);var g=rows.getFirst();var member=store.member(s,id(g,"employee_id"),actor,"PICKUP_HANDOVER");
        if(!member.link().equals(g.get("membership_event"))||member.epoch()!=n(g.get("issued_epoch")))throw new PaymentProblem(FORBIDDEN);return new Grant(id(g,"id"),member);
    }
    String secret(Map<String,Object> p){return store.mac("pickup-bearer",WorkOperations.body(p.get("id"),p.get("order_id"),p.get("scope_id"),p.get("owner_id"),p.get("issued_epoch")));}
    Proof proof(UUID command){var p=store.one("SELECT * FROM fulfillment_proofs WHERE id=?",command);return new Proof(command,id(p,"order_id"),secret(p),instant(p.get("expires_at")),p.get("revision").toString(),true);}
    Optional<Result> replay(Authentication auth,OperationsPolicy.Settings s,String op,String key,String body){
        UUID actor=store.identity.actor(auth);var rows=store.jdbc.queryForList("SELECT * FROM fulfillment_commands WHERE scope_id=? AND actor_id=? AND operation=? AND key_mac=?",s.checkoutScope(),actor,op,store.mac("h-key",actor+":"+op+":"+key));
        if(rows.isEmpty())return Optional.empty();var r=rows.getFirst();
        if(!same(r.get("key_check").toString(),store.mac("h-key-check",actor+":"+op+":"+key))||!same(r.get("body_mac").toString(),store.mac("h-body",body))||!same(r.get("body_check").toString(),store.mac("h-body-check",body)))throw new PaymentProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(PaymentModel.JSON.readValue(r.get("response").toString(),Result.class));
    }
    void command(Authentication auth,OperationsPolicy.Settings s,Result result,String op,String key,String body,UUID grant,Instant at){
        UUID actor=store.identity.actor(auth);
        store.jdbc.update("INSERT INTO fulfillment_commands(id,scope_id,order_id,actor_id,operation,grant_id,key_mac,key_check,body_mac,body_check,response,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?::jsonb,?)",result.commandId(),s.checkoutScope(),result.orderId(),actor,op,grant,store.mac("h-key",actor+":"+op+":"+key),store.mac("h-key-check",actor+":"+op+":"+key),store.mac("h-body",body),store.mac("h-body-check",body),PaymentModel.JSON.writeValueAsString(result),java.sql.Timestamp.from(at));
        store.audit.record(actor,"H_"+op,"FULFILLMENT_EFFECT",result.commandId(),"SIMULATED DEMO_PICKUP_1");
    }
    Instant now(){return store.jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();}
    boolean completed(UUID order){return !store.jdbc.queryForList("SELECT order_id FROM fulfillments WHERE order_id=?",order).isEmpty();}
    void pickupChannel(UUID order){if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT to_regclass(current_schema()||'.delivery_admissions') IS NOT NULL",Boolean.class))&&!store.jdbc.queryForList("SELECT order_id FROM delivery_admissions WHERE order_id=?",order).isEmpty())throw new PaymentProblem(NOT_FOUND);}
    public Proof issue(Authentication auth,String key,UUID order){return issueInternal(auth,key,order,false);}
    public Proof issueForDelivery(Authentication auth,String key,UUID order){return issueInternal(auth,key,order,true);}
    private void requireDeliverySchema(){try{store.schema.requireDeliveryOutcome(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}}
    void deliveryProofReady(UUID order,OperationsPolicy.Settings s){
        requireDeliverySchema();ScheduledCakeTiming.requireHandoverWindow(store,order);
        var jobs=store.jdbc.queryForList("SELECT * FROM delivery_jobs WHERE order_id=? AND scope_id=? AND state IN ('COLLECTED','IN_TRANSIT') AND physical_open AND NOT EXISTS(SELECT 1 FROM delivery_incidents WHERE order_id=?)",order,s.checkoutScope(),order);
        if(jobs.size()!=1)throw new PaymentProblem(NOT_PAYABLE);
        var j=jobs.getFirst();var m=store.member(s,id(j,"employee_id"),id(j,"assignee"),"DELIVERY_ASSIGNED_UPDATE");
        if(!m.link().equals(j.get("membership_event"))||m.epoch()!=n(j.get("issued_epoch")))throw new PaymentProblem(NOT_PAYABLE);
        materials.requireReady(order,s);
    }
    private Proof issueInternal(Authentication auth,String key,UUID order,boolean delivery){
        store.outermost();PaymentModel.key(key);WorkOperations.input(order,0);String body=WorkOperations.body(delivery?"DELIVERY_PROOF":"PROOF",order);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();owned(auth,order,s);if(!delivery)pickupChannel(order);else requireDeliverySchema();return store.prepare(order,s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);owned(auth,order,s);
                var prior=replay(auth,s,"PROOF",key,body);if(prior.isPresent())return proof(prior.get().commandId());
                if(completed(order))throw new PaymentProblem(REVISION_CONFLICT);ScheduledCakeTiming.requireHandoverWindow(store,order);if(delivery)deliveryProofReady(order,s);else materials.requireReady(order,s);
                int revision=store.jdbc.queryForObject("SELECT coalesce(max(revision),0)+1 FROM fulfillment_proofs WHERE order_id=?",Integer.class,order);if(revision>100)throw new PaymentProblem(RATE_LIMITED);
                UUID id=UUID.randomUUID(),actor=store.identity.actor(auth);long epoch=store.jdbc.queryForObject("SELECT security_epoch FROM users WHERE id=?",Long.class,actor);Instant at=now();
                var values=new HashMap<String,Object>();values.put("id",id);values.put("order_id",order);values.put("scope_id",s.checkoutScope());values.put("owner_id",actor);values.put("issued_epoch",epoch);
                store.jdbc.update("INSERT INTO fulfillment_proofs VALUES(?,?,?,?,?,?,?,?,?)",id,order,s.checkoutScope(),actor,epoch,revision,store.mac("pickup-check",secret(values)),java.sql.Timestamp.from(at),java.sql.Timestamp.from(at.plusSeconds(600)));
                var result=new Result(id,order,"PROOF_ISSUED",Integer.toString(revision),true);command(auth,s,result,"PROOF",key,body,null,at);
                store.jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");settings();owned(auth,order,s);ScheduledCakeTiming.requireHandoverWindow(store,order);if(delivery)deliveryProofReady(order,s);else materials.requireReady(order,s);return proof(id);
            });});
    }
    void requireProof(UUID order,UUID proof,String token){
        var rows=store.jdbc.queryForList("SELECT p.* FROM fulfillment_proofs p JOIN users u ON u.id=p.owner_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND u.security_epoch=p.issued_epoch WHERE p.id=? AND p.order_id=? AND p.expires_at>clock_timestamp() AND p.revision=(SELECT max(revision) FROM fulfillment_proofs WHERE order_id=?)",proof,order,order);
        if(rows.size()!=1||!same(rows.getFirst().get("token_check").toString(),store.mac("pickup-check",token)))throw new PaymentProblem(NOT_PAYABLE);
    }
    void issueFinished(Authentication auth,OperationsPolicy.Settings s,UUID order){
        for(var a:store.jdbc.queryForList("SELECT a.* FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id WHERE a.order_id=? AND src.ingredient_id IS NULL ORDER BY a.lot_id,a.id",order)){
            UUID lot=id(a,"lot_id"),effect=UUID.randomUUID(),movement=UUID.randomUUID(),actor=store.identity.actor(auth);BigDecimal quantity=(BigDecimal)a.get("quantity");
            var b=store.one("SELECT * FROM inventory_balances WHERE lot_id=? AND scope_id=? FOR UPDATE",lot,s.inventoryScope());
            if(Boolean.TRUE.equals(b.get("frozen"))||((BigDecimal)b.get("on_hand")).compareTo(quantity)<0||((BigDecimal)b.get("committed")).compareTo(quantity)<0)throw new PaymentProblem(NOT_PAYABLE);
            store.jdbc.update("INSERT INTO inventory_effects(id,actor_id,scope_id,kind,lot_id,result_version,completed_at) VALUES(?,?,?,'FINISHED_ISSUED',?,?,clock_timestamp())",effect,actor,s.inventoryScope(),lot,n(b.get("version"))+1);
            store.jdbc.update("INSERT INTO inventory_movements(id,scope_id,lot_id,effect_id,kind,quantity) VALUES(?,?,?,?,'ISSUE',?)",movement,s.inventoryScope(),lot,effect,quantity.negate());
            store.jdbc.update("UPDATE inventory_balances SET on_hand=on_hand-?,committed=committed-?,version=version+1 WHERE lot_id=?",quantity,quantity,lot);
            store.jdbc.update("INSERT INTO fulfillment_issues VALUES(?,?,?,?,?)",a.get("id"),order,s.checkoutScope(),quantity,movement);
            String proof=store.mac("h-inventory-use",order+":"+a.get("id")+":"+effect);
            store.jdbc.update("INSERT INTO inventory_command_receipts VALUES(?,?,'FINISHED_ISSUED',?,?,?,?,1,?)",actor,s.inventoryScope(),proof,store.mac("h-inventory-key-check",proof),store.mac("h-inventory-body",proof),store.mac("h-inventory-body-check",proof),effect);
            store.audit.record(actor,"B2_FINISHED_ISSUED","B2_COMMAND_EFFECT",effect,"SIMULATED DEMO_PICKUP_1 finished-stock issue");
        }
    }
    public Result handover(Authentication auth,String key,UUID order,long version,UUID proof,String token){
        store.outermost();PaymentModel.key(key);WorkOperations.input(order,version);if(proof==null||token==null||!token.matches("[a-f0-9]{128}"))throw new PaymentProblem(INVALID_REQUEST);
        String body=WorkOperations.body("HANDOVER",order,version,proof,token);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();authority(auth,s,null);pickupChannel(order);return store.prepare(order,s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var grant=authority(auth,s,null);
                var prior=replay(auth,s,"HANDOVER",key,body);if(prior.isPresent())return prior.get();
                if(version!=3||completed(order))throw new PaymentProblem(REVISION_CONFLICT);ScheduledCakeTiming.requireHandoverWindow(store,order);materials.requireReady(order,s);requireProof(order,proof,token);
                UUID id=UUID.randomUUID();Instant at=now();var result=new Result(id,order,"COMPLETED", "4",true);
                store.jdbc.update("INSERT INTO fulfillments SELECT ?,?,?,?,event_id FROM operation_readiness WHERE order_id=?",order,s.checkoutScope(),id,proof,order);
                issueFinished(auth,s,order);
                occupancy.publishFulfillment(store.checkoutPolicy.require(),id,store.jdbc.queryForList("SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE order_id=? ORDER BY resource_id",UUID.class,order));
                command(auth,s,result,"HANDOVER",key,body,grant.id(),at);
                store.jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");settings();authority(auth,s,grant.id());requireProof(order,proof,token);materials.requireReady(order,s);ScheduledCakeTiming.requireHandoverWindow(store,order);return result;
            });});
    }
    Status view(UUID order,OperationsPolicy.Settings s){
        if(completed(order))return new Status(order,"COMPLETED","4",false,true);
        var checkout=store.one("SELECT state,version FROM checkout_orders WHERE id=? AND scope_id=?",order,s.checkoutScope());
        if("CANCELLED".equals(checkout.get("state")))return new Status(order,"CANCELLED",Long.toString(n(checkout.get("version"))),false,true);
        try{ScheduledCakeTiming.requireHandoverWindow(store,order);materials.requireReady(order,s);return new Status(order,"READY","3",true,true);}catch(PaymentProblem e){if(e.code()!=NOT_PAYABLE)throw e;return new Status(order,"NOT_READY","3",false,true);}
    }
    public Status mine(Authentication auth,UUID order){store.outermost();WorkOperations.input(order,0);return store.run(()->store.read.execute(tx->{var s=settings();owned(auth,order,s);pickupChannel(order);return view(order,s);}));}
    public Status status(Authentication auth,UUID order){store.outermost();WorkOperations.input(order,0);return store.run(()->store.read.execute(tx->{var s=settings();authority(auth,s,null);store.source(order,s);pickupChannel(order);return view(order,s);}));}
}
