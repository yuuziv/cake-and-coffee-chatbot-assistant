package vn.doancnpm.payment.refund;

import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.checkout.infrastructure.CheckoutLocks;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.payment.application.PaymentPolicy;
import vn.doancnpm.payment.domain.*;
import vn.doancnpm.payment.infrastructure.PaymentStore;

/** Durable SIMULATION ONLY. No external IO, payout adapter or actual bank receipt. */
@Service
public class SimulationRefundCore {
    public static final String POLICY="DEMO_REFUND_1";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    public record Result(UUID requestId, UUID instructionId, String state, String amountVnd,
                         String destination, String version, String policy, boolean simulation) {
        public Result { if(!simulation || !POLICY.equals(policy)) throw new IllegalArgumentException("Simulation label required"); }
    }
    public record Budget(String creditVnd,String reservedVnd,String completedVnd,String availableVnd,String outstandingVnd,String version,boolean sourceReview,boolean simulation) {}
    private record Prepared(UUID application,UUID owner,UUID requester,UUID approver) {}
    private record Authority(UUID grant,UUID employee,UUID physical) {}
    private final JdbcTemplate jdbc;
    private final SimulationRefundPolicy policy;
    private final PaymentPolicy paymentsPolicy;
    private final PaymentStore payments;
    private final IdentityWriteFence identity;
    private final CheckoutLocks locks;
    private final SchemaCompatibility schema;
    private final BusinessAudit audit;
    private final TransactionTemplate read,write;

