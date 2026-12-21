package vn.doancnpm.mvp;

import java.io.*;
import java.math.BigDecimal;
import org.springframework.transaction.annotation.Isolation;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.zip.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.security.LoginRateLimiter;

/** Owner-only operational accounting evidence; no accounting postings or tax calculations. */
@Service
public class OwnerAccountingService {
    private static final int ROW_LIMIT = 10_000;
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final MvpAuthority authority;
    private final LoginRateLimiter limiter;

    OwnerAccountingService(MvpAuthority authority, LoginRateLimiter limiter) {
        this.authority = authority;
        this.limiter = limiter;
    }

    private static final Map<String,Set<String>> GROUPS=Map.of(
        "sales",Set.of("receipts","paid_lines"),"stock",Set.of("inventory_current","stock_movements"),
        "exceptions",Set.of("exceptions"),"sandbox",Set.of("sandbox"));
    record Sheet(String name,List<String> columns,List<Map<String,Object>> rows) {}

    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public byte[] export(Authentication auth, LocalDate from, LocalDate through,String format,List<String> groups) {
        var scope = authority.owner(auth);
        if (from == null || through == null || from.getYear() < 1 || through.getYear() > 9999
                || through.isBefore(from) || ChronoUnit.DAYS.between(from, through) > 30)
            throw MvpProblem.invalid();
        if (!limiter.acquire("owner-accounting-export", scope.actor().toString(), scope.actor().toString()))
            throw new MvpProblem(429, "RATE_LIMITED");
        if(!Set.of("zip","xlsx").contains(format)||groups.isEmpty()||!GROUPS.keySet().containsAll(groups))throw MvpProblem.invalid();
        Set<String> selected=new HashSet<>();
        groups.forEach(group->selected.addAll(GROUPS.get(group)));
        Object inventory = scope.settings().get("inventory_scope");
        if (inventory != null && Boolean.TRUE.equals(authority.db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM checkout_scopes WHERE inventory_scope=?)", Boolean.class, inventory)))
            throw new MvpProblem(503, "MVP_SCOPE_MUST_BE_NORMAL");
        Timestamp start = Timestamp.from(from.atStartOfDay(ZONE).toInstant());
        Timestamp end = Timestamp.from(through.plusDays(1).atStartOfDay(ZONE).toInstant());
        var sheets=new LinkedHashMap<String,Sheet>();
            sheet(sheets, selected, "receipts.csv",
                    "receipt_id,order_id,request_id,received_at,method,currency,amount_vnd,subtotal_vnd,delivery_fee_vnd,order_created_at,intake_source,fulfillment,current_state",
                    """
                    SELECT c.id receipt_id,o.id order_id,r.id request_id,
                        to_char(c.received_at AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD HH24:MI:SS') received_at,
                        c.kind method,c.currency,c.amount_vnd,coalesce(r.subtotal_vnd,b.total_vnd) subtotal_vnd,
                        coalesce(r.delivery_fee_vnd,0) delivery_fee_vnd,
                        to_char(coalesce(o.created_at,s.opened_at) AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD HH24:MI:SS') order_created_at,
                        coalesce(r.intake_source,'TABLE_SERVICE') intake_source,
                        coalesce(o.fulfillment,'TABLE_SERVICE') fulfillment,coalesce(o.state,s.state) current_state
                    FROM mvp_cash_receipts c LEFT JOIN mvp_orders o ON o.id=c.order_id
                    LEFT JOIN order_requests r ON r.id=o.request_id
                    LEFT JOIN table_service_bills b ON b.id=c.table_bill_id
                    LEFT JOIN table_service_sessions s ON s.id=b.session_id
                    WHERE coalesce(o.store_id,s.store_id)=? AND c.received_at>=? AND c.received_at<?
                    ORDER BY received_at,receipt_id LIMIT 10001
                    """, scope.store(), start, end);
            sheet(sheets, selected, "paid_lines.csv",
                    "receipt_id,order_id,line_no,product_id,variant_id,product_name,variant_name,quantity,unit_price_vnd,line_total_vnd",
                    """
                    SELECT c.id receipt_id,o.id order_id,l.line_no,l.product_id,l.variant_id,l.product_name,l.variant_name,
                        l.quantity,l.unit_price_vnd,l.quantity::numeric*l.unit_price_vnd line_total_vnd
                    FROM mvp_cash_order_allocations c JOIN mvp_orders o ON o.id=c.order_id
                    JOIN order_request_lines l ON l.request_id=o.request_id
                    WHERE o.store_id=? AND c.received_at>=? AND c.received_at<?
                    ORDER BY c.received_at,c.id,o.id,l.line_no LIMIT 10001
                    """, scope.store(), start, end);
            sheet(sheets, selected, "sandbox.csv", "evidence_id,order_id,received_at,amount_minor,disposition",
                    """
                    SELECT e.id evidence_id,o.id order_id,
                        to_char(e.received_at AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD HH24:MI:SS') received_at,
                        e.amount_minor,e.disposition FROM mvp_vnpay_evidence e JOIN mvp_orders o ON o.id=e.order_id
                    WHERE o.store_id=? AND e.received_at>=? AND e.received_at<?
                    ORDER BY e.received_at,e.id LIMIT 10001
                    """, scope.store(), start, end);
            sheet(sheets, selected, "exceptions.csv", "resource_kind,resource_id,event,occurred_at",
                    """
                    SELECT resource_kind,resource_id,event,to_char(at_time AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD HH24:MI:SS') occurred_at
                    FROM (
                      SELECT 'ORDER' resource_kind,o.id resource_id,e.state event,e.created_at at_time
                        FROM mvp_order_events e JOIN mvp_orders o ON o.id=e.order_id
                        WHERE o.store_id=? AND e.created_at>=? AND e.created_at<?
                        AND e.state IN ('CANCELLED','EXPIRED','DELIVERY_FAILED','DELIVERY_EXCEPTION_PAID')
                      UNION ALL SELECT 'REQUEST',id,'CUSTOMER_CANCELLED',cancelled_at FROM order_requests
                        WHERE store_id=? AND cancelled_at>=? AND cancelled_at<?
                      UNION ALL SELECT 'REQUEST',id,'STORE_DECLINED',declined_at FROM order_requests
                        WHERE store_id=? AND declined_at>=? AND declined_at<?
                    ) events ORDER BY at_time,resource_id,event LIMIT 10001
                    """, scope.store(), start, end, scope.store(), start, end, scope.store(), start, end);
            String stockColumns = "lot_id,ingredient_id,variant_id,unit_id,on_hand,held,committed,frozen";
            String movementColumns = "movement_id,lot_id,ingredient_id,variant_id,unit_id,kind,quantity,occurred_at";
            if (inventory == null) {
                if(selected.contains("inventory_current"))sheets.put("inventory_current",new Sheet("inventory_current",List.of(stockColumns.split(",")),List.of()));
                if(selected.contains("stock_movements"))sheets.put("stock_movements",new Sheet("stock_movements",List.of(movementColumns.split(",")),List.of()));
            } else {
                sheet(sheets, selected, "inventory_current.csv", stockColumns,
                        """
                        SELECT b.lot_id,sl.ingredient_id,sl.variant_id,b.unit_id,b.on_hand,b.held,b.committed,b.frozen
                        FROM inventory_balances b JOIN inventory_lots l ON l.id=b.lot_id
                        JOIN inventory_source_lines sl ON sl.id=l.source_line_id
                        WHERE b.scope_id=? ORDER BY b.lot_id LIMIT 10001
                        """, inventory);
                sheet(sheets, selected, "stock_movements.csv", movementColumns,
                        """
                        SELECT m.movement_id,m.lot_id,sl.ingredient_id,sl.variant_id,l.unit_id,m.kind,m.quantity,
                          to_char(m.at_time AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD HH24:MI:SS') occurred_at
                        FROM (
                          SELECT im.id movement_id,im.lot_id,im.kind,im.quantity,e.completed_at at_time
                          FROM inventory_movements im JOIN inventory_effects e ON e.id=im.effect_id AND e.scope_id=im.scope_id
                          WHERE im.scope_id=? AND e.completed_at>=? AND e.completed_at<?
                          UNION ALL
                          SELECT sm.id,sm.lot_id,sm.kind,sm.quantity,sm.created_at
                          FROM mvp_stock_movements sm JOIN inventory_lots il ON il.id=sm.lot_id
                          WHERE il.scope_id=? AND sm.created_at>=? AND sm.created_at<?
                        ) m JOIN inventory_lots l ON l.id=m.lot_id
                        JOIN inventory_source_lines sl ON sl.id=l.source_line_id
                        ORDER BY m.at_time,m.movement_id LIMIT 10001
                        """, inventory, start, end, inventory, start, end);
            }
        var receipts=sheets.remove("receipts");
        var summary=new ArrayList<Map<String,Object>>();
        summary.add(Map.of("metric","period_start_vietnam","value",from.toString()));
        summary.add(Map.of("metric","period_end_vietnam","value",through.toString()));
        summary.add(Map.of("metric","inventory_basis","value",inventory==null?"UNCONFIGURED":"CURRENT_SNAPSHOT_ONLY"));
        summary.add(Map.of("metric","sandbox_in_real_revenue","value","EXCLUDED"));
        if(selected.contains("receipts")){
            BigDecimal cash=BigDecimal.ZERO,cod=BigDecimal.ZERO,items=BigDecimal.ZERO,fees=BigDecimal.ZERO;
            for(var row:receipts.rows()){
                var amount=decimal(row,"amount_vnd");
                if("COD".equals(row.get("method")))cod=cod.add(amount);else cash=cash.add(amount);
                items=items.add(decimal(row,"subtotal_vnd"));fees=fees.add(decimal(row,"delivery_fee_vnd"));
            }
            var total=cash.add(cod);
            summary.add(Map.of("metric","receipt_count","value",receipts.rows().size()));
            summary.add(Map.of("metric","cash_vnd","value",cash));
            summary.add(Map.of("metric","cod_vnd","value",cod));
            summary.add(Map.of("metric","real_revenue_vnd","value",total));
            summary.add(Map.of("metric","items_vnd","value",items));
            summary.add(Map.of("metric","delivery_fee_included_vnd","value",fees));
            summary.add(Map.of("metric","receipt_reconciliation_delta_vnd","value",total.subtract(items).subtract(fees)));
        }
        var workbook=new ArrayList<Sheet>();
        workbook.add(new Sheet("summary",List.of("metric","value"),summary));
        if(receipts!=null)workbook.add(receipts);
        workbook.addAll(sheets.values());
        byte[] result=AccountingWorkbook.encode(format,workbook);
        authority.audit.record(scope.actor(), "MVP_ACCOUNTING_EXPORTED", "STORE", scope.store(),
                "Xuất dữ liệu " + from + " đến " + through);
        return result;
    }

    private static BigDecimal decimal(Map<String,Object> row,String key){
        return new BigDecimal(row.get(key).toString());
    }

    private void sheet(Map<String,Sheet> sheets,Set<String> selected,String filename,String columns,String sql,Object...args){
        String name=filename.substring(0,filename.length()-4);
        if(!selected.contains(name))return;
        var rows=authority.db.queryForList(sql,args);
        if(rows.size()>ROW_LIMIT)throw new MvpProblem(422,"MVP_EXPORT_TOO_LARGE");
        sheets.put(name,new Sheet(name,List.of(columns.split(",")),rows));
    }

    // Text cells can contain catalog labels. Prevent spreadsheet formula evaluation.
    static String cell(Object value) {
        String text = value == null ? "" : value.toString();
        if (!(value instanceof Number)) {
            text = text.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
            String leading = text.stripLeading();
            if (!leading.isEmpty() && "=+-@".indexOf(leading.charAt(0)) >= 0) text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }


}
