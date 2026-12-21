package vn.doancnpm.operations;

import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.infrastructure.CheckoutLocks;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.payment.application.PaymentPolicy;
import vn.doancnpm.payment.domain.*;
import vn.doancnpm.payment.infrastructure.PaymentStore;

/** Caller-owned explicit transaction protocol; no HTTP/session/role provisioning authority. */
@Component
public class OperationsStore {
    public record Result(UUID eventId,UUID orderId,UUID targetId,String state,String version,boolean simulation) {}
    record Member(UUID employee,UUID account,UUID physical,UUID link,long epoch) {}
    record Authority(UUID grant,Member member) {}
    record Prepared(UUID order,UUID owner,Set<UUID> links) {}
    final JdbcTemplate jdbc;
    final OperationsPolicy policy;
    final PaymentPolicy paymentPolicy;
    final CheckoutPolicy checkoutPolicy;
    final PaymentStore payments;
    final CheckoutLocks locks;
    final IdentityWriteFence identity;
    final SchemaCompatibility schema;
    final BusinessAudit audit;
    final TransactionTemplate read,write;
    public OperationsStore(JdbcTemplate jdbc,OperationsPolicy policy,PaymentPolicy paymentPolicy,
            CheckoutPolicy checkoutPolicy,PaymentStore payments,CheckoutLocks locks,IdentityWriteFence identity,
            SchemaCompatibility schema,BusinessAudit audit,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.policy=policy;this.paymentPolicy=paymentPolicy;this.checkoutPolicy=checkoutPolicy;
        this.payments=payments;this.locks=locks;this.identity=identity;this.schema=schema;this.audit=audit;
        read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    void outermost(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Operations require an outermost transaction");}
    static long n(Object x){return ((Number)x).longValue();}
    static UUID id(Map<String,Object> r,String k){return (UUID)r.get(k);}
    static String sqlState(Throwable e){for(Throwable t=e;t!=null;t=t.getCause())if(t instanceof java.sql.SQLException x)return x.getSQLState();return "";}
    <T>T run(Supplier<T> command){try{return command.get();}
        catch(AccessDeniedException e){throw new PaymentProblem(FORBIDDEN);}
        catch(org.springframework.dao.DataAccessException|TransactionException e){var failure=new PaymentProblem(Set.of("23503","23505","23514").contains(sqlState(e))?REVISION_CONFLICT:RETRY_REQUIRED);failure.initCause(e);throw failure;}
        catch(vn.doancnpm.checkout.infrastructure.CheckoutLocks.CurrentnessChanged e){throw new PaymentProblem(REVISION_CONFLICT);}
    }
    Map<String,Object> one(String sql,Object...args){var rows=jdbc.queryForList(sql,args);if(rows.size()!=1)throw new PaymentProblem(NOT_FOUND);return rows.getFirst();}
    OperationsPolicy.Settings settings(){
        var s=policy.require();var p=paymentPolicy.require();var c=checkoutPolicy.require();
        if(!s.checkoutScope().equals(c.scope())||!s.paymentScope().equals(p.scope())||!s.checkoutScope().equals(p.checkoutScope())
                ||!s.inventoryScope().equals(c.inventoryScope())||!s.inventoryScope().equals(p.inventoryScope())
                ||!s.resourceScope().equals(c.resourceScope())||!s.resourceScope().equals(p.resourceScope()))throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
        try{schema.requireOperations(jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}
        if(jdbc.queryForList("SELECT scope_id FROM operation_scopes WHERE scope_id=? AND payment_scope=? AND isolation_contract='C1_DEMO_OPERATIONS_V1' AND policy='DEMO_WORK_1' AND created_at<=clock_timestamp() AND valid_until>clock_timestamp()",s.checkoutScope(),s.paymentScope()).size()!=1)throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
        payments.scope(p,false);return s;
    }
    Member member(OperationsPolicy.Settings s,UUID employee,UUID user,String permission){
        var r=jdbc.queryForList("SELECT r.id,r.physical_ref,l.event_id,u.security_epoch FROM resources r JOIN resource_account_links l ON l.resource_id=r.id AND l.scope_id=r.scope_id AND l.state='ACTIVE' JOIN users u ON u.id=l.user_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND l.issued_epoch=u.security_epoch WHERE r.scope_id=? AND r.id=? AND u.id=? AND r.kind='STAFF' AND NOT r.frozen AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=u.id AND p.code=?)",s.resourceScope(),employee,user,permission);
        if(r.size()!=1)throw new PaymentProblem(FORBIDDEN);var x=r.getFirst();return new Member(employee,user,id(x,"physical_ref"),id(x,"event_id"),n(x.get("security_epoch")));
    }
    Authority authority(Authentication auth,OperationsPolicy.Settings s,boolean lock){return authority(auth,s,lock,null);}
    Authority authority(Authentication auth,OperationsPolicy.Settings s,boolean lock,UUID exact){
        identity.requireCurrent(auth);identity.requirePermission(auth,"ORDER_CONFIRM");UUID actor=identity.actor(auth);
        var rows=jdbc.queryForList("SELECT g.id,g.employee_id,g.membership_event,g.issued_epoch FROM operation_grants g JOIN users u ON u.id=g.subject_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND u.security_epoch=g.issued_epoch JOIN resource_account_links l ON l.resource_id=g.employee_id AND l.user_id=u.id AND l.scope_id=? AND l.state='ACTIVE' AND l.event_id=g.membership_event AND l.issued_epoch=u.security_epoch JOIN resources r ON r.id=l.resource_id AND r.scope_id=l.scope_id AND r.kind='STAFF' AND NOT r.frozen WHERE g.scope_id=? AND g.subject_id=? AND g.capability='ORDER' AND g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp() AND g.revoked_at IS NULL"+(exact==null?"":" AND g.id=?")+" ORDER BY g.id LIMIT 1"+(lock?" FOR SHARE OF g":""),exact==null?new Object[]{s.resourceScope(),s.checkoutScope(),actor}:new Object[]{s.resourceScope(),s.checkoutScope(),actor,exact});
        if(rows.isEmpty())throw new PaymentProblem(FORBIDDEN);var g=rows.getFirst();var m=member(s,id(g,"employee_id"),actor,"ORDER_CONFIRM");
        if(!m.link().equals(g.get("membership_event"))||m.epoch()!=n(g.get("issued_epoch")))throw new PaymentProblem(FORBIDDEN);
        return new Authority(id(g,"id"),m);
    }
    Map<String,Object> source(UUID order,OperationsPolicy.Settings s){return one("SELECT a.*,o.owner_id,o.state checkout_state,o.version checkout_version,o.window_from,o.window_until,o.consent_snapshot FROM settlement_applications a JOIN checkout_orders o ON o.id=a.order_id AND o.scope_id=a.checkout_scope WHERE a.order_id=? AND a.scope_id=? AND a.checkout_scope=?",order,s.paymentScope(),s.checkoutScope());}
    boolean review(Map<String,Object> a){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM settlement_incidents WHERE application_id=?) OR EXISTS(SELECT 1 FROM payment_financial_facts WHERE transaction_id=? AND kind='REVERSAL_NOTICE')",Boolean.class,a.get("effect_id"),a.get("transaction_id")));}
    void intact(Map<String,Object> a){
        if(!"PAID_PENDING_REVIEW".equals(a.get("checkout_state"))||review(a)||!Boolean.TRUE.equals(jdbc.queryForObject("SELECT settlement_safe_stock(?)",Boolean.class,a.get("order_id"))))throw new PaymentProblem(NOT_PAYABLE);
        if(!PaymentModel.JSON.readTree(a.get("physical_snapshot").toString()).equals(PaymentModel.JSON.readTree(jdbc.queryForObject("SELECT settlement_physical(?)::text",String.class,a.get("order_id")))))throw new PaymentProblem(NOT_PAYABLE);
        if(jdbc.queryForList("SELECT id FROM payment_source_keys WHERE id=? AND revoked_at IS NULL AND created_at<=clock_timestamp() AND valid_until>clock_timestamp()",a.get("source_key")).isEmpty())throw new PaymentProblem(NOT_PAYABLE);
    }
    Prepared prepare(UUID order,OperationsPolicy.Settings s){var a=source(order,s);return new Prepared(order,id(a,"owner_id"),locks.participants(s.resourceScope()));}
    void lock(Authentication auth,Prepared p,OperationsPolicy.Settings s){
        var users=new HashSet<>(p.links());users.add(p.owner());identity.lock(auth,users);
        locks.guards(s.inventoryScope(),s.resourceScope(),p.links());
        var o=one("SELECT owner_id FROM checkout_orders WHERE id=? AND scope_id=? FOR UPDATE",p.order(),s.checkoutScope());
        if(!p.owner().equals(o.get("owner_id")))throw new PaymentProblem(REVISION_CONFLICT);
        payments.scope(paymentPolicy.require(),true);
    }
    static boolean same(String a,String b){return a!=null&&b!=null&&MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));}
    String mac(String domain,String body){return policy.mac("op:"+domain+":v1",body);}
    Optional<Result> replay(UUID scope,UUID actor,String op,String key,String body){
        var rows=jdbc.queryForList("SELECT * FROM operation_receipts WHERE scope_id=? AND actor_id=? AND operation=? AND key_mac=?",scope,actor,op,mac("key",actor+":"+op+":"+key));
        if(rows.isEmpty())return Optional.empty();var r=rows.getFirst();
        if(!same(r.get("key_check").toString(),mac("key-check",actor+":"+op+":"+key))||!same(r.get("body_mac").toString(),mac("body",body))||!same(r.get("body_check").toString(),mac("body-check",body)))throw new PaymentProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(PaymentModel.JSON.readValue(r.get("response").toString(),Result.class));
    }
    Result complete(Authentication auth,OperationsPolicy.Settings s,Authority authority,String op,String key,String body,UUID order,UUID target,long version,String state){
        return completeWithEvent(UUID.randomUUID(),auth,s,authority,op,key,body,order,target,version,state);
    }
    Result completeWithEvent(UUID event,Authentication auth,OperationsPolicy.Settings s,Authority authority,String op,String key,String body,UUID order,UUID target,long version,String state){
        return append(event,auth,s,authority.grant(),null,op,key,body,order,target,version,state,Map.of(),()->authority(auth,s,true,authority.grant()));
    }
    Result completeWorker(Authentication auth,OperationsPolicy.Settings s,Member member,String op,String key,String body,UUID order,UUID target,long version,String state,Runnable revalidate){
        return append(UUID.randomUUID(),auth,s,null,member,op,key,body,order,target,version,state,Map.of(),revalidate);
    }
    Result completeWorkerEvent(UUID event,Authentication auth,OperationsPolicy.Settings s,Member member,String op,String key,String body,UUID order,UUID target,long version,String state,Map<String,Object> details,Runnable revalidate){
        if(!Set.of("qcOutcome","packingChecked","note").containsAll(details.keySet()))throw new IllegalArgumentException("Unapproved work proof fields");
        return append(event,auth,s,null,member,op,key,body,order,target,version,state,details,revalidate);
    }
    private Result append(UUID event,Authentication auth,OperationsPolicy.Settings s,UUID authority,Member member,String op,String key,String body,UUID order,UUID target,long version,String state,Map<String,Object> details,Runnable revalidate){
        UUID actor=identity.actor(auth);var result=new Result(event,order,target,state,Long.toString(version),true);
        if(target.equals(order))jdbc.update("INSERT INTO operation_events(id,scope_id,order_id,operation,actor_id,authority_id,target_id,version,state) VALUES(?,?,?,?,?,?,?,?,?)",event,s.checkoutScope(),order,op,actor,authority,target,version,state);
        else jdbc.update("INSERT INTO operation_events(id,scope_id,order_id,operation,actor_id,authority_id,target_id,version,state,worker_employee,worker_link,worker_epoch,details) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb || ?::jsonb)",event,s.checkoutScope(),order,op,actor,authority,target,version,state,member==null?null:member.employee(),member==null?null:member.link(),member==null?null:member.epoch(),jdbc.queryForObject("SELECT jsonb_build_object('assignee',assignee,'employeeId',employee_id,'linkEvent',membership_event,'epoch',issued_epoch::TEXT)::TEXT FROM operation_tasks WHERE id=?",String.class,target),PaymentModel.JSON.writeValueAsString(details));
        jdbc.update("INSERT INTO operation_receipts VALUES(?,?,?,?,?,?,?,?::jsonb,?)",s.checkoutScope(),actor,op,mac("key",actor+":"+op+":"+key),mac("key-check",actor+":"+op+":"+key),mac("body",body),mac("body-check",body),PaymentModel.JSON.writeValueAsString(result),event);
        audit.record(actor,"OP_"+op,"OPERATION_EFFECT",event,"SIMULATED DEMO_WORK_1");
        jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");settings();revalidate.run();return result;
    }
}
