package vn.doancnpm.operations;

import static vn.doancnpm.operations.OperationsStore.*;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.payment.domain.*;

/** Actual demo custody facts. A failed collected delivery retains its physical obligation. */
@Service
public class DeliveryOutcome {
    public record Tracking(UUID orderId,String state,String version,String label,String latitude,String longitude,String feeVnd,boolean reviewRequired,boolean canIssueProof,boolean physicalOpen,java.time.Instant collectedAt,java.time.Instant deliveredAt,boolean simulation) {}
    final DeliveryDispatch dispatch;final OperationsStore store;final VerifiedPickup pickup;
    public DeliveryOutcome(DeliveryDispatch dispatch,VerifiedPickup pickup){this.dispatch=dispatch;this.store=dispatch.store;this.pickup=pickup;}
    OperationsPolicy.Settings settings(){var s=dispatch.settings();try{store.schema.requireDeliveryOutcome(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}return s;}
    void clear(UUID order,OperationsPolicy.Settings s){dispatch.materials.requireReady(order,s);if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_incidents WHERE order_id=?)",Boolean.class,order)))throw new PaymentProblem(NOT_PAYABLE);}
    void available(UUID order,OperationsPolicy.Settings s,Map<String,Object> j){
        UUID employee=id(j,"employee_id");PhysicalUse.requireFree(store,employee,null);availabilitySources(order,s,j);
    }
    void availabilitySources(UUID order,OperationsPolicy.Settings s,Map<String,Object> j){
        UUID employee=id(j,"employee_id");
        // No fabricated ETA: reject every known outstanding future booking on this driver.
        if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.resource_id=? AND a.order_id<>? AND a.end_at>clock_timestamp() AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id))",Boolean.class,employee,order)))throw new PaymentProblem(NOT_PAYABLE);
        if(!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM resource_calendars c JOIN resource_calendar_versions v ON v.id=c.active_version_id JOIN resource_calendar_resolved r ON r.version_id=v.id WHERE c.scope_id=? AND c.resource_id=? AND c.kind='STAFF_SHIFT' AND v.coverage_from<=clock_timestamp() AND v.coverage_until>clock_timestamp() AND r.start_at<=clock_timestamp() AND r.end_at>clock_timestamp() AND r.kind='OPEN' AND r.units>0)",Boolean.class,s.resourceScope(),employee)))throw new PaymentProblem(NOT_PAYABLE);
        // Missing external occupancy is unknown. Require explicit currently certified source.
        if(!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM resource_occupancy_current c JOIN resource_occupancy_versions v ON v.id=c.version_id WHERE c.resource_id=? AND c.scope_id=? AND v.effective_from<=clock_timestamp() AND v.effective_until>clock_timestamp() AND NOT EXISTS(SELECT 1 FROM resource_occupancy_segments seg WHERE seg.version_id=v.id AND seg.end_at>clock_timestamp() AND seg.units>0))",Boolean.class,employee,s.resourceScope())))throw new PaymentProblem(NOT_PAYABLE);
    }
    void issueFinished(Authentication auth,OperationsPolicy.Settings s,UUID order){
        for(var a:store.jdbc.queryForList("SELECT a.* FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id WHERE a.order_id=? AND src.ingredient_id IS NULL ORDER BY a.lot_id,a.id",order)){
            UUID lot=id(a,"lot_id"),effect=UUID.randomUUID(),movement=UUID.randomUUID(),actor=store.identity.actor(auth);BigDecimal quantity=(BigDecimal)a.get("quantity");var b=store.one("SELECT * FROM inventory_balances WHERE lot_id=? AND scope_id=? FOR UPDATE",lot,s.inventoryScope());
            if(Boolean.TRUE.equals(b.get("frozen"))||((BigDecimal)b.get("on_hand")).compareTo(quantity)<0||((BigDecimal)b.get("committed")).compareTo(quantity)<0)throw new PaymentProblem(NOT_PAYABLE);
            store.jdbc.update("INSERT INTO inventory_effects(id,actor_id,scope_id,kind,lot_id,result_version,completed_at) VALUES(?,?,?,'DELIVERY_ISSUED',?,?,clock_timestamp())",effect,actor,s.inventoryScope(),lot,n(b.get("version"))+1);
            store.jdbc.update("INSERT INTO inventory_movements(id,scope_id,lot_id,effect_id,kind,quantity) VALUES(?,?,?,?,'L_ISSUE',?)",movement,s.inventoryScope(),lot,effect,quantity.negate());
            store.jdbc.update("UPDATE inventory_balances SET on_hand=on_hand-?,committed=committed-?,version=version+1 WHERE lot_id=?",quantity,quantity,lot);
            store.jdbc.update("INSERT INTO delivery_issues VALUES(?,?,?,?,?)",a.get("id"),order,s.checkoutScope(),quantity,movement);
            String receipt=store.mac("l-inventory-use",order+":"+a.get("id")+":"+effect);
            store.jdbc.update("INSERT INTO inventory_command_receipts VALUES(?,?,'DELIVERY_ISSUED',?,?,?,?,1,?)",actor,s.inventoryScope(),receipt,store.mac("l-inventory-key-check",receipt),store.mac("l-inventory-body",receipt),store.mac("l-inventory-body-check",receipt),effect);
            store.audit.record(actor,"B2_DELIVERY_ISSUED","B2_COMMAND_EFFECT",effect,"SIMULATED DEMO_DELIVERY_1 finished-stock custody issue");
        }
    }
    public Result collect(Authentication auth,String key,UUID order,long version){return mutate(auth,key,order,version,"COLLECT",null,null,null,null);}
    public Result transit(Authentication auth,String key,UUID order,long version){return mutate(auth,key,order,version,"TRANSIT",null,null,null,null);}
    public Result deliver(Authentication auth,String key,UUID order,long version,UUID proof,String token){if(proof==null||token==null||!token.matches("[a-f0-9]{128}"))throw new PaymentProblem(INVALID_REQUEST);return mutate(auth,key,order,version,"DELIVER",proof,token,null,null);}
    public Result fail(Authentication auth,String key,UUID order,long version,String reason){return mutate(auth,key,order,version,"FAIL",null,null,"FAILED",reason);}
    public Result incident(Authentication auth,String key,UUID order,long version,String kind,String reason){if(kind==null||!Set.of("DAMAGED","ADDRESS_PROBLEM","RECIPIENT_UNAVAILABLE","UNKNOWN").contains(kind))throw new PaymentProblem(INVALID_REQUEST);return mutate(auth,key,order,version,"INCIDENT",null,null,kind,reason);}
    private Result mutate(Authentication auth,String key,UUID order,long version,String op,UUID proof,String token,String kind,String reason){
        store.outermost();PaymentModel.key(key);WorkOperations.input(order,version);if(kind!=null&&(reason==null||reason.isBlank()||reason.length()>500))throw new PaymentProblem(INVALID_REQUEST);
        String body=WorkOperations.body(op,order,version,proof,token,kind,reason);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();dispatch.worker(auth,s,dispatch.job(order,s,false));return store.prepare(order,s);});return store.write.execute(tx->{
            var s=settings();store.lock(auth,prep,s);var old=dispatch.job(order,s,true);dispatch.worker(auth,s,old);var prior=dispatch.replay(auth,s,op,key,body);if(prior.isPresent())return prior.get();if(n(old.get("version"))!=version)throw new PaymentProblem(REVISION_CONFLICT);
            String state=old.get("state").toString();UUID event=UUID.randomUUID();
            switch(op){
                case "COLLECT" -> {if(!state.equals("CLAIMED"))throw new PaymentProblem(REVISION_CONFLICT);ScheduledCakeTiming.requireHandoverWindow(store,order);clear(order,s);available(order,s,old);dispatch.admissions.scope(s,true);
                    store.jdbc.update("UPDATE delivery_jobs SET state='COLLECTED',version=version+1,collected_at=clock_timestamp(),physical_open=true WHERE order_id=?",order);
                    store.jdbc.update("INSERT INTO delivery_collections SELECT j.order_id,j.scope_id,?,j.collected_at,r.event_id FROM delivery_jobs j JOIN operation_readiness r ON r.order_id=j.order_id WHERE j.order_id=?",event,order);issueFinished(auth,s,order);
                    pickup.occupancy.publishDeliveryCollection(store.checkoutPolicy.require(),event,store.jdbc.queryForList("SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE order_id=? ORDER BY resource_id",UUID.class,order));
                }
                case "TRANSIT" -> {if(!state.equals("COLLECTED"))throw new PaymentProblem(REVISION_CONFLICT);store.jdbc.update("UPDATE delivery_jobs SET state='IN_TRANSIT',version=version+1 WHERE order_id=?",order);}
                case "DELIVER" -> {if(!state.equals("IN_TRANSIT"))throw new PaymentProblem(REVISION_CONFLICT);ScheduledCakeTiming.requireHandoverWindow(store,order);clear(order,s);pickup.requireProof(order,proof,token);store.jdbc.update("UPDATE delivery_jobs SET state='DELIVERED',version=version+1,delivered_at=clock_timestamp(),physical_open=false WHERE order_id=?",order);store.jdbc.update("INSERT INTO delivery_completions VALUES(?,?,?,?)",order,s.checkoutScope(),proof,event);}
                case "FAIL" -> {if(!Set.of("ASSIGNED","CLAIMED","COLLECTED","IN_TRANSIT").contains(state))throw new PaymentProblem(REVISION_CONFLICT);store.jdbc.update("UPDATE delivery_jobs SET state='FAILED',version=version+1 WHERE order_id=?",order);}
                case "INCIDENT" -> {if(state.equals("UNASSIGNED"))throw new PaymentProblem(REVISION_CONFLICT);store.jdbc.update("UPDATE delivery_jobs SET version=version+1 WHERE order_id=?",order);}
                default -> throw new PaymentProblem(INVALID_REQUEST);
            }
            if(kind!=null)store.jdbc.update("INSERT INTO delivery_incidents VALUES(?,?,?,?,?,?)",UUID.randomUUID(),order,s.checkoutScope(),event,kind,reason);
            var result=dispatch.completeWithEvent(auth,s,order,op,key,body,null,old,reason,null,event,proof==null?Map.of():Map.of("proofId",proof));dispatch.worker(auth,s,dispatch.job(order,s,false));
            if(op.equals("COLLECT")||op.equals("DELIVER"))ScheduledCakeTiming.requireHandoverWindow(store,order);
            if(op.equals("COLLECT")){clear(order,s);availabilitySources(order,s,old);dispatch.admissions.scope(s,false);}if(op.equals("DELIVER")){clear(order,s);pickup.requireProof(order,proof,token);}return result;
        });});
    }
    public Tracking mine(Authentication auth,UUID order){store.outermost();WorkOperations.input(order,0);return store.run(()->store.read.execute(tx->{var s=settings();pickup.owned(auth,order,s);var d=dispatch.channel(order,s);var j=dispatch.job(order,s,false);var pin=PaymentModel.JSON.readTree(d.get("snapshot").toString());boolean proof=false;try{pickup.deliveryProofReady(order,s);proof=true;}catch(PaymentProblem e){if(!Set.of(NOT_PAYABLE,FORBIDDEN).contains(e.code()))throw e;}
        String state=j.get("state").toString();if(state.equals("UNASSIGNED")){String checkout=store.one("SELECT state FROM checkout_orders WHERE id=?",order).get("state").toString();state=checkout.equals("AWAITING_PAYMENT")?"AWAITING_PAYMENT":checkout.equals("EXPIRED")?"PAYMENT_EXPIRED":checkout.equals("CANCELLED")?"CANCELLED":"WAITING_FOR_DISPATCH";}
        boolean review=Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_incidents WHERE order_id=?)",Boolean.class,order));
        if(Set.of("ASSIGNED","CLAIMED","COLLECTED","IN_TRANSIT","FAILED").contains(state))try{dispatch.materials.requireReady(order,s);}catch(PaymentProblem e){if(e.code()!=NOT_PAYABLE)throw e;review=true;}
        return new Tracking(order,state,j.get("version").toString(),pin.get("label").asString(),pin.get("latitude").asString(),pin.get("longitude").asString(),d.get("fee_vnd").toString(),review,proof,Boolean.TRUE.equals(j.get("physical_open")),j.get("collected_at")==null?null:VerifiedPickup.instant(j.get("collected_at")),j.get("delivered_at")==null?null:VerifiedPickup.instant(j.get("delivered_at")),true);
    }));}
}
