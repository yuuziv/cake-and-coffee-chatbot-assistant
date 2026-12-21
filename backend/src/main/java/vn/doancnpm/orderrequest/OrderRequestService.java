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
import vn.doancnpm.cart.application.*;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.catalog.application.CatalogSelectionService;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;

/** Customer-owned request intake. No calls to Checkout, Inventory, Payment or Operations. */
@Service
public class OrderRequestService {
    public record LineView(UUID productId,UUID variantId,String productName,String variantName,int quantity,
                           String basePriceVnd,String surchargeVnd,String unitPriceVnd,String lineTotalVnd,
                           List<CatalogSelectionService.SelectedOption> options,List<CatalogSelectionService.SelectedText> texts) {}
    public record View(UUID id,UUID storeId,UUID cartId,String cartVersion,String state,String version,
                       String fulfillment,String currency,String totalVnd,Instant createdAt,Instant cancelledAt,
                       boolean admitted,boolean paymentConfirmed,String reservationState,String message,
                       LineView line,List<LineView> lines,Instant declinedAt,String declineReason,Map<String,Object> order,String intendedPaymentMethod,String subtotalVnd,String deliveryFeeVnd,Object deliveryAddress,boolean requoteRequired) {@Override public String toString(){return "OrderRequest[redacted]";}}
    public record Page(List<View> items,int page,int size,long totalElements,long totalPages) {}
    public record Submission(View request,boolean replayed) {}
    private final CustomerCheckoutService checkout;
    private final vn.doancnpm.mvp.MvpCafeService mvp;
    private final JdbcTemplate jdbc;
    private final CartStore json;
    private final CartSubmissionSnapshotService capture;
    private final IdentityWriteFence identity;
    private final BusinessAudit audit;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;
    public OrderRequestService(JdbcTemplate jdbc,CartStore json,CartSubmissionSnapshotService capture,
            IdentityWriteFence identity,BusinessAudit audit,ObjectProvider<OrderRequestStoreAuthority> stores,vn.doancnpm.mvp.MvpCafeService mvp,CustomerCheckoutService checkout) {
        this.checkout=checkout;this.mvp=mvp;this.jdbc=jdbc;this.json=json;this.capture=capture;this.identity=identity;this.audit=audit;this.stores=stores;
    }
    private UUID actor(Authentication auth,String permission) {
        identity.lock(auth,Set.of());identity.requirePermission(auth,permission);return identity.actor(auth);
    }
    @Transactional
    public Submission submit(Authentication auth,CartSession.Owner owner,UUID cartId,String cartVersion,String key) {return submit(auth,owner,cartId,cartVersion,key,null);}
    @Transactional
    public Submission submit(Authentication auth,CartSession.Owner owner,UUID cartId,String cartVersion,String key,UUID quoteId) {
        return submit(auth,owner,cartId,cartVersion,key,quoteId,false,null);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    Submission submitManual(Authentication auth,CartSession.Owner owner,CartSubmissionSnapshotService.Snapshot snapshot,UUID quoteId) {
        return submit(auth,owner,snapshot.cartId(),Long.toString(snapshot.cartVersion()),UUID.randomUUID().toString(),quoteId,true,snapshot);
    }

    private Submission submit(Authentication auth,CartSession.Owner owner,UUID cartId,String cartVersion,String key,UUID quoteId,boolean manual,CartSubmissionSnapshotService.Snapshot detached) {
        if(key==null||!key.matches("[!-~]{1,128}")||cartId==null)throw OrderRequestProblem.invalid();
        long version=CartSelection.version(cartVersion);
        UUID customer=actor(auth,"CHECKOUT_OWN_CREATE");
        identity.requirePermission(auth,"ORDER_OWN_READ");
        if(owner==null||!customer.equals(owner.user()))throw new AccessDeniedException("Current owner required");
        String keyHash=CartSelection.hash(key),hash=CartSelection.hash(json.json(quoteId==null?List.of("UNADMITTED_P01_PICKUP_V1",cartId,cartVersion):List.of("CUSTOMER_CHECKOUT_V2",cartId,cartVersion,quoteId)));
        var receipts=jdbc.queryForList("SELECT request_id,request_hash FROM order_request_receipts WHERE customer_id=? AND key_hash=?",customer,keyHash);
        if(!receipts.isEmpty()) {
            var receipt=receipts.getFirst();
            if(!hash.equals(receipt.get("request_hash")))throw new OrderRequestProblem(409,"IDEMPOTENCY_KEY_REUSED");
            // Durable effect replay is an owned history read, not fresh store/admission authorization.
            return new Submission(read(customer,(UUID)receipt.get("request_id")),true);
        }
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM order_requests WHERE customer_id=? AND cart_id=? AND cart_version=? AND state<>'CUSTOMER_CANCELLED')",Boolean.class,customer,cartId,version)))
            throw new OrderRequestProblem(409,"CART_ALREADY_SUBMITTED");
        if(quoteId==null&&Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM order_requests WHERE customer_id=? AND cart_id=? AND cart_version=?)",Boolean.class,customer,cartId,version)))throw new OrderRequestProblem(409,"CART_ALREADY_SUBMITTED");
        OrderRequestStoreAuthority.Store store;
        try {
            var authority=stores.getIfUnique();
            if(authority==null||(store=authority.requireCurrentStore())==null)throw new IllegalStateException("No normal store source");
        } catch(RuntimeException unavailable) {throw new OrderRequestProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
        if(!manual&&Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM customer_delivery_inquiries
              WHERE customer_id=? AND cart_id=? AND cart_version=? AND NOT detached_cart
                AND expires_at>clock_timestamp() AND state IN ('AWAITING_QUOTE','NEEDS_ADDRESS','QUOTED'))
            """,Boolean.class,customer,cartId,version)))throw new OrderRequestProblem(409,"DELIVERY_INQUIRY_EXISTS");
        var snapshot=detached==null?capture.capture(owner,cartId,cartVersion):detached;
        if(!customer.equals(snapshot.customerId()))throw new AccessDeniedException("Current owner required");
        if(quoteId!=null&&Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM order_requests WHERE quote_id=?)",Boolean.class,quoteId)))throw new OrderRequestProblem(409,"CHECKOUT_QUOTE_ALREADY_USED");
        var quote=quoteId==null?null:checkout.verified(quoteId,customer,cartId,version,store.storeId(),snapshot.totalVnd(),manual);
        String fulfillment=quote==null?"PICKUP":(String)quote.get("fulfillment"),payment=quote!=null&&"VNPAY_SANDBOX".equals(quote.get("payment_method"))?"VNPAY_SANDBOX":fulfillment.equals("PICKUP")?"CASH_AT_COUNTER":"CASH_ON_DELIVERY";
        long total=quote==null?Money.parse(snapshot.totalVnd()):((Number)quote.get("total_vnd")).longValue(),fee=quote==null?0:((Number)quote.get("fee_vnd")).longValue();
        String address=quote==null||quote.get("address_snapshot")==null?null:quote.get("address_snapshot").toString();
        UUID id=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO order_requests(id,customer_id,store_id,store_scope,cart_id,cart_version,total_vnd,currency,fulfillment,state,version,cart_captured_at,line_count,quote_id,delivery_fee_vnd,delivery_snapshot,intended_payment_method)
            VALUES (?,?,?,?,?,?,?,'VND',?,'UNADMITTED',0,?,?,?,?,?::jsonb,?)
            """,id,customer,store.storeId(),store.scopeId(),cartId,version,total,fulfillment,Timestamp.from(snapshot.capturedAt()),snapshot.lines().size(),quoteId,fee,address,payment);
        int lineNo=0;
        for(var line:snapshot.lines()){
            var price=line.pricing();
            jdbc.update("INSERT INTO order_request_lines(request_id,line_no,product_id,variant_id,product_name,variant_name,quantity,unit_price_vnd,snapshot) VALUES (?,?,?,?,?,?,?,?,?::jsonb)",
                id,lineNo++,price.productId(),price.variantId(),price.productName(),price.variantName(),line.quantity(),Money.parse(price.unitPriceVnd()),json.json(line));
        }
        jdbc.update("INSERT INTO order_request_receipts(customer_id,key_hash,request_hash,request_id) VALUES (?,?,?,?)",customer,keyHash,hash,id);
        audit.record(customer,"ORDER_REQUEST_SUBMITTED","ORDER_REQUEST",id,"Customer submitted unadmitted P01 request");
        if(!manual)capture.close(snapshot);
        return new Submission(read(customer,id),false);
    }
    @Transactional
    public View detail(Authentication auth,UUID id) {return read(actor(auth,"ORDER_OWN_READ"),id);}
    @Transactional
    public Page history(Authentication auth,int page,int size) {
        if(page<0||size<1||size>100||(long)page*size>Integer.MAX_VALUE)throw OrderRequestProblem.invalid();
        UUID customer=actor(auth,"ORDER_OWN_READ");
        long total=jdbc.queryForObject("SELECT count(*) FROM order_requests WHERE customer_id=?",Long.class,customer);
        var items=jdbc.query("SELECT id FROM order_requests WHERE customer_id=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",
            (rs,n)->read(customer,rs.getObject(1,UUID.class)),customer,size,(long)page*size);
        return new Page(List.copyOf(items),page,size,total,total/size+(total%size==0?0:1));
    }
    @Transactional
    public View cancel(Authentication auth,UUID id,String expectedVersion) {
        long expected=CartSelection.version(expectedVersion);
        UUID customer=actor(auth,"ORDER_OWN_READ");identity.requirePermission(auth,"CHECKOUT_OWN_CREATE");
        var rows=jdbc.queryForList("SELECT state,version FROM order_requests WHERE id=? AND customer_id=? FOR UPDATE",id,customer);
        if(rows.isEmpty())throw new OrderRequestProblem(404,"NOT_FOUND");
        var row=rows.getFirst();long current=((Number)row.get("version")).longValue();
        if("CUSTOMER_CANCELLED".equals(row.get("state"))) {
            if(expected!=0&&expected!=current)throw new OrderRequestProblem(409,"REQUEST_STALE");
            return read(customer,id);
        }
        if(!"UNADMITTED".equals(row.get("state"))||expected!=current)throw new OrderRequestProblem(409,"REQUEST_STALE");
        int changed=jdbc.update("UPDATE order_requests SET state='CUSTOMER_CANCELLED',version=version+1,cancelled_at=clock_timestamp() WHERE id=? AND customer_id=? AND state='UNADMITTED' AND version=?",id,customer,expected);
        if(changed!=1)throw new OrderRequestProblem(409,"REQUEST_STALE");
        audit.record(customer,"ORDER_REQUEST_CUSTOMER_CANCELLED","ORDER_REQUEST",id,"Customer cancelled unadmitted request");
        return read(customer,id);
    }
    public List<LineView> lineViews(UUID id) {
        return jdbc.query("SELECT snapshot::text FROM order_request_lines WHERE request_id=? ORDER BY line_no",(rs,n)->{
            var line=json.decode(rs.getString(1),CartSubmissionSnapshotService.Line.class);var p=line.pricing();
            return new LineView(p.productId(),p.variantId(),p.productName(),p.variantName(),line.quantity(),p.basePriceVnd(),p.surchargeVnd(),p.unitPriceVnd(),Money.format(Money.multiply(Money.parse(p.unitPriceVnd()),line.quantity())),List.copyOf(p.options()),List.copyOf(p.texts()));
        },id);
    }
    private View read(UUID customer,UUID id) {
        var rows=jdbc.query("""
            SELECT r.* FROM order_requests r
            WHERE r.id=? AND r.customer_id=?
            """,(rs,n)->{
                String state=rs.getString("state");var cancelled=rs.getTimestamp("cancelled_at");
                var lines=lineViews(rs.getObject("id",UUID.class));
                var order=rs.getObject("accepted_order_id")==null?null:mvp.publicSnapshot(rs.getObject("accepted_order_id",UUID.class));
                return new View(rs.getObject("id",UUID.class),rs.getObject("store_id",UUID.class),rs.getObject("cart_id",UUID.class),
                    Long.toString(rs.getLong("cart_version")),state,Long.toString(rs.getLong("version")),rs.getString("fulfillment"),"VND",Money.format(rs.getLong("total_vnd")),
                    rs.getTimestamp("created_at").toInstant(),cancelled==null?null:cancelled.toInstant(),order!=null,order!=null&&Boolean.TRUE.equals(order.get("paymentConfirmed")),order==null?"NOT_RESERVED":(String)order.get("reservationState"),
                    state.equals("ACCEPTED_AWAITING_PAYMENT")?"Quán đã tiếp nhận;theo dõi thanh toán và tiến độ bên dưới.":state.equals("STORE_DECLINED")?"Quán đã từ chối yêu cầu đặt món.":state.equals("UNADMITTED")?"Đã ghi nhận yêu cầu đặt món. Quán chưa xác nhận đơn.":"Yêu cầu đặt món đã được hủy. Quán chưa xác nhận đơn.",
                    lines.getFirst(),lines,rs.getTimestamp("declined_at")==null?null:rs.getTimestamp("declined_at").toInstant(),rs.getString("decline_reason"),order,rs.getString("intended_payment_method"),Money.format(rs.getLong("subtotal_vnd")),Money.format(rs.getLong("delivery_fee_vnd")),rs.getString("delivery_snapshot")==null?null:json.decode(rs.getString("delivery_snapshot"),Map.class),state.equals("UNADMITTED")&&rs.getString("fulfillment").equals("DELIVERY")&&checkout.requoteRequired(rs.getObject("quote_id",UUID.class)));
            },id,customer);
        if(rows.size()!=1)throw new OrderRequestProblem(404,"NOT_FOUND");return rows.getFirst();
    }
}
