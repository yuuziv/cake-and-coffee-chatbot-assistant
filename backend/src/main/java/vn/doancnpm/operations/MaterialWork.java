package vn.doancnpm.operations;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import static vn.doancnpm.operations.OperationsStore.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.capacity.domain.PlannerModel.*;
import vn.doancnpm.payment.domain.*;

/** DEMO_WORK_1: consume only immutable allocated raw/packaging quantities, once at start. */
@Service
public class MaterialWork {
    public record Status(UUID orderId,String state,String version,int requiredTasks,int completedTasks,boolean ready,boolean canMarkReady,boolean reviewRequired,boolean simulation) {}
    record Demand(UUID task,UUID ingredient,UUID unit,Instant until,BigDecimal quantity) {}
    record Binding(UUID task,UUID allocation,BigDecimal quantity) {}
    private final OperationsStore store;
    private final WorkOperations work;
    private final WorkStartGate startGate;
    public MaterialWork(OperationsStore store,WorkOperations work,WorkStartGate startGate){this.store=store;this.work=work;this.startGate=startGate;}
    public boolean operationallyActivated(){return false;}
    OperationsPolicy.Settings settings(){var s=work.settings();try{store.schema.requireMaterialWork(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}return s;}
    private static Instant time(Object x){return ((java.sql.Timestamp)x).toInstant();}
    private static BigDecimal amount(Object x){return (BigDecimal)x;}
    private void sourceGate(UUID order,OperationsPolicy.Settings s){work.accepted(order,s);ScheduledCakeTiming.requireActivePolicy(store,order);var source=store.source(order,s);
        if(store.jdbc.queryForList("SELECT id FROM payment_source_keys WHERE id=? AND revoked_at IS NULL AND created_at<=clock_timestamp() AND valid_until>clock_timestamp()"+(org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()?"":" FOR SHARE"),source.get("source_key")).isEmpty())throw new PaymentProblem(NOT_PAYABLE);
    }
    private boolean stockSafeNow(UUID order){
        return Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT settlement_safe_stock(?)",Boolean.class,order)) && !Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines s ON s.id=l.source_line_id JOIN inventory_qc q ON q.lot_id=l.id JOIN inventory_qc_events e ON e.id=q.event_id WHERE a.order_id=? AND (s.expires_at<=clock_timestamp() OR e.valid_until<=clock_timestamp()))",Boolean.class,order));
    }
    private void stockSafe(UUID order){if(!stockSafeNow(order))throw new PaymentProblem(NOT_PAYABLE);}
    private void resourcesSafe(Map<String,Object> task){
        UUID order=id(task,"order_id"),target=id(task,"id");
        PhysicalUse.requireFree(store,id(task,"employee_id"),target);
        if(WorkOperations.attended(task)&&!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM checkout_resource_allocations a WHERE a.order_id=? AND a.job_ref=? AND a.resource_id=? AND a.start_at=? AND a.end_at=? AND a.units=1 AND EXISTS(SELECT 1 FROM jsonb_array_elements(?::jsonb) n WHERE (n->>'id')::UUID=a.need_id AND n->>'kind'='STAFF'))",Boolean.class,order,task.get("job_ref"),task.get("booked_staff"),task.get("scheduled_from"),task.get("scheduled_until"),task.get("needs").toString())))throw new PaymentProblem(INVALID_SOURCE);
        if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM jsonb_array_elements(?::jsonb) edge WHERE NOT EXISTS(SELECT 1 FROM operation_tasks predecessor WHERE predecessor.order_id=? AND predecessor.job_ref=? AND predecessor.task_ref=(edge->>'predecessor')::UUID AND predecessor.state='DONE' AND predecessor.qc_outcome='PASS' AND (edge->>'maxWaitSeconds' IS NULL OR clock_timestamp()<=predecessor.finished_at+((edge->>'maxWaitSeconds')::BIGINT*interval '1 second'))))",Boolean.class,task.get("predecessors").toString(),order,task.get("job_ref"))))throw new PaymentProblem(NOT_PAYABLE);
        var resources=store.jdbc.queryForList("SELECT a.resource_id,sum(a.units) required,r.units,r.frozen FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id WHERE a.order_id=? AND a.job_ref=? AND EXISTS(SELECT 1 FROM jsonb_array_elements(?::jsonb) n WHERE (n->>'id')::UUID=a.need_id) GROUP BY a.resource_id,r.units,r.frozen ORDER BY a.resource_id",order,task.get("job_ref"),task.get("needs").toString());
        for(var resource:resources){
            long used=store.jdbc.queryForObject("SELECT coalesce(sum(a.units),0) FROM operation_tasks t JOIN checkout_resource_allocations a ON a.order_id=t.order_id AND a.job_ref=t.job_ref WHERE t.physical_open AND t.id<>? AND a.resource_id=? AND EXISTS(SELECT 1 FROM jsonb_array_elements(t.needs) n WHERE (n->>'id')::UUID=a.need_id)",Long.class,target,resource.get("resource_id"));
            if(Boolean.TRUE.equals(resource.get("frozen"))||used+n(resource.get("required"))>n(resource.get("units")))throw new PaymentProblem(NOT_PAYABLE);
        }
        if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id CROSS JOIN LATERAL jsonb_array_elements(a.skills) skill WHERE a.order_id=? AND a.job_ref=? AND EXISTS(SELECT 1 FROM jsonb_array_elements(?::jsonb) n WHERE (n->>'id')::UUID=a.need_id) AND NOT EXISTS(SELECT 1 FROM resource_qualification_entries q WHERE q.version_id=r.qualification_version_id AND q.skill_ref=(skill->>'id')::UUID AND q.level>=(skill->>'level')::INT AND q.valid_from<=a.start_at AND q.valid_until>=a.end_at AND q.valid_until>clock_timestamp()))",Boolean.class,order,task.get("job_ref"),task.get("needs").toString())))throw new PaymentProblem(NOT_PAYABLE);
    }
    private List<Demand> demands(UUID order){
        var definitions=work.definitions(order);var result=new ArrayList<Demand>();
        for(var d:definitions){var t=store.one("SELECT id FROM operation_tasks WHERE order_id=? AND job_ref=? AND task_ref=?",order,d.work().job(),d.work().task());UUID task=id(t,"id");var plan=d.plan();Instant until=d.work().end();
            if(plan.kind()!=ProductKind.FINISHED_STOCK_CAKE && d.task().id().equals(plan.recipeTaskId())){
                for(var line:store.jdbc.queryForList("SELECT line.ingredient_id,u.id unit_id,line.quantity FROM recipe_lines line JOIN measurement_units u ON u.code=line.unit_code WHERE line.recipe_version_id=? ORDER BY line.ingredient_id",plan.signature().recipeVersionId()))result.add(new Demand(task,id(line,"ingredient_id"),id(line,"unit_id"),until,amount(line.get("quantity"))));
            }
            for(var use:plan.baseUses())if(use.taskId().equals(d.task().id()))result.add(demand(task,use,until,1));
            for(var supplement:plan.supplements()){
                int count=supplement.kind()==SelectionKind.TEXT_PRESENT?1:plan.signature().choices().stream().filter(c->c.valueId().equals(supplement.selectionId())).findFirst().orElseThrow(()->new PaymentProblem(INVALID_SOURCE)).quantity();
                for(var use:supplement.uses())if(use.taskId().equals(d.task().id()))result.add(demand(task,use,until,count));
            }
        }
        if(result.size()>1000)throw new PaymentProblem(INVALID_SOURCE);return result.stream().sorted(Comparator.comparing(Demand::until).thenComparing(d->d.task().toString()).thenComparing(d->d.ingredient().toString()).thenComparing(d->d.unit().toString())).toList();
    }
    private Demand demand(UUID task,Use use,Instant until,int count){if(use.material().kind()!=MaterialKind.INGREDIENT)throw new PaymentProblem(INVALID_SOURCE);return new Demand(task,use.material().masterId(),use.material().unitId(),until,new BigDecimal(use.amount()).multiply(BigDecimal.valueOf(count)));}
    private void materialPlan(UUID order,OperationsPolicy.Settings s,UUID event){
        if(!store.jdbc.queryForList("SELECT order_id FROM operation_material_plans WHERE order_id=?",order).isEmpty())return;
        var rows=store.jdbc.queryForList("SELECT a.*,source.ingredient_id,source.expires_at FROM checkout_stock_allocations a JOIN inventory_lots l ON l.id=a.lot_id JOIN inventory_source_lines source ON source.id=l.source_line_id WHERE a.order_id=? AND source.ingredient_id IS NOT NULL ORDER BY source.expires_at,l.id,a.id",order);
        var remaining=new HashMap<UUID,BigDecimal>();for(var row:rows)remaining.put(id(row,"id"),amount(row.get("quantity")));
        var bound=new LinkedHashMap<String,Binding>();
        for(var demand:demands(order)){BigDecimal missing=demand.quantity();for(var row:rows){UUID allocation=id(row,"id");if(missing.signum()==0)break;
                if(!demand.ingredient().equals(row.get("ingredient_id"))||!demand.unit().equals(row.get("unit_id"))||!demand.until().equals(time(row.get("required_until"))))continue;
                BigDecimal take=remaining.get(allocation).min(missing);if(take.signum()==0)continue;
                String key=demand.task()+":"+allocation;var previous=bound.get(key);bound.put(key,new Binding(demand.task(),allocation,previous==null?take:previous.quantity().add(take)));remaining.put(allocation,remaining.get(allocation).subtract(take));missing=missing.subtract(take);
            }if(missing.signum()!=0)throw new PaymentProblem(INVALID_SOURCE);
        }
        if(bound.size()>2000||remaining.values().stream().anyMatch(q->q.signum()!=0))throw new PaymentProblem(INVALID_SOURCE);
        store.jdbc.update("INSERT INTO operation_material_plans VALUES(?,?,?,?)",order,s.checkoutScope(),bound.size(),event);
        for(var binding:bound.values())store.jdbc.update("INSERT INTO operation_material_bindings VALUES(?,?,?,?,?)",binding.task(),binding.allocation(),order,s.checkoutScope(),binding.quantity());
    }
    private void consume(Authentication auth,OperationsPolicy.Settings s,UUID task,UUID order){
        for(var binding:store.jdbc.queryForList("SELECT b.*,a.lot_id FROM operation_material_bindings b JOIN checkout_stock_allocations a ON a.id=b.allocation_id WHERE b.task_id=? ORDER BY a.lot_id,a.id",task)){
            UUID effect=UUID.randomUUID(),movement=UUID.randomUUID(),actor=store.identity.actor(auth),lot=id(binding,"lot_id");BigDecimal quantity=amount(binding.get("quantity"));
            var balance=store.one("SELECT * FROM inventory_balances WHERE lot_id=? AND scope_id=? FOR UPDATE",lot,s.inventoryScope());
            if(Boolean.TRUE.equals(balance.get("frozen"))||amount(balance.get("committed")).compareTo(quantity)<0||amount(balance.get("on_hand")).compareTo(quantity)<0)throw new PaymentProblem(NOT_PAYABLE);
            long version=n(balance.get("version"))+1;
            store.jdbc.update("INSERT INTO inventory_effects(id,actor_id,scope_id,kind,lot_id,result_version,completed_at) VALUES(?,?,?,'WORK_USED',?,?,clock_timestamp())",effect,actor,s.inventoryScope(),lot,version);
            store.jdbc.update("INSERT INTO inventory_movements(id,scope_id,lot_id,effect_id,kind,quantity) VALUES(?,?,?,?,'CONSUME',?)",movement,s.inventoryScope(),lot,effect,quantity.negate());
            store.jdbc.update("UPDATE inventory_balances SET on_hand=on_hand-?,committed=committed-?,version=version+1 WHERE lot_id=?",quantity,quantity,lot);
            store.jdbc.update("INSERT INTO operation_consumptions VALUES(?,?,?,?,?,?)",task,binding.get("allocation_id"),order,s.checkoutScope(),quantity,movement);
            String proof=store.mac("inventory-use",task+":"+binding.get("allocation_id")+":"+effect);
            store.jdbc.update("INSERT INTO inventory_command_receipts VALUES(?,?,'WORK_USED',?,?,?,?,1,?)",actor,s.inventoryScope(),proof,store.mac("inventory-key-check",proof),store.mac("inventory-body",proof),store.mac("inventory-body-check",proof),effect);
            store.audit.record(actor,"B2_WORK_USED","B2_COMMAND_EFFECT",effect,"SIMULATED DEMO_WORK_1 allocated consumption");
        }
    }
    public Result start(Authentication auth,String key,UUID task,long version){
        store.outermost();PaymentModel.key(key);WorkOperations.input(task,version);String body=WorkOperations.body("START",task,version);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();var t=work.task(task,s,false);work.worker(auth,s,t);return store.prepare(id(t,"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var t=work.task(task,s,true);var worker=work.worker(auth,s,t);
                var prior=store.replay(s.checkoutScope(),store.identity.actor(auth),"START",key,body);if(prior.isPresent())return prior.get();
                if(n(t.get("version"))!=version||!"CLAIMED".equals(t.get("state")))throw new PaymentProblem(REVISION_CONFLICT);
                startGate.requireDue(time(t.get("scheduled_from")),time(t.get("scheduled_until")));sourceGate(prep.order(),s);stockSafe(prep.order());resourcesSafe(t);
                UUID event=UUID.randomUUID();materialPlan(prep.order(),s,event);
                store.jdbc.update("UPDATE operation_tasks SET state='RUNNING',version=version+1,started_at=clock_timestamp(),physical_open=true WHERE id=?",task);
                consume(auth,s,task,prep.order());
                return store.completeWorkerEvent(event,auth,s,worker,"START",key,body,prep.order(),task,version+1,"RUNNING",Map.of(),()->{work.worker(auth,s,work.task(task,s,false));sourceGate(prep.order(),s);stockSafe(prep.order());resourcesSafe(t);startGate.requireDue(time(t.get("scheduled_from")),time(t.get("scheduled_until")));});
            });});
    }
    private static void note(String note){if(note==null||note.isBlank()||note.length()>500)throw new PaymentProblem(INVALID_REQUEST);}
    public Result finish(Authentication auth,String key,UUID task,long version,String qc,boolean packed,String note){
        store.outermost();PaymentModel.key(key);WorkOperations.input(task,version);note(note);if(!Set.of("PASS","FAIL").contains(qc)||("FAIL".equals(qc)&&packed))throw new PaymentProblem(INVALID_REQUEST);String body=WorkOperations.body("FINISH",task,version,qc,packed,note);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();var t=work.task(task,s,false);work.worker(auth,s,t);return store.prepare(id(t,"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var t=work.task(task,s,true);var worker=work.worker(auth,s,t);
                var prior=store.replay(s.checkoutScope(),store.identity.actor(auth),"FINISH",key,body);if(prior.isPresent())return prior.get();
                if(n(t.get("version"))!=version||!"RUNNING".equals(t.get("state")))throw new PaymentProblem(REVISION_CONFLICT);
                PhysicalUse.requireFree(store,id(t,"employee_id"),task);
                if(packed&&Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_tasks t CROSS JOIN LATERAL jsonb_array_elements(t.predecessors) edge WHERE t.order_id=? AND t.job_ref=? AND (edge->>'predecessor')::UUID=?)",Boolean.class,prep.order(),t.get("job_ref"),t.get("task_ref"))))throw new PaymentProblem(INVALID_REQUEST);
                UUID event=UUID.randomUUID();String state=qc.equals("PASS")?"DONE":"BLOCKED";
                store.jdbc.update("UPDATE operation_tasks SET state=?,version=version+1,finished_at=clock_timestamp(),physical_open=false,qc_outcome=?,qc_evidence=?,packing_evidence=? WHERE id=?",state,qc,event,packed?event:null,task);
                if(qc.equals("FAIL"))store.jdbc.update("INSERT INTO operation_work_incidents VALUES(?,?,?,'QC_FAILED',?,?)",UUID.randomUUID(),task,s.checkoutScope(),note,event);
                return store.completeWorkerEvent(event,auth,s,worker,"FINISH",key,body,prep.order(),task,version+1,state,Map.of("qcOutcome",qc,"packingChecked",packed,"note",note),()->{work.worker(auth,s,work.task(task,s,false));PhysicalUse.requireFree(store,id(t,"employee_id"),task);});
            });});
    }
    public Result pack(Authentication auth,String key,UUID task,long version,String note){
        store.outermost();PaymentModel.key(key);WorkOperations.input(task,version);note(note);String body=WorkOperations.body("PACK",task,version,note);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();var t=work.task(task,s,false);work.worker(auth,s,t);return store.prepare(id(t,"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var t=work.task(task,s,true);var worker=work.worker(auth,s,t);
                var prior=store.replay(s.checkoutScope(),store.identity.actor(auth),"PACK",key,body);if(prior.isPresent())return prior.get();
                if(n(t.get("version"))!=version||!"DONE".equals(t.get("state"))||!"PASS".equals(t.get("qc_outcome"))||t.get("packing_evidence")!=null)throw new PaymentProblem(REVISION_CONFLICT);
                if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_tasks t CROSS JOIN LATERAL jsonb_array_elements(t.predecessors) edge WHERE t.order_id=? AND t.job_ref=? AND (edge->>'predecessor')::UUID=?)",Boolean.class,prep.order(),t.get("job_ref"),t.get("task_ref"))))throw new PaymentProblem(INVALID_REQUEST);
                PhysicalUse.requireFree(store,id(t,"employee_id"),task);
                UUID event=UUID.randomUUID();store.jdbc.update("UPDATE operation_tasks SET version=version+1,packing_evidence=? WHERE id=?",event,task);
                return store.completeWorkerEvent(event,auth,s,worker,"PACK",key,body,prep.order(),task,version+1,"DONE",Map.of("qcOutcome","PASS","packingChecked",true,"note",note),()->{work.worker(auth,s,work.task(task,s,false));PhysicalUse.requireFree(store,id(t,"employee_id"),task);});
            });});
    }
    public Result incident(Authentication auth,String key,UUID task,long version,String kind,String reason){
        store.outermost();PaymentModel.key(key);WorkOperations.input(task,version);note(reason);if(kind==null||!Set.of("SHORTAGE","EXCESS","DAMAGED","QC_FAILED","OVERRUN").contains(kind))throw new PaymentProblem(INVALID_REQUEST);String body=WorkOperations.body("INCIDENT",task,version,kind,reason);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();var t=work.task(task,s,false);work.worker(auth,s,t);return store.prepare(id(t,"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var t=work.task(task,s,true);var worker=work.worker(auth,s,t);
                var prior=store.replay(s.checkoutScope(),store.identity.actor(auth),"INCIDENT",key,body);if(prior.isPresent())return prior.get();
                if(n(t.get("version"))!=version||!Set.of("ASSIGNED","CLAIMED","RUNNING","DONE").contains(t.get("state")))throw new PaymentProblem(REVISION_CONFLICT);
                UUID event=UUID.randomUUID();store.jdbc.update("UPDATE operation_tasks SET state='BLOCKED',version=version+1 WHERE id=?",task);
                store.jdbc.update("INSERT INTO operation_work_incidents VALUES(?,?,?,?,?,?)",UUID.randomUUID(),task,s.checkoutScope(),kind,reason,event);
                return store.completeWorkerEvent(event,auth,s,worker,"INCIDENT",key,body,prep.order(),task,version+1,"BLOCKED",Map.of(),()->work.worker(auth,s,work.task(task,s,false)));
            });});
    }
    private boolean ready(UUID order){return Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_tasks WHERE order_id=?) AND NOT EXISTS(SELECT 1 FROM operation_tasks WHERE order_id=? AND (state<>'DONE' OR qc_outcome IS DISTINCT FROM 'PASS' OR physical_open)) AND NOT EXISTS(SELECT 1 FROM operation_tasks t WHERE t.order_id=? AND NOT EXISTS(SELECT 1 FROM operation_tasks p WHERE p.order_id=t.order_id AND p.job_ref=t.job_ref AND p.packing_evidence IS NOT NULL)) AND NOT EXISTS(SELECT 1 FROM operation_work_incidents i JOIN operation_tasks t ON t.id=i.task_id WHERE t.order_id=?)",Boolean.class,order,order,order,order));}
    public Result ready(Authentication auth,String key,UUID order,long version){
        store.outermost();PaymentModel.key(key);WorkOperations.input(order,version);String body=WorkOperations.body("READY",order,version);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();store.authority(auth,s,false);return store.prepare(order,s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var authority=store.authority(auth,s,true);
                var prior=store.replay(s.checkoutScope(),store.identity.actor(auth),"READY",key,body);if(prior.isPresent())return prior.get();sourceGate(order,s);stockSafe(order);
                if(version!=2||!store.jdbc.queryForList("SELECT order_id FROM operation_readiness WHERE order_id=?",order).isEmpty())throw new PaymentProblem(REVISION_CONFLICT);
                if(!ready(order))throw new PaymentProblem(NOT_PAYABLE);
                UUID event=UUID.randomUUID();store.jdbc.update("INSERT INTO operation_readiness SELECT ?,?,jsonb_agg(jsonb_build_object('task',id,'version',version::TEXT,'qc',qc_evidence,'packing',packing_evidence) ORDER BY id),? FROM operation_tasks WHERE order_id=?",order,s.checkoutScope(),event,order);
                var result=store.completeWithEvent(event,auth,s,authority,"READY",key,body,order,order,3,"READY");
                sourceGate(order,s);stockSafe(order);return result;
            });});
    }
    void requireReady(UUID order,OperationsPolicy.Settings s){sourceGate(order,s);stockSafe(order);
        if(store.jdbc.queryForList("SELECT order_id FROM operation_readiness WHERE order_id=? AND scope_id=?",order,s.checkoutScope()).isEmpty()||!ready(order))throw new PaymentProblem(NOT_PAYABLE);
    }
    public Status status(Authentication auth,UUID order){store.outermost();WorkOperations.input(order,0);return store.run(()->store.read.execute(tx->{var s=settings();store.authority(auth,s,false);var source=store.source(order,s);boolean review=store.review(source)||ScheduledCakeTiming.policyRequiresReview(store,order)||!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM payment_source_keys WHERE id=? AND revoked_at IS NULL AND valid_until>clock_timestamp())",Boolean.class,source.get("source_key")))||!stockSafeNow(order)||Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_work_incidents i JOIN operation_tasks t ON t.id=i.task_id WHERE t.order_id=?)",Boolean.class,order));
        int required=store.jdbc.queryForObject("SELECT count(*) FROM operation_tasks WHERE order_id=?",Integer.class,order),done=store.jdbc.queryForObject("SELECT count(*) FROM operation_tasks WHERE order_id=? AND state='DONE' AND qc_outcome='PASS'",Integer.class,order);
        boolean attested=!store.jdbc.queryForList("SELECT order_id FROM operation_readiness WHERE order_id=?",order).isEmpty();boolean fulfilled=Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT to_regclass(current_schema()||'.fulfillments') IS NOT NULL",Boolean.class))&&!store.jdbc.queryForList("SELECT order_id FROM fulfillments WHERE order_id=?",order).isEmpty();fulfilled=fulfilled||(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT to_regclass(current_schema()||'.delivery_completions') IS NOT NULL",Boolean.class))&&!store.jdbc.queryForList("SELECT order_id FROM delivery_completions WHERE order_id=?",order).isEmpty());boolean ready=attested&&!review&&!fulfilled&&ready(order);String state=fulfilled?"COMPLETED":review?"REVIEW_REQUIRED":ready?"READY":Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_tasks WHERE order_id=? AND started_at IS NOT NULL)",Boolean.class,order))?"IN_PROGRESS":required>0?"RELEASED":"NOT_RELEASED";
        return new Status(order,state,attested?"3":"2",required,done,ready,!fulfilled&&!attested&&!review&&ready(order),review,true);
    }));}
}
