package vn.doancnpm.mvp;

import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;

@Service
class OperationsAdviceService {
    private final MvpAuthority authority;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;

    OperationsAdviceService(MvpAuthority authority,ObjectProvider<OrderRequestStoreAuthority> stores) {
        this.authority=authority;
        this.stores=stores;
    }

    record Revenue(LocalDate from,LocalDate through,String receivedVnd,String previousVnd) {}
    record Snapshot(UUID actor,UUID store,Map<String,Long> counts,Revenue revenue,String codVnd) {}

    @Transactional
    public Snapshot snapshot(Authentication auth,LocalDate from,LocalDate through) {
        authority.identity.lock(auth,Set.of());
        UUID actor=authority.identity.actor(auth);
        var provider=stores.getIfUnique();
        if(provider==null)throw new MvpProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");
        UUID store=provider.requireCurrentStore().storeId();
        var members=authority.db.queryForList("SELECT * FROM order_request_staff_memberships WHERE store_id=? AND user_id=? AND active FOR SHARE",store,actor);
        if(members.size()!=1)throw new AccessDeniedException("Active store membership required");
        var member=members.getFirst();
        boolean owner=authority.business.owner(actor,store);
        boolean manager=authority.business.manager(actor,store);
        if(!owner&&(from!=null||through!=null))throw new AccessDeniedException("Owner accounting period required");
        boolean intake=(flag(member,"can_accept")||flag(member,"can_manage_queue"))&&allowed(actor,"ORDER_STORE_READ");
        boolean cash=flag(member,"can_cash")&&allowed(actor,"ORDER_STORE_READ");
        boolean prepare=flag(member,"can_prepare")&&allowed(actor,"PRODUCTION_ASSIGNED_UPDATE");
        boolean handoff=flag(member,"can_handover")&&allowed(actor,"PICKUP_HANDOVER");
        boolean deliver=flag(member,"can_deliver")&&allowed(actor,"DELIVERY_ASSIGNED_UPDATE");
        boolean catalog=manager&&allowed(actor,"CATALOG_MANAGE");
        boolean stock=manager&&(flag(member,"can_stock_read")||flag(member,"can_stock_write"))&&allowed(actor,"INVENTORY_MANAGE");
        var counts=new LinkedHashMap<String,Long>();
        if(owner)counts.put("exception",orders(store,"state='DELIVERY_EXCEPTION_PAID'"));
        if(owner||intake) {
            counts.put("quote",count("SELECT count(*) FROM customer_delivery_inquiries WHERE store_id=? AND expires_at>clock_timestamp() AND state='AWAITING_QUOTE'",store));
            counts.put("intake",count("SELECT count(*) FROM order_requests WHERE store_id=? AND state='UNADMITTED'",store));
        }
        if(owner||cash)counts.put("payment",orders(store,"state='WAITING_PAYMENT'"));
        if(owner||intake)counts.put("preparation",orders(store,"state IN ('READY_TO_PREPARE','IN_PREPARATION')"));
        else if(prepare)counts.put("preparation",orders(store,"(state='READY_TO_PREPARE' AND assigned_to IS NULL) OR (state IN ('READY_TO_PREPARE','IN_PREPARATION') AND assigned_to=?)",actor));
        if(owner||intake)counts.put("handoff",orders(store,"state IN ('READY_FOR_PICKUP','READY_FOR_DELIVERY','OUT_FOR_DELIVERY')"));
        else if(handoff)counts.put("handoff",orders(store,"state='READY_FOR_PICKUP'"));
        String cod=null;
        if(deliver) {
            counts.put("delivery",orders(store,"fulfillment='DELIVERY' AND delivery_assigned_to=? AND state IN ('READY_FOR_DELIVERY','OUT_FOR_DELIVERY')",actor));
            cod=authority.db.queryForObject("""
                SELECT COALESCE(sum(total_vnd),0)::text FROM mvp_orders
                WHERE store_id=? AND delivery_assigned_to=? AND fulfillment='DELIVERY' AND state='OUT_FOR_DELIVERY'
                    AND intended_payment_method='CASH_ON_DELIVERY' AND cod_authorized AND paid_at IS NULL
                """,String.class,store,actor);
        }
        if(owner||manager||intake) {
            counts.put("booking",count("""
                SELECT (SELECT count(*) FROM table_service_reservations WHERE store_id=? AND state='CONFIRMED'
                    AND ends_at>clock_timestamp() AND starts_at<clock_timestamp()+interval '2 hours')
                 + (SELECT count(*) FROM table_bookings WHERE store_id=?
                AND (state='CONFIRMED' OR (state='PENDING' AND hold_until>clock_timestamp()))
                AND ends_at>clock_timestamp() AND starts_at<clock_timestamp()+interval '2 hours')
                """,store,store));
            counts.put("seated",count("SELECT count(*) FROM table_service_sessions WHERE store_id=? AND closed_at IS NULL",store));
        }
        if(catalog) {
            counts.put("variants",count("SELECT count(*) FROM products p WHERE p.status='PUBLISHED' AND NOT EXISTS(SELECT 1 FROM product_variants v WHERE v.product_id=p.id AND v.active)"));
            counts.put("images",count("SELECT count(*) FROM products p WHERE p.status='PUBLISHED' AND NOT EXISTS(SELECT 1 FROM product_images i WHERE i.product_id=p.id)"));
            counts.put("recipes",count("""
                SELECT count(*) FROM product_variants v JOIN products p ON p.id=v.product_id
                WHERE p.status='PUBLISHED' AND p.type='MADE_TO_ORDER_DRINK' AND v.active
                AND NOT EXISTS(SELECT 1 FROM recipes r WHERE r.variant_id=v.id AND r.current_version_id IS NOT NULL)
                """));
        }
        if(stock) {
            counts.put("stock_low",count(MvpInventoryReviewService.USABLE_INGREDIENTS+"""
                SELECT count(*) FROM mvp_stock_thresholds t JOIN ingredients i ON i.id=t.ingredient_id
                LEFT JOIN usable u ON u.ingredient_id=t.ingredient_id
                WHERE t.store_id=? AND t.unit_id=i.unit_id AND coalesce(u.available,0)<t.minimum_quantity
                """,authority.db.queryForObject("SELECT (SELECT inventory_scope FROM mvp_store_settings WHERE store_id=?)",
                    UUID.class,store),store));
            counts.put("stock_expiry",count("""
                SELECT count(*) FROM mvp_store_settings s JOIN inventory_balances b ON b.scope_id=s.inventory_scope
                JOIN inventory_lots l ON l.id=b.lot_id JOIN inventory_source_lines src ON src.id=l.source_line_id
                WHERE s.store_id=? AND b.on_hand>b.held+b.committed
                AND src.expires_at>clock_timestamp() AND src.expires_at<clock_timestamp()+interval '48 hours'
                """,store));
        }
        if(counts.isEmpty())throw new AccessDeniedException("No current operational capability");
        var revenue=owner?revenue(store,from,through):null;
        return new Snapshot(actor,store,Collections.unmodifiableMap(counts),revenue,cod);
    }

