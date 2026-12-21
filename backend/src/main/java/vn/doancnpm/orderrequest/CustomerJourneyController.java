package vn.doancnpm.orderrequest;

import java.time.Instant;
import java.util.Arrays;
import jakarta.servlet.http.HttpServletRequest;
import vn.doancnpm.cart.application.CartMutationService;
import vn.doancnpm.cart.application.CartSession;
import vn.doancnpm.cart.application.CartSubmissionSnapshotService;
import vn.doancnpm.cart.infrastructure.CartStore;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.identity.application.IdentityWriteFence;

@RestController
@RequestMapping("/api/v1/customer")
class CustomerJourneyController {
    private static final String CLASSIFIED="""
        SELECT j.*, CASE
          WHEN state IN ('COMPLETED','DELIVERED') THEN 'complete'
          WHEN state IN ('CANCELLED','CUSTOMER_CANCELLED','STORE_DECLINED','DECLINED','EXPIRED') THEN 'closed'
          WHEN state IN ('QUOTED','NEEDS_ADDRESS','WAITING_PAYMENT') THEN 'action'
          ELSE 'active' END AS category
        FROM customer_order_journeys j WHERE customer_id=?
        """;
    private final JdbcTemplate db;
    private final IdentityWriteFence identity;
    private final ManualDeliveryInquiryService inquiries;
    private final OrderRequestService orders;
    private final CartMutationService cart;
    private final CartSession sessions;
    private final CartStore json;

    CustomerJourneyController(JdbcTemplate db,IdentityWriteFence identity,ManualDeliveryInquiryService inquiries,OrderRequestService orders,
                              CartMutationService cart,CartSession sessions,CartStore json) {
        this.db=db;this.identity=identity;this.inquiries=inquiries;this.orders=orders;this.cart=cart;this.sessions=sessions;this.json=json;
    }
    record Journey(UUID id,String kind,Instant createdAt,String fulfillment,String state,String totalVnd,List<String> names,int lineCount) {}
    record Page(List<Journey> items,int page,long totalPages) {}
    record Pickup(String address,String handoffNote) {}
    record Detail(String kind,UUID id,ManualDeliveryInquiryService.View inquiry,OrderRequestService.View request,Pickup pickup) {}
    record Notice(String id,String event,Instant createdAt,boolean read,String kind,UUID journeyId) {}
    record Feed(List<Notice> items,long unread) {}

