package vn.doancnpm.orderrequest;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.cart.application.CartSession;
import vn.doancnpm.cart.application.CartSubmissionSnapshotService;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.identity.application.StoreBusinessAuthority;

@Service
public class ManualDeliveryInquiryService {
    public record CopilotInquiry(UUID id,String state) {}
    private static final Set<String> STATES=Set.of("AWAITING_QUOTE","NEEDS_ADDRESS","QUOTED","CONFIRMED","DECLINED","CANCELLED","EXPIRED");
    private static final Set<String> ACTIVE=Set.of("AWAITING_QUOTE","NEEDS_ADDRESS","QUOTED");
    private static final String EFFECTIVE_STATE="""
        CASE WHEN expires_at<=clock_timestamp() AND state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED')
        THEN 'EXPIRED' ELSE state END
        """;
    record Create(UUID cartId,String expectedCartVersion,UUID addressId,String paymentMethod) {}
    record Offer(UUID id,int distanceMetres,String feeVnd,String totalVnd,Instant expiresAt,boolean expired,String reason) {}
    record View(UUID id,String state,String version,Instant createdAt,Instant expiresAt,String subtotalVnd,String paymentMethod,
                String message,UUID requestId,UUID addressId,Map<?,?> address,List<?> lines,String origin,Offer offer,
                boolean canOffer,boolean canDecline,StoreDeliveryPolicy.Fee feePolicy,DeliveryAddressWorker.Advice addressAdvice) {
        @Override public String toString(){return "DeliveryInquiry[redacted]";}
    }
    record Page(List<View> items,int page,int size,long totalElements,long totalPages) {}
    record Readiness(boolean enabled,boolean cod,boolean vnpay) {}
    record AdviceInput(UUID id,String version,Map<String,String> geography) {
        @Override public String toString(){return "DeliveryAdviceInput[redacted]";}
    }
    private record Scope(UUID actor,UUID store,boolean staff,boolean canOffer,boolean canDecline) {}
    private final JdbcTemplate db;
    private final CartStore json;
    private final CartSubmissionSnapshotService capture;
    private final IdentityWriteFence identity;
    private final StoreBusinessAuthority business;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;
    private final StoreDeliveryPolicy policy;
    private final CustomerCheckoutService checkout;
    private final OrderRequestService orders;
    private final BusinessAudit audit;
    private final DeliveryAddressWorker worker;

    ManualDeliveryInquiryService(JdbcTemplate db,CartStore json,CartSubmissionSnapshotService capture,IdentityWriteFence identity,
            StoreBusinessAuthority business,ObjectProvider<OrderRequestStoreAuthority> stores,StoreDeliveryPolicy policy,
            CustomerCheckoutService checkout,OrderRequestService orders,BusinessAudit audit,DeliveryAddressWorker worker){
        this.db=db;this.json=json;this.capture=capture;this.identity=identity;this.business=business;
        this.stores=stores;this.policy=policy;this.checkout=checkout;this.orders=orders;this.audit=audit;this.worker=worker;
    }

    @Transactional
    public Readiness readiness(Authentication auth){
        var scope=customer(auth);
        var settings=policy.read(scope.store());
        boolean enabled=settings.manual()&&settings.enabled();
        return new Readiness(enabled,enabled&&settings.cod(),enabled&&settings.vnpay()&&checkout.sandboxAvailable());
    }

