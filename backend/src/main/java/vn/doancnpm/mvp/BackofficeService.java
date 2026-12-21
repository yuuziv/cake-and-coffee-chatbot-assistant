package vn.doancnpm.mvp;
import java.util.*;
import java.sql.Timestamp;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;
import org.springframework.beans.factory.ObjectProvider;
import vn.doancnpm.catalog.application.CatalogSelectionService;
import vn.doancnpm.cart.application.CartSubmissionSnapshotService;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.catalog.domain.Money;
@Service
@Transactional
public class BackofficeService {
 private final MvpAuthority a;private final MvpCafeService cafe;private final CatalogSelectionService catalog;private final ObjectProvider<OrderRequestStoreAuthority> stores;private final VnpaySandboxService vnpay;
 public BackofficeService(MvpAuthority a,MvpCafeService cafe,CatalogSelectionService catalog,ObjectProvider<OrderRequestStoreAuthority> stores,VnpaySandboxService vnpay){this.a=a;this.cafe=cafe;this.catalog=catalog;this.stores=stores;this.vnpay=vnpay;}
 public Map<String,Object> context(Authentication auth){a.identity.lock(auth,Set.of());UUID shop;try{shop=stores.getIfUnique().requireCurrentStore().storeId();}catch(RuntimeException e){throw new MvpProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}UUID actor=a.identity.actor(auth);var m=a.one("SELECT * FROM order_request_staff_memberships WHERE user_id=? AND store_id=? AND active FOR SHARE",actor,shop);boolean own=a.business.owner(actor,shop),manager=a.business.manager(actor,shop);var caps=new TreeMap<String,Boolean>();MvpStaffService.CAPS.forEach((k,p)->caps.put(k,Boolean.TRUE.equals(m.get(k))&&a.identity.normalPermission(actor,operationalPermission(k,p))));var cfg=a.db.queryForList("SELECT cash_enabled,max_active_orders,max_active_drinks FROM mvp_store_settings WHERE store_id=?",shop);return Map.of("actorId",actor,"storeName",a.db.queryForObject("SELECT display_name FROM order_request_single_store WHERE store_id=?",String.class,shop),"storeId",shop,"owner",own,"manager",manager,"capabilities",caps,"pos",!own&&caps.get("can_accept")&&a.identity.normalPermission(actor,"ORDER_STORE_READ"),"catalog",a.identity.normalPermission(actor,"CATALOG_MANAGE"),"grantableCapabilities",own||manager?a.business.ceiling(actor,shop):List.of(),"settings",cfg);}
 // The queue and cash commands require read authority. Grant-management policy remains in MvpStaffService.
 private String operationalPermission(String capability,String defaultPermission){
  return switch(capability){
   case "can_cash","can_manage_queue" -> "ORDER_STORE_READ";
   default -> defaultPermission;
  };
 }
 public Map<String,Object> supervision(Authentication auth){var s=a.owner(auth);if(!s.settings().isEmpty()&&a.db.queryForObject("SELECT EXISTS(SELECT 1 FROM checkout_scopes WHERE inventory_scope=?)",Boolean.class,s.settings().get("inventory_scope")))throw new MvpProblem(503,"MVP_SCOPE_MUST_BE_NORMAL");var orders=a.db.queryForList("SELECT o.id,o.request_id, o.state,o.version::text version,o.total_vnd::text total_vnd,o.created_at,CASE WHEN o.table_session_id IS NULL THEN r.intake_source ELSE 'TABLE_SERVICE' END intake_source FROM mvp_orders o JOIN order_requests r ON r.id=o.request_id WHERE o.store_id=? ORDER BY o.created_at DESC,o.id LIMIT 200",s.store());for(var o:orders)o.put("lines",a.db.queryForList("SELECT product_name,variant_name,quantity FROM order_request_lines WHERE request_id=? ORDER BY line_no",o.get("request_id")));return Map.of("orders",orders.stream().map(MvpAuthority::view).toList(),"limit",200,"inventoryConfigured",!s.settings().isEmpty(),"inventory",s.settings().isEmpty()?List.of():inventory(s.store(),s.settings().get("inventory_scope")),"requests",a.db.queryForList("SELECT id,state,created_at FROM order_requests WHERE store_id=? AND state='UNADMITTED' ORDER BY created_at LIMIT 200",s.store()).stream().map(MvpAuthority::view).toList());}
 public Map<String,Object> supervisedOrder(Authentication auth,UUID id){var scope=a.owner(auth);a.one("SELECT id FROM mvp_orders WHERE id=? AND store_id=?",id,scope.store());return cafe.orderView(id,true);}
 private List<Map<String,Object>> inventory(UUID store,Object scope){return a.db.queryForList("SELECT i.id,i.name,u.code unit,sum(b.on_hand)::text on_hand,sum(b.held)::text held,sum(b.committed)::text committed,t.minimum_quantity::text minimum,sum(CASE WHEN NOT b.frozen AND q.outcome='ACCEPTED' AND q.valid_until>clock_timestamp() AND sl.expires_at>clock_timestamp() THEN b.on_hand-b.held-b.committed ELSE 0 END)::text available,(sum(CASE WHEN NOT b.frozen AND q.outcome='ACCEPTED' AND q.valid_until>clock_timestamp() AND sl.expires_at>clock_timestamp() THEN b.on_hand-b.held-b.committed ELSE 0 END)<t.minimum_quantity) below_minimum,b.unit_id=i.unit_id configuration_valid FROM inventory_balances b JOIN inventory_lots l ON l.id=b.lot_id JOIN inventory_source_lines sl ON sl.id=l.source_line_id JOIN ingredients i ON i.id=sl.ingredient_id JOIN measurement_units u ON u.id=b.unit_id JOIN inventory_qc qc ON qc.lot_id=l.id JOIN inventory_qc_events q ON q.id=qc.event_id LEFT JOIN mvp_stock_thresholds t ON t.store_id=? AND t.ingredient_id=i.id AND t.unit_id=b.unit_id WHERE l.scope_id=? GROUP BY i.id,i.name,u.code,t.minimum_quantity,b.unit_id,i.unit_id ORDER BY i.name,u.code LIMIT 500",store,scope);}

