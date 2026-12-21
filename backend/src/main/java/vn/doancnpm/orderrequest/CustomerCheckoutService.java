package vn.doancnpm.orderrequest;
import java.util.*;
import java.sql.Timestamp;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.cart.application.*;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.identity.application.IdentityWriteFence;
@Service
public class CustomerCheckoutService {
 private final vn.doancnpm.mvp.VnpaySandboxService sandbox;
 private final TransactionTemplate tx;
 private final StoreDeliveryPolicy policy;
 private final JdbcTemplate db;private final IdentityWriteFence identity;private final CartSubmissionSnapshotService capture;private final org.springframework.beans.factory.ObjectProvider<OrderRequestStoreAuthority> stores;
 public CustomerCheckoutService(JdbcTemplate db,IdentityWriteFence identity,CartSubmissionSnapshotService capture,org.springframework.beans.factory.ObjectProvider<OrderRequestStoreAuthority> stores,vn.doancnpm.mvp.VnpaySandboxService sandbox,PlatformTransactionManager manager,StoreDeliveryPolicy policy){this.policy=policy;this.tx=new TransactionTemplate(manager);this.sandbox=sandbox;this.db=db;this.identity=identity;this.capture=capture;this.stores=stores;}
 public record Quote(UUID id,String fulfillment,String subtotalVnd,String deliveryFeeVnd,String totalVnd,String currency,String paymentMethod,String expiresAt,Object address,String deliveryPricingMethod,Integer distanceMetres,Integer durationSeconds){@Override public String toString(){return "CheckoutQuote[redacted]";}}
 public record Input(UUID cartId,String expectedCartVersion,String fulfillment,UUID addressId,String paymentMethod){
  public Input(UUID cartId,String expectedCartVersion,String fulfillment,UUID addressId){this(cartId,expectedCartVersion,fulfillment,addressId,null);}
 }
 public Quote quote(Authentication auth,CartSession.Owner owner,Input in){
  if(in==null||in.fulfillment()==null)throw OrderRequestProblem.invalid();
  if("DELIVERY".equals(in.fulfillment()))throw new OrderRequestProblem(422,"DELIVERY_INQUIRY_REQUIRED");
  if(!"PICKUP".equals(in.fulfillment())||in.addressId()!=null)throw OrderRequestProblem.invalid();
  return tx.execute(status->{
   identity.lock(auth,Set.of());identity.requirePermission(auth,"CHECKOUT_OWN_CREATE");
   UUID customer=identity.actor(auth);
   boolean online="VNPAY_SANDBOX".equals(in.paymentMethod());
   if(in.paymentMethod()!=null&&!online&&!"CASH_AT_COUNTER".equals(in.paymentMethod()))throw OrderRequestProblem.invalid();
   if(online&&!sandbox.available())throw new OrderRequestProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
   var snapshot=capture.capture(owner,in.cartId(),in.expectedCartVersion());
   UUID store;
   try{store=stores.getIfUnique().requireCurrentStore().storeId();}
   catch(RuntimeException unavailable){throw new OrderRequestProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
   if(db.queryForObject("SELECT count(*) FROM customer_checkout_quotes WHERE customer_id=? AND created_at>clock_timestamp()-interval '1 minute'",Long.class,customer)>=20)
    throw new OrderRequestProblem(429,"CHECKOUT_QUOTE_RATE_LIMITED");
   long total=Money.parse(snapshot.totalVnd());
   if(online&&(total<=0||total>9_999_999_999L))throw new OrderRequestProblem(422,"VNPAY_SANDBOX_INVALID_PAYMENT");
   UUID id=UUID.randomUUID();
   db.update("""
          INSERT INTO customer_checkout_quotes(id,customer_id,store_id,cart_id,cart_version,fulfillment,subtotal_vnd,fee_vnd,total_vnd,payment_method)
          VALUES (?,?,?,?,?,'PICKUP',?,0,?,?)
          """,id,customer,store,in.cartId(),snapshot.cartVersion(),total,total,online?"VNPAY_SANDBOX":null);
   String expires=db.queryForObject("SELECT expires_at FROM customer_checkout_quotes WHERE id=?",Timestamp.class,id).toInstant().toString();
   return new Quote(id,"PICKUP",snapshot.totalVnd(),"0",snapshot.totalVnd(),"VND",online?"VNPAY_SANDBOX":"CASH_AT_COUNTER",expires,null,null,null,null);
  });
 }
 public Map<String,Object> verified(UUID id,UUID customer,UUID cart,long version,UUID store,String subtotal,boolean manual){
  var rows=db.queryForList("SELECT * FROM customer_checkout_quotes WHERE id=? AND customer_id=? FOR SHARE",id,customer);
  if(rows.size()!=1)throw new OrderRequestProblem(404,"NOT_FOUND");var q=rows.getFirst();
  if(!cart.equals(q.get("cart_id"))||((Number)q.get("cart_version")).longValue()!=version||!store.equals(q.get("store_id"))||Money.parse(subtotal)!=((Number)q.get("subtotal_vnd")).longValue())throw new OrderRequestProblem(409,"CHECKOUT_QUOTE_STALE");
  if(!db.queryForObject("SELECT expires_at>clock_timestamp() FROM customer_checkout_quotes WHERE id=?",Boolean.class,id))throw new OrderRequestProblem(409,"CHECKOUT_QUOTE_EXPIRED");
  if((q.get("manual_offer_id")!=null)!=manual)throw new OrderRequestProblem(409,"DELIVERY_INQUIRY_REQUIRED");
  if("DELIVERY".equals(q.get("fulfillment")))validateDeliveryQuote(q);
  if ("VNPAY_SANDBOX".equals(q.get("payment_method"))&&!sandbox.available())throw new OrderRequestProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
  return q;
 }
 public boolean sandboxAvailable(){return sandbox.available();}
 public void validateCodPreparation(UUID request){
  // Accepted totals stay frozen. Only current delivery/COD permission and legacy zone revocation gate START.
  var rows=db.queryForList("""
          SELECT q.* FROM order_requests r JOIN customer_checkout_quotes q ON q.id=r.quote_id
          WHERE r.id=? AND r.store_id=q.store_id AND q.fulfillment='DELIVERY'
          """,request);
  if(rows.size()!=1)throw new OrderRequestProblem(503,"DELIVERY_CONFIGURATION_UNAVAILABLE");
  var quote=rows.getFirst();
  UUID store=(UUID)quote.get("store_id");
  policy.lock(store,false);
  policy.read(store).requirePayment(false);
  if(quote.get("zone_id")!=null){
   var zones=db.queryForList("""
           SELECT z.id FROM customer_delivery_zones z JOIN customer_checkout_quotes q ON q.zone_id=z.id
           WHERE q.id=? AND z.store_id=q.store_id AND z.active AND z.cod_enabled
            AND z.province_or_city=q.address_snapshot->>'province_or_city'
            AND z.ward_or_commune=q.address_snapshot->>'ward_or_commune' FOR SHARE OF z
           """,quote.get("id"));
   if(zones.size()!=1)throw new OrderRequestProblem(503,"DELIVERY_CONFIGURATION_UNAVAILABLE");
  }
 }

 public void validateDeliveryQuote(Map<String,Object> quote){
  boolean addressCurrent=!db.queryForList("""
      SELECT id FROM customer_addresses WHERE id=? AND customer_id=? AND active AND version=? FOR SHARE
      """,quote.get("address_id"),quote.get("customer_id"),quote.get("address_version")).isEmpty();
  if(!addressCurrent)throw new OrderRequestProblem(409,"ADDRESS_STALE");
  UUID store=(UUID)quote.get("store_id");
  policy.lock(store,false);
  validatePolicy(quote,policy.read(store));
 }

 private void validatePolicy(Map<String,Object> quote,StoreDeliveryPolicy.Settings settings){
  if(quote.get("manual_offer_id")==null||!settings.manual()
     ||!Objects.equals(settings.version(),quote.get("delivery_settings_version")))
   throw new OrderRequestProblem(409,"CHECKOUT_QUOTE_STALE");
  settings.requirePayment("VNPAY_SANDBOX".equals(quote.get("payment_method")));
 }

 boolean requoteRequired(UUID id){
  var rows=db.queryForList("""
          SELECT q.* FROM customer_checkout_quotes q JOIN customer_addresses a ON a.id=q.address_id
             AND a.customer_id=q.customer_id AND a.active AND a.version=q.address_version WHERE q.id=?
          """,id);
  if(rows.isEmpty())return true;
  var quote=rows.getFirst();
  try{validatePolicy(quote,policy.read((UUID)quote.get("store_id")));return false;}
  catch(OrderRequestProblem stale){return true;}
 }
}