    @Transactional
    public View create(Authentication auth,CartSession.Owner owner,String key,Create input){
        var scope=customerIdentity(auth);
        String hash=hash("CREATE",input);
        var replay=replay(scope,key,hash);
        if(replay!=null)return view(scope,replay,true);
        scope=withStore(scope);
        var snap=capture.capture(owner,input.cartId(),input.expectedCartVersion());
        if(!scope.actor().equals(snap.customerId()))throw new AccessDeniedException("Current customer required");
        var address=address(scope.actor(),input.addressId());
        var settings=current(scope.store(),input.paymentMethod());
        db.update("""
            UPDATE customer_delivery_inquiries SET state='EXPIRED',version=version+1,updated_at=clock_timestamp()
            WHERE customer_id=? AND store_id=? AND state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED')
              AND expires_at<=clock_timestamp()
            """,scope.actor(),scope.store());
        boolean active=Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM customer_delivery_inquiries WHERE customer_id=? AND store_id=? AND cart_id=? AND cart_version=?
            AND state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED'))
            """,Boolean.class,scope.actor(),scope.store(),snap.cartId(),snap.cartVersion()));
        if(active)throw new OrderRequestProblem(409,"DELIVERY_INQUIRY_EXISTS");
        if(Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM order_requests WHERE customer_id=? AND cart_id=? AND cart_version=? AND state<>'CUSTOMER_CANCELLED')
            """,Boolean.class,scope.actor(),snap.cartId(),snap.cartVersion())))throw new OrderRequestProblem(409,"CART_ALREADY_SUBMITTED");
        if(db.queryForObject("SELECT count(*) FROM customer_delivery_inquiries WHERE customer_id=? AND created_at>clock_timestamp()-interval '1 minute'",
                Long.class,scope.actor())>=5)throw new OrderRequestProblem(429,"DELIVERY_INQUIRY_RATE_LIMITED");
        UUID id=UUID.randomUUID();
        var snapshot=new LinkedHashMap<String,Object>();
        for(var field:List.of("recipient_name","recipient_phone","province_or_city","ward_or_commune","district_or_area","detail_address","note"))
            snapshot.put(field,address.get(field));
        db.update("""
            INSERT INTO customer_delivery_inquiries(id,customer_id,store_id,cart_id,cart_version,address_id,address_version,
                address_snapshot,cart_snapshot,subtotal_vnd,payment_method,delivery_settings_version,detached_cart)
            VALUES (?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,true)
            """,id,scope.actor(),scope.store(),snap.cartId(),snap.cartVersion(),input.addressId(),address.get("version"),
                json.json(snapshot),json.json(snap.lines()),Money.parse(snap.totalVnd()),input.paymentMethod(),settings.version());
        receipt(scope,key,hash,id,"CREATED");
        capture.close(snap);
        return view(scope,find(scope,id,false),true);
    }

    @Transactional
    public Page list(Authentication auth,boolean staff,int page,int size,String state){
        if(page<0||size<1||size>50||page>10000||(state!=null&&!STATES.contains(state)))throw OrderRequestProblem.invalid();
        var scope=staff?staff(auth,null):customerIdentity(auth);
        String where=" FROM customer_delivery_inquiries WHERE "+(staff?"store_id":"customer_id")+"=?"
                +(state==null?"":" AND ("+EFFECTIVE_STATE+")=?");
        Object owner=staff?scope.store():scope.actor();
        Object[] whereArgs=state==null?new Object[]{owner}:new Object[]{owner,state};
        long total=db.queryForObject("SELECT count(*)"+where,Long.class,whereArgs);
        var args=new ArrayList<>(Arrays.asList(whereArgs));
        args.add(size);args.add((long)page*size);
        var rows=db.queryForList("SELECT *, "+EFFECTIVE_STATE+" effective_state"+where+" ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",args.toArray());
        return new Page(rows.stream().map(row->view(scope,row,false)).toList(),page,size,total,(total+size-1)/size);
    }

    @Transactional
    public List<CopilotInquiry> copilotInquiries(Authentication auth, UUID reference) {
        var scope=staff(auth,reference);
        return db.query("SELECT id, "+EFFECTIVE_STATE+" effective_state FROM customer_delivery_inquiries "+
            "WHERE store_id=? AND (?::uuid IS NULL OR id=?) ORDER BY created_at DESC,id DESC LIMIT 6",
            (row,index)->new CopilotInquiry(row.getObject("id",UUID.class),row.getString("effective_state")),
            scope.store(),reference,reference);
    }

    @Transactional
    public View detail(Authentication auth,boolean staff,UUID id){
        var scope=staff?staff(auth,null):customerIdentity(auth);
        return view(scope,find(scope,id,false),true);
    }

    @Transactional
    public View act(Authentication auth,CartSession.Owner owner,boolean staff,UUID id,String action,String version,String key,
                    Integer metres,String message,UUID offerId){
        var scope=staff?staff(auth,id):customerIdentity(auth);
        String note=StoreDeliverySettings.text(message,0,240);
        String hash=hash(action,Arrays.asList(id,version,metres,note.isEmpty()?null:note,offerId));
        String historical=hash(action,Arrays.asList(id,version,metres,message,offerId));
        var replay=replay(scope,key,hash,historical);
        if(replay!=null)return view(scope,replay,true);
        var row=find(scope,id,true);
        String state=(String)row.get("state");
        if("EXPIRED".equals(row.get("effective_state")))throw new OrderRequestProblem(409,"DELIVERY_INQUIRY_EXPIRED");
        if(number(row,"version")!=CartSelection.version(version)||!ACTIVE.contains(state))throw stale();
        switch(action){
            case "offer" -> {
                if(!scope.canOffer())throw new AccessDeniedException("Current offer capability required");
                if("NEEDS_ADDRESS".equals(state))throw stale();
                var settings=validateWitness(row,capture.captureForInquiryReview(auth,uuid(row,"customer_id"),
                        uuid(row,"cart_id"),Long.toString(number(row,"cart_version")),Boolean.TRUE.equals(row.get("detached_cart"))));
                String reason=actionNote(message,"Nhân viên đã kiểm tra tuyến.");
                long fee=settings.fee().quote(metres);
                long subtotal=number(row,"subtotal_vnd"),total=Money.add(subtotal,fee);
                if("VNPAY_SANDBOX".equals(row.get("payment_method"))&&(total<=0||total>9_999_999_999L))
                    throw new OrderRequestProblem(422,"VNPAY_SANDBOX_INVALID_PAYMENT");
                UUID offer=UUID.randomUUID();
                db.update("""
                    INSERT INTO customer_delivery_manual_offers(id,inquiry_id,revision,distance_m,fee_vnd,subtotal_vnd,
                      total_vnd,actor_id,reason,delivery_settings_version,expires_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,least(?,clock_timestamp()+interval '10 minutes'))
                    """,offer,id,number(row,"version")+1,metres,fee,subtotal,total,scope.actor(),reason,row.get("delivery_settings_version"),row.get("expires_at"));
                transition(id,"QUOTED",null,offer,null);
            }
            case "confirm" -> {
                if(staff||!"QUOTED".equals(state)||!Objects.equals(offerId,row.get("current_offer_id")))throw stale();
                var offer=currentOffer(row);
                if(offer.expired())throw new OrderRequestProblem(409,"DELIVERY_OFFER_EXPIRED");
                String cartVersion=Long.toString(number(row,"cart_version"));
                UUID cart=uuid(row,"cart_id");
                var snapshot=capture.captureForConsent(owner,cart,cartVersion,Boolean.TRUE.equals(row.get("detached_cart")));
                validateWitness(row,snapshot);
                UUID quote=UUID.randomUUID();
                db.update("""
                    INSERT INTO customer_checkout_quotes(id,customer_id,store_id,cart_id,cart_version,fulfillment,
                    address_id,address_version,address_snapshot,subtotal_vnd,fee_vnd,total_vnd,payment_method,delivery_settings_version,manual_offer_id)
                    SELECT ?,i.customer_id,i.store_id,i.cart_id,i.cart_version,'DELIVERY',i.address_id,i.address_version,
                      i.address_snapshot,o.subtotal_vnd,o.fee_vnd,o.total_vnd,NULLIF(i.payment_method,'CASH_ON_DELIVERY'),
                      o.delivery_settings_version,o.id
                    FROM customer_delivery_inquiries i JOIN customer_delivery_manual_offers o ON o.id=i.current_offer_id WHERE i.id=?
                    """,quote,id);
                var request=orders.submitManual(auth,owner,snapshot,quote).request();
                transition(id,"CONFIRMED",null,offerId,request.id());
            }
            case "cancel" -> transition(id,"CANCELLED",null,uuid(row,"current_offer_id"),null);
            case "needs-address","decline" -> {
                boolean declining="decline".equals(action);
                if(declining?!scope.canDecline():!scope.canOffer())throw new AccessDeniedException("Current inquiry capability required");
                transition(id,declining?"DECLINED":"NEEDS_ADDRESS",actionNote(message,declining?"Quán chưa thể giao yêu cầu này.":"Vui lòng kiểm tra và bổ sung địa chỉ giao hàng."),uuid(row,"current_offer_id"),null);
            }
            default -> throw OrderRequestProblem.invalid();
        }
        receipt(scope,key,hash,id,action.toUpperCase(Locale.ROOT).replace('-','_'));
        return view(scope,find(scope,id,false),true);
    }

    @Transactional
    public View replaceAddress(Authentication auth,CartSession.Owner owner,UUID previous,String version,UUID addressId,String key){
        var scope=customerIdentity(auth);
        String hash=hash("REPLACE_ADDRESS",List.of(previous,version,addressId));
        var replay=replay(scope,key,hash);
        if(replay!=null)return view(scope,replay,true);
        var row=find(scope,previous,true);
        if(!"NEEDS_ADDRESS".equals(row.get("effective_state"))||number(row,"version")!=CartSelection.version(version))throw stale();
        UUID store=uuid(row,"store_id");
        if(!store.equals(store()))throw stale();
        boolean detached=Boolean.TRUE.equals(row.get("detached_cart"));
        var snapshot=capture.captureForConsent(owner,uuid(row,"cart_id"),Long.toString(number(row,"cart_version")),detached);
        if(!scope.actor().equals(snapshot.customerId()))throw new AccessDeniedException("Current customer required");
        var settings=current(store,(String)row.get("payment_method"));
        var target=address(scope.actor(),addressId);
        if(addressId.equals(row.get("address_id"))&&Objects.equals(target.get("version"),row.get("address_version")))
            throw new OrderRequestProblem(409,"ADDRESS_STALE");
        var addressSnapshot=new LinkedHashMap<String,Object>();
        for(var field:List.of("recipient_name","recipient_phone","province_or_city","ward_or_commune","district_or_area","detail_address","note"))
            addressSnapshot.put(field,target.get(field));
        UUID id=UUID.randomUUID();
        transition(previous,"CANCELLED","Đã gửi lại với địa chỉ mới.",uuid(row,"current_offer_id"),null);
        db.update("""
            INSERT INTO customer_delivery_inquiries(id,customer_id,store_id,cart_id,cart_version,address_id,address_version,
                address_snapshot,cart_snapshot,subtotal_vnd,payment_method,delivery_settings_version,detached_cart,journey_id,supersedes_id)
            VALUES (?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,true,?,?)
            """,id,scope.actor(),store,snapshot.cartId(),snapshot.cartVersion(),addressId,target.get("version"),
                json.json(addressSnapshot),json.json(snapshot.lines()),Money.parse(snapshot.totalVnd()),row.get("payment_method"),
                settings.version(),Objects.requireNonNullElse(uuid(row,"journey_id"),previous),previous);
        receipt(scope,key,hash,id,"ADDRESS_REPLACED");
        if(!detached)capture.close(snapshot);
        return view(scope,find(scope,id,false),true);
    }

    @Transactional
    public AdviceInput advice(Authentication auth,UUID id,String version){
        var scope=staff(auth,id);
        if(!scope.canOffer())throw new AccessDeniedException("Current offer capability required");
        var row=find(scope,id,false);
        if(number(row,"version")!=CartSelection.version(version)||!ACTIVE.contains(row.get("effective_state")))throw stale();
        var fields=json.decode(row.get("address_snapshot").toString(),Map.class);
        var geography=new LinkedHashMap<String,String>();
        for(String name:List.of("province_or_city","ward_or_commune","district_or_area","detail_address")){
            String value=Objects.toString(fields.get(name),"");
            geography.put(name,value.substring(0,value.offsetByCodePoints(0,Math.min(220,value.codePointCount(0,value.length())))));
        }
        return new AdviceInput(id,version,geography);
    }

    private Scope customerIdentity(Authentication auth){
        identity.lock(auth,Set.of());
        identity.requirePermission(auth,"CHECKOUT_OWN_CREATE");
        identity.requirePermission(auth,"ORDER_OWN_READ");
        return new Scope(identity.actor(auth),null,false,false,false);
    }
    private Scope customer(Authentication auth){return withStore(customerIdentity(auth));}
    private Scope withStore(Scope scope){return new Scope(scope.actor(),store(),false,false,false);}
    private UUID store(){
        try{return stores.getIfUnique().requireCurrentStore().storeId();}
        catch(RuntimeException unavailable){throw new OrderRequestProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
    }
    private Scope staff(Authentication auth,UUID id){
        var targets=id==null?List.<UUID>of():db.queryForList("SELECT customer_id FROM customer_delivery_inquiries WHERE id=?",UUID.class,id);
        identity.lock(auth,new HashSet<>(targets));
        UUID actor=identity.actor(auth),store=store();
        var memberships=db.queryForList("""
            SELECT can_accept,can_decline FROM order_request_staff_memberships
            WHERE user_id=? AND store_id=? AND active FOR SHARE
            """,actor,store);
        if(memberships.size()!=1)throw new AccessDeniedException("Current store membership required");
        var member=memberships.getFirst();
        boolean operational=identity.normalPermission(actor,"ORDER_STORE_READ");
        boolean offer=operational&&Boolean.TRUE.equals(member.get("can_accept"));
        boolean decline=operational&&Boolean.TRUE.equals(member.get("can_decline"));
        if(!offer&&!decline&&!business.owner(actor,store)&&!business.manager(actor,store))
            throw new AccessDeniedException("Current inquiry scope required");
        return new Scope(actor,store,true,offer,decline);
    }
    private StoreDeliveryPolicy.Settings current(UUID store,String payment){
        if(!Set.of("CASH_ON_DELIVERY","VNPAY_SANDBOX").contains(payment))throw OrderRequestProblem.invalid();
        policy.lock(store,false);
        var settings=policy.read(store);
        settings.requireManual();
        boolean online="VNPAY_SANDBOX".equals(payment);
        settings.requirePayment(online);
        if(online&&!checkout.sandboxAvailable())throw new OrderRequestProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
        return settings;
    }
    private static String actionNote(String value,String fallback){
        String note=StoreDeliverySettings.text(value,0,240);
        return note.isEmpty()?fallback:StoreDeliverySettings.text(note,3,240);
    }
    private StoreDeliveryPolicy.Settings validateWitness(Map<String,Object> row,CartSubmissionSnapshotService.Snapshot snapshot){
        var address=address(uuid(row,"customer_id"),uuid(row,"address_id"));
        if(!Objects.equals(address.get("version"),row.get("address_version")))throw new OrderRequestProblem(409,"ADDRESS_STALE");
        var settings=current(uuid(row,"store_id"),(String)row.get("payment_method"));
        if(!Objects.equals(settings.version(),row.get("delivery_settings_version")))throw stale();
        if(Money.parse(snapshot.totalVnd())!=number(row,"subtotal_vnd")||!Boolean.TRUE.equals(db.queryForObject(
                "SELECT cart_snapshot=?::jsonb FROM customer_delivery_inquiries WHERE id=?",
                Boolean.class,json.json(snapshot.lines()),row.get("id"))))throw new OrderRequestProblem(409,"CART_CHANGED");
        return settings;
    }
    private Map<String,Object> address(UUID customer,UUID id){
        var rows=db.queryForList("SELECT * FROM customer_addresses WHERE id=? AND customer_id=? AND active FOR SHARE",id,customer);
        if(rows.isEmpty())throw new OrderRequestProblem(404,"NOT_FOUND");
        return rows.getFirst();
    }
    private Map<String,Object> find(Scope s,UUID id,boolean lock){
        String scope=s.staff()?"store_id":"customer_id";
        var rows=db.queryForList("SELECT *, "+EFFECTIVE_STATE+" effective_state FROM customer_delivery_inquiries WHERE id=? AND "+scope+"=?"
                +(lock?" FOR UPDATE":""),id,s.staff()?s.store():s.actor());
        if(rows.isEmpty())throw new OrderRequestProblem(404,"NOT_FOUND");
        return rows.getFirst();
    }
    private Map<String,Object> replay(Scope s,String key,String hash){
        return replay(s,key,hash,hash);
    }
    private Map<String,Object> replay(Scope s,String key,String hash,String historical){
        if(key==null||!key.matches("[!-~]{1,128}"))throw OrderRequestProblem.invalid();
        var rows=db.queryForList("SELECT inquiry_id,request_hash FROM customer_delivery_inquiry_receipts WHERE actor_id=? AND key_hash=?",
                s.actor(),CartSelection.hash(key));
        if(rows.isEmpty())return null;
        var r=rows.getFirst();
        if(!hash.equals(r.get("request_hash"))&&!historical.equals(r.get("request_hash")))throw new OrderRequestProblem(409,"IDEMPOTENCY_KEY_REUSED");
        return find(s,uuid(r,"inquiry_id"),false);
    }
    private void receipt(Scope s,String key,String hash,UUID id,String action){
        db.update("INSERT INTO customer_delivery_inquiry_receipts(actor_id,key_hash,request_hash,inquiry_id) VALUES (?,?,?,?)",
                s.actor(),CartSelection.hash(key),hash,id);
        audit.record(s.actor(),"DELIVERY_INQUIRY_"+action,"DELIVERY_INQUIRY",id,"Manual delivery workflow");
    }
    private void transition(UUID id,String state,String message,UUID offer,UUID request){
        db.update("""
            UPDATE customer_delivery_inquiries SET state=?,message=?,current_offer_id=?,request_id=?,
                version=version+1,updated_at=clock_timestamp() WHERE id=?
            """,state,message,offer,request,id);
    }
    private Offer currentOffer(Map<String,Object> row){
        if(row.get("current_offer_id")==null)return null;
        return db.queryForObject("""
            SELECT *,expires_at<=clock_timestamp() expired FROM customer_delivery_manual_offers WHERE id=?
            """,(rs,n)->new Offer(rs.getObject("id",UUID.class),rs.getInt("distance_m"),Money.format(rs.getLong("fee_vnd")),
                Money.format(rs.getLong("total_vnd")),rs.getTimestamp("expires_at").toInstant(),rs.getBoolean("expired"),rs.getString("reason")),
                row.get("current_offer_id"));
    }
    private View view(Scope s,Map<String,Object> row,boolean detail){
        String origin=null;
        if(detail&&s.staff()){
            var origins=db.queryForList("""
                SELECT concat_ws(', ',detail_address,ward_or_commune,NULLIF(district_or_area,''),province_or_city)
                FROM customer_store_delivery_settings WHERE store_id=? AND fee_mode='MANUAL_DISTANCE_V1'
                """,String.class,s.store());
            if(!origins.isEmpty())origin=origins.getFirst();
        }
        String state=(String)row.get("effective_state");
        return new View(uuid(row,"id"),state,Long.toString(number(row,"version")),time(row,"created_at"),time(row,"expires_at"),
                Money.format(number(row,"subtotal_vnd")),(String)row.get("payment_method"),(String)row.get("message"),
                uuid(row,"request_id"),detail?uuid(row,"address_id"):null,
                detail?json.decode(row.get("address_snapshot").toString(),Map.class):null,
                detail?json.decode(row.get("cart_snapshot").toString(),List.class):List.of(),
                origin,detail?currentOffer(row):null,s.canOffer()&&Set.of("AWAITING_QUOTE","QUOTED").contains(state),
                s.canDecline()&&ACTIVE.contains(state),detail&&s.staff()?policy.read(s.store()).fee():null,
                detail&&s.staff()?worker.read(uuid(row,"id")):null);
    }
    private String hash(String operation,Object body){return CartSelection.hash(json.json(List.of(operation,body)));}
    private static UUID uuid(Map<String,Object> row,String key){return (UUID)row.get(key);}
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static Instant time(Map<String,Object> row,String key){return ((Timestamp)row.get(key)).toInstant();}
    private static OrderRequestProblem stale(){return new OrderRequestProblem(409,"DELIVERY_INQUIRY_STALE");}
}
