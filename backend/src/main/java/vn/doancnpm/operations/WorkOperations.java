package vn.doancnpm.operations;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import static vn.doancnpm.operations.OperationsStore.*;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.capacity.domain.*;
import vn.doancnpm.capacity.domain.PlannerModel.*;
import vn.doancnpm.checkout.infrastructure.CheckoutSnapshot;
import vn.doancnpm.payment.domain.*;
import vn.doancnpm.common.pagination.PaginationBounds;

/** W1 releases the exact admitted task graph and authorizes current assigned-only claim. */
@Service
public class WorkOperations {
    public record TaskView(UUID taskId,UUID orderId,String job,UUID taskRef,String stage,String state,String version,
                           UUID bookedEmployee,boolean attended,UUID assignee,Instant scheduledFrom,Instant scheduledUntil,String qcOutcome,boolean packingChecked,boolean physicalOpen,boolean terminal,boolean simulation) {}
    public record Page(List<TaskView> items,int page,int size,long totalElements) {}
    public record Candidate(UUID employeeId,UUID accountId,String displayName) {}
    record Definition(BoundedPlanner.Work work,Plan plan,Task task,UUID staff) {}
    final OperationsStore store;
    public WorkOperations(OperationsStore store){this.store=store;}
    public boolean operationallyActivated(){return false;}
    OperationsPolicy.Settings settings(){var s=store.settings();try{store.schema.requireAssignedWork(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}return s;}
    static void input(UUID id,long version){if(id==null||version<0)throw new PaymentProblem(INVALID_REQUEST);}
    static String body(Object...values){return PaymentModel.JSON.writeValueAsString(Arrays.asList(values));}
    Map<String,Object> task(UUID task,OperationsPolicy.Settings s,boolean lock){return store.one("SELECT * FROM operation_tasks WHERE id=? AND scope_id=?"+(lock?" FOR UPDATE":""),task,s.checkoutScope());}
    TaskView view(Map<String,Object> t){return new TaskView(id(t,"id"),id(t,"order_id"),t.get("job_ref").toString(),id(t,"task_ref"),t.get("stage").toString(),t.get("state").toString(),t.get("version").toString(),id(t,"booked_staff"),attended(t),id(t,"assignee"),((java.sql.Timestamp)t.get("scheduled_from")).toInstant(),((java.sql.Timestamp)t.get("scheduled_until")).toInstant(),(String)t.get("qc_outcome"),t.get("packing_evidence")!=null,Boolean.TRUE.equals(t.get("physical_open")),!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_tasks child CROSS JOIN LATERAL jsonb_array_elements(child.predecessors) edge WHERE child.order_id=? AND child.job_ref=? AND (edge->>'predecessor')::UUID=?)",Boolean.class,t.get("order_id"),t.get("job_ref"),t.get("task_ref"))),true);}
    static boolean attended(Map<String,Object> task){return !Boolean.FALSE.equals(task.get("attended"));}
    void accepted(UUID order,OperationsPolicy.Settings s){if(store.jdbc.queryForList("SELECT order_id FROM operation_orders WHERE order_id=? AND scope_id=? AND state='ACCEPTED'",order,s.checkoutScope()).isEmpty()||store.review(store.source(order,s)))throw new PaymentProblem(NOT_PAYABLE);}
    Member worker(Authentication auth,OperationsPolicy.Settings s,Map<String,Object> task){
        store.identity.requireCurrent(auth);store.identity.requirePermission(auth,"PRODUCTION_ASSIGNED_UPDATE");
        if(!store.identity.actor(auth).equals(task.get("assignee")))throw new PaymentProblem(NOT_FOUND);
        var member=store.member(s,id(task,"employee_id"),store.identity.actor(auth),"PRODUCTION_ASSIGNED_UPDATE");
        if(!member.link().equals(task.get("membership_event"))||member.epoch()!=n(task.get("issued_epoch")))throw new PaymentProblem(FORBIDDEN);
        return member;
    }
    List<Definition> definitions(UUID order){
        var o=store.one("SELECT plan_id,consent_snapshot FROM checkout_orders WHERE id=?",order);
        var consent=PaymentModel.JSON.readTree(o.get("consent_snapshot").toString());
        var works=PaymentModel.JSON.readValue(consent.get("work").toString(),BoundedPlanner.Work[].class);
        var lines=PaymentModel.JSON.readValue(consent.get("lines").toString(),CheckoutSnapshot.Line[].class);
        var bundle=PaymentModel.JSON.readValue(store.jdbc.queryForObject("SELECT payload::text FROM checkout_plan_versions WHERE id=?",String.class,o.get("plan_id")),Bundle.class);
        if(works.length<1||works.length>200)throw new PaymentProblem(INVALID_SOURCE);
        var definitions=new ArrayList<Definition>();
        for(var work:works){
            int ordinal;try{ordinal=Integer.parseInt(work.job().substring(work.job().lastIndexOf(':')+1));}catch(RuntimeException e){throw new PaymentProblem(INVALID_SOURCE);}
            CheckoutSnapshot.Line selected=null;int offset=0;
            for(var line:lines){if(ordinal>=offset&&ordinal<offset+line.quantity()){selected=line;break;}offset+=line.quantity();}
            if(selected==null)throw new PaymentProblem(INVALID_SOURCE);var price=selected.price();
            if(!work.job().equals(price.type()+":"+price.variantId()+":"+ordinal))throw new PaymentProblem(INVALID_SOURCE);
            var signature=new Signature(price.variantId(),price.recipeVersionId(),price.options().stream().map(x->new Choice(x.valueId(),x.quantity())).toList(),price.texts().stream().map(x->x.groupId()).toList());
            var plan=bundle.plans().stream().filter(x->x.signature().equals(signature)).findFirst().orElseThrow(()->new PaymentProblem(INVALID_SOURCE));
            if(plan.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE){ScheduledCakeTiming.requireActivePolicy(store,order);}
            var spec=plan.tasks().stream().filter(x->x.id().equals(work.task())).findFirst().orElseThrow(()->new PaymentProblem(INVALID_SOURCE));
            var needs=spec.needs().stream().filter(x->x.kind()==ResourceKind.STAFF).toList();
            if(needs.isEmpty()&&plan.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE){definitions.add(new Definition(work,plan,spec,null));continue;}
            if(needs.size()!=1)throw new PaymentProblem(INVALID_SOURCE); // Never infer partial or missing attendance.
            var staff=store.jdbc.queryForList("SELECT a.resource_id FROM checkout_resource_allocations a JOIN resources r ON r.id=a.resource_id AND r.kind='STAFF' WHERE a.order_id=? AND a.job_ref=? AND a.need_id=?",UUID.class,order,work.job(),needs.getFirst().id());
            if(staff.size()!=1)throw new PaymentProblem(INVALID_SOURCE);
            definitions.add(new Definition(work,plan,spec,staff.getFirst()));
        }
        return List.copyOf(definitions);
    }
    public Result release(Authentication auth,String key,UUID order,long expectedDecisionVersion){
        store.outermost();PaymentModel.key(key);input(order,expectedDecisionVersion);String body=body("RELEASE",order,expectedDecisionVersion);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();store.authority(auth,s,false);return store.prepare(order,s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var authority=store.authority(auth,s,true);
                var old=store.replay(s.checkoutScope(),store.identity.actor(auth),"RELEASE",key,body);if(old.isPresent())return old.get();accepted(order,s);ScheduledCakeTiming.requireReviewWindow(store,order);
                if(expectedDecisionVersion!=1||!store.jdbc.queryForList("SELECT order_id FROM operation_releases WHERE order_id=?",order).isEmpty())throw new PaymentProblem(REVISION_CONFLICT);
                var definitions=definitions(order);UUID event=UUID.randomUUID();
                store.jdbc.update("INSERT INTO operation_releases VALUES(?,?,?,?)",order,s.checkoutScope(),definitions.size(),event);
                for(var d:definitions){var w=d.work();var p=d.plan();var t=d.task();
                    if(d.staff()==null){
                    store.jdbc.update("INSERT INTO operation_tasks(id,order_id,scope_id,job_ref,task_ref,plan_id,stage,recipe_version,product_kind,scheduled_from,scheduled_until,predecessors,needs,booked_staff,attended,state) VALUES(?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,false,'UNASSIGNED')",UUID.randomUUID(),order,s.checkoutScope(),w.job(),w.task(),p.versionId(),t.stage(),p.signature().recipeVersionId(),p.kind().name(),java.sql.Timestamp.from(w.start()),java.sql.Timestamp.from(w.end()),PaymentModel.JSON.writeValueAsString(t.predecessors()),PaymentModel.JSON.writeValueAsString(t.needs()),d.staff());
                    }else{
                    store.jdbc.update("INSERT INTO operation_tasks(id,order_id,scope_id,job_ref,task_ref,plan_id,stage,recipe_version,product_kind,scheduled_from,scheduled_until,predecessors,needs,booked_staff,state) VALUES(?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,'UNASSIGNED')",UUID.randomUUID(),order,s.checkoutScope(),w.job(),w.task(),p.versionId(),t.stage(),p.signature().recipeVersionId(),p.kind().name(),java.sql.Timestamp.from(w.start()),java.sql.Timestamp.from(w.end()),PaymentModel.JSON.writeValueAsString(t.predecessors()),PaymentModel.JSON.writeValueAsString(t.needs()),d.staff());
                    }
                }
                var result=store.completeWithEvent(event,auth,s,authority,"RELEASE",key,body,order,order,2,"RELEASED");ScheduledCakeTiming.requireReviewWindow(store,order);return result;
            });});
    }
    public Result assign(Authentication auth,String key,UUID task,long expectedVersion,UUID employee,UUID account){
        store.outermost();PaymentModel.key(key);input(task,expectedVersion);if(employee==null||account==null)throw new PaymentProblem(INVALID_REQUEST);
        String body=body("ASSIGN",task,expectedVersion,employee,account);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();store.authority(auth,s,false);return store.prepare(id(task(task,s,false),"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var authority=store.authority(auth,s,true);var current=task(task,s,true);
                var old=store.replay(s.checkoutScope(),store.identity.actor(auth),"ASSIGN",key,body);if(old.isPresent())return old.get();accepted(prep.order(),s);
                if(n(current.get("version"))!=expectedVersion||!Set.of("UNASSIGNED","ASSIGNED","CLAIMED").contains(current.get("state")))throw new PaymentProblem(REVISION_CONFLICT);
                if(attended(current)&&!employee.equals(current.get("booked_staff")))throw new PaymentProblem(FORBIDDEN);
                var member=store.member(s,employee,account,"PRODUCTION_ASSIGNED_UPDATE");
                store.jdbc.update("UPDATE operation_tasks SET state='ASSIGNED',version=version+1,assignee=?,employee_id=?,membership_event=?,issued_epoch=? WHERE id=?",account,employee,member.link(),member.epoch(),task);
                return store.complete(auth,s,authority,"ASSIGN",key,body,prep.order(),task,expectedVersion+1,"ASSIGNED");
            });});
    }
    public Result unassign(Authentication auth,String key,UUID task,long expectedVersion){
        store.outermost();PaymentModel.key(key);input(task,expectedVersion);String body=body("UNASSIGN",task,expectedVersion);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();store.authority(auth,s,false);return store.prepare(id(task(task,s,false),"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var authority=store.authority(auth,s,true);var current=task(task,s,true);
                var old=store.replay(s.checkoutScope(),store.identity.actor(auth),"UNASSIGN",key,body);if(old.isPresent())return old.get();
                if(n(current.get("version"))!=expectedVersion||!Set.of("ASSIGNED","CLAIMED").contains(current.get("state")))throw new PaymentProblem(REVISION_CONFLICT);
                store.jdbc.update("UPDATE operation_tasks SET state='UNASSIGNED',version=version+1,assignee=NULL,employee_id=NULL,membership_event=NULL,issued_epoch=NULL WHERE id=?",task);
                return store.complete(auth,s,authority,"UNASSIGN",key,body,prep.order(),task,expectedVersion+1,"UNASSIGNED");
            });});
    }
    public Result claim(Authentication auth,String key,UUID task,long expectedVersion){
        store.outermost();PaymentModel.key(key);input(task,expectedVersion);String body=body("CLAIM",task,expectedVersion);
        return store.run(()->{var prep=store.read.execute(tx->{var s=settings();var t=task(task,s,false);worker(auth,s,t);return store.prepare(id(t,"order_id"),s);});
            return store.write.execute(tx->{var s=settings();store.lock(auth,prep,s);var t=task(task,s,true);var worker=worker(auth,s,t);
                var old=store.replay(s.checkoutScope(),store.identity.actor(auth),"CLAIM",key,body);if(old.isPresent())return old.get();accepted(prep.order(),s);
                if(n(t.get("version"))!=expectedVersion||!"ASSIGNED".equals(t.get("state")))throw new PaymentProblem(REVISION_CONFLICT);
                store.jdbc.update("UPDATE operation_tasks SET state='CLAIMED',version=version+1 WHERE id=?",task);
                return store.completeWorker(auth,s,worker,"CLAIM",key,body,prep.order(),task,expectedVersion+1,"CLAIMED",()->worker(auth,s,task(task,s,false)));
            });});
    }
    public List<TaskView> orderTasks(Authentication auth,UUID order){store.outermost();input(order,0);return store.run(()->store.read.execute(tx->{var s=settings();store.authority(auth,s,false);store.source(order,s);return store.jdbc.queryForList("SELECT * FROM operation_tasks WHERE scope_id=? AND order_id=? ORDER BY scheduled_from,job_ref,task_ref",s.checkoutScope(),order).stream().map(this::view).toList();}));}
    public List<Candidate> candidates(Authentication auth,UUID task){store.outermost();input(task,0);return store.run(()->store.read.execute(tx->{var s=settings();store.authority(auth,s,false);var t=task(task,s,false);var result=new ArrayList<Candidate>();
        var rows=store.jdbc.queryForList("SELECT l.resource_id,l.user_id FROM resource_account_links l JOIN users u ON u.id=l.user_id JOIN resources r ON r.id=l.resource_id AND r.kind='STAFF' WHERE l.scope_id=? AND l.state='ACTIVE' AND l.issued_epoch=u.security_epoch"+(attended(t)?" AND l.resource_id=?":"")+" ORDER BY l.resource_id,l.user_id LIMIT 100",attended(t)?new Object[]{s.resourceScope(),t.get("booked_staff")}:new Object[]{s.resourceScope()});
        for(var row:rows){UUID employee=id(row,"resource_id"),account=id(row,"user_id");try{store.member(s,employee,account,"PRODUCTION_ASSIGNED_UPDATE");result.add(new Candidate(employee,account,store.jdbc.queryForObject("SELECT display_name FROM users WHERE id=?",String.class,account)));}catch(PaymentProblem e){if(e.code()!=FORBIDDEN)throw e;}}
        return List.copyOf(result);
    }));}
    public record InstructionOption(String group,String value,String quantity){}
    public record InstructionText(String group,String text){}
    public record Instructions(UUID taskId,String productName,String variantName,UUID recipeVersionId,List<InstructionOption> options,List<InstructionText> texts,boolean simulation){}
    public Instructions instructions(Authentication auth,UUID task){store.outermost();input(task,0);return store.run(()->store.read.execute(tx->{var s=settings();var t=task(task,s,false);worker(auth,s,t);
        var consent=PaymentModel.JSON.readTree(store.one("SELECT consent_snapshot FROM checkout_orders WHERE id=?",t.get("order_id")).get("consent_snapshot").toString());
        var lines=PaymentModel.JSON.readValue(consent.get("lines").toString(),CheckoutSnapshot.Line[].class);int ordinal;
        try{String job=t.get("job_ref").toString();ordinal=Integer.parseInt(job.substring(job.lastIndexOf(':')+1));}catch(RuntimeException e){throw new PaymentProblem(INVALID_SOURCE);}
        int offset=0;for(var line:lines){if(ordinal>=offset&&ordinal<offset+line.quantity()){var price=line.price();if(!t.get("job_ref").equals(price.type()+":"+price.variantId()+":"+ordinal))throw new PaymentProblem(INVALID_SOURCE);
            return new Instructions(task,price.productName(),price.variantName(),price.recipeVersionId(),price.options().stream().map(x->new InstructionOption(x.groupName(),x.valueName(),Integer.toString(x.quantity()))).toList(),price.texts().stream().map(x->new InstructionText(x.groupName(),x.text())).toList(),true);
        }offset+=line.quantity();}throw new PaymentProblem(INVALID_SOURCE);
    }));}
    public Page mine(Authentication auth,int page,int size){
        store.outermost();if(!PaginationBounds.valid(page,size))throw new PaymentProblem(INVALID_REQUEST);
        return store.run(()->store.read.execute(tx->{var s=settings();store.identity.requirePermission(auth,"PRODUCTION_ASSIGNED_UPDATE");UUID actor=store.identity.actor(auth);
            String from=" FROM operation_tasks t JOIN resource_account_links l ON l.resource_id=t.employee_id AND l.user_id=t.assignee AND l.scope_id=? AND l.event_id=t.membership_event AND l.state='ACTIVE' JOIN users u ON u.id=t.assignee AND u.security_epoch=t.issued_epoch AND u.security_epoch=l.issued_epoch AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL JOIN resources r ON r.id=t.employee_id AND r.scope_id=l.scope_id AND NOT r.frozen WHERE t.scope_id=? AND t.assignee=?";
            long count=store.jdbc.queryForObject("SELECT count(*)"+from,Long.class,s.resourceScope(),s.checkoutScope(),actor);
            var tasks=store.jdbc.queryForList("SELECT t.*"+from+" ORDER BY t.scheduled_from,t.id LIMIT ? OFFSET ?",s.resourceScope(),s.checkoutScope(),actor,size,(long)page*size).stream().map(this::view).toList();return new Page(tasks,page,size,count);
        }));
    }
}
