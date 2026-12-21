package vn.doancnpm.delivery.authority.application;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.function.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.delivery.authority.domain.AuthorityProblem;
import vn.doancnpm.delivery.authority.infrastructure.AuthorityStore;
import vn.doancnpm.delivery.authority.infrastructure.AuthorityStore.Effect;
import vn.doancnpm.identity.application.*;

/** F1: all Users -> O exclusive -> scoped receipt -> roots. No ambient transaction allowed. */
@Service
public class AuthorityTransactions {
    private final AuthorityStore store;
    private final IdentityWriteFence identities;
    private final AuthorityProtection protection;
    private final BusinessAudit audit;
    private final AuditWriter security;
    private final TransactionTemplate tx;
    public AuthorityTransactions(AuthorityStore store,IdentityWriteFence identities,AuthorityProtection protection,
                                 BusinessAudit audit,AuditWriter security,PlatformTransactionManager manager) {
        this.store=store;this.identities=identities;this.protection=protection;this.audit=audit;this.security=security;
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);tx.setTimeout(15);
    }
    public Effect write(Authentication auth,UUID scope,String key,String operation,String canonical,Collection<UUID> subjects,
                        Consumer<UUID> authorize,Function<UUID,Effect> mutation) {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Authority requires an outermost transaction");
        if(scope==null||key==null||(!key.matches("[ -~]{1,128}")||key.isBlank())||canonical.getBytes(StandardCharsets.UTF_8).length>32768) throw AuthorityProblem.invalid();
        UUID actor;
        try {actor=identities.actor(auth);} catch(AccessDeniedException denied) {throw AuthorityProblem.denied();}
        for(int attempt=0;;attempt++) {
            try {
                return tx.execute(status->{
                    store.jdbc().execute("SET LOCAL lock_timeout='5s'"); store.jdbc().execute("SET LOCAL statement_timeout='15s'");
                    identities.lock(auth,subjects);
                    store.jdbc().queryForObject("SELECT singleton FROM delivery_authority_guard WHERE singleton FOR UPDATE",Boolean.class);
                    identities.requireCurrent(auth); store.scope(scope); authorize.accept(actor);
                    String km=protection.mac("key:"+actor+":"+operation+":"+scope,key);
                    String rm=protection.mac("request",canonical), bm=protection.mac("collision-check",canonical);
                    // Two independently domain-separated MACs bind full canonical body. No raw PII/canonical copy retained.
                    var replay=store.jdbc().query("SELECT * FROM delivery_authority_receipts WHERE actor_id=? AND operation=? AND scope_id=? AND key_mac=? FOR UPDATE",(r,n)->{
                        if(!rm.equals(r.getString("request_mac"))||!bm.equals(r.getString("body_mac"))) throw new AuthorityProblem(AuthorityProblem.Code.IDEMPOTENCY_CONFLICT);
                        return new Effect(r.getObject("result_id",UUID.class),r.getObject("location_id",UUID.class),r.getLong("result_version"));
                    },actor,operation,scope,km);
                    if(!replay.isEmpty()) return replay.getFirst();
                    var count=store.jdbc().queryForMap("SELECT count(*) total,count(*) FILTER(WHERE created_at>clock_timestamp()-INTERVAL '1 minute') recent FROM delivery_authority_receipts WHERE actor_id=?",actor);
                    if(((Number)count.get("total")).longValue()>=1000||((Number)count.get("recent")).longValue()>=30) throw new AuthorityProblem(AuthorityProblem.Code.THROTTLED);
                    Effect effect=mutation.apply(actor);
                    store.jdbc().update("INSERT INTO delivery_authority_receipts(actor_id,operation,scope_id,key_mac,request_mac,body_mac,result_id,location_id,result_version) VALUES (?,?,?,?,?,?,?,?,?)",actor,operation,scope,km,rm,bm,effect.id(),effect.locationId(),effect.version());
                    audit.record(actor,"AUTHORITY_"+operation,"DELIVERY_AUTHORITY",effect.id(),"Internal engineering authority mutation");
                    return effect;
                });
            } catch(AccessDeniedException denied) {
                security.security(actor,"AUTHORITY_DENIED","DENIED"); throw AuthorityProblem.denied();
            } catch(AuthorityProblem problem) {
                if(problem.code()==AuthorityProblem.Code.AUTHORITY_REQUIRED||problem.code()==AuthorityProblem.Code.NOT_FOUND)
                    security.security(actor,"AUTHORITY_DENIED","DENIED");
                throw problem;
            } catch(RuntimeException failure) {
                String state=sqlState(failure);
                if(Set.of("40P01","40001").contains(state)) {
                    if(attempt<2) continue;
                    throw new AuthorityProblem(AuthorityProblem.Code.RETRY_EXHAUSTED);
                }
                if("55P03".equals(state)||"57014".equals(state)) throw new AuthorityProblem(AuthorityProblem.Code.RETRY_EXHAUSTED);
                if(Set.of("23505","23503","23514").contains(state)) throw new AuthorityProblem(AuthorityProblem.Code.REVISION_CONFLICT);
                throw failure;
            }
        }
    }
    private static String sqlState(Throwable t) {
        for(Throwable e=t;e!=null;e=e.getCause()) if(e instanceof SQLException sql) return sql.getSQLState()==null?"":sql.getSQLState();
        return "";
    }
}