    public SimulationRefundCore(JdbcTemplate jdbc,SimulationRefundPolicy policy,PaymentPolicy paymentsPolicy,
            PaymentStore payments,IdentityWriteFence identity,CheckoutLocks locks,SchemaCompatibility schema,
            BusinessAudit audit,PlatformTransactionManager manager) {
        this.jdbc=jdbc;this.policy=policy;this.paymentsPolicy=paymentsPolicy;this.payments=payments;
        this.identity=identity;this.locks=locks;this.schema=schema;this.audit=audit;
        read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    public boolean operationallyActivated(){return false;}
    private void outermost(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Simulation refunds require an outermost transaction");}
    private static String sqlState(Throwable e){for(Throwable t=e;t!=null;t=t.getCause())if(t instanceof java.sql.SQLException s)return s.getSQLState();return "";}
    private <T>T run(Supplier<T> action){
        try{return action.get();}
        catch(AccessDeniedException e){throw new PaymentProblem(FORBIDDEN);}
        catch(org.springframework.dao.DataAccessException|TransactionException e){
            throw new PaymentProblem(Set.of("23505","23503","23514").contains(sqlState(e))?REVISION_CONFLICT:RETRY_REQUIRED);
        }
    }
    private static long n(Object value){return ((Number)value).longValue();}
    private static UUID id(Map<String,Object> row,String field){return (UUID)row.get(field);}
    private Map<String,Object> one(String sql,Object...args){var rows=jdbc.queryForList(sql,args);if(rows.size()!=1)throw new PaymentProblem(NOT_FOUND);return rows.getFirst();}
    private static boolean same(String a,String b){return a!=null && b!=null && MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));}
    private SimulationRefundPolicy.Settings settings(){
        var s=policy.require();var p=paymentsPolicy.require();
        if(!s.paymentScope().equals(p.scope()) || !s.resourceScope().equals(p.resourceScope()))throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
        try{schema.requireSimulationRefunds(jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}
        payments.scope(p,false);return s;
    }
    private Authority human(Authentication auth,SimulationRefundPolicy.Settings s,String cap,boolean lock){
        identity.requireCurrent(auth);UUID actor=identity.actor(auth);
        identity.requirePermission(auth,cap.equals("REQUEST")?"REFUND_REQUEST":"REFUND_APPROVE");
        return authority(actor,s,cap,null,lock);
    }
    private Authority authority(UUID actor,SimulationRefundPolicy.Settings s,String cap,UUID exact,boolean lock){
        var rows=jdbc.queryForList("SELECT g.id,g.employee_id,r.physical_ref FROM simulation_refund_grants g"
            + " JOIN users u ON u.id=g.subject_id JOIN resources r ON r.id=g.employee_id AND r.scope_id=? AND r.kind='STAFF' AND NOT r.frozen"
            + " JOIN resource_account_links l ON l.scope_id=r.scope_id AND l.resource_id=r.id AND l.user_id=u.id"
            + " AND l.event_id=g.membership_event AND l.state='ACTIVE' AND l.issued_epoch=u.security_epoch"
            + " WHERE g.scope_id=? AND g.subject_id=? AND g.capability=? AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL"
            + " AND g.issued_epoch=u.security_epoch AND g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp() AND g.revoked_at IS NULL"
            + (exact==null?"":" AND g.id=?") + " ORDER BY g.id LIMIT 1"+(lock?" FOR SHARE OF g":""),
            exact==null?new Object[]{s.resourceScope(),s.paymentScope(),actor,cap}:new Object[]{s.resourceScope(),s.paymentScope(),actor,cap,exact});
        if(rows.isEmpty())throw new PaymentProblem(FORBIDDEN);
        var row=rows.getFirst();return new Authority(id(row,"id"),id(row,"employee_id"),id(row,"physical_ref"));
    }
    private UUID machine(SimulationRefundPolicy.Settings s,String credential,boolean lock){ return machine(s,credential,lock,null); }
    private UUID machine(SimulationRefundPolicy.Settings s,String credential,boolean lock,UUID exact){
        if(!same(credential,policy.mac("sim-refund:service:v1",s.serviceId().toString())))throw new PaymentProblem(FORBIDDEN);
        var rows=jdbc.queryForList("SELECT id,credential_mac FROM simulation_refund_services WHERE scope_id=? AND service_id=?"
            + " AND created_at<=clock_timestamp() AND valid_until>clock_timestamp() AND revoked_at IS NULL"+(exact==null?"":" AND id=?")+" ORDER BY id LIMIT 1"+(lock?" FOR SHARE":""),
                exact==null?new Object[]{s.paymentScope(),s.serviceId()}:new Object[]{s.paymentScope(),s.serviceId(),exact});
        if(rows.isEmpty() || !same(policy.mac("sim-refund:credential-check:v1",credential),rows.getFirst().get("credential_mac").toString()))throw new PaymentProblem(FORBIDDEN);
        return id(rows.getFirst(),"id");
    }
    private Map<String,Object> source(SimulationRefundPolicy.Settings s,UUID application){
        return one("SELECT l.*,a.transaction_id,a.order_id,o.owner_id FROM settlement_liabilities l"
            + " JOIN settlement_applications a ON a.effect_id=l.application_id AND a.scope_id=l.scope_id"
            + " JOIN settlement_commands c ON c.effect_id=l.effect_id AND c.scope_id=l.scope_id AND c.operation='DISPOSE_UNSTARTED_V1' AND c.outcome='DISPOSED'"
            + " JOIN checkout_orders o ON o.id=a.order_id AND o.scope_id=a.checkout_scope AND o.state='REJECTED_UNSTARTED'"
            + " WHERE l.application_id=? AND l.scope_id=? AND l.money_class='UNAPPLIED_SIMULATED'",application,s.paymentScope());
    }
    private boolean reviewedSource(Map<String,Object> source){
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM payment_financial_facts WHERE transaction_id=? AND kind='REVERSAL_NOTICE')"
            + " OR EXISTS(SELECT 1 FROM settlement_incidents WHERE application_id=?)",Boolean.class,source.get("transaction_id"),source.get("application_id")));
    }
    private Map<String,Object> request(SimulationRefundPolicy.Settings s,UUID request,boolean lock){return one("SELECT * FROM simulation_refund_requests WHERE id=? AND scope_id=?"+(lock?" FOR UPDATE":""),request,s.paymentScope());}
    private Prepared prepare(SimulationRefundPolicy.Settings s,UUID request){var q=request(s,request,false);var source=source(s,id(q,"application_id"));return new Prepared(id(q,"application_id"),id(source,"owner_id"),id(q,"requester_id"),id(q,"approver_id"));}
    private Set<UUID> people(Prepared p){var ids=new HashSet<UUID>();ids.add(p.owner());if(p.requester()!=null)ids.add(p.requester());if(p.approver()!=null)ids.add(p.approver());return ids;}
    private Map<String,Object> budget(SimulationRefundPolicy.Settings s,UUID application,boolean lock){return one("SELECT * FROM simulation_refund_budgets WHERE application_id=? AND scope_id=?"+(lock?" FOR UPDATE":""),application,s.paymentScope());}
    private void paymentLock(){payments.scope(paymentsPolicy.require(),true);}
    private String keyMac(String actor,String op,String key,boolean check){return policy.mac(check?"sim-refund:key-check:v1":"sim-refund:key:v1",actor+":"+op+":"+key);}
    private String bodyMac(String body,boolean check){return policy.mac(check?"sim-refund:body-check:v1":"sim-refund:body:v1",body);}
    private Optional<Result> replay(SimulationRefundPolicy.Settings s,String actor,String op,String key,String body){
        var rows=jdbc.queryForList("SELECT * FROM simulation_refund_receipts WHERE scope_id=? AND actor_ref=? AND operation=? AND key_mac=?",s.paymentScope(),actor,op,keyMac(actor,op,key,false));
        if(rows.isEmpty())return Optional.empty();var r=rows.getFirst();
        if(!same(r.get("key_check").toString(),keyMac(actor,op,key,true)) || !same(r.get("body_mac").toString(),bodyMac(body,false)) || !same(r.get("body_check").toString(),bodyMac(body,true)))throw new PaymentProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(JSON.readValue(r.get("response").toString(),Result.class));
    }
    private Result result(Map<String,Object> q){return new Result(id(q,"id"),id(q,"instruction_id"),q.get("state").toString(),q.get("amount_vnd").toString(),q.get("destination").toString(),q.get("version").toString(),POLICY,true);}
    private Result complete(SimulationRefundPolicy.Settings s,Map<String,Object> q,String actor,String op,String key,String body,UUID human,UUID machine,boolean review,Runnable revalidate){
        UUID event=UUID.randomUUID();var result=result(q);
        jdbc.update("INSERT INTO simulation_refund_events(id,request_id,scope_id,version,operation,state,actor_ref,human_grant,service_grant,source_review,at) VALUES(?,?,?,?,?,?,?,?,?,?,clock_timestamp())",event,q.get("id"),s.paymentScope(),q.get("version"),op,q.get("state"),actor,human,machine,review);
        jdbc.update("INSERT INTO simulation_refund_receipts VALUES(?,?,?,?,?,?,?,?::jsonb,?)",s.paymentScope(),actor,op,keyMac(actor,op,key,false),keyMac(actor,op,key,true),bodyMac(body,false),bodyMac(body,true),JSON.writeValueAsString(result),event);
        audit.record(new BusinessAudit.Actor(actor),"SIM_REFUND_"+op,"SIMULATION_REFUND_EFFECT",event,"SIMULATED / NOT REAL PAYMENT / "+POLICY);
        jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");revalidate.run();return result;
    }
    private static String opPermission(String cap){return cap.equals("REQUEST")?"REFUND_REQUEST":"REFUND_APPROVE";}
    private static void version(long expected){if(expected<0)throw new PaymentProblem(INVALID_REQUEST);}
    private static void ids(UUID...ids){if(Arrays.stream(ids).anyMatch(Objects::isNull))throw new PaymentProblem(INVALID_REQUEST);}
    public Result request(Authentication auth,String key,UUID application,long expectedBudgetVersion){
        outermost();PaymentModel.key(key);ids(application);version(expectedBudgetVersion);
        return run(()->{
            var prep=read.execute(t->{var s=settings();human(auth,s,"REQUEST",false);var x=source(s,application);return new Prepared(application,id(x,"owner_id"),identity.actor(auth),null);});
            return write.execute(t->{
                identity.lock(auth,people(prep));var s=settings();paymentLock();var h=human(auth,s,"REQUEST",true);
                String actor=identity.actor(auth).toString(),body="REQUEST:"+application+":"+expectedBudgetVersion;
                var old=replay(s,actor,"REQUEST",key,body);if(old.isPresent())return old.get();
                var x=source(s,application);if(reviewedSource(x))throw new PaymentProblem(NOT_PAYABLE);
                jdbc.update("INSERT INTO simulation_refund_budgets(application_id,scope_id,credit_vnd) VALUES(?,?,?) ON CONFLICT(application_id) DO NOTHING",application,s.paymentScope(),x.get("amount_vnd"));
                var b=budget(s,application,true);if(n(b.get("version"))!=expectedBudgetVersion)throw new PaymentProblem(REVISION_CONFLICT);
                long amount=Math.subtractExact(Math.subtractExact(n(b.get("credit_vnd")),n(b.get("completed_vnd"))),n(b.get("reserved_vnd")));
                if(amount<=0)throw new PaymentProblem(NOT_PAYABLE);
                UUID request=UUID.randomUUID(),instruction=UUID.randomUUID();
                jdbc.update("INSERT INTO simulation_refund_requests(id,application_id,scope_id,requester_id,requester_employee,amount_vnd,destination,state,instruction_id,policy,simulation) VALUES(?,?,?,?,?,?,?,'REQUESTED',?,?,true)",request,application,s.paymentScope(),identity.actor(auth),h.employee(),amount,"SIMULATED-OWNER-"+prep.owner(),instruction,POLICY);
                jdbc.update("UPDATE simulation_refund_budgets SET reserved_vnd=reserved_vnd+?,version=version+1 WHERE application_id=?",amount,application);
                human(auth,s,"REQUEST",true);return complete(s,request(s,request,false),actor,"REQUEST",key,body,h.grant(),null,false,()->{identity.requireCurrent(auth);identity.requirePermission(auth,opPermission("REQUEST"));authority(identity.actor(auth),s,"REQUEST",h.grant(),true);});
            });
        });
    }
    public Result review(Authentication auth,String key,UUID request,long expectedVersion,boolean approve){
        outermost();PaymentModel.key(key);ids(request);version(expectedVersion);String op=approve?"APPROVE":"REJECT";
        return run(()->{
            var prep=read.execute(t->{var s=settings();human(auth,s,"APPROVE",false);return prepare(s,request);});
            return write.execute(t->{
                identity.lock(auth,people(prep));var s=settings();paymentLock();var h=human(auth,s,"APPROVE",true);budget(s,prep.application(),true);var q=request(s,request,true);
                String actor=identity.actor(auth).toString(),body=op+":"+request+":"+expectedVersion;
                var old=replay(s,actor,op,key,body);if(old.isPresent())return old.get();
                if(n(q.get("version"))!=expectedVersion || !(q.get("state").equals("REQUESTED") || (!approve && q.get("state").equals("APPROVED"))))throw new PaymentProblem(REVISION_CONFLICT);
                UUID physical=jdbc.queryForObject("SELECT physical_ref FROM resources WHERE id=?",UUID.class,q.get("requester_employee"));
                if(identity.actor(auth).equals(q.get("requester_id")) || h.physical().equals(physical))throw new PaymentProblem(FORBIDDEN);
                if(approve && reviewedSource(source(s,prep.application())))throw new PaymentProblem(NOT_PAYABLE);
                if(q.get("approver_id")==null)jdbc.update("UPDATE simulation_refund_requests SET state=?,version=version+1,approver_id=?,approver_employee=?,approval_grant=? WHERE id=?",approve?"APPROVED":"REJECTED",identity.actor(auth),h.employee(),h.grant(),request);
                else jdbc.update("UPDATE simulation_refund_requests SET state='REJECTED',version=version+1 WHERE id=?",request);
                if(!approve)jdbc.update("UPDATE simulation_refund_budgets SET reserved_vnd=reserved_vnd-?,version=version+1 WHERE application_id=?",q.get("amount_vnd"),prep.application());
                human(auth,s,"APPROVE",true);return complete(s,request(s,request,false),actor,op,key,body,h.grant(),null,false,()->{identity.requireCurrent(auth);identity.requirePermission(auth,opPermission("APPROVE"));authority(identity.actor(auth),s,"APPROVE",h.grant(),true);});
            });
        });
    }
    public Result execute(String credential,String key,UUID request,UUID instruction,long expectedVersion,boolean completed){
        outermost();PaymentModel.key(key);ids(request,instruction);version(expectedVersion);String op=completed?"COMPLETE":"UNKNOWN";
        return run(()->{
            var prep=read.execute(t->{var s=settings();machine(s,credential,false);return prepare(s,request);});
            return write.execute(t->{
                locks.machineSubjects(people(prep));var s=settings();paymentLock();UUID authority=machine(s,credential,true);budget(s,prep.application(),true);var q=request(s,request,true);
                String body=op+":"+s.serviceId()+":"+request+":"+instruction+":"+expectedVersion;
                var old=replay(s,"SYSTEM",op,key,body);if(old.isPresent())return old.get();
                if(!instruction.equals(q.get("instruction_id")) || !Objects.equals(prep.approver(),q.get("approver_id")) || n(q.get("version"))!=expectedVersion
                    || !q.get("state").equals(completed?"UNKNOWN":"APPROVED"))throw new PaymentProblem(REVISION_CONFLICT);
                boolean review=reviewedSource(source(s,prep.application()));
                if(!completed){
                    if(review)throw new PaymentProblem(NOT_PAYABLE);
                    UUID approver=id(q,"approver_id");
                    if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=? AND p.code='REFUND_APPROVE')",Boolean.class,approver)))throw new PaymentProblem(FORBIDDEN);
                    authority(approver,s,"APPROVE",id(q,"approval_grant"),true);
                }
                jdbc.update("UPDATE simulation_refund_requests SET state=?,version=version+1 WHERE id=?",completed?"SIMULATED_COMPLETED":"UNKNOWN",request);
                if(completed)jdbc.update("UPDATE simulation_refund_budgets SET reserved_vnd=reserved_vnd-?,completed_vnd=completed_vnd+?,version=version+1 WHERE application_id=?",q.get("amount_vnd"),q.get("amount_vnd"),prep.application());
                machine(s,credential,true);return complete(s,request(s,request,false),"SYSTEM",op,key,body,null,authority,review,()->{machine(s,credential,true,authority);if(!completed)authority(id(q,"approver_id"),s,"APPROVE",id(q,"approval_grant"),true);});
            });
        });
    }
    private void reader(Authentication auth,SimulationRefundPolicy.Settings s){
        var capabilities=jdbc.queryForList("SELECT DISTINCT p.code FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=? AND p.code IN ('REFUND_REQUEST','REFUND_APPROVE')",String.class,identity.actor(auth));
        // Probe grants without calling a throwing transactional proxy: a caught access denial
        // from IdentityWriteFence would still mark this read transaction rollback-only.
        boolean allowed=false;
        if(capabilities.contains("REFUND_APPROVE")){
            try{authority(identity.actor(auth),s,"APPROVE",null,false);allowed=true;}
            catch(PaymentProblem denied){if(denied.code()!=FORBIDDEN)throw denied;}
        }
        if(!allowed){
            if(!capabilities.contains("REFUND_REQUEST"))throw new PaymentProblem(FORBIDDEN);
            authority(identity.actor(auth),s,"REQUEST",null,false);
        }
    }
    /** Fresh scoped workflow projection; original command replay intentionally stays historical. */
    public Result readRequest(Authentication auth,UUID request){
        outermost();ids(request);
        return run(()->read.execute(t->{var s=settings();identity.requireCurrent(auth);reader(auth,s);return result(request(s,request,false));}));
    }
    public Budget readBudget(Authentication auth,UUID application){
        outermost();ids(application);
        return run(()->read.execute(t->{
            var s=settings();identity.requireCurrent(auth);
            reader(auth,s);
            var b=budget(s,application,false);long credit=n(b.get("credit_vnd")),reserved=n(b.get("reserved_vnd")),done=n(b.get("completed_vnd"));
            boolean review=reviewedSource(source(s,application));
            return new Budget(Long.toString(credit),Long.toString(reserved),Long.toString(done),review?"0":Long.toString(credit-reserved-done),Long.toString(credit-done),b.get("version").toString(),review,true);
        }));
    }
}
