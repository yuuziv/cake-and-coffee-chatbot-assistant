package vn.doancnpm.reports;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.payment.domain.PaymentProblem;

/** One RR snapshot over immutable commercial facts. No invented valuation or client arithmetic. */
@Service
public class OwnerReports {
    public static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    public record Flows(String appliedOrders,String appliedCashVnd,String completedOrders,String completedGoodsVnd,String completedDeliveryFeeVnd,String completedTotalVnd,String simulatedRefundsVnd){}
    public record Outstanding(String refundReservedVnd,String reconciliationCases,String settlementIncidents,String failedCustodies,String deliveryIncidents){}
    public record OrderCount(String state,String count){}
    public record Stock(UUID unitId,String unitCode,String onHand,String held,String committed,String available){}
    public record Snapshot(LocalDate from,LocalDate through,String timeZone,Instant asOf,Flows periodFlows,List<OrderCount> createdInPeriodCurrentStates,Outstanding currentOutstanding,List<Stock> currentStock,String expiredLots,String expiringInSevenDays,String costStatus,String estimatedIngredientCostVnd,boolean simulation){}
    public enum TopMetric { QUANTITY, COMPLETED_GOODS_VND }
    public record TopProduct(UUID productId,String productName,String quantity,String completedGoodsVnd,String completedOrders){}
    public record TopProducts(LocalDate from,LocalDate through,String timeZone,Instant asOf,TopMetric metric,int limit,List<TopProduct> items,boolean simulation){
        public TopProducts { items=List.copyOf(items); }
    }
    final JdbcTemplate jdbc;final OwnerReportPolicy policy;final IdentityWriteFence identity;final SchemaCompatibility schema;final TransactionTemplate read;
    public OwnerReports(JdbcTemplate jdbc,OwnerReportPolicy policy,IdentityWriteFence identity,SchemaCompatibility schema,PlatformTransactionManager manager){this.jdbc=jdbc;this.policy=policy;this.identity=identity;this.schema=schema;read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);}
    public boolean operationallyActivated(){return false;}
    void authorize(Authentication auth,OwnerReportPolicy.Settings s){
        identity.requireCurrent(auth);
        // Optional synthetic reports never establish normal store ownership. No automatic scope mapping.
        throwOwnerRequired();
        if(jdbc.queryForList("SELECT g.id FROM owner_report_grants g JOIN users u ON u.id=g.subject_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND u.security_epoch=g.issued_epoch WHERE g.scope_id=? AND g.subject_id=? AND g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp() AND g.revoked_at IS NULL",s.checkoutScope(),identity.actor(auth)).isEmpty())throw new PaymentProblem(FORBIDDEN);
    }
    private void throwOwnerRequired(){throw new org.springframework.security.access.AccessDeniedException("Optional report scope has no approved current Owner-store binding");}
    static String money(Object value){return new BigDecimal(value.toString()).toBigIntegerExact().toString();}
    static String quantity(Object value){return new BigDecimal(value.toString()).stripTrailingZeros().toPlainString();}
    String scalar(String sql,Object...args){return money(jdbc.queryForObject(sql,BigDecimal.class,args));}
    /** Owner-approved MIS46: completed goods only, explicit ranking, frozen labels, no valuation. */
    public TopProducts topProducts(Authentication auth,LocalDate from,LocalDate through,TopMetric metric,int limit){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Reports require an outermost snapshot");
        if(metric==null||limit<1||limit>50||from==null||through==null||from.isBefore(LocalDate.of(2000,1,1))
                ||through.isBefore(from)||ChronoUnit.DAYS.between(from,through)>30)throw new PaymentProblem(INVALID_REQUEST);
        try{return read.execute(tx->{
            var s=policy.require();
            try{schema.requireOwnerReports(jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}
            authorize(auth,s);
            if(jdbc.queryForList("SELECT c.id FROM checkout_scopes c JOIN payment_scopes p ON p.checkout_scope=c.id AND p.inventory_scope=c.inventory_scope WHERE c.id=? AND p.id=? AND c.inventory_scope=?",
                    s.checkoutScope(),s.paymentScope(),s.inventoryScope()).size()!=1)throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
            Instant asOf=jdbc.queryForObject("SELECT transaction_timestamp()",Timestamp.class).toInstant();
            if(through.isAfter(asOf.atZone(ZONE).toLocalDate()))throw new PaymentProblem(INVALID_REQUEST);
            Timestamp start=Timestamp.from(from.atStartOfDay(ZONE).toInstant()),end=Timestamp.from(through.plusDays(1).atStartOfDay(ZONE).toInstant());
            // The only SQL variation is a closed server enum, never a client SQL fragment.
            String rank=metric==TopMetric.QUANTITY?"units":"goods";
            var rows=jdbc.queryForList("""
                WITH done AS (
                    SELECT f.order_id,c.created_at at FROM fulfillments f
                    JOIN fulfillment_commands c ON c.id=f.command_id WHERE f.scope_id=?
                    UNION ALL
                    SELECT f.order_id,e.created_at FROM delivery_completions f
                    JOIN delivery_events e ON e.id=f.event_id WHERE f.scope_id=?
                ), sold AS (
                    SELECT i.id item_id,i.order_id,done.at,(i.snapshot->>'productId')::uuid product_id,
                           i.snapshot->>'productName' product_name,i.quantity,i.line_vnd
                    FROM done JOIN checkout_orders o ON o.id=done.order_id AND o.scope_id=?
                    JOIN checkout_order_items i ON i.order_id=o.id WHERE done.at>=? AND done.at<?
                ), totals AS (
                    SELECT product_id,sum(quantity::numeric) units,sum(line_vnd::numeric) goods,
                           count(DISTINCT order_id)::numeric orders FROM sold GROUP BY product_id
                ), ranked AS (
                    SELECT * FROM totals ORDER BY %s DESC,product_id LIMIT ?)
                SELECT r.*,(SELECT s.product_name FROM sold s WHERE s.product_id IS NOT DISTINCT FROM r.product_id
                            ORDER BY s.at DESC,s.order_id DESC,s.item_id DESC LIMIT 1) product_name
                FROM ranked r ORDER BY %s DESC,product_id
                """.formatted(rank,rank),
                s.checkoutScope(),s.checkoutScope(),s.checkoutScope(),start,end,limit);
            var products=new ArrayList<TopProduct>();
            for(var row:rows){
                if(!(row.get("product_id") instanceof UUID id)||!(row.get("product_name") instanceof String name)||name.isBlank())
                    throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
                products.add(new TopProduct(id,name,money(row.get("units")),money(row.get("goods")),money(row.get("orders"))));
            }
            authorize(auth,s);
            return new TopProducts(from,through,ZONE.getId(),asOf,metric,limit,products,true);
        });}catch(org.springframework.security.access.AccessDeniedException e){throw new PaymentProblem(FORBIDDEN);}
        catch(org.springframework.dao.DataAccessException|TransactionException e){var p=new PaymentProblem(RETRY_REQUIRED);p.initCause(e);throw p;}
    }
    public Snapshot snapshot(Authentication auth,LocalDate from,LocalDate through){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Reports require an outermost snapshot");
        if(from==null||through==null||from.isBefore(LocalDate.of(2000,1,1))||through.isBefore(from)||ChronoUnit.DAYS.between(from,through)>30)throw new PaymentProblem(INVALID_REQUEST);
        try{return read.execute(tx->{
            var s=policy.require();try{schema.requireOwnerReports(jdbc);}catch(IllegalStateException e){throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);}authorize(auth,s);
            if(jdbc.queryForList("SELECT c.id FROM checkout_scopes c JOIN payment_scopes p ON p.checkout_scope=c.id AND p.inventory_scope=c.inventory_scope WHERE c.id=? AND p.id=? AND c.inventory_scope=?",s.checkoutScope(),s.paymentScope(),s.inventoryScope()).size()!=1)throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
            Instant asOf=jdbc.queryForObject("SELECT transaction_timestamp()",Timestamp.class).toInstant();if(through.isAfter(asOf.atZone(ZONE).toLocalDate()))throw new PaymentProblem(INVALID_REQUEST);
            Timestamp start=Timestamp.from(from.atStartOfDay(ZONE).toInstant()),end=Timestamp.from(through.plusDays(1).atStartOfDay(ZONE).toInstant());
            var cash=jdbc.queryForMap("SELECT count(*) orders,coalesce(sum(amount_vnd),0) amount FROM settlement_applications WHERE scope_id=? AND checkout_scope=? AND applied_at>=? AND applied_at<?",s.paymentScope(),s.checkoutScope(),start,end);
            var completed=jdbc.queryForMap("WITH done AS (SELECT f.order_id,c.created_at at FROM fulfillments f JOIN fulfillment_commands c ON c.id=f.command_id WHERE f.scope_id=? UNION ALL SELECT f.order_id,e.created_at FROM delivery_completions f JOIN delivery_events e ON e.id=f.event_id WHERE f.scope_id=?) SELECT count(*) orders,coalesce(sum(o.amount_vnd-coalesce(d.fee_vnd,0)),0) goods,coalesce(sum(coalesce(d.fee_vnd,0)),0) fee,coalesce(sum(o.amount_vnd),0) total FROM done JOIN checkout_orders o ON o.id=done.order_id AND o.scope_id=? LEFT JOIN delivery_admissions d ON d.order_id=o.id AND d.scope_id=o.scope_id WHERE done.at>=? AND done.at<?",s.checkoutScope(),s.checkoutScope(),s.checkoutScope(),start,end);
            var flows=new Flows(money(cash.get("orders")),money(cash.get("amount")),money(completed.get("orders")),money(completed.get("goods")),money(completed.get("fee")),money(completed.get("total")),scalar("SELECT coalesce(sum(q.amount_vnd),0) FROM simulation_refund_requests q JOIN simulation_refund_events e ON e.request_id=q.id AND e.scope_id=q.scope_id AND e.operation='COMPLETE' AND e.state='SIMULATED_COMPLETED' WHERE q.scope_id=? AND e.at>=? AND e.at<?",s.paymentScope(),start,end));
            var current=new Outstanding(scalar("SELECT coalesce(sum(reserved_vnd),0) FROM simulation_refund_budgets WHERE scope_id=?",s.paymentScope()),scalar("SELECT count(*) FROM payment_cases WHERE scope_id=?",s.paymentScope()),scalar("SELECT count(*) FROM settlement_incidents WHERE scope_id=?",s.paymentScope()),scalar("SELECT count(*) FROM delivery_jobs WHERE scope_id=? AND state='FAILED' AND physical_open",s.checkoutScope()),scalar("SELECT count(*) FROM delivery_incidents WHERE scope_id=?",s.checkoutScope()));
            var states=jdbc.queryForList("SELECT state,count(*) total FROM checkout_orders WHERE scope_id=? AND created_at>=? AND created_at<? GROUP BY state ORDER BY state",s.checkoutScope(),start,end).stream().map(r->new OrderCount(r.get("state").toString(),money(r.get("total")))).toList();
            var rows=jdbc.queryForList("SELECT l.unit_id,u.code,coalesce(sum(b.on_hand),0) on_hand,coalesce(sum(b.held),0) held,coalesce(sum(b.committed),0) committed,coalesce(sum(b.on_hand-b.held-b.committed),0) available FROM inventory_balances b JOIN inventory_lots l ON l.id=b.lot_id AND l.scope_id=b.scope_id JOIN measurement_units u ON u.id=l.unit_id WHERE b.scope_id=? GROUP BY l.unit_id,u.code ORDER BY l.unit_id LIMIT 51",s.inventoryScope());if(rows.size()>50)throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
            var stock=rows.stream().map(r->new Stock((UUID)r.get("unit_id"),r.get("code").toString(),quantity(r.get("on_hand")),quantity(r.get("held")),quantity(r.get("committed")),quantity(r.get("available")))).toList();
            String expired=scalar("SELECT count(*) FROM inventory_lots l JOIN inventory_balances b ON b.lot_id=l.id AND b.scope_id=l.scope_id JOIN inventory_source_lines src ON src.id=l.source_line_id WHERE l.scope_id=? AND b.on_hand>0 AND src.expires_at<=?",s.inventoryScope(),Timestamp.from(asOf));
            String soon=scalar("SELECT count(*) FROM inventory_lots l JOIN inventory_balances b ON b.lot_id=l.id AND b.scope_id=l.scope_id JOIN inventory_source_lines src ON src.id=l.source_line_id WHERE l.scope_id=? AND b.on_hand>0 AND src.expires_at>? AND src.expires_at<=?",s.inventoryScope(),Timestamp.from(asOf),Timestamp.from(asOf.plusSeconds(7*86400)));
            authorize(auth,s);return new Snapshot(from,through,ZONE.getId(),asOf,flows,states,current,stock,expired,soon,"UNAVAILABLE",null,true);
        });}catch(org.springframework.security.access.AccessDeniedException e){throw new PaymentProblem(FORBIDDEN);}catch(org.springframework.dao.DataAccessException|TransactionException e){var p=new PaymentProblem(RETRY_REQUIRED);p.initCause(e);throw p;}
    }
}