    private Revenue revenue(UUID store,LocalDate from,LocalDate through) {
        LocalDate today=LocalDate.now(TableBookingService.ZONE);
        LocalDate end=through==null?today:through;
        LocalDate start=from==null?end:from;
        if(start.isBefore(LocalDate.of(2,1,1))||end.getYear()>9999||end.isBefore(start)||ChronoUnit.DAYS.between(start,end)>30)
            throw MvpProblem.invalid();
        LocalDate previous=start.minusDays(ChronoUnit.DAYS.between(start,end)+1);
        return new Revenue(start,end,receipts(store,start,end.plusDays(1)),receipts(store,previous,start));
    }

    private String receipts(UUID store,LocalDate start,LocalDate end) {
        return authority.db.queryForObject("""
            SELECT COALESCE(sum(c.amount_vnd),0)::text FROM mvp_cash_order_allocations c
            JOIN mvp_orders o ON o.id=c.order_id
            WHERE o.store_id=? AND c.received_at>=? AND c.received_at<?
            """,String.class,store,Timestamp.from(start.atStartOfDay(TableBookingService.ZONE).toInstant()),
            Timestamp.from(end.atStartOfDay(TableBookingService.ZONE).toInstant()));
    }

    private boolean allowed(UUID actor,String permission){return authority.identity.normalPermission(actor,permission);}
    private static boolean flag(Map<String,Object> member,String name){return Boolean.TRUE.equals(member.get(name));}
    private long count(String sql,Object...args){return authority.db.queryForObject(sql,Long.class,args);}
    private long orders(UUID store,String condition,Object...params) {
        var args=new ArrayList<Object>();
        args.add(store);
        Collections.addAll(args,params);
        return count("SELECT count(*) FROM mvp_orders WHERE store_id=? AND ("+condition+")",args.toArray());
    }
}
