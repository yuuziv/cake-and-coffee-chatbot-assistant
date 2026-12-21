package vn.doancnpm.operations;

import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import static vn.doancnpm.operations.OperationsStore.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.common.pagination.PaginationBounds;
import vn.doancnpm.payment.domain.*;
import vn.doancnpm.settlement.*;

/** O: paid synthetic queue and one atomic commercial decision; no task start or material use. */
@Service
public class OrderOperations {
    public record Entry(UUID orderId,String state,String version,String amountVnd,int itemCount,Instant windowFrom,Instant windowUntil,boolean reviewRequired,boolean simulation) {}
    public record Page(List<Entry> items,int page,int size,long totalElements) {}
    private final OperationsStore store;
    private final SettlementCore settlement;
    private final SettlementPolicy settlementPolicy;
    public OrderOperations(OperationsStore store,SettlementCore settlement,SettlementPolicy settlementPolicy){this.store=store;this.settlement=settlement;this.settlementPolicy=settlementPolicy;}
    public boolean operationallyActivated(){return false;}
    private static void input(UUID order,long version,String reason){if(order==null||version<0||reason==null||reason.isBlank()||reason.length()>500)throw new PaymentProblem(INVALID_REQUEST);}
    public Page queue(Authentication auth,int page,int size){
        store.outermost();if(!PaginationBounds.valid(page,size))throw new PaymentProblem(INVALID_REQUEST);
        return store.run(()->store.read.execute(t->{var s=store.settings();store.authority(auth,s,false);
            String from=" FROM checkout_orders o JOIN settlement_applications a ON a.order_id=o.id AND a.scope_id=? LEFT JOIN operation_orders d ON d.order_id=o.id WHERE o.scope_id=?";
            long total=store.jdbc.queryForObject("SELECT count(*)"+from,Long.class,s.paymentScope(),s.checkoutScope());
            var items=store.jdbc.queryForList("SELECT o.id,coalesce(d.state,'PENDING') state,coalesce(d.version,0) version,o.amount_vnd,o.item_count,o.window_from,o.window_until,(EXISTS(SELECT 1 FROM settlement_incidents WHERE application_id=a.effect_id)"+ScheduledCakeTiming.reviewSql(store)+") review"+from+" ORDER BY o.created_at,o.id LIMIT ? OFFSET ?",s.paymentScope(),s.checkoutScope(),size,(long)page*size).stream().map(r->new Entry(id(r,"id"),r.get("state").toString(),r.get("version").toString(),r.get("amount_vnd").toString(),((Number)r.get("item_count")).intValue(),((java.sql.Timestamp)r.get("window_from")).toInstant(),((java.sql.Timestamp)r.get("window_until")).toInstant(),Boolean.TRUE.equals(r.get("review")),true)).toList();
            return new Page(items,page,size,total);
        }));
    }
    public OperationsStore.Result accept(Authentication auth,String key,UUID order,long expectedVersion,String reason){
        store.outermost();PaymentModel.key(key);input(order,expectedVersion,reason);String body=PaymentModel.JSON.writeValueAsString(List.of("ACCEPT",order,expectedVersion,reason));
        return store.run(()->{
            var prepared=store.read.execute(t->{var s=store.settings();store.authority(auth,s,false);return store.prepare(order,s);});
            return store.write.execute(t->{var s=store.settings();store.lock(auth,prepared,s);var authority=store.authority(auth,s,true);UUID actor=store.identity.actor(auth);
                var old=store.replay(s.checkoutScope(),actor,"ACCEPT",key,body);if(old.isPresent())return old.get();
                if(expectedVersion!=0||!store.jdbc.queryForList("SELECT order_id FROM operation_orders WHERE order_id=?",order).isEmpty())throw new PaymentProblem(REVISION_CONFLICT);
                var source=store.source(order,s);store.intact(source);ScheduledCakeTiming.requireReviewWindow(store,order);
                store.jdbc.update("INSERT INTO operation_orders VALUES(?,?,?,'ACCEPTED',1,?,?,?,NULL,true)",order,s.checkoutScope(),source.get("effect_id"),actor,authority.grant(),reason);
                return store.complete(auth,s,authority,"ACCEPT",key,body,order,order,1,"ACCEPTED");
            });
        });
    }
    public OperationsStore.Result reject(Authentication auth,String key,UUID order,long expectedVersion,String reason){
        store.outermost();PaymentModel.key(key);input(order,expectedVersion,reason);String body=PaymentModel.JSON.writeValueAsString(List.of("REJECT",order,expectedVersion,reason));
        return store.run(()->{
            var prior=store.read.execute(t->{var s=store.settings();store.authority(auth,s,false);return store.replay(s.checkoutScope(),store.identity.actor(auth),"REJECT",key,body);});
            if(prior.isPresent())return prior.get();
            var answer=new AtomicReference<OperationsStore.Result>();
            String dispositionKey="op-reject-"+store.mac("disposition-key",store.identity.actor(auth)+":"+key+":"+body).substring(0,64);
            settlement.disposeForOrderDecision(auth,dispositionKey,order,1,settlementPolicy.require().fixtureRef(),new SettlementCore.DispositionParticipant(){
                public void authorize(){var s=store.settings();store.authority(auth,s,false);}
                public void complete(SettlementCore.Result disposition){
                    var s=store.settings();var authority=store.authority(auth,s,true);UUID actor=store.identity.actor(auth);
                    var old=store.replay(s.checkoutScope(),actor,"REJECT",key,body);if(old.isPresent()){answer.set(old.get());return;}
                    if(expectedVersion!=0||!store.jdbc.queryForList("SELECT order_id FROM operation_orders WHERE order_id=?",order).isEmpty())throw new PaymentProblem(REVISION_CONFLICT);
                    store.jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
                    String state=disposition.outcome().equals("DISPOSED")?"REJECTED":"REVIEW_REQUIRED";
                    var source=store.source(order,s);
                    store.jdbc.update("INSERT INTO operation_orders VALUES(?,?,?,?,1,?,?,?,?,true)",order,s.checkoutScope(),source.get("effect_id"),state,actor,authority.grant(),reason,disposition.effectId());
                    answer.set(store.complete(auth,s,authority,"REJECT",key,body,order,order,1,state));
                }
            });
            return Objects.requireNonNull(answer.get());
        });
    }
}
