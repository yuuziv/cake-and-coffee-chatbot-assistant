package vn.doancnpm.operations;
import static vn.doancnpm.operations.OperationsStore.*;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.checkout.application.CheckoutCore;
import vn.doancnpm.checkout.domain.CheckoutModel;
import vn.doancnpm.checkout.infrastructure.CheckoutStore;
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.domain.DistanceFeePolicy;
import vn.doancnpm.payment.domain.*;
/** Synthetic pins only, explicitly enrolled before checkout. Never attaches shipping to an existing paid order. */
@Service
public class SyntheticDeliveryAdmission {
    public record Destination(UUID destinationId,UUID ownerId,String label,boolean simulation) {}
    public record DestinationView(UUID destinationId,String label,String latitude,String longitude,String errorMetres,boolean simulation) {}
    public record Quote(UUID quoteId,UUID destinationId,String label,String feeVnd,String lowerMetres,String upperMetres,Instant expiresAt,boolean simulation) {}
    public static class Indeterminate extends PaymentProblem {public Indeterminate(){super(NOT_PAYABLE);}}
    public static class OutOfRange extends PaymentProblem {public OutOfRange(){super(NOT_PAYABLE);}}
    final OperationsStore store;final CheckoutCore checkout;
    public SyntheticDeliveryAdmission(OperationsStore store,CheckoutCore checkout){this.store=store;this.checkout=checkout;}
    OperationsPolicy.Settings settings(){var s=store.settings();try{store.schema.requireDeliveryAdmission(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}return s;}
    Map<String,Object> scope(OperationsPolicy.Settings s,boolean lock){var rows=store.jdbc.queryForList("SELECT * FROM delivery_demo_scopes WHERE scope_id=? AND contract='SIMULATED_DELIVERY_1' AND revoked_at IS NULL AND created_at<=clock_timestamp() AND valid_until>clock_timestamp()"+(lock?" FOR SHARE":""),s.checkoutScope());if(rows.size()!=1)throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);return rows.getFirst();}
    static BigDecimal error(String error){if(error==null||!error.matches("(0|[1-9][0-9]{0,2})(\\.[0-9]{1,6})?"))throw new PaymentProblem(INVALID_REQUEST);var n=new BigDecimal(error);if(n.compareTo(new BigDecimal("100"))>0)throw new PaymentProblem(INVALID_REQUEST);return n;}
    static ExactCoordinate point(String latitude,String longitude){try{return ExactCoordinate.parse(latitude,longitude);}catch(AuthorityProblem e){throw new PaymentProblem(INVALID_REQUEST);}}
    static String number(Object x){return ((BigDecimal)x).stripTrailingZeros().toPlainString();}
    Map<String,Object> receipt(Authentication auth,OperationsPolicy.Settings s,String op,String key,String body){UUID actor=store.identity.actor(auth);var rows=store.jdbc.queryForList("SELECT * FROM delivery_admission_commands WHERE scope_id=? AND actor_id=? AND operation=? AND key_mac=?",s.checkoutScope(),actor,op,store.mac("d-key",op+":"+actor+":"+key));if(rows.isEmpty())return null;var r=rows.getFirst();if(!same(r.get("key_check").toString(),store.mac("d-key-check",op+":"+actor+":"+key))||!same(r.get("body_mac").toString(),store.mac("d-body",body))||!same(r.get("body_check").toString(),store.mac("d-body-check",body)))throw new PaymentProblem(IDEMPOTENCY_CONFLICT);return r;}
    void command(Authentication auth,OperationsPolicy.Settings s,UUID id,String op,String key,String body,Object result,Instant at){UUID actor=store.identity.actor(auth);store.jdbc.update("INSERT INTO delivery_admission_commands(id,scope_id,actor_id,operation,key_mac,key_check,body_mac,body_check,response,created_at) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?)",id,s.checkoutScope(),actor,op,store.mac("d-key",op+":"+actor+":"+key),store.mac("d-key-check",op+":"+actor+":"+key),store.mac("d-body",body),store.mac("d-body-check",body),PaymentModel.JSON.writeValueAsString(result),java.sql.Timestamp.from(at));store.audit.record(actor,"D_"+op,"DELIVERY_ADMISSION_EFFECT",id,"SIMULATED_DELIVERY_1");}
    public Destination publishDestination(Authentication auth,String key,UUID owner,String latitude,String longitude,String errorMetres){
        store.outermost();PaymentModel.key(key);if(owner==null)throw new PaymentProblem(INVALID_REQUEST);point(latitude,longitude);var bound=error(errorMetres);String body=WorkOperations.body("DESTINATION",owner,latitude,longitude,errorMetres);
        return store.run(()->{var people=store.read.execute(tx->{var s=settings();store.authority(auth,s,false);scope(s,false);return store.locks.participants(s.resourceScope());});return store.write.execute(tx->{var s=settings();var users=new HashSet<>(people);users.add(owner);store.identity.lock(auth,users);store.locks.guards(s.inventoryScope(),s.resourceScope(),people);var grant=store.authority(auth,s,true);scope(s,true);
            if(store.jdbc.queryForList("SELECT id FROM users WHERE id=? AND status='ACTIVE' AND email_verified_at IS NOT NULL",owner).isEmpty())throw new PaymentProblem(NOT_FOUND);
            var previous=receipt(auth,s,"DESTINATION",key,body);if(previous!=null)return PaymentModel.JSON.readValue(previous.get("response").toString(),Destination.class);
            if(store.jdbc.queryForObject("SELECT count(*) FROM delivery_demo_destinations WHERE scope_id=? AND owner_id=?",Long.class,s.checkoutScope(),owner)>=100)throw new PaymentProblem(RATE_LIMITED);
            UUID id=UUID.randomUUID();Instant at=store.jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();var result=new Destination(id,owner,"SIMULATED-"+id,true);
            store.jdbc.update("INSERT INTO delivery_demo_destinations VALUES(?,?,?,?,?,?,?,?,?)",id,s.checkoutScope(),owner,result.label(),new BigDecimal(latitude),new BigDecimal(longitude),bound,store.identity.actor(auth),grant.grant());command(auth,s,id,"DESTINATION",key,body,result,at);
            store.jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");settings();scope(s,false);store.authority(auth,s,true,grant.grant());return result;
        });});
    }
    void customer(Authentication auth,OperationsPolicy.Settings s){store.identity.requirePermission(auth,"CHECKOUT_OWN_CREATE");new CheckoutStore(store.jdbc,store.checkoutPolicy).grant(store.identity.actor(auth),store.checkoutPolicy.require(),"ADMIT",false);if(store.jdbc.queryForList("SELECT id FROM users WHERE id=? AND email_verified_at IS NOT NULL",store.identity.actor(auth)).isEmpty())throw new PaymentProblem(FORBIDDEN);}
    Map<String,Object> destination(Authentication auth,OperationsPolicy.Settings s,UUID destination){var rows=store.jdbc.queryForList("SELECT * FROM delivery_demo_destinations WHERE id=? AND scope_id=? AND owner_id=?",destination,s.checkoutScope(),store.identity.actor(auth));if(rows.size()!=1)throw new PaymentProblem(NOT_FOUND);return rows.getFirst();}
    public DestinationView ownDestination(Authentication auth,UUID destination){store.outermost();if(destination==null)throw new PaymentProblem(INVALID_REQUEST);return store.run(()->store.read.execute(tx->{var s=settings();customer(auth,s);scope(s,false);var d=destination(auth,s,destination);return new DestinationView(destination,d.get("label").toString(),number(d.get("latitude")),number(d.get("longitude")),number(d.get("error_metres")),true);}));}
    public Quote quote(Authentication auth,String key,UUID destination,UUID cart,long version){
        store.outermost();PaymentModel.key(key);if(destination==null||cart==null||version<0)throw new PaymentProblem(INVALID_REQUEST);String body=WorkOperations.body("QUOTE",destination,cart,version);
        return store.run(()->store.write.execute(tx->{var s=settings();store.identity.lock(auth,Set.of());customer(auth,s);var source=scope(s,true);var d=destination(auth,s,destination);
            var previous=receipt(auth,s,"QUOTE",key,body);if(previous!=null)return PaymentModel.JSON.readValue(previous.get("response").toString(),Quote.class);
            UUID actor=store.identity.actor(auth);if(store.jdbc.queryForList("SELECT id FROM carts WHERE id=? AND user_id=? AND state='ACTIVE' AND version=? AND expires_at>clock_timestamp() FOR UPDATE",cart,actor,version).isEmpty())throw new PaymentProblem(REVISION_CONFLICT);
            if(store.jdbc.queryForObject("SELECT count(*) FROM delivery_demo_quotes WHERE cart_id=? AND cart_version=?",Long.class,cart,version)>=100)throw new PaymentProblem(RATE_LIMITED);
            var shop=point(number(source.get("latitude")),number(source.get("longitude")));var dest=point(number(d.get("latitude")),number(d.get("longitude")));var model=new KarneyDistance();BigDecimal estimate=model.metres(shop,dest),bound=((BigDecimal)source.get("error_metres")).add((BigDecimal)d.get("error_metres")).add(model.conversionBound(shop)).add(model.conversionBound(dest)).add(new BigDecimal("0.001"));BigDecimal lower=estimate.subtract(bound).max(BigDecimal.ZERO),upper=estimate.add(bound);var fee=DistanceFeePolicy.approvedDec05().assessInterval(lower,upper);
            if(fee.outcome()==DistanceFeePolicy.Outcome.OUT_OF_RANGE)throw new OutOfRange();if(fee.outcome()!=DistanceFeePolicy.Outcome.DETERMINED_FEE)throw new Indeterminate();
            UUID id=UUID.randomUUID();Instant at=store.jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();long amount=fee.feeVnd().orElseThrow();var result=new Quote(id,destination,d.get("label").toString(),Long.toString(amount),lower.toPlainString(),upper.toPlainString(),at.plusSeconds(300),true);
            var frozen=new LinkedHashMap<String,Object>();frozen.put("contract","SIMULATED_DELIVERY_1");frozen.put("quoteId",id.toString());frozen.put("destinationId",destination.toString());frozen.put("label",result.label());frozen.put("feeVnd",result.feeVnd());frozen.put("shopRef",source.get("shop_ref").toString());frozen.put("shopLatitude",number(source.get("latitude")));frozen.put("shopLongitude",number(source.get("longitude")));frozen.put("shopErrorMetres",number(source.get("error_metres")));frozen.put("latitude",number(d.get("latitude")));frozen.put("longitude",number(d.get("longitude")));frozen.put("errorMetres",number(d.get("error_metres")));frozen.put("model",KarneyDistance.MODEL_ID);frozen.put("modelBoundMetres","0.001");frozen.put("lowerMetres",result.lowerMetres());frozen.put("upperMetres",result.upperMetres());frozen.put("approvalRef",source.get("approval_ref").toString());
            store.jdbc.update("INSERT INTO delivery_demo_quotes(id,scope_id,owner_id,issued_epoch,cart_id,cart_version,destination_id,lower_metres,upper_metres,fee_vnd,snapshot,created_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?)",id,s.checkoutScope(),actor,store.jdbc.queryForObject("SELECT security_epoch FROM users WHERE id=?",Long.class,actor),cart,version,destination,lower,upper,amount,PaymentModel.JSON.writeValueAsString(frozen),java.sql.Timestamp.from(at),java.sql.Timestamp.from(at.plusSeconds(300)));
            command(auth,s,id,"QUOTE",key,body,result,at);store.jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");settings();scope(s,false);customer(auth,s);return result;
        }));
    }
    public CheckoutModel.Preview preview(Authentication auth,CheckoutModel.Request request,UUID quote){return checkout.prepareDelivery(auth,request,quote);}
    public CheckoutModel.Issued admit(Authentication auth,String key,CheckoutModel.Admission admission,UUID quote){return checkout.admitDelivery(auth,key,admission,quote);}
}
