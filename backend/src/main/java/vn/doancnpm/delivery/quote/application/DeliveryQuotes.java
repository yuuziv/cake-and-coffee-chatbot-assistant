package vn.doancnpm.delivery.quote.application;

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
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.quote.domain.*;
import vn.doancnpm.delivery.quote.domain.QuoteResult.*;
import vn.doancnpm.delivery.quote.infrastructure.QuoteStore;
import vn.doancnpm.identity.application.*;
import static vn.doancnpm.delivery.quote.application.QuoteCapability.*;

/** Q-X internal engine. No controller, provider, provisioner, activation flag or resource effects. */
@Service
public class DeliveryQuotes {
    private final QuoteStore store;
    private final QuoteEngineeringPolicy policies;
    private final IdentityWriteFence identities;
    private final BusinessAudit audit;
    private final AuditWriter security;
    private final TransactionTemplate read,write;
    public DeliveryQuotes(QuoteStore store,QuoteEngineeringPolicy policies,IdentityWriteFence identities,
                          BusinessAudit audit,AuditWriter security,PlatformTransactionManager manager) {
        this.store=store;this.policies=policies;this.identities=identities;this.audit=audit;this.security=security;
        read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    public boolean operationallyActivated() { return false; }
    public Envelope create(Authentication auth,String key,String body) {
        outermost();QuoteRequest.validateKey(key);QuoteRequest request=QuoteRequest.parse(body);
        return guarded(auth,()->{
            var parameters=policies.require();UUID scope=parameters.fixedScope();
            // Before preparation: committed nonquote/expired/revoked effects must remain replayable.
            var replay=read.execute(tx->{UUID actor=store.authorize(auth,DELIVERY_QUOTE_OWN_CREATE);return store.receipt(actor,scope,key,request);});
            if(replay.isPresent()) return render(auth,replay.get(),DELIVERY_QUOTE_OWN_CREATE);
            for(int attempt=0;;attempt++) {
                try {
                    // Advisory failures must not outrun an in-flight receipt winner either.
                    QuoteStore.Calculation prepared=null;
                    RuntimeException advisoryFailure=null;
                    try {prepared=prepare(auth,scope,request);} catch(QuoteProblem|AuthorityProblem unavailable) {advisoryFailure=unavailable;}
                    final var calculation=prepared;
                    final var preparationFailure=advisoryFailure;
                    UUID id=write.execute(tx->{
                        store.jdbc().execute("SET LOCAL lock_timeout='5s'");store.jdbc().execute("SET LOCAL statement_timeout='15s'");
                        identities.lock(auth,Set.of());
                        store.jdbc().queryForObject("SELECT singleton FROM delivery_authority_guard WHERE singleton FOR UPDATE",Boolean.class);
                        UUID actor=store.authorize(auth,DELIVERY_QUOTE_OWN_CREATE);
                        var winner=store.receipt(actor,scope,key,request);
                        if(winner.isPresent()) return winner.get();
                        var current=store.source(actor,scope,request,true);
                        if(calculation==null) throw preparationFailure;
                        if(!calculation.source().token().equals(current.token())) throw new PreparationChanged();
                        store.quota(actor,scope,parameters.newEffectsPerMinute(),parameters.retainedIntents());
                        Instant created=store.now();if(!created.isBefore(current.cap())) throw new QuoteProblem(QuoteProblem.Code.EVIDENCE_NOT_READY);
                        UUID effect=store.insert(actor,key,request,calculation,created);
                        String auditAction=calculation.assessment().feeVnd().isPresent()?"DELIVERY_QUOTE_CREATED":"DELIVERY_ASSESSMENT_CREATED";
                        audit.record(actor,auditAction,"DELIVERY_QUOTE_EFFECT",effect,"Internal non-reserving delivery assessment");
                        // Force deferred FK/terminal-union waits before the final clock check.
                        store.jdbc().execute("SET CONSTRAINTS ALL IMMEDIATE");
                        Instant end=calculation.assessment().feeVnd().isPresent()?QuoteStore.expiry(created,current.cap()):current.cap();
                        if(!store.now().isBefore(end)) throw new QuoteProblem(QuoteProblem.Code.EVIDENCE_NOT_READY);
                        return effect;
                    });
                    return render(auth,id,DELIVERY_QUOTE_OWN_CREATE);
                } catch(PreparationChanged changed) {
                    if(attempt>=2) throw new QuoteProblem(QuoteProblem.Code.RETRY_REQUIRED);
                } catch(RuntimeException failure) {
                    String state=sqlState(failure);
                    if(Set.of("40P01","40001").contains(state)) {
                        if(attempt<2) continue;
                        throw new QuoteProblem(QuoteProblem.Code.RETRY_REQUIRED);
                    }
                    if(Set.of("55P03","57014").contains(state)) throw new QuoteProblem(QuoteProblem.Code.RETRY_REQUIRED);
                    if(Set.of("23505","23503","23514").contains(state)) throw QuoteProblem.stale();
                    // Unknown COMMIT/connection failures must be reconciled with the original key.
                    if(!state.isEmpty()||failure instanceof org.springframework.dao.DataAccessException||failure instanceof TransactionException)
                        throw new QuoteProblem(QuoteProblem.Code.RETRY_REQUIRED);
                    throw failure;
                }
            }
        });
    }
    private QuoteStore.Calculation prepare(Authentication auth,UUID scope,QuoteRequest request) {
        record Prepared(QuoteStore.Source source,LocationPacket shop,LocationPacket destination) {}
        var prepared=read.execute(tx->{
            UUID actor=store.authorize(auth,DELIVERY_QUOTE_OWN_CREATE);
            var source=store.source(actor,scope,request,false);
            return new Prepared(source,store.packet(source.shopRevision()),store.packet(source.revision()));
        });
        return store.calculate(prepared.source(),prepared.shop(),prepared.destination());
    }
    public Envelope read(Authentication auth,UUID quoteId) {
        outermost();if(quoteId==null) throw QuoteProblem.invalid();
        return guarded(auth,()->{
            Envelope result=render(auth,quoteId,DELIVERY_QUOTE_OWN_READ);
            if(!(result.effect() instanceof Quote)) throw QuoteProblem.missing();
            return result;
        });
    }
    private Envelope render(Authentication auth,UUID id,QuoteCapability capability) {
        return read.execute(tx->{
            Instant observedAt=store.now();UUID actor=store.authorize(auth,capability);
            Effect effect=store.effect(actor,id);Observation observation;
            try {
                // Missing policy/protection readiness cannot label a historical quote current.
                var policy=policies.require();
                if(effect instanceof Quote q) store.owned(actor,policy.fixedScope(),q.destinationId());
                observation=store.observe(effect,observedAt);
            } catch(QuoteProblem|AuthorityProblem unavailable) {
                observation=new Observation(observedAt,Usability.UNKNOWN,Set.of(Usability.UNKNOWN));
            }
            return new Envelope(effect,observation);
        });
    }
    private <T> T guarded(Authentication auth,Supplier<T> action) {
        try {return action.get();}
        catch(AccessDeniedException denied) {
            UUID actor=null;try {actor=identities.actor(auth);}catch(AccessDeniedException ignored) { }
            security.security(actor,"DELIVERY_QUOTE_DENIED","DENIED");throw new QuoteProblem(QuoteProblem.Code.FORBIDDEN);
        } catch(QuoteProblem failure) {
            if(failure.code()==QuoteProblem.Code.FORBIDDEN||failure.code()==QuoteProblem.Code.NOT_FOUND)
                security.security(identities.actor(auth),"DELIVERY_QUOTE_DENIED","DENIED");
            throw failure;
        } catch(AuthorityProblem failure) {
            throw switch(failure.code()) {
                case NOT_FOUND -> QuoteProblem.missing();
                case REVISION_CONFLICT -> QuoteProblem.stale();
                case EVIDENCE_NOT_READY -> new QuoteProblem(QuoteProblem.Code.EVIDENCE_NOT_READY);
                default -> QuoteProblem.unavailable();
            };
        } catch(org.springframework.dao.DataAccessException|TransactionException failure) {
            throw new QuoteProblem(QuoteProblem.Code.RETRY_REQUIRED);
        }
    }
    private static void outermost() {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Quotes require an outermost transaction");
    }
    private static String sqlState(Throwable failure) {
        for(Throwable t=failure;t!=null;t=t.getCause()) if(t instanceof SQLException sql) return sql.getSQLState()==null?"":sql.getSQLState();
        return "";
    }
    private static final class PreparationChanged extends RuntimeException {}
}
