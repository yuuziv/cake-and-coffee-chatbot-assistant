package vn.doancnpm.mvp;

import java.math.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.cart.application.CartSubmissionSnapshotService;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;

/** Normal single-store physical operations. No synthetic checkout/payment or SourceIssuer calls. */
@Service
public class MvpCafeService {
    private final JdbcTemplate db; private final IdentityWriteFence identities; private final BusinessAudit audit;
    private final CartStore json; private final CatalogSelectionService catalog; private final CatalogConsistencyGuard catalogGuard;
    private final vn.doancnpm.orderrequest.CustomerCheckoutService checkout;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;
    private record Access(UUID actor,UUID store,Map<String,Object> member,Map<String,Object> cfg) {}
    public MvpCafeService(JdbcTemplate db,IdentityWriteFence identities,BusinessAudit audit,CartStore json,CatalogSelectionService catalog,CatalogConsistencyGuard catalogGuard,ObjectProvider<OrderRequestStoreAuthority> stores,vn.doancnpm.orderrequest.CustomerCheckoutService checkout){this.checkout=checkout;this.db=db;this.identities=identities;this.audit=audit;this.json=json;this.catalog=catalog;this.catalogGuard=catalogGuard;this.stores=stores;}
    private Map<String,Object> one(String sql,Object...args){var rows=db.queryForList(sql,args);if(rows.size()!=1)throw new MvpProblem(404,"MVP_NOT_FOUND");return rows.getFirst();}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
    private long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private UUID uid(Map<String,Object> row,String key){return (UUID)row.get(key);}
    private Instant time(Object value){return ((Timestamp)value).toInstant();}
    private boolean flag(Access a,String name){return Boolean.TRUE.equals(a.member.get(name));}
    private boolean permission(Authentication auth,String p){return identities.normalPermission(identities.actor(auth),p);}
    private Access access(Authentication auth,Set<UUID> subjects,boolean config){
        identities.lock(auth,subjects);UUID actor=identities.actor(auth),store;
        try{var source=stores.getIfUnique();if(source==null)throw new IllegalStateException();store=source.requireCurrentStore().storeId();}catch(RuntimeException e){throw new MvpProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
        var rows=db.queryForList("SELECT * FROM order_request_staff_memberships WHERE user_id=? AND store_id=? AND active FOR SHARE",actor,store);
        if(rows.size()!=1)throw new AccessDeniedException("Current store assignment required");
        var cfgs=db.queryForList("SELECT * FROM mvp_store_settings WHERE store_id=? FOR UPDATE",store);
        if(config&&cfgs.size()!=1)throw new MvpProblem(503,"MVP_CONFIGURATION_UNAVAILABLE");
        return new Access(actor,store,rows.getFirst(),cfgs.isEmpty()?Map.of():cfgs.getFirst());
    }
    private void require(Authentication auth,Access a,String capability,String permission){if(!flag(a,capability))throw new AccessDeniedException("Scoped capability required");identities.requireNormalPermission(auth,permission);}
    private void inventory(Access a){
        if(Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM checkout_scopes WHERE inventory_scope=?)",Boolean.class,uid(a.cfg,"inventory_scope"))))throw new MvpProblem(503,"MVP_SCOPE_MUST_BE_NORMAL");
        db.queryForList("SELECT id FROM inventory_scopes WHERE id=? FOR UPDATE",uid(a.cfg,"inventory_scope"));
    }
    private long version(Object value){if(!(value instanceof String s))throw MvpProblem.invalid();return CartSelection.version(s);}
    private void expected(Map<String,Object> row,Object value){if(number(row,"version")!=version(value))throw new MvpProblem(409,"MVP_STALE");}
    private String text(Object value,int min,int max){if(!(value instanceof String s))throw MvpProblem.invalid();s=s.strip();if(s.codePointCount(0,s.length())<min||s.codePointCount(0,s.length())>max||s.codePoints().anyMatch(Character::isISOControl))throw MvpProblem.invalid();return s;}
    private UUID uuid(Object value){try{if(!(value instanceof String s)||!s.matches("[a-fA-F0-9-]{36}"))throw MvpProblem.invalid();return UUID.fromString(s);}catch(IllegalArgumentException e){throw MvpProblem.invalid();}}
    private BigDecimal qty(Object value,boolean zero){try{String s=text(value,1,40);if(!s.matches("(0|[1-9][0-9]{0,17})(\\.[0-9]{1,6})?"))throw MvpProblem.invalid();var n=new BigDecimal(s);if(n.signum()<0||!zero&&n.signum()==0)throw MvpProblem.invalid();return n;}catch(NumberFormatException e){throw MvpProblem.invalid();}}
    private String decimal(BigDecimal n){return n.stripTrailingZeros().toPlainString();}
    private Object canonical(Object value){if(value instanceof Map<?,?> m){var out=new TreeMap<String,Object>();m.forEach((k,v)->out.put(k.toString(),canonical(v)));return out;}if(value instanceof List<?> l)return l.stream().map(this::canonical).toList();return value;}
    private String hash(Object value){return CartSelection.hash(json.json(canonical(value)));}
    private UUID replay(Access a,String key,String operation,Object body){if(key==null||!key.matches("[!-~]{1,128}"))throw MvpProblem.invalid();var rows=db.queryForList("SELECT * FROM mvp_commands WHERE actor_id=? AND store_id=? AND key_hash=?",a.actor,a.store,CartSelection.hash(key));if(rows.isEmpty())return null;var r=rows.getFirst();if(!operation.equals(r.get("operation"))||!hash(body).equals(r.get("request_hash")))throw new MvpProblem(409,"MVP_KEY_REUSED");return uid(r,"resource_id");}
    private void receipt(Access a,String key,String op,Object body,UUID result){db.update("INSERT INTO mvp_commands(actor_id,store_id,key_hash,request_hash,operation,resource_id) VALUES (?,?,?,?,?,?)",a.actor,a.store,CartSelection.hash(key),hash(body),op,result);}
    private void event(UUID order,String state,String actor,String note){db.update("INSERT INTO mvp_order_events(id,order_id,state,actor_ref,note) VALUES (?,?,?,?,?)",UUID.randomUUID(),order,state,actor,note);}
    @Transactional public Map<String,Object> context(Authentication auth){var a=access(auth,Set.of(),false);var caps=new LinkedHashMap<String,Object>();for(var e:Map.of("stockRead","can_stock_read","stockWrite","can_stock_write","accept","can_accept","cash","can_cash","prepare","can_prepare","manage","can_manage_queue","handover","can_handover").entrySet()){String p=e.getKey().startsWith("stock")?"INVENTORY_MANAGE":e.getKey().equals("prepare")?"PRODUCTION_ASSIGNED_UPDATE":e.getKey().equals("handover")?"PICKUP_HANDOVER":"ORDER_STORE_READ";caps.put(e.getKey(),flag(a,e.getValue())&&permission(auth,p));}return Map.of("capabilities",caps,"configured",!a.cfg.isEmpty(),"cashEnabled",Boolean.TRUE.equals(a.cfg.get("cash_enabled")),"maxActiveOrders",a.cfg.getOrDefault("max_active_orders",0));}
    @Transactional public Map<String,Object> stock(Authentication auth){var a=access(auth,Set.of(),true);if(!flag(a,"can_stock_read")&&!flag(a,"can_stock_write"))throw new AccessDeniedException("Stock permission required");identities.requireNormalPermission(auth,"INVENTORY_MANAGE");inventory(a);expire(a.cfg);
        var rows=db.queryForList("SELECT l.id,l.posted_by,i.id ingredient_id,i.name,i.unit_id,u.code unit_code,b.on_hand,b.held,b.committed,b.version,b.frozen,s.expires_at,q.outcome,q.valid_until FROM inventory_lots l JOIN inventory_balances b ON b.lot_id=l.id JOIN inventory_source_lines s ON s.id=l.source_line_id JOIN ingredients i ON i.id=s.ingredient_id JOIN measurement_units u ON u.id=i.unit_id JOIN inventory_qc c ON c.lot_id=l.id JOIN inventory_qc_events q ON q.id=c.event_id WHERE l.scope_id=? ORDER BY s.expires_at,l.id LIMIT 500",uid(a.cfg,"inventory_scope"));
        for(var row:rows){boolean usable=!Boolean.TRUE.equals(row.get("frozen"))&&"ACCEPTED".equals(row.get("outcome"))&&time(row.get("expires_at")).isAfter(now())&&row.get("valid_until")!=null&&time(row.get("valid_until")).isAfter(now());row.put("available",usable?decimal(((BigDecimal)row.get("on_hand")).subtract((BigDecimal)row.get("held")).subtract((BigDecimal)row.get("committed"))):"0");for(var k:List.of("on_hand","held","committed"))row.put(k,decimal((BigDecimal)row.get(k)));row.put("version",row.get("version").toString());row.put("canReview",flag(a,"can_stock_write")&&!a.actor.equals(row.get("posted_by"))&&"PENDING".equals(row.get("outcome")));row.remove("posted_by");row.replaceAll((k,v)->iso(v));}
        return Map.of("lots",rows,"ingredients",db.queryForList("SELECT i.id,i.name,i.unit_id,u.code unit_code FROM ingredients i JOIN measurement_units u ON u.id=i.unit_id WHERE i.active ORDER BY i.name LIMIT 500"),"units",db.queryForList("SELECT id,code,name,dimension FROM measurement_units ORDER BY code LIMIT 500"));
    }
    @Transactional public List<Map<String,Object>> movements(Authentication auth){var a=access(auth,Set.of(),true);if(!flag(a,"can_stock_read")&&!flag(a,"can_stock_write"))throw new AccessDeniedException("Stock permission required");identities.requireNormalPermission(auth,"INVENTORY_MANAGE");return db.queryForList("SELECT 'PHYSICAL_RECEIPT' kind,d.reference,d.reason,d.base_quantity::text quantity,d.created_at,i.name FROM mvp_stock_documents d JOIN ingredients i ON i.id=d.ingredient_id WHERE d.store_id=? AND d.kind='RECEIVE' UNION ALL SELECT m.kind,coalesce(d.reference,o.id::text),coalesce(d.reason,'Nguyên liệu đã dùng cho chế biến'),m.quantity::text,m.created_at,i.name FROM mvp_stock_movements m JOIN inventory_lots l ON l.id=m.lot_id JOIN inventory_source_lines s ON s.id=l.source_line_id JOIN ingredients i ON i.id=s.ingredient_id LEFT JOIN mvp_stock_documents d ON d.id=m.document_id LEFT JOIN mvp_orders o ON o.id=m.order_id WHERE l.scope_id=? ORDER BY created_at DESC LIMIT 200",a.store,uid(a.cfg,"inventory_scope")).stream().map(this::sqlView).toList();}
    private record Converted(UUID unit,BigDecimal factor,BigDecimal base){}
    private Converted convert(UUID ingredient,UUID entered,BigDecimal amount){var i=one("SELECT i.unit_id,i.active,u.dimension FROM ingredients i JOIN measurement_units u ON u.id=i.unit_id WHERE i.id=? FOR SHARE OF i,u",ingredient);if(!Boolean.TRUE.equals(i.get("active")))throw new MvpProblem(422,"MVP_INGREDIENT_INACTIVE");UUID target=uid(i,"unit_id");BigDecimal factor=BigDecimal.ONE;if(!target.equals(entered)){var rows=db.queryForList("SELECT c.factor FROM mvp_unit_conversions c JOIN measurement_units u ON u.id=c.from_unit WHERE c.from_unit=? AND c.to_unit=? AND c.active AND u.dimension=? FOR SHARE OF c",entered,target,i.get("dimension"));if(rows.size()!=1)throw new MvpProblem(422,"MVP_UNIT_CONVERSION_UNAVAILABLE");factor=(BigDecimal)rows.getFirst().get("factor");}BigDecimal base;try{base=amount.multiply(factor).setScale(6,RoundingMode.UNNECESSARY);}catch(ArithmeticException e){throw new MvpProblem(422,"MVP_UNIT_PRECISION");}if(base.compareTo(new BigDecimal("999999999999999999.999999"))>0)throw MvpProblem.invalid();return new Converted(target,factor,base);}
    private void doc(Access a,UUID id,String kind,String reference,String reason,UUID lot,UUID ingredient,UUID entered,BigDecimal amount,Converted c){db.update("INSERT INTO mvp_stock_documents(id,store_id,actor_id,kind,reference,reason,lot_id,ingredient_id,unit_id,entered_unit,entered_quantity,base_quantity,conversion_factor) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",id,a.store,a.actor,kind,reference,reason,lot,ingredient,c.unit,entered,amount,c.base,c.factor);}
    @Transactional public Map<String,Object> receive(Authentication auth,String key,Map<String,Object> body){var a=access(auth,Set.of(),true);require(auth,a,"can_stock_write","INVENTORY_MANAGE");UUID old=replay(a,key,"RECEIVE",body);if(old!=null)return document(a,old);if(!Boolean.TRUE.equals(body.get("confirmedPhysical")))throw MvpProblem.invalid();String sourceKind=text(body.get("sourceKind"),1,30);if(!Set.of("OPENING_STOCKTAKE","EXTERNAL_DELIVERY").contains(sourceKind))throw MvpProblem.invalid();inventory(a);catalogGuard.shared();UUID ingredient=uuid(body.get("ingredientId")),entered=uuid(body.get("unitId"));BigDecimal amount=qty(body.get("quantity"),false);var c=convert(ingredient,entered,amount);String ref=text(body.get("reference"),1,160),reason=text(body.get("reason"),3,500);Instant at=now(),expiry;try{expiry=Instant.parse(text(body.get("expiresAt"),1,50));}catch(RuntimeException e){throw MvpProblem.invalid();}if(!expiry.isAfter(at)||expiry.isAfter(at.plus(Duration.ofDays(3650))))throw MvpProblem.invalid();UUID id=UUID.randomUUID(),line=UUID.randomUUID(),lot=UUID.randomUUID(),effect=UUID.randomUUID(),qc=UUID.randomUUID(),scope=uid(a.cfg,"inventory_scope"),location=uid(a.cfg,"location_id");
        doc(a,id,"RECEIVE",ref,reason,lot,ingredient,entered,amount,c);
        db.update("INSERT INTO inventory_sources(id,scope_id,kind,party_ref,occurrence_ref,evidence_ref,received_at,cutoff_at,valid_until,line_count) VALUES (?,?,?,?,?,?,?,?,?,1)",id,scope,sourceKind,a.actor,id,id,Timestamp.from(at),sourceKind.equals("OPENING_STOCKTAKE")?Timestamp.from(at):null,Timestamp.from(expiry));
        db.update("INSERT INTO inventory_source_documents VALUES (?,?,?)",scope,id,id);
        db.update("INSERT INTO inventory_source_lines(id,scope_id,source_id,line_ref,physical_line_ref,location_id,ingredient_id,unit_id,quantity,batch_ref,evidence_ref,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",line,scope,id,id,id,location,ingredient,c.unit,c.base,id,id,Timestamp.from(expiry));
        db.update("INSERT INTO inventory_receipts(id,scope_id,source_id,maker_id,state) VALUES (?,?,?,?,'DRAFT')",id,scope,id,a.actor);
        db.update("INSERT INTO inventory_lots(id,scope_id,receipt_id,source_line_id,location_id,unit_id,posted_by) VALUES (?,?,?,?,?,?,?)",lot,scope,id,line,location,c.unit,a.actor);
        db.update("INSERT INTO inventory_balances(lot_id,scope_id,location_id,unit_id,on_hand) VALUES (?,?,?,?,?)",lot,scope,location,c.unit,c.base);
        db.update("INSERT INTO inventory_effects(id,actor_id,scope_id,kind,receipt_id,result_version,completed_at) VALUES (?,?,?,'RECEIPT_POSTED',?,1,clock_timestamp())",effect,a.actor,scope,id);
        db.update("INSERT INTO mvp_inventory_effects VALUES (?,?)",effect,id);
        db.update("INSERT INTO inventory_movements(id,scope_id,lot_id,effect_id,kind,quantity) VALUES (?,?,?,?,'CREDIT',?)",UUID.randomUUID(),scope,lot,effect,c.base);
        db.update("INSERT INTO inventory_qc_events(id,lot_id,scope_id,version,actor_id,outcome,evidence_ref,effect_id) VALUES (?,?,?,0,?,'PENDING',?,?)",qc,lot,scope,a.actor,id,effect);db.update("INSERT INTO inventory_qc VALUES (?,?,0,?)",lot,scope,qc);
        db.update("INSERT INTO inventory_posted_sources VALUES (?,?,?)",id,scope,id);db.update("UPDATE inventory_receipts SET state='POSTED',version=1,posted_by=?,posted_at=clock_timestamp() WHERE id=?",a.actor,id);
        receipt(a,key,"RECEIVE",body,id);audit.record(a.actor,"MVP_STOCK_RECEIVED","MVP_STOCK_DOCUMENT",id,reason);return document(a,id);
    }
    private Map<String,Object> document(Access a,UUID id){return sqlView(one("SELECT id,kind,reference,reason,lot_id,base_quantity::text quantity,created_at FROM mvp_stock_documents WHERE id=? AND store_id=?",id,a.store));}
    private Map<String,Object> lot(Access a,UUID id){return one("SELECT b.*,l.posted_by,s.ingredient_id,s.expires_at,q.outcome,q.valid_until,c.version qc_version FROM inventory_balances b JOIN inventory_lots l ON l.id=b.lot_id JOIN inventory_source_lines s ON s.id=l.source_line_id JOIN inventory_qc c ON c.lot_id=l.id JOIN inventory_qc_events q ON q.id=c.event_id WHERE b.lot_id=? AND b.scope_id=? FOR UPDATE OF b",id,uid(a.cfg,"inventory_scope"));}
    @Transactional public Map<String,Object> count(Authentication auth,UUID lot,String key,Map<String,Object> body){var a=access(auth,Set.of(),true);require(auth,a,"can_stock_write","INVENTORY_MANAGE");var canonical=Map.of("lot",lot,"body",body);UUID old=replay(a,key,"COUNT",canonical);if(old!=null)return document(a,old);inventory(a);expire(a.cfg);catalogGuard.shared();var row=lot(a,lot);expected(row,body.get("expectedVersion"));UUID ingredient=uid(row,"ingredient_id"),entered=uuid(body.get("unitId"));BigDecimal amount=qty(body.get("observedQuantity"),true);var c=convert(ingredient,entered,amount);if(!uid(row,"unit_id").equals(c.unit))throw new MvpProblem(422,"MVP_RECIPE_UNIT_DRIFT");BigDecimal reserved=((BigDecimal)row.get("held")).add((BigDecimal)row.get("committed"));if(c.base.compareTo(reserved)<0)throw new MvpProblem(409,"MVP_COUNT_BELOW_RESERVED");UUID id=UUID.randomUUID();String reason=text(body.get("reason"),3,500);doc(a,id,"COUNT",text(body.get("reference"),1,160),reason,lot,ingredient,entered,amount,c);BigDecimal delta=c.base.subtract((BigDecimal)row.get("on_hand"));if(delta.signum()!=0)db.update("INSERT INTO mvp_stock_movements(id,lot_id,document_id,kind,quantity,actor_id) VALUES (?,?,?,'COUNT',?,?)",UUID.randomUUID(),lot,id,delta,a.actor);db.update("UPDATE inventory_balances SET on_hand=?,version=version+1 WHERE lot_id=?",c.base,lot);receipt(a,key,"COUNT",canonical,id);audit.record(a.actor,"MVP_STOCK_COUNTED","MVP_STOCK_DOCUMENT",id,reason);return document(a,id);}
    @Transactional public Map<String,Object> qc(Authentication auth,UUID lot,String key,Map<String,Object> body){var a=access(auth,Set.of(),true);require(auth,a,"can_stock_write","INVENTORY_MANAGE");var canonical=Map.of("lot",lot,"body",body);UUID old=replay(a,key,"QC",canonical);if(old!=null)return document(a,old);if(!Boolean.TRUE.equals(body.get("confirmedQuality")))throw MvpProblem.invalid();inventory(a);var row=lot(a,lot);expected(row,body.get("expectedVersion"));if(a.actor.equals(row.get("posted_by")))throw new MvpProblem(403,"MVP_QC_SEPARATE_REVIEWER");if(!"PENDING".equals(row.get("outcome"))||!time(row.get("expires_at")).isAfter(now()))throw new MvpProblem(409,"MVP_QC_NOT_USABLE");UUID id=UUID.randomUUID(),effect=UUID.randomUUID(),qc=UUID.randomUUID(),scope=uid(a.cfg,"inventory_scope");String reason=text(body.get("reason"),3,500);doc(a,id,"QC",text(body.get("reference"),1,160),reason,lot,uid(row,"ingredient_id"),uid(row,"unit_id"),BigDecimal.ZERO,new Converted(uid(row,"unit_id"),BigDecimal.ONE,BigDecimal.ZERO));long version=number(row,"qc_version")+1;
        db.update("INSERT INTO inventory_effects(id,actor_id,scope_id,kind,lot_id,result_version,completed_at) VALUES (?,?,?,'QC_REVIEWED',?,?,clock_timestamp())",effect,a.actor,scope,lot,version);db.update("INSERT INTO mvp_inventory_effects VALUES (?,?)",effect,id);
        db.update("INSERT INTO inventory_qc_events(id,lot_id,scope_id,version,actor_id,outcome,evidence_ref,valid_until,effect_id) VALUES (?,?,?,?,?,'ACCEPTED',?,?,?)",qc,lot,scope,version,a.actor,id,row.get("expires_at"),effect);db.update("UPDATE inventory_qc SET version=version+1,event_id=? WHERE lot_id=?",qc,lot);db.update("UPDATE inventory_balances SET version=version+1 WHERE lot_id=?",lot);receipt(a,key,"QC",canonical,id);audit.record(a.actor,"MVP_STOCK_QC","MVP_STOCK_DOCUMENT",id,reason);return document(a,id);
    }
    @Transactional public Map<String,Object> accept(Authentication auth,UUID request,String key,Map<String,Object> body){
        // Customer cancellation holds User before Request. Fence both immutable identities before
        // settings/request locks, so the new order customer FK cannot reverse that lock order.
        var owners=db.queryForList("SELECT customer_id FROM order_requests WHERE id=?",UUID.class,request);
        var a=access(auth,owners.isEmpty()||owners.getFirst()==null?Set.of():Set.of(owners.getFirst()),true);require(auth,a,"can_accept","ORDER_STORE_READ");UUID replay=replay(a,key,"ACCEPT",Map.of("request",request,"body",body));if(replay!=null)return orderView(replay,true);inventory(a);expire(a.cfg);catalogGuard.shared();var r=one("SELECT * FROM order_requests WHERE id=? AND store_id=? FOR UPDATE",request,a.store);expected(r,body.get("expectedVersion"));if(!"UNADMITTED".equals(r.get("state")))throw new MvpProblem(409,"REQUEST_STALE");if(!time(r.get("created_at")).plusSeconds(number(a.cfg,"request_valid_minutes")*60).isAfter(now()))throw new MvpProblem(422,"MVP_REQUEST_EXPIRED");
        boolean delivery="DELIVERY".equals(r.get("fulfillment"));
        UUID tableSession=db.queryForList("""
            SELECT s.id FROM pos_request_entries p JOIN table_service_sessions s ON s.id=p.table_session_id AND s.store_id=p.store_id
            WHERE p.request_id=? AND s.state='OPEN' AND s.draft_quote_id=p.quote_id
            """,UUID.class,request).stream().findFirst().orElse(null);
        if("VNPAY_SANDBOX".equals(r.get("intended_payment_method"))&&!checkout.sandboxAvailable())throw new MvpProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
        if(!delivery&&"CASH_AT_COUNTER".equals(r.get("intended_payment_method"))&&!Boolean.TRUE.equals(a.cfg.get("cash_enabled")))throw new MvpProblem(503,"MVP_CASH_NOT_CONFIGURED");
        if(delivery){var q=one("SELECT * FROM customer_checkout_quotes WHERE id=?",r.get("quote_id"));checkout.validateDeliveryQuote(q);}
        var lines=requestLines(request);if(lines.isEmpty()||lines.size()>20)throw new MvpProblem(422,"MVP_UNSUPPORTED_BOM");
        db.execute("LOCK TABLE mvp_option_boms IN SHARE MODE");
        var aggregated=new TreeMap<UUID,Map<String,Object>>();
        for(var line:lines){
            var price=catalog.snapshot(line.selection().variantId(),line.selection().choices(),line.selection().texts());
            if(!json.json(price).equals(json.json(line.pricing())))throw new MvpProblem(409,"CATALOG_CHANGED");
            if(price.type()!=vn.doancnpm.catalog.domain.CatalogTypes.ProductType.MADE_TO_ORDER_DRINK||!price.texts().isEmpty())throw new MvpProblem(422,"MVP_UNSUPPORTED_BOM");
            UUID versionId=price.recipeVersionId();if(versionId==null)throw new MvpProblem(422,"MVP_RECIPE_UNAVAILABLE");
            var requirements=new ArrayList<>(db.queryForList("SELECT rl.ingredient_id,rl.quantity,i.unit_id,i.active,u.code,rl.unit_code FROM recipe_lines rl JOIN ingredients i ON i.id=rl.ingredient_id JOIN measurement_units u ON u.id=i.unit_id JOIN recipe_versions rv ON rv.id=rl.recipe_version_id WHERE rl.recipe_version_id=? AND rv.status='PUBLISHED' ORDER BY rl.ingredient_id",versionId));
            if(requirements.isEmpty())throw new MvpProblem(422,"MVP_RECIPE_UNAVAILABLE");
            for(var option:price.options()){
                var extra=db.queryForList("SELECT b.ingredient_id,b.quantity*? quantity,b.unit_id,i.unit_id ingredient_unit_id,i.active,u.code,u.code unit_code FROM mvp_option_boms b JOIN mvp_option_bom_sets h ON h.recipe_version_id=b.recipe_version_id AND h.option_value_id=b.option_value_id AND h.active JOIN ingredients i ON i.id=b.ingredient_id JOIN measurement_units u ON u.id=b.unit_id WHERE b.recipe_version_id=? AND b.option_value_id=? ORDER BY b.ingredient_id",option.quantity(),versionId,option.valueId());
                if(extra.isEmpty())throw new MvpProblem(422,"MVP_UNSUPPORTED_BOM");requirements.addAll(extra);
            }
            for(var need:requirements){
                if(!Boolean.TRUE.equals(need.get("active"))||!need.get("code").equals(need.get("unit_code"))||need.containsKey("ingredient_unit_id")&&!need.get("ingredient_unit_id").equals(need.get("unit_id")))throw new MvpProblem(422,"MVP_RECIPE_UNIT_DRIFT");
                UUID ingredient=(UUID)need.get("ingredient_id");BigDecimal quantity=((BigDecimal)need.get("quantity")).multiply(BigDecimal.valueOf(line.quantity()));
                if(aggregated.containsKey(ingredient)){var old=aggregated.get(ingredient);if(!old.get("unit_id").equals(need.get("unit_id")))throw new MvpProblem(422,"MVP_RECIPE_UNIT_DRIFT");old.put("quantity",((BigDecimal)old.get("quantity")).add(quantity));}
                else{var copy=new HashMap<String,Object>(need);copy.put("quantity",quantity);aggregated.put(ingredient,copy);}
            }
        }
        var requirements=new ArrayList<>(aggregated.values());UUID recipe=lines.getFirst().pricing().recipeVersionId();
        long active=db.queryForObject("SELECT count(*) FROM mvp_orders WHERE store_id=? AND state IN ('WAITING_PAYMENT','READY_TO_PREPARE','IN_PREPARATION')",Long.class,a.store);if(active>=number(a.cfg,"max_active_orders"))throw new MvpProblem(409,"MVP_CAPACITY_FULL");
        int drinks=lines.stream().mapToInt(CartSubmissionSnapshotService.Line::quantity).sum();
        long activeDrinks=db.queryForObject("SELECT coalesce(sum(w.quantity),0) FROM mvp_order_work w JOIN mvp_orders o ON o.id=w.order_id WHERE o.store_id=? AND o.state IN ('WAITING_PAYMENT','READY_TO_PREPARE','IN_PREPARATION')",Long.class,a.store);
        var capacity=a.cfg.get("max_active_drinks");
        if(capacity==null&&(drinks>1||activeDrinks>active))throw new MvpProblem(503,"MVP_CAPACITY_NOT_CONFIGURED");
        if(capacity!=null&&activeDrinks+drinks>((Number)capacity).longValue())throw new MvpProblem(409,"MVP_CAPACITY_FULL");
        UUID order=UUID.randomUUID();Instant at=now();boolean cod=delivery&&"CASH_ON_DELIVERY".equals(r.get("intended_payment_method"));String initial=(cod||tableSession!=null)?"READY_TO_PREPARE":"WAITING_PAYMENT";
        db.update("INSERT INTO mvp_orders(id,request_id,store_id,customer_id,state,total_vnd,product_type,recipe_version_id,accepted_by,created_at,expires_at,fulfillment,cod_authorized,intended_payment_method,table_session_id) VALUES (?,?,?,?,?,?,'MADE_TO_ORDER_DRINK',?,?,?,?,?,?,?,?)",order,request,a.store,r.get("customer_id"),initial,r.get("total_vnd"),recipe,a.actor,Timestamp.from(at),Timestamp.from(at.plusSeconds(1800)),r.get("fulfillment"),cod,r.get("intended_payment_method"),tableSession);
        int workNo=0;for(var l:lines)db.update("INSERT INTO mvp_order_work(order_id,request_id,line_no,quantity,recipe_version_id) VALUES (?,?,?,?,?)",order,request,workNo++,l.quantity(),l.pricing().recipeVersionId());
        for(var need:requirements){if(!Boolean.TRUE.equals(need.get("active"))||!need.get("code").equals(need.get("unit_code"))||need.containsKey("ingredient_unit_id")&&!need.get("ingredient_unit_id").equals(need.get("unit_id")))throw new MvpProblem(422,"MVP_RECIPE_UNIT_DRIFT");BigDecimal remaining=(BigDecimal)need.get("quantity");
            var lots=db.queryForList("SELECT b.lot_id,b.on_hand-b.held-b.committed available FROM inventory_balances b JOIN inventory_lots l ON l.id=b.lot_id JOIN inventory_source_lines s ON s.id=l.source_line_id JOIN inventory_qc c ON c.lot_id=l.id JOIN inventory_qc_events q ON q.id=c.event_id WHERE b.scope_id=? AND b.location_id=? AND s.ingredient_id=? AND b.unit_id=? AND NOT b.frozen AND q.outcome='ACCEPTED' AND q.valid_until>clock_timestamp()+interval '30 minutes' AND s.expires_at>clock_timestamp()+interval '30 minutes' AND b.on_hand>b.held+b.committed ORDER BY s.expires_at,b.lot_id FOR UPDATE OF b",uid(a.cfg,"inventory_scope"),uid(a.cfg,"location_id"),need.get("ingredient_id"),need.get("unit_id"));
            for(var lot:lots){if(remaining.signum()==0)break;BigDecimal take=remaining.min((BigDecimal)lot.get("available"));if(take.signum()<=0)continue;db.update("UPDATE inventory_balances SET held=held+?,version=version+1 WHERE lot_id=?",take,lot.get("lot_id"));db.update("INSERT INTO mvp_reservations(order_id,lot_id,ingredient_id,quantity,state) VALUES (?,?,?,?,'HELD')",order,lot.get("lot_id"),need.get("ingredient_id"),take);remaining=remaining.subtract(take);}
            if(remaining.signum()>0)throw new MvpProblem(409,"MVP_INSUFFICIENT_USABLE_STOCK");
        }
        db.update("UPDATE order_requests SET state='ACCEPTED_AWAITING_PAYMENT',version=version+1,accepted_order_id=?,accepted_by=?,accepted_at=? WHERE id=?",order,a.actor,Timestamp.from(at),request);
        receipt(a,key,"ACCEPT",Map.of("request",request,"body",body),order);audit.record(a.actor,"ORDER_REQUEST_ACCEPTED","ORDER_REQUEST",request,"MVP accepted before cash;material/capacity held for30minutes");event(order,initial,a.actor.toString(),tableSession!=null?"Đã gửi pha chế tại bàn;chưa thu tiền":cod?"Đã tiếp nhận COD theo chính sách;chưa thu tiền":"Đã tiếp nhận;chưa thanh toán,chưa được chế biến");return orderView(order,true);
    }
    private void release(Map<String,Object> order){for(var r:db.queryForList("SELECT * FROM mvp_reservations WHERE order_id=? AND state='HELD' ORDER BY lot_id FOR UPDATE",order.get("id"))){db.update("UPDATE inventory_balances SET held=held-?,version=version+1 WHERE lot_id=? AND held>=?",r.get("quantity"),r.get("lot_id"),r.get("quantity"));db.update("UPDATE mvp_reservations SET state='RELEASED' WHERE order_id=? AND lot_id=?",order.get("id"),r.get("lot_id"));}}
    private void expire(Map<String,Object> cfg){
        db.queryForList("SELECT id FROM inventory_scopes WHERE id=? FOR UPDATE",cfg.get("inventory_scope"));
        for(var o:db.queryForList("SELECT * FROM mvp_orders WHERE store_id=? AND state IN ('WAITING_PAYMENT','READY_TO_PREPARE') AND expires_at<=clock_timestamp() ORDER BY id FOR UPDATE",cfg.get("store_id"))){release(o);db.update("UPDATE mvp_orders SET state='EXPIRED',version=version+1 WHERE id=?",o.get("id"));event(uid(o,"id"),"EXPIRED","SYSTEM","Hết hạn giữ nguyên liệu;đã thu tiền thì cần quản lý xử lý thủ công");audit.record(new BusinessAudit.Actor("SYSTEM"),"MVP_RESERVATION_EXPIRED","MVP_ORDER",uid(o,"id"),"PostgreSQL30minute expiry;no refund fabricated");}
    }
    @Transactional public void expireAll(){for(var cfg:db.queryForList("SELECT * FROM mvp_store_settings ORDER BY store_id FOR UPDATE"))expire(cfg);}
    private boolean canView(Authentication auth,Access a,Map<String,Object> order){boolean broad=(flag(a,"can_accept")||flag(a,"can_cash")||flag(a,"can_manage_queue"))&&permission(auth,"ORDER_STORE_READ")||flag(a,"can_handover")&&permission(auth,"PICKUP_HANDOVER");return broad||flag(a,"can_deliver")&&permission(auth,"DELIVERY_ASSIGNED_UPDATE")&&a.actor.equals(order.get("delivery_assigned_to"))||flag(a,"can_prepare")&&permission(auth,"PRODUCTION_ASSIGNED_UPDATE")&&(a.actor.equals(order.get("assigned_to"))||order.get("assigned_to")==null&&"READY_TO_PREPARE".equals(order.get("state")));}
    @Transactional public List<Map<String,Object>> processingOrders(Authentication auth){var a=access(auth,Set.of(),true);boolean broad=(flag(a,"can_accept")||flag(a,"can_cash")||flag(a,"can_manage_queue"))&&permission(auth,"ORDER_STORE_READ")||flag(a,"can_handover")&&permission(auth,"PICKUP_HANDOVER");boolean producer=flag(a,"can_prepare")&&permission(auth,"PRODUCTION_ASSIGNED_UPDATE");if(!broad&&!producer)throw new AccessDeniedException("Current queue permission required");expire(a.cfg);String where=broad?"":" AND (assigned_to=? OR (assigned_to IS NULL AND state='READY_TO_PREPARE'))";Object[] args=broad?new Object[]{a.store}:new Object[]{a.store,a.actor};var result=new ArrayList<Map<String,Object>>();for(var row:db.queryForList("SELECT * FROM mvp_orders WHERE store_id=?"+where+" ORDER BY CASE WHEN state IN ('WAITING_PAYMENT','READY_TO_PREPARE','IN_PREPARATION') THEN 0 WHEN state='READY_FOR_PICKUP' THEN 1 ELSE 2 END,created_at DESC,id DESC LIMIT 200",args))result.add(orderView(uid(row,"id"),true));return result;}
    @Transactional public Map<String,Object> processingOrder(Authentication auth,UUID id){identities.lock(auth,Set.of());var row=one("SELECT * FROM mvp_orders WHERE id=?",id);if(identities.actor(auth).equals(row.get("customer_id"))){identities.requireNormalPermission(auth,"ORDER_OWN_READ");return publicSnapshot(id);}var a=access(auth,Set.of(),true);expire(a.cfg);row=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=?",id,a.store);if(!canView(auth,a,row))throw new AccessDeniedException("Current assignment required");return orderView(id,true);}
    private boolean legacyOrder(UUID id){return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM mvp_orders o JOIN order_requests r ON r.id=o.request_id JOIN order_request_lines l ON l.request_id=r.id WHERE o.id=? AND o.table_session_id IS NULL AND o.fulfillment='PICKUP' AND r.line_count=1 AND l.quantity=1 AND o.intended_payment_method='CASH_AT_COUNTER')",Boolean.class,id));}
    @Transactional public List<Map<String,Object>> orders(Authentication auth){return processingOrders(auth).stream().filter(o->legacyOrder((UUID)o.get("id"))).toList();}
    @Transactional public Map<String,Object> order(Authentication auth,UUID id){var value=processingOrder(auth,id);var owner=one("SELECT customer_id FROM mvp_orders WHERE id=?",id).get("customer_id");if(!identities.actor(auth).equals(owner)&&!legacyOrder(id))throw new MvpProblem(409,"LEGACY_VIEW_UNAVAILABLE");return value;}
    @Transactional public List<Map<String,Object>> assignees(Authentication auth){var a=access(auth,Set.of(),true);require(auth,a,"can_manage_queue","ORDER_STORE_READ");return db.queryForList("SELECT u.id,u.display_name FROM users u JOIN order_request_staff_memberships m ON m.user_id=u.id WHERE m.store_id=? AND m.active AND m.can_prepare AND u.status='ACTIVE' AND store_job_permission(u.id,'PRODUCTION_ASSIGNED_UPDATE') ORDER BY u.display_name LIMIT 100",a.store);}
    @Transactional public Map<String,String> takeawayCashQuote(Authentication auth,UUID id,String version,String mode,String value,String tender) {
        var a=access(auth,Set.of(),true);
        require(auth,a,"can_cash","ORDER_STORE_READ");
        var order=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);
        expected(order,version);
        requireTakeawayCash(order);
        var amount=CashDiscount.quote(number(order,"total_vnd"),mode,value);
        return CashDiscount.preview(amount,tender);
    }

    private void requireTakeawayCash(Map<String,Object> order) {
        if (!"WAITING_PAYMENT".equals(order.get("state")) || !"CASH_AT_COUNTER".equals(order.get("intended_payment_method"))
            || order.get("table_session_id")!=null || !Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pos_request_entries p JOIN order_requests r ON r.id=p.request_id
                 WHERE p.request_id=? AND p.service_mode='TAKEAWAY' AND p.table_session_id IS NULL AND r.intake_source='WALK_IN')
                """,Boolean.class,order.get("request_id")))) throw new MvpProblem(409,"MVP_ORDER_STATE");
    }

    @Transactional public Map<String,Object> cash(Authentication auth,UUID id,String key,Map<String,Object> body) {
        return collectCash(auth,id,key,body,false,null,null);
    }

    @Transactional public Map<String,Object> takeawayCash(Authentication auth,UUID id,String key,Map<String,Object> body) {
        return collectCash(auth,id,key,body,true,(String)body.get("discountMode"),(String)body.get("discountValue"));
    }

    private Map<String,Object> collectCash(Authentication auth,UUID id,String key,Map<String,Object> body,
                                           boolean takeaway,String mode,String value) {
        var a=access(auth,Set.of(),true);
        require(auth,a,"can_cash","ORDER_STORE_READ");
        var canonical=Map.of("order",id,"body",body);
        UUID old=replay(a,key,"CASH",canonical);
        if(old!=null)return orderView(old,true);
        expire(a.cfg);
        var order=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);
        expected(order,body.get("expectedVersion"));
        if(!Boolean.TRUE.equals(a.cfg.get("cash_enabled")))throw new MvpProblem(503,"MVP_CASH_NOT_CONFIGURED");
        if(!"WAITING_PAYMENT".equals(order.get("state"))||!"CASH_AT_COUNTER".equals(order.get("intended_payment_method")))
            throw new MvpProblem(409,"MVP_ORDER_STATE");
        if(takeaway)requireTakeawayCash(order);
        var amount=CashDiscount.quote(number(order,"total_vnd"),mode,value);
        if(!Boolean.TRUE.equals(body.get("confirmedReceived"))||Money.parse(text(body.get("receivedAmountVnd"),1,19))!=amount.net())
            throw new MvpProblem(422,"MVP_CASH_AMOUNT_MISMATCH");
        boolean discounted=amount.discount()>0;
        db.update("INSERT INTO mvp_cash_receipts(id,order_id,cashier_id,amount_vnd,currency,kind) VALUES (?,?,?,?,'VND','CASH')",
            UUID.randomUUID(),id,a.actor,amount.net());
        db.update("""
            UPDATE mvp_orders SET state='READY_TO_PREPARE',version=version+1,paid_at=clock_timestamp(),
              discount_vnd=?,discount_mode=?,discount_value=?,discount_actor_id=? WHERE id=?
            """,amount.discount(),discounted?mode:null,discounted?new java.math.BigDecimal(value):null,discounted?a.actor:null,id);
        event(id,"READY_TO_PREPARE",a.actor.toString(),"Xác nhận đã nhận đủ tiền mặt");
        receipt(a,key,"CASH",canonical,id);
        audit.record(a.actor,"MVP_CASH_RECEIVED","MVP_ORDER",id,discounted?"Thu tiền mặt · Giảm "+amount.discount()+" VND":"Xác nhận đã nhận đủ tiền mặt");
        return orderView(id,true);
    }
    @Transactional public Map<String,Object> assign(Authentication auth,UUID id,String key,Map<String,Object> body,boolean self){UUID target=self?identities.actor(auth):uuid(body.get("assigneeId"));var a=access(auth,Set.of(target),true);if(self)require(auth,a,"can_prepare","PRODUCTION_ASSIGNED_UPDATE");else require(auth,a,"can_manage_queue","ORDER_STORE_READ");var canonical=Map.of("order",id,"body",body,"target",target);UUID old=replay(a,key,"ASSIGN",canonical);if(old!=null){if(self&&!a.actor.equals(one("SELECT assigned_to FROM mvp_orders WHERE id=? AND store_id=?",old,a.store).get("assigned_to")))throw new AccessDeniedException("Assignment revoked");return orderView(old,true);}expire(a.cfg);var member=db.queryForList("SELECT m.user_id FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id WHERE m.user_id=? AND m.store_id=? AND m.active AND m.can_prepare AND u.status='ACTIVE' AND store_job_permission(m.user_id,'PRODUCTION_ASSIGNED_UPDATE') FOR SHARE OF m",target,a.store);if(member.size()!=1)throw new AccessDeniedException("Assignee not currently eligible");var o=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);expected(o,body.get("expectedVersion"));if(!Set.of("READY_TO_PREPARE","IN_PREPARATION").contains(o.get("state"))||self&&o.get("assigned_to")!=null)throw new MvpProblem(409,"MVP_ORDER_STATE");if(target.equals(o.get("assigned_to")))throw new MvpProblem(409,"MVP_ALREADY_ASSIGNED");db.update("UPDATE mvp_orders SET assigned_to=?,version=version+1 WHERE id=?",target,id);event(id,(String)o.get("state"),a.actor.toString(),"Cập nhật phân công chế biến");receipt(a,key,"ASSIGN",canonical,id);audit.record(a.actor,"MVP_WORK_ASSIGNED","MVP_ORDER",id,"Explicit current eligible assignment");return orderView(id,true);}
    @Transactional public Map<String,Object> progress(Authentication auth,UUID id,String operation,String key,Map<String,Object> body){
        var a=access(auth,Set.of(),true);
        boolean handover=operation.equals("HANDOVER"), start=operation.equals("START");
        require(auth,a,handover?"can_handover":"can_prepare",handover?"PICKUP_HANDOVER":"PRODUCTION_ASSIGNED_UPDATE");
        var canonical=Map.of("order",id,"body",body);
        var current=one("SELECT assigned_to FROM mvp_orders WHERE id=? AND store_id=?",id,a.store);
        if(!handover&&!a.actor.equals(current.get("assigned_to"))&&!(start&&current.get("assigned_to")==null))
            throw new AccessDeniedException("Current own assignment required");
        UUID old=replay(a,key,operation,canonical);
        if(old!=null){
            if(!handover&&!a.actor.equals(current.get("assigned_to")))throw new AccessDeniedException("Assignment revoked");
            return orderView(old,true);
        }
        expire(a.cfg);
        var o=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);
        expected(o,body.get("expectedVersion"));
        boolean claimOnStart=start&&o.get("assigned_to")==null;
        if(!handover&&!claimOnStart&&!a.actor.equals(o.get("assigned_to")))
            throw new AccessDeniedException("Current own assignment required");
        String state=(String)o.get("state"),next;
        if(operation.equals("START")){if(Boolean.TRUE.equals(o.get("cod_authorized")))checkout.validateCodPreparation((UUID)o.get("request_id"));if(!state.equals("READY_TO_PREPARE")||(o.get("paid_at")==null&&!Boolean.TRUE.equals(o.get("cod_authorized"))&&o.get("table_session_id")==null)||!time(o.get("expires_at")).isAfter(now()))throw new MvpProblem(409,"MVP_ORDER_STATE");inventory(a);
            for(var r:db.queryForList("SELECT * FROM mvp_reservations WHERE order_id=? ORDER BY lot_id FOR UPDATE",id)){var l=lot(a,uid(r,"lot_id"));if(!"HELD".equals(r.get("state"))||Boolean.TRUE.equals(l.get("frozen"))||!"ACCEPTED".equals(l.get("outcome"))||!time(l.get("expires_at")).isAfter(now())||!time(l.get("valid_until")).isAfter(now()))throw new MvpProblem(409,"MVP_STOCK_NOT_USABLE");BigDecimal amount=(BigDecimal)r.get("quantity");db.update("UPDATE inventory_balances SET held=held-?,on_hand=on_hand-?,version=version+1 WHERE lot_id=?",amount,amount,r.get("lot_id"));db.update("INSERT INTO mvp_stock_movements(id,lot_id,order_id,kind,quantity,actor_id) VALUES (?,?,?,'CONSUME',?,?)",UUID.randomUUID(),r.get("lot_id"),id,amount.negate(),a.actor);db.update("UPDATE mvp_reservations SET state='CONSUMED' WHERE order_id=? AND lot_id=?",id,r.get("lot_id"));}
            next="IN_PREPARATION";
            db.update("UPDATE mvp_orders SET state=?,assigned_to=?,version=version+1,started_at=clock_timestamp() WHERE id=?",next,a.actor,id);
            if(claimOnStart)audit.record(a.actor,"MVP_WORK_ASSIGNED","MVP_ORDER",id,"Nhận đơn khi bắt đầu pha chế");
        }else if(operation.equals("READY")){if(!state.equals("IN_PREPARATION"))throw new MvpProblem(409,"MVP_ORDER_STATE");var works=db.queryForList("SELECT * FROM mvp_order_work WHERE order_id=? ORDER BY line_no FOR UPDATE",id);
            if(works.size()==1&&((Number)works.getFirst().get("quantity")).intValue()==1&&!Boolean.TRUE.equals(works.getFirst().get("completed"))){db.update("UPDATE mvp_order_work SET completed=true,version=version+1,completed_by=?,completed_at=clock_timestamp() WHERE order_id=? AND line_no=0",a.actor,id);audit.record(a.actor,"MVP_LINE_COMPLETED","MVP_ORDER",id,"line:0");}
            if(Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM mvp_order_work WHERE order_id=? AND NOT completed)",Boolean.class,id)))throw new MvpProblem(409,"MVP_WORK_INCOMPLETE");
            next="DELIVERY".equals(o.get("fulfillment"))?"READY_FOR_DELIVERY":"READY_FOR_PICKUP";db.update("UPDATE mvp_orders SET state=?,version=version+1,ready_at=clock_timestamp() WHERE id=?",next,id);
        }else if(operation.equals("HANDOVER")){if(!"PICKUP".equals(o.get("fulfillment"))||!state.equals("READY_FOR_PICKUP")||!Boolean.TRUE.equals(body.get("confirmedHandover")))throw new MvpProblem(409,"MVP_ORDER_STATE");next="COMPLETED";db.update("UPDATE mvp_orders SET state=?,version=version+1,completed_at=clock_timestamp() WHERE id=?",next,id);
        }else throw MvpProblem.invalid();event(id,next,a.actor.toString(),switch(next){case "IN_PREPARATION"->"Bắt đầu chế biến;ghi giảm nguyên liệu đúng một lần";case "READY_FOR_PICKUP"->"Đã chế biến xong;chưa giao khách";case "READY_FOR_DELIVERY"->"Đã chế biến xong;chờ nhân viên nhận giao";default->"Nhân viên xác nhận đã giao khách tại quán";});receipt(a,key,operation,canonical,id);audit.record(a.actor,"MVP_"+operation,"MVP_ORDER",id,"Explicit versioned operational transition");return orderView(id,true);
    }
    @Transactional public Map<String,Object> cancel(Authentication auth,UUID id,String key,Map<String,Object> body){identities.lock(auth,Set.of());UUID actor=identities.actor(auth);var first=one("SELECT * FROM mvp_orders WHERE id=?",id);Access a;if(actor.equals(first.get("customer_id"))){identities.requireNormalPermission(auth,"ORDER_OWN_READ");identities.requireNormalPermission(auth,"CHECKOUT_OWN_CREATE");var cfg=one("SELECT * FROM mvp_store_settings WHERE store_id=? FOR UPDATE",first.get("store_id"));a=new Access(actor,uid(first,"store_id"),Map.of(),cfg);}else{a=access(auth,Set.of(),true);require(auth,a,"can_manage_queue","ORDER_STORE_READ");if(!a.store.equals(first.get("store_id")))throw new MvpProblem(404,"MVP_NOT_FOUND");}var canonical=Map.of("order",id,"body",body);UUID old=replay(a,key,"CANCEL",canonical);if(old!=null)return orderView(id,false);expire(a.cfg);var o=one("SELECT * FROM mvp_orders WHERE id=? FOR UPDATE",id);expected(o,body.get("expectedVersion"));if(!("WAITING_PAYMENT".equals(o.get("state"))||(Boolean.TRUE.equals(o.get("cod_authorized"))||o.get("table_session_id")!=null)&&"READY_TO_PREPARE".equals(o.get("state"))&&o.get("started_at")==null)||o.get("paid_at")!=null)throw new MvpProblem(409,"MVP_PAID_OR_STARTED_MANUAL_REVIEW");boolean tableBatch=o.get("table_session_id")!=null;if(tableBatch!=body.containsKey("reason"))throw MvpProblem.invalid();String tableReason=tableBatch?text(body.get("reason"),3,240):null;release(o);db.update("UPDATE mvp_orders SET state='CANCELLED',version=version+1 WHERE id=?",id);event(id,"CANCELLED",actor.toString(),"Hủy trước thu tiền;hoàn giữ nguyên liệu một lần");receipt(a,key,"CANCEL",canonical,id);audit.record(actor,"MVP_ORDER_CANCELLED","MVP_ORDER",id,tableReason==null?"Unpaid cancellation only;no refund":tableReason);return orderView(id,false);}
    @Transactional public Map<String,Object> completeLine(Authentication auth,UUID id,int line,String key,Map<String,Object> body){
        var a=access(auth,Set.of(),true);require(auth,a,"can_prepare","PRODUCTION_ASSIGNED_UPDATE");var o=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);
        if(!a.actor.equals(o.get("assigned_to")))throw new AccessDeniedException("Current assignment required");
        var canonical=Map.of("order",id,"line",line,"body",body);UUID old=replay(a,key,"LINE_COMPLETE",canonical);if(old!=null)return orderView(id,true);
        expected(o,body.get("expectedVersion"));if(!"IN_PREPARATION".equals(o.get("state")))throw new MvpProblem(409,"MVP_ORDER_STATE");
        var w=one("SELECT * FROM mvp_order_work WHERE order_id=? AND line_no=? FOR UPDATE",id,line);expected(w,body.get("expectedLineVersion"));if(Boolean.TRUE.equals(w.get("completed")))throw new MvpProblem(409,"MVP_WORK_ALREADY_COMPLETE");
        db.update("UPDATE mvp_order_work SET completed=true,version=version+1,completed_by=?,completed_at=clock_timestamp() WHERE order_id=? AND line_no=?",a.actor,id,line);
        db.update("UPDATE mvp_orders SET version=version+1 WHERE id=?",id);receipt(a,key,"LINE_COMPLETE",canonical,id);audit.record(a.actor,"MVP_LINE_COMPLETED","MVP_ORDER",id,"line:"+line);return orderView(id,true);
    }
    @Transactional public Map<String,Object> assignDelivery(Authentication auth,UUID id,String key,Map<String,Object> body){
        UUID target=uuid(body.get("assigneeId"));var a=access(auth,Set.of(target),true);require(auth,a,"can_manage_queue","ORDER_STORE_READ");
        var eligible=db.queryForList("SELECT m.user_id FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id WHERE m.user_id=? AND m.store_id=? AND m.active AND m.can_deliver AND u.status='ACTIVE' AND store_job_permission(m.user_id,'DELIVERY_ASSIGNED_UPDATE') FOR SHARE OF m",target,a.store);
        if(eligible.size()!=1)throw new AccessDeniedException("Current delivery capability required");var canonical=Map.of("order",id,"body",body);UUID old=replay(a,key,"DELIVERY_ASSIGN",canonical);if(old!=null)return orderView(id,true);
        var o=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);expected(o,body.get("expectedVersion"));
        if(!"DELIVERY".equals(o.get("fulfillment"))||!Set.of("READY_TO_PREPARE","IN_PREPARATION","READY_FOR_DELIVERY","OUT_FOR_DELIVERY").contains(o.get("state"))||Boolean.TRUE.equals(o.get("cod_authorized"))&&o.get("paid_at")!=null)throw new MvpProblem(409,"MVP_ORDER_STATE");
        db.update("UPDATE mvp_orders SET delivery_assigned_to=?,delivery_assignment_version=delivery_assignment_version+1,version=version+1 WHERE id=?",target,id);receipt(a,key,"DELIVERY_ASSIGN",canonical,id);audit.record(a.actor,"MVP_DELIVERY_ASSIGNED","MVP_ORDER",id,"Explicit revocable delivery assignment");return orderView(id,true);
    }
    @Transactional public List<Map<String,Object>> deliveryOrders(Authentication auth){var a=access(auth,Set.of(),true);require(auth,a,"can_deliver","DELIVERY_ASSIGNED_UPDATE");return db.queryForList("SELECT id FROM mvp_orders WHERE store_id=? AND delivery_assigned_to=? AND fulfillment='DELIVERY' ORDER BY created_at DESC LIMIT 200",a.store,a.actor).stream().map(o->orderView(uid(o,"id"),true)).toList();}
    @Transactional public Map<String,Object> deliveryOrder(Authentication auth,UUID id){var a=access(auth,Set.of(),true);require(auth,a,"can_deliver","DELIVERY_ASSIGNED_UPDATE");var order=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=?",id,a.store);if(!a.actor.equals(order.get("delivery_assigned_to"))||!"DELIVERY".equals(order.get("fulfillment")))throw new AccessDeniedException("Current delivery assignment required");return orderView(id,true);}
    @Transactional public Map<String,Object> delivery(Authentication auth,UUID id,String operation,String key,Map<String,Object> body){
        var a=access(auth,Set.of(),true);require(auth,a,"can_deliver","DELIVERY_ASSIGNED_UPDATE");
        var o=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);
        if(!a.actor.equals(o.get("delivery_assigned_to"))||!"DELIVERY".equals(o.get("fulfillment")))throw new AccessDeniedException("Current own delivery assignment required");
        var canonical=Map.of("order",id,"body",body,"assignmentVersion",o.get("delivery_assignment_version"));
        UUID old=replay(a,key,operation,canonical);if(old!=null)return orderView(id,true);expected(o,body.get("expectedVersion"));String state=(String)o.get("state"),next=state;
        switch(operation){
            case "DELIVERY_PICKUP"->{if(!state.equals("READY_FOR_DELIVERY")||!Boolean.TRUE.equals(body.get("confirmedHandover")))throw new MvpProblem(409,"MVP_ORDER_STATE");next="OUT_FOR_DELIVERY";db.update("UPDATE mvp_orders SET state=?,version=version+1 WHERE id=?",next,id);}
            case "COD"->{if(!"CASH_ON_DELIVERY".equals(o.get("intended_payment_method"))||!Boolean.TRUE.equals(o.get("cod_authorized")))throw new MvpProblem(409,"MVP_ORDER_STATE");if(!state.equals("OUT_FOR_DELIVERY")||o.get("paid_at")!=null||!Boolean.TRUE.equals(body.get("confirmedReceived"))||Money.parse(text(body.get("receivedAmountVnd"),1,19))!=number(o,"total_vnd"))throw new MvpProblem(409,"MVP_CASH_AMOUNT_MISMATCH");
                db.update("INSERT INTO mvp_cash_receipts(id,order_id,cashier_id,amount_vnd,currency,kind) VALUES (?,?,?,?,'VND','COD')",UUID.randomUUID(),id,a.actor,o.get("total_vnd"));
                db.update("UPDATE mvp_orders SET paid_at=clock_timestamp(),version=version+1 WHERE id=?",id);audit.record(a.actor,"MVP_COD_RECEIVED","MVP_ORDER",id,"Assigned delivery staff explicitly confirmed physical cash; no synthetic settlement");}
            case "DELIVERED"->{if(!state.equals("OUT_FOR_DELIVERY")||o.get("paid_at")==null||!Boolean.TRUE.equals(body.get("confirmedHandover")))throw new MvpProblem(409,"MVP_ORDER_STATE");next="DELIVERED";db.update("UPDATE mvp_orders SET state=?,delivered_at=clock_timestamp(),version=version+1 WHERE id=?",next,id);}
            case "DELIVERY_FAILED"->{if(!state.equals("OUT_FOR_DELIVERY"))throw new MvpProblem(409,"MVP_ORDER_STATE");String reason=text(body.get("reason"),3,240);if(!Set.of("CUSTOMER_ABSENT","CUSTOMER_REFUSED","ADDRESS_UNREACHABLE","OTHER_REVIEW_REQUIRED").contains(reason))throw MvpProblem.invalid();next=o.get("paid_at")==null?"DELIVERY_FAILED":"DELIVERY_EXCEPTION_PAID";db.update("UPDATE mvp_orders SET state=?,delivery_failed_at=clock_timestamp(),exception_reason=?,version=version+1 WHERE id=?",next,reason,id);}
            default->throw MvpProblem.invalid();
        }
        event(id,next,a.actor.toString(),operation.equals("COD")?"Nhân viên giao hàng xác nhận đã thực nhận đủ COD":operation.equals("DELIVERY_FAILED")?"Giao không thành công;quản lý xử lý thủ công,không tự hoàn tiền/tồn":"Nhân viên xác nhận tiến độ giao hàng");
        receipt(a,key,operation,canonical,id);audit.record(a.actor,"MVP_"+operation,"MVP_ORDER",id,"Current assigned delivery staff explicit versioned command");return orderView(id,true);
    }
    @Transactional public Map<String,Object> reviewDelivery(Authentication auth,UUID id,String key,Map<String,Object> body){
        var a=access(auth,Set.of(),true);require(auth,a,"can_manage_queue","ORDER_STORE_READ");var canonical=Map.of("order",id,"body",body);UUID old=replay(a,key,"DELIVERY_REVIEW",canonical);if(old!=null)return orderView(id,true);
        var o=one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,a.store);expected(o,body.get("expectedVersion"));if(!Set.of("DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID").contains(o.get("state"))||o.get("exception_reviewed_at")!=null)throw new MvpProblem(409,"MVP_ORDER_STATE");String note=text(body.get("reason"),3,240);
        db.update("UPDATE mvp_orders SET exception_reviewed_by=?,exception_reviewed_at=clock_timestamp(),exception_review_note=?,version=version+1 WHERE id=?",a.actor,note,id);receipt(a,key,"DELIVERY_REVIEW",canonical,id);audit.record(a.actor,"MVP_DELIVERY_REVIEWED","MVP_ORDER",id,"Manager acknowledged exception; financial/stock resolution not fabricated");return orderView(id,true);
    }

    /** Internal owned-request projection. Caller has already fenced and authorized its customer. */
    public Map<String,Object> publicSnapshot(UUID id){var root=one("SELECT store_id FROM mvp_orders WHERE id=?",id);var cfg=one("SELECT * FROM mvp_store_settings WHERE store_id=? FOR UPDATE",root.get("store_id"));expire(cfg);return orderView(id,false);}
    private List<CartSubmissionSnapshotService.Line> requestLines(UUID request){return db.query("SELECT snapshot::text FROM order_request_lines WHERE request_id=? ORDER BY line_no",(rs,n)->json.decode(rs.getString(1),CartSubmissionSnapshotService.Line.class),request);}
    @Transactional public List<Map<String,Object>> requests(Authentication auth){var a=access(auth,Set.of(),true);identities.requireNormalPermission(auth,"ORDER_STORE_READ");if(!flag(a,"can_accept")&&!flag(a,"can_decline")&&!flag(a,"can_manage_queue"))throw new AccessDeniedException("Request handling capability required");return db.queryForList("SELECT id,state,version::text version,total_vnd::text total_vnd,created_at,fulfillment,intended_payment_method FROM order_requests WHERE store_id=? ORDER BY created_at DESC,id LIMIT 200",a.store).stream().map(r->{var v=sqlView(r);v.put("intendedPaymentMethod",v.remove("intended_payment_method"));v.put("lines",requestLines((UUID)r.get("id")).stream().map(l->Map.of("productName",l.pricing().productName(),"variantName",l.pricing().variantName(),"quantity",l.quantity(),"options",l.pricing().options())).toList());return v;}).toList();}
    @Transactional public Map<String,Object> request(Authentication auth,UUID id){var a=access(auth,Set.of(),true);identities.requireNormalPermission(auth,"ORDER_STORE_READ");if(!flag(a,"can_accept")&&!flag(a,"can_decline")&&!flag(a,"can_manage_queue"))throw new AccessDeniedException("Request handling capability required");var r=one("SELECT id,state,version::text version,total_vnd::text total_vnd,subtotal_vnd::text subtotal_vnd,delivery_fee_vnd::text delivery_fee_vnd,fulfillment,intended_payment_method,created_at,decline_reason FROM order_requests WHERE id=? AND store_id=?",id,a.store);var result=sqlView(r);result.put("lines",requestLines(id).stream().map(this::lineView).toList());return result;}
    private boolean addressVisible(Map<String,Object> order){
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if(auth==null||!(auth.getPrincipal() instanceof vn.doancnpm.identity.security.IdentityPrincipal principal))return false;
        UUID actor=principal.id();if(actor.equals(order.get("customer_id")))return true;
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id WHERE m.user_id=? AND m.store_id=? AND m.active AND u.status='ACTIVE' AND (( (m.can_accept OR m.can_manage_queue) AND store_job_permission(m.user_id,'ORDER_STORE_READ')) OR (m.can_deliver AND m.user_id=? AND ? IN ('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_DELIVERY','OUT_FOR_DELIVERY') AND store_job_permission(m.user_id,'DELIVERY_ASSIGNED_UPDATE'))))",Boolean.class,actor,order.get("store_id"),order.get("delivery_assigned_to"),order.get("state")));
    }
    private Map<String,Object> lineView(CartSubmissionSnapshotService.Line l){var p=l.pricing();var v=new LinkedHashMap<String,Object>();v.put("productId",p.productId());v.put("variantId",p.variantId());v.put("productName",p.productName());v.put("variantName",p.variantName());v.put("quantity",l.quantity());v.put("basePriceVnd",p.basePriceVnd());v.put("surchargeVnd",p.surchargeVnd());v.put("unitPriceVnd",p.unitPriceVnd());v.put("lineTotalVnd",Money.format(Money.multiply(Money.parse(p.unitPriceVnd()),l.quantity())));v.put("options",p.options());v.put("texts",p.texts());v.put("recipeVersionId",p.recipeVersionId());return v;}
    private Object iso(Object value){return value instanceof Timestamp t?t.toInstant().toString():value;}
    Map<String,Object> orderView(UUID id,boolean staff){var o=one("SELECT * FROM mvp_orders WHERE id=?",id);var result=new LinkedHashMap<String,Object>();result.put("id",id);result.put("requestId",o.get("request_id"));result.put("state",o.get("state"));result.put("version",o.get("version").toString());result.put("totalVnd",o.get("total_vnd").toString());result.put("currency","VND");result.put("intendedPaymentMethod",o.get("intended_payment_method"));result.put("fulfillment",o.get("fulfillment"));for(var k:List.of("created_at","expires_at","paid_at","started_at","ready_at","completed_at"))result.put(k,iso(o.get(k)));if(staff){result.put("assignedTo",o.get("assigned_to"));result.put("deliveryAssignedTo",o.get("delivery_assigned_to"));result.put("deliveryReviewedAt",iso(o.get("exception_reviewed_at")));}result.put("workType","DRINK");result.put("paymentConfirmed",o.get("paid_at")!=null);result.put("reservationState",Set.of("CANCELLED","EXPIRED").contains(o.get("state"))?"RELEASED":o.get("started_at")!=null?"CONSUMED":"HELD");result.put("needsManagerReview",Set.of("DELIVERY_FAILED","DELIVERY_EXCEPTION_PAID").contains(o.get("state"))||Set.of("EXPIRED","CANCELLED").contains(o.get("state"))&&o.get("paid_at")!=null);
        var lines=requestLines((UUID)o.get("request_id"));var line=lines.getFirst();result.put("productName",line.pricing().productName());result.put("variantName",line.pricing().variantName());
        result.put("lines",lines.stream().map(this::lineView).toList());
        result.put("work",db.queryForList("SELECT line_no,quantity,recipe_version_id,completed,version::text version FROM mvp_order_work WHERE order_id=? ORDER BY line_no",id));
        var request=one("SELECT delivery_snapshot::text address,delivery_fee_vnd::text fee,subtotal_vnd::text subtotal FROM order_requests WHERE id=?",o.get("request_id"));result.put("deliveryAddress",request.get("address")==null||!addressVisible(o)?null:json.decode((String)request.get("address"),Map.class));result.put("deliveryFeeVnd",request.get("fee"));result.put("subtotalVnd",request.get("subtotal"));result.put("deliveryException",o.get("exception_reason"));
        result.put("discountVnd",Money.format(number(o,"discount_vnd")));
        result.put("netPayableVnd",Money.format(number(o,"total_vnd")-number(o,"discount_vnd")));
        var source=one("SELECT intake_source FROM order_requests WHERE id=?",o.get("request_id"));result.put("intakeSource",o.get("table_session_id")==null?source.get("intake_source"):"TABLE_SERVICE");result.put("tableSessionId",o.get("table_session_id"));var walk=db.queryForList("SELECT guest_name,service_mode,table_label,note FROM pos_request_entries WHERE request_id=?",o.get("request_id"));
        result.put("walkIn",walk.isEmpty()?null:walk.getFirst());
        result.put("takeaway",o.get("table_session_id")==null&&!walk.isEmpty()&&"TAKEAWAY".equals(walk.getFirst().get("service_mode")));
        result.put("history",db.queryForList("SELECT state,note,created_at FROM mvp_order_events WHERE order_id=? ORDER BY created_at,id",id).stream().map(this::sqlView).toList());
        var payments=db.queryForList("SELECT id,amount_vnd::text amount,kind,currency,received_at FROM mvp_cash_order_allocations WHERE order_id=?",id);if("VNPAY_SANDBOX".equals(o.get("intended_payment_method"))){
            payments=db.queryForList("SELECT id,(amount_minor/100)::text amount,'VNPAY_SANDBOX' kind,'VND' currency,received_at FROM mvp_vnpay_evidence WHERE order_id=? AND disposition='APPLIED'",id);
            result.put("sandboxReconciliation",db.queryForObject("SELECT EXISTS(SELECT 1 FROM mvp_vnpay_evidence WHERE order_id=? AND disposition='RECONCILIATION')",Boolean.class,id));
            result.put("sandboxDeclined",db.queryForObject("SELECT EXISTS(SELECT 1 FROM mvp_vnpay_evidence WHERE order_id=? AND disposition='DECLINED')",Boolean.class,id));
        }
        if(o.get("table_session_id")!=null&&!payments.isEmpty()){
            String net=(String)payments.getFirst().get("amount");
            result.put("netPayableVnd",net);
            result.put("discountVnd",Money.format(number(o,"total_vnd")-Money.parse(net)));
        }
        result.put("receipt",payments.isEmpty()?null:sqlView(payments.getFirst()));if(staff)result.put("materials",db.queryForList("SELECT i.name,u.code,sum(r.quantity)::text quantity FROM mvp_reservations r JOIN ingredients i ON i.id=r.ingredient_id JOIN measurement_units u ON u.id=i.unit_id WHERE r.order_id=? GROUP BY i.id,i.name,u.code ORDER BY i.name",id));return result;}
    private Map<String,Object> sqlView(Map<String,Object> input){var out=new LinkedHashMap<String,Object>();input.forEach((k,v)->out.put(k,iso(v)));return out;}
}