    @Transactional
    @GetMapping("/journeys")
    ResponseEntity<?> list(Authentication auth,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="all") String category,@RequestParam(defaultValue="") String search){
        UUID customer=customer(auth);
        if(page<0||page>10000||search.length()>120||!Set.of("all","active","action","complete","closed").contains(category))
            throw OrderRequestProblem.invalid();
        String query=" FROM ("+CLASSIFIED+") j WHERE (?='all' OR category=?) AND "
                +"(?='' OR position(lower(?) in id::text || ' ' || lower(array_to_string(names,' ')))>0)";
        String term=search.strip();
        long count=db.queryForObject("SELECT count(*)"+query,Long.class,customer,category,category,term,term);
        var rows=db.query("SELECT *"+query+" ORDER BY created_at DESC,id DESC LIMIT 20 OFFSET ?",(rs,n)->{
            var names=(String[])rs.getArray("names").getArray();
            return new Journey(rs.getObject("id",UUID.class),rs.getString("kind"),rs.getTimestamp("created_at").toInstant(),
                    rs.getString("fulfillment"),rs.getString("state"),rs.getString("total_vnd"),Arrays.stream(names).limit(2).toList(),names.length);
        },customer,category,category,term,term,page*20);
        return ManualDeliveryInquiryController.ok(new Page(rows,page,(count+19)/20));
    }

    @Transactional
    @GetMapping("/journeys/{kind:delivery|request}/{id}")
    ResponseEntity<?> detail(Authentication auth,@PathVariable String kind,@PathVariable UUID id){
        UUID customer=customer(auth);
        boolean deliveryKind="delivery".equals(kind);
        var row=db.query("""
            SELECT i.id,COALESCE(i.journey_id,i.id) root_id
            FROM customer_delivery_inquiries i WHERE i.customer_id=?
              AND ((? AND COALESCE(i.journey_id,i.id)=COALESCE(
                (SELECT COALESCE(alias.journey_id,alias.id) FROM customer_delivery_inquiries alias WHERE alias.id=? AND alias.customer_id=?),?))
                OR (NOT ? AND i.request_id=?))
              AND NOT EXISTS(SELECT 1 FROM customer_delivery_inquiries next WHERE next.supersedes_id=i.id)
            """,(rs,n)->new UUID[]{rs.getObject("id",UUID.class),rs.getObject("root_id",UUID.class)},
                customer,deliveryKind,id,customer,id,deliveryKind,id).stream().findFirst().orElse(null);
        if(row==null){
            if(deliveryKind)throw new OrderRequestProblem(404,"NOT_FOUND");
            var intake=orders.detail(auth,id);
            return ManualDeliveryInquiryController.ok(new Detail("request",id,null,intake,pickup(intake)));
        }
        var delivery=inquiries.detail(auth,false,row[0]);
        return ManualDeliveryInquiryController.ok(new Detail("delivery",row[1],delivery,
                delivery.requestId()==null?null:orders.detail(auth,delivery.requestId()),null));
    }

    private Pickup pickup(OrderRequestService.View intake){
        if(!"PICKUP".equals(intake.fulfillment()))return null;
        return db.query("""
            SELECT concat_ws(', ',detail_address,ward_or_commune,NULLIF(district_or_area,''),province_or_city) address,
                   handoff_note FROM customer_store_delivery_settings WHERE store_id=?
            """,(rs,n)->new Pickup(rs.getString("address"),rs.getString("handoff_note")),intake.storeId())
            .stream().findFirst().orElse(null);
    }

    @Transactional
    @PostMapping("/journeys/{kind:delivery|request}/{id}/reorder")
    ResponseEntity<?> reorder(Authentication auth,HttpServletRequest request,@PathVariable String kind,@PathVariable UUID id,
                              @RequestBody byte[] body,@RequestHeader(value="Idempotency-Key",required=false) String key) {
        UUID customer=customer(auth);
        var node=OrderRequestController.body(body,request);
        CustomerJson.keys(node,Set.of("expectedCartVersion"),Set.of());
        var snapshots="request".equals(kind)?db.queryForList("""
             SELECT l.snapshot::text FROM order_request_lines l JOIN order_requests r ON r.id=l.request_id
             WHERE r.id=? AND r.customer_id=? ORDER BY l.line_no
             """,String.class,id,customer):db.queryForList("""
             SELECT line.value::text FROM customer_delivery_inquiries i
             CROSS JOIN LATERAL jsonb_array_elements(i.cart_snapshot) line
             WHERE i.customer_id=? AND COALESCE(i.journey_id,i.id)=?
               AND NOT EXISTS(SELECT 1 FROM customer_delivery_inquiries newer WHERE newer.supersedes_id=i.id)
             """,String.class,customer,id);
        if(snapshots.isEmpty())throw new OrderRequestProblem(404,"NOT_FOUND");
        var lines=snapshots.stream().map(value->json.decode(value,CartSubmissionSnapshotService.Line.class)).toList();
        cart.reorder(sessions.owner(request,auth,false),id,key,CustomerJson.text(node,"expectedCartVersion"),lines);
        return ManualDeliveryInquiryController.ok(java.util.Map.of("updated",true));
    }

    @Transactional
    @GetMapping("/notifications")
    ResponseEntity<?> notifications(Authentication auth,@RequestParam(defaultValue="0") int page){
        UUID customer=customer(auth);
        if(page<0||page>10000)throw OrderRequestProblem.invalid();
        var items=db.query("""
            SELECT n.*, COALESCE(i.journey_id,i.id,source_inquiry.journey_id,r.id,n.aggregate_id) journey_id,
                   CASE WHEN n.source='table_bookings' THEN 'booking'
                        WHEN i.id IS NOT NULL OR n.source='customer_delivery_inquiries' THEN 'delivery' ELSE 'request' END kind
            FROM customer_journey_notifications n
            LEFT JOIN mvp_orders o ON n.source='mvp_orders' AND o.id=n.aggregate_id
            LEFT JOIN customer_delivery_inquiries source_inquiry ON n.source='customer_delivery_inquiries' AND source_inquiry.id=n.aggregate_id
            LEFT JOIN order_requests r ON r.id=COALESCE(o.request_id,n.aggregate_id) AND n.source<>'customer_delivery_inquiries'
            LEFT JOIN customer_delivery_inquiries i ON i.request_id=r.id
            WHERE n.customer_id=? ORDER BY n.id DESC LIMIT 20 OFFSET ?
            """,(rs,n)->new Notice(rs.getString("id"),rs.getString("event"),rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("read_at")!=null,rs.getString("kind"),rs.getObject("journey_id",UUID.class)),customer,page*20);
        return ManualDeliveryInquiryController.ok(new Feed(items,db.queryForObject("""
            SELECT count(*) FROM customer_journey_notifications WHERE customer_id=? AND read_at IS NULL
            """,Long.class,customer)));
    }

    @Transactional
    @PostMapping("/notifications/read")
    ResponseEntity<?> mark(Authentication auth,@RequestParam(required=false) Long id){
        UUID customer=customer(auth);
        if(id!=null&&id<1)throw OrderRequestProblem.invalid();
        if(id==null)db.update("UPDATE customer_journey_notifications SET read_at=clock_timestamp() WHERE customer_id=? AND read_at IS NULL",customer);
        else db.update("UPDATE customer_journey_notifications SET read_at=clock_timestamp() WHERE customer_id=? AND id=? AND read_at IS NULL",customer,id);
        return ResponseEntity.noContent().build();
    }

    private UUID customer(Authentication auth){
        identity.lock(auth,Set.of());
        identity.requirePermission(auth,"ORDER_OWN_READ");
        return identity.actor(auth);
    }
}