 MvpAuthority.Access pos(Authentication auth){var s=a.access(auth,Set.of(),"can_accept","ORDER_CONFIRM");a.identity.requireNormalPermission(auth,"ORDER_STORE_READ");if(a.business.protectedIdentity(s.actor())&&a.business.owner(s.actor(),s.store()))throw new AccessDeniedException("Owner supervision only");return s;}
 public record Line(UUID variantId,int quantity,List<CatalogSelectionService.Choice> choices){}

 public Map<String,Object> quote(Authentication auth,List<Line> input){
  return quote(pos(auth),input,null);
 }
 Map<String,Object> quote(MvpAuthority.Access scope,List<Line> input,UUID tableSession){
  if(input==null||input.isEmpty()||input.size()>20||input.stream().anyMatch(Objects::isNull))throw MvpProblem.invalid();
  if(a.db.queryForObject("SELECT count(*) FROM pos_quotes WHERE actor_id=? AND created_at>clock_timestamp()-interval '1 minute'",Long.class,scope.actor())>=20)
   throw new MvpProblem(429,"POS_RATE_LIMITED");
  var lines=new ArrayList<CartSubmissionSnapshotService.Line>();
  var quotedLines=new ArrayList<Map<String,Object>>();
  var seen=new HashSet<CartSelection>();
  long total=0;
  int units=0;
  for(var line:input){
   if(line.variantId()==null||line.quantity()<1||line.quantity()>10)throw MvpProblem.invalid();
   units+=line.quantity();
   var selection=CartSelection.of(line.variantId(),line.choices()==null?List.of():line.choices(),List.of());
   if(units>50||!seen.add(selection))throw MvpProblem.invalid();
   var price=catalog.snapshot(selection.variantId(),selection.choices(),selection.texts());
   if(price.type()!=vn.doancnpm.catalog.domain.CatalogTypes.ProductType.MADE_TO_ORDER_DRINK)
    throw new MvpProblem(422,"MVP_UNSUPPORTED_BOM");
   long lineTotal=Money.multiply(Money.parse(price.unitPriceVnd()),line.quantity());
   total=Money.add(total,lineTotal);
   UUID lineId=UUID.randomUUID();
   lines.add(new CartSubmissionSnapshotService.Line(lineId,line.quantity(),selection,price));
   quotedLines.add(Map.of("cartLineId",lineId,"quantity",line.quantity(),"selection",selection,
       "pricing",price,"lineTotalVnd",Money.format(lineTotal)));
  }
  UUID id=UUID.randomUUID();
  a.db.update("INSERT INTO pos_quotes(id,actor_id,store_id,lines,total_vnd,table_session_id) VALUES (?,?,?,?::jsonb,?,?)",id,scope.actor(),scope.store(),a.json.json(lines),total,tableSession);
  return Map.of("id",id,"lines",quotedLines,"totalVnd",Money.format(total),"currency","VND",
   "expiresAt",a.db.queryForObject("SELECT expires_at FROM pos_quotes WHERE id=?",Timestamp.class,id).toInstant().toString());
 }
 public Map<String,Object> reconcile(Authentication auth,UUID quote,String key){var s=pos(auth);if(quote==null||key==null||!key.matches("[!-~]{1,128}"))throw MvpProblem.invalid();var q=a.one("SELECT * FROM pos_quotes WHERE id=? AND actor_id=? AND store_id=? AND table_session_id IS NULL",quote,s.actor(),s.store());var receipt=a.db.queryForList("SELECT p.quote_id,r.accepted_order_id FROM pos_request_entries p JOIN order_requests r ON r.id=p.request_id WHERE p.actor_id=? AND p.store_id=? AND p.key_hash=?",s.actor(),s.store(),CartSelection.hash(key));if(!receipt.isEmpty()){if(!quote.equals(receipt.getFirst().get("quote_id")))throw new MvpProblem(409,"MVP_KEY_REUSED");return Map.of("code","POS_ORDER_FOUND","orderId",receipt.getFirst().get("accepted_order_id"));}boolean expired=!((Timestamp)q.get("expires_at")).toInstant().isAfter(a.db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant());return Map.of("code",expired?"POS_EXPIRED_NO_ORDER":"POS_OUTCOME_PENDING","expiresAt",((Timestamp)q.get("expires_at")).toInstant().toString());}
 public record Create(UUID quoteId,String guestName,String serviceMode,String tableLabel,String note,String paymentMethod){}
 private String bounded(String value,int max){if(value==null||value.codePointCount(0,value.length())>max||value.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))throw MvpProblem.invalid();return value;}
 public Map<String,Object> create(Authentication auth,String key,Create input){var s=pos(auth);if(input==null||input.quoteId()==null||input.serviceMode()==null||!Set.of("DINE_IN","TAKEAWAY").contains(input.serviceMode())||!("CASH_AT_COUNTER".equals(input.paymentMethod())||"VNPAY_SANDBOX".equals(input.paymentMethod())))throw MvpProblem.invalid();boolean qr="VNPAY_SANDBOX".equals(input.paymentMethod());if(qr&&!Boolean.TRUE.equals(s.member().get("can_cash")))throw new AccessDeniedException("Current cash-handling capability required");bounded(input.guestName(),70);bounded(input.tableLabel(),12);bounded(input.note(),240);if(input.serviceMode().equals("TAKEAWAY")&&!input.tableLabel().isEmpty())throw MvpProblem.invalid();if(key==null||!key.matches("[!-~]{1,128}"))throw MvpProblem.invalid();String hash=CartSelection.hash(a.json.json(input));var old=a.db.queryForList("SELECT * FROM pos_request_entries WHERE actor_id=? AND key_hash=?",s.actor(),CartSelection.hash(key));if(!old.isEmpty()){var receipt=old.getFirst();if(!hash.equals(receipt.get("payload_hash"))||!s.store().equals(receipt.get("store_id")))throw new MvpProblem(409,"MVP_KEY_REUSED");return cafe.processingOrder(auth,(UUID)a.one("SELECT accepted_order_id FROM order_requests WHERE id=?",receipt.get("request_id")).get("accepted_order_id"));}
 if(qr&&!vnpay.posEnabled())throw new MvpProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
 return createQuoted(auth,s,key,input,hash,null);
 }
 Map<String,Object> createTableBatch(Authentication auth,MvpAuthority.Access scope,String key,UUID quoteId,UUID tableSession,String label,String note){
  var input=new Create(quoteId,"","DINE_IN",label,note,"CASH_AT_COUNTER");
  return createQuoted(auth,scope,"table-batch-"+UUID.randomUUID(),input,CartSelection.hash(a.json.json(Map.of("sessionId",tableSession,"key",key))),tableSession);
 }
 private Map<String,Object> createQuoted(Authentication auth,MvpAuthority.Access s,String key,Create input,String hash,UUID tableSession){
 var q=a.one("SELECT * FROM pos_quotes WHERE id=? AND actor_id=? AND store_id=? AND table_session_id IS NOT DISTINCT FROM ? FOR SHARE",input.quoteId(),s.actor(),s.store(),tableSession);if(!((Timestamp)q.get("expires_at")).toInstant().isAfter(a.db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant()))throw new MvpProblem(409,"POS_QUOTE_EXPIRED");if(!a.db.queryForList("SELECT request_id FROM pos_request_entries WHERE quote_id=?",input.quoteId()).isEmpty())throw new MvpProblem(409,"POS_QUOTE_USED");
 var lines=Arrays.asList(a.json.decode(q.get("lines").toString(),CartSubmissionSnapshotService.Line[].class));UUID id=UUID.randomUUID();a.db.update("INSERT INTO order_requests(id,store_id,store_scope,total_vnd,currency,fulfillment,state,version,line_count,intake_source,intended_payment_method) VALUES (?,?,?,?,'VND','PICKUP','UNADMITTED',0,?,'WALK_IN',?)",id,s.store(),s.store(),q.get("total_vnd"),lines.size(),input.paymentMethod());int n=0;for(var l:lines)a.db.update("INSERT INTO order_request_lines(request_id,line_no,product_id,variant_id,product_name,variant_name,quantity,unit_price_vnd,snapshot) VALUES (?,?,?,?,?,?,?,?,?::jsonb)",id,n++,l.pricing().productId(),l.pricing().variantId(),l.pricing().productName(),l.pricing().variantName(),l.quantity(),Money.parse(l.pricing().unitPriceVnd()),a.json.json(l));a.db.update("INSERT INTO pos_request_entries(request_id,quote_id,actor_id,store_id,key_hash,payload_hash,guest_name,service_mode,table_label,note,table_session_id) VALUES (?,?,?,?,?,?,?,?,?,?,?)",id,input.quoteId(),s.actor(),s.store(),CartSelection.hash(key),hash,input.guestName(),input.serviceMode(),input.tableLabel(),input.note(),tableSession);a.audit.record(s.actor(),"ORDER_REQUEST_SUBMITTED","ORDER_REQUEST",id,"Walk-in;no customer account or cart impersonation");return cafe.accept(auth,id,"pos-admit-"+id,Map.of("expectedVersion","0"));}
}
