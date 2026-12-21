package vn.doancnpm.mvp;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.domain.Money;

@Service
@Transactional
class TableService {
    private final MvpAuthority authority;
    private final TableBookingService booking;
    private final BackofficeService pos;

    TableService(MvpAuthority authority, TableBookingService booking, BackofficeService pos) {
        this.authority = authority;
        this.booking = booking;
        this.pos = pos;
    }

    record Open(String expectedVersion, int guestCount, String note, UUID reservationId,
                UUID legacyBookingId, String reservationVersion) {}
    record Reserve(String expectedVersion, Instant startsAt, Instant endsAt, int partySize, String note) {}
    record ReservationAction(String expectedVersion, String reason) {}
    record Draft(String expectedVersion, List<BackofficeService.Line> lines, String note) {}
    record Command(String expectedVersion, UUID billId, String receivedAmountVnd,
                   Boolean confirmedReceived, String reason, String discountMode, String discountValue) {}

    private record LegacyCommand(String expectedVersion, UUID billId, String receivedAmountVnd,
                                 Boolean confirmedReceived, String reason) {}

    private MvpAuthority.Access operator(Authentication auth, String capabilities) {
        var scope = authority.access(auth, Set.of(), capabilities, "ORDER_STORE_READ");
        if (authority.business.owner(scope.actor(), scope.store())) {
            throw new AccessDeniedException("Owner supervision only");
        }
        return scope;
    }

    private MvpAuthority.Access reader(Authentication auth) {
        authority.identity.lock(auth, Set.of());
        UUID store = booking.store();
        if (authority.business.owner(authority.identity.actor(auth), store)) return authority.owner(auth);
        return operator(auth, "can_accept|can_manage_queue|can_cash");
    }

    Map<String, Object> board(Authentication auth, int page, int size, String search, String zone, String status, UUID tableId) {
        var scope = reader(auth);
        MvpAuthority.page(page, size);
        String term=TableBookingService.note(search,120);
        String area=TableBookingService.note(zone,80);
        String filter=TableBookingService.note(status,24);
        if (!Set.of("","USED","AVAILABLE","OCCUPIED","RESERVED","PAYMENT_PENDING","PAID","INACTIVE").contains(filter)) {
            throw MvpProblem.invalid();
        }
        var tables = authority.db.queryForList("""
            WITH table_board AS (
            SELECT t.id,t.label,t.display_name,t.zone,t.seats,t.active,t.version,t.sort_order,
              s.id session_id,s.guest_count,s.opened_at,
              coalesce(f.total_vnd,0)::text total_vnd,coalesce(f.item_count,0)::text item_count,
              r.starts_at next_reservation_at,
              CASE WHEN NOT t.active THEN 'INACTIVE'
                   WHEN s.state='PAID' THEN 'PAID'
                   WHEN s.state='PAYMENT_PENDING' THEN 'PAYMENT_PENDING'
                   WHEN s.id IS NOT NULL THEN 'OCCUPIED'
                   WHEN r.starts_at IS NOT NULL THEN 'RESERVED'
                   ELSE 'AVAILABLE' END status
            FROM cafe_tables t
            LEFT JOIN table_service_sessions s ON s.table_id=t.id AND s.closed_at IS NULL
            LEFT JOIN LATERAL (
              SELECT sum(o.total_vnd) total_vnd, sum(q.units) item_count
              FROM mvp_orders o
              CROSS JOIN LATERAL (SELECT sum(w.quantity) units FROM mvp_order_work w WHERE w.order_id=o.id) q
              WHERE o.table_session_id=s.id AND o.state NOT IN ('CANCELLED','EXPIRED')
            ) f ON true
            LEFT JOIN LATERAL (
              SELECT min(starts_at) starts_at FROM (
                SELECT starts_at FROM table_service_reservations WHERE table_id=t.id AND state='CONFIRMED' AND ends_at>now()
                UNION ALL SELECT starts_at FROM table_bookings WHERE table_id=t.id AND ends_at>now()
                 AND (state IN ('CONFIRMED','CHECKED_IN') OR (state='PENDING' AND hold_until>now()))
              ) bookings
            ) r ON true
            WHERE t.store_id=? AND (?::uuid IS NULL OR t.id=?)
            )
            SELECT * FROM table_board WHERE (?='' OR zone=?)
              AND (?='' OR position(lower(?) in lower(label||' '||display_name))>0)
              AND (?='' OR (?='USED' AND session_id IS NOT NULL) OR status=?)
            ORDER BY sort_order,label,id LIMIT ? OFFSET ?
            """, scope.store(), tableId, tableId, area, area, term, term, filter, filter, filter, size + 1, (long) page * size);
        var zones=authority.db.queryForList("SELECT DISTINCT zone FROM cafe_tables WHERE store_id=? AND zone<>'' ORDER BY zone",
            String.class,scope.store());
        return Map.of("tables", tables.stream().limit(size).map(MvpAuthority::view).toList(),
            "hasNext", tables.size() > size,"zones",zones);
    }

    Map<String, Object> detail(Authentication auth, UUID id) {
        return detail(reader(auth), id);
    }

    private Map<String, Object> detail(MvpAuthority.Access scope, UUID id) {
        var session = MvpAuthority.view(authority.one("""
            SELECT s.*,t.label,t.zone,t.display_name FROM table_service_sessions s
            JOIN cafe_tables t ON t.id=s.table_id WHERE s.store_id=? AND s.id=?
            """, scope.store(), id));
        var batches = authority.db.queryForList("""
            SELECT id,request_id,state,version,total_vnd,created_at FROM mvp_orders
            WHERE table_session_id=? ORDER BY created_at,id
            """, id).stream().map(order -> {
                var view = MvpAuthority.view(order);
                view.put("lines", authority.db.queryForList("""
                    SELECT l.product_id,l.product_name,l.variant_name,l.quantity,l.unit_price_vnd,
                     (l.quantity::numeric*l.unit_price_vnd)::text line_total_vnd,
                     (l.snapshot#>'{pricing,options}')::text options,w.completed,p.note,
                     (SELECT pi.url FROM product_images pi WHERE pi.product_id=l.product_id AND pi.active
                      ORDER BY pi.primary_image DESC,pi.sort_order,pi.id LIMIT 1) image_url
                    FROM order_request_lines l JOIN mvp_order_work w ON w.request_id=l.request_id AND w.line_no=l.line_no
                    JOIN pos_request_entries p ON p.request_id=l.request_id
                    WHERE l.request_id=? ORDER BY l.line_no
                    """, order.get("request_id")).stream().map(MvpAuthority::view).toList());
                return view;
            }).toList();
        session.put("batches", batches);
        session.put("total_vnd", Money.format(total(id)));
        session.put("bill", authority.db.queryForList("""
            SELECT b.*,b.total_vnd-b.discount_vnd net_vnd,r.id receipt_id FROM table_service_bills b LEFT JOIN mvp_cash_receipts r ON r.table_bill_id=b.id
            WHERE b.session_id=? AND b.voided_at IS NULL
            """, id).stream().map(MvpAuthority::view).findFirst().orElse(null));
        session.put("draft", authority.db.queryForList("""
            SELECT q.id,q.lines::text lines,q.total_vnd,q.expires_at,q.actor_id,s.draft_note
            FROM table_service_sessions s JOIN pos_quotes q ON q.id=s.draft_quote_id WHERE s.id=?
            """, id).stream().map(MvpAuthority::view).findFirst().orElse(null));
        return session;
    }

    List<Map<String, Object>> reservations(Authentication auth, UUID table) {
        var scope = reader(auth);
        return authority.db.queryForList("""
            SELECT id,party_size,starts_at,ends_at,state,version,note,false legacy
              FROM table_service_reservations WHERE store_id=? AND table_id=? AND ends_at>now()-interval '1 day'
            UNION ALL
            SELECT id,party_size,starts_at,ends_at,state,version,note,true legacy
              FROM table_bookings WHERE store_id=? AND table_id=?
                  AND (state='CHECKED_IN' OR ends_at>now()-interval '1 day')
                  AND (state<>'PENDING' OR hold_until>now())
            ORDER BY starts_at,id LIMIT 200
            """, scope.store(), table, scope.store(), table).stream().map(MvpAuthority::view).toList();
    }

    Map<String, Object> reserve(Authentication auth, UUID tableId, String key, Reserve input) {
        var scope = operator(auth, "can_accept|can_manage_queue");
        var payload = Map.of("table",tableId,"input",input);
        UUID replay = authority.replay(scope, key, "TABLE_RESERVE", payload);
        if (replay != null) return reservation(scope, replay);
        booking.lock(scope.store());
        var table = lockTable(scope, tableId);
        MvpAuthority.expected(table, input.expectedVersion());
        var start = input.startsAt();
        var end = input.endsAt();
        var now = clock().toInstant();
        if (start == null || end == null || start.isBefore(now) || start.isAfter(now.plusSeconds(30L * 86400))
            || end.isBefore(start.plusSeconds(1800)) || end.isAfter(start.plusSeconds(14400))) {
            throw MvpProblem.invalid();
        }
        validateSeats(table, input.partySize());
        if (overlap(scope, tableId, Timestamp.from(start), Timestamp.from(end), null, null)
            || (start.isBefore(now.plusSeconds(1800)) && active(tableId))) {
            throw conflict("TABLE_UNAVAILABLE");
        }
        UUID id = UUID.randomUUID();
        authority.db.update("""
            INSERT INTO table_service_reservations(id,store_id,table_id,party_size,starts_at,ends_at,note,created_by,state)
            VALUES (?,?,?,?,?,?,?,?,'CONFIRMED')
            """, id, scope.store(), tableId, input.partySize(), Timestamp.from(start), Timestamp.from(end),
            TableBookingService.note(input.note(),240), scope.actor());
        record(scope,key,"TABLE_RESERVE",payload,id,"TABLE_RESERVATION","Xác nhận đặt trước tại cửa hàng");
        return reservation(scope,id);
    }

    Map<String, Object> changeReservation(Authentication auth, UUID id, String key, boolean noShow, ReservationAction input) {
        var scope = operator(auth, "can_accept|can_manage_queue");
        String action = noShow ? "TABLE_RESERVATION_NO_SHOW" : "TABLE_RESERVATION_CANCEL";
        UUID replay = authority.replay(scope,key,action,Map.of("id",id,"input",input));
        if (replay != null) return reservation(scope,replay);
        booking.lock(scope.store());
        var row = authority.one("SELECT * FROM table_service_reservations WHERE store_id=? AND id=? FOR UPDATE",scope.store(),id);
        MvpAuthority.expected(row,input.expectedVersion());
        if (!"CONFIRMED".equals(row.get("state")) || noShow && clock().toInstant().isBefore(((Timestamp) row.get("starts_at")).toInstant().plusSeconds(900))) {
            throw conflict("TABLE_BOOKING_STATE");
        }
        String reason = MvpAuthority.text(input.reason(),240);
        authority.db.update("UPDATE table_service_reservations SET state=?,version=version+1 WHERE id=?",noShow?"NO_SHOW":"CANCELLED",id);
        record(scope,key,action,Map.of("id",id,"input",input),id,"TABLE_RESERVATION",reason);
        return reservation(scope,id);
    }

    Map<String, Object> open(Authentication auth, UUID tableId, String key, Open input) {
        var scope = operator(auth, "can_accept|can_manage_queue");
        var payload = Map.of("table",tableId,"input",input);
        UUID replay = authority.replay(scope,key,"TABLE_OPEN",payload);
        if (replay != null) return detail(scope,replay);
        booking.lock(scope.store());
        var table = lockTable(scope,tableId);
        MvpAuthority.expected(table,input.expectedVersion());
        if (input.legacyBookingId()!=null && input.reservationId()!=null) throw MvpProblem.invalid();
        Timestamp now=clock();
        UUID reservation = input.reservationId();
        UUID legacy = input.legacyBookingId();
        int people = input.guestCount();
        if (reservation!=null || legacy!=null) {
            String source = reservation!=null ? "table_service_reservations" : "table_bookings";
            var r=authority.one("SELECT * FROM "+source+" WHERE store_id=? AND table_id=? AND id=? FOR UPDATE",
                scope.store(),tableId,reservation!=null?reservation:legacy);
            MvpAuthority.expected(r,input.reservationVersion());
            boolean validState = "CONFIRMED".equals(r.get("state")) || legacy!=null && "CHECKED_IN".equals(r.get("state"));
            if (!validState || now.toInstant().isBefore(((Timestamp)r.get("starts_at")).toInstant().minusSeconds(900))
                || !now.before((Timestamp)r.get("ends_at"))) throw conflict("TABLE_BOOKING_STATE");
            people=((Number)r.get("party_size")).intValue();
            if ("CONFIRMED".equals(r.get("state"))) {
                authority.db.update("UPDATE "+source+" SET state='CHECKED_IN',version=version+1 WHERE id=?",r.get("id"));
            }
        }
        validateSeats(table,people);
        // Use a 30-minute seating window for walk-ins. An active session is never closed by the clock.
        Timestamp windowEnd=Timestamp.from(now.toInstant().plusSeconds(reservation==null&&legacy==null?1800:1));
        if (active(tableId) || overlap(scope,tableId,now,windowEnd,reservation,legacy)) throw conflict("TABLE_UNAVAILABLE");
        UUID id=UUID.randomUUID();
        authority.db.update("""
            INSERT INTO table_service_sessions(id,store_id,table_id,guest_count,note,opened_by,reservation_id,legacy_booking_id)
            VALUES (?,?,?,?,?,?,?,?)
            """,id,scope.store(),tableId,people,TableBookingService.note(input.note(),240),scope.actor(),reservation,legacy);
        record(scope,key,"TABLE_OPEN",payload,id,"TABLE_SESSION","Mở phiên phục vụ tại bàn");
        return detail(scope,id);
    }

    Map<String, Object> saveDraft(Authentication auth, UUID id, String key, Draft input) {
        var scope = pos.pos(auth);
        var payload = Map.of("id",id,"input",input);
        if (authority.replay(scope,key,"TABLE_DRAFT",payload)!=null) return detail(scope,id);
        var session = lockSession(scope,id,input.expectedVersion());
        requireState(session,"OPEN");
        if(input.lines()==null) throw MvpProblem.invalid();
        var quote = input.lines().isEmpty() ? null : pos.quote(scope,input.lines(),id);
        authority.db.update("UPDATE table_service_sessions SET draft_quote_id=?,draft_note=?,version=version+1 WHERE id=?",
            quote==null?null:quote.get("id"),TableBookingService.note(input.note(),240),id);
        record(scope,key,"TABLE_DRAFT",payload,id,"TABLE_SESSION",quote==null?"Xóa món nháp":"Lưu giá máy chủ cho món nháp");
        return detail(scope,id);
    }

    Map<String,String> cashQuote(Authentication auth, UUID id, UUID billId, String version,
                                String mode, String value, String tender) {
        var scope = operator(auth, "can_cash");
        booking.lock(scope.store());
        requireState(lockSession(scope,id,version),"PAYMENT_PENDING");
        var bill = activeBill(id,billId);
        var breakdown = CashDiscount.quote(((Number)bill.get("total_vnd")).longValue(),mode,value);
        return CashDiscount.preview(breakdown,tender);
    }

    Map<String, Object> command(Authentication auth, UUID id, String key, String action, Command input) {
        var scope = switch (action) {
            case "send" -> pos.pos(auth);
            case "collect" -> operator(auth, "can_cash");
            case "release" -> operator(auth, "can_handover|can_cash");
            default -> operator(auth, "can_accept|can_manage_queue|can_cash");
        };
        if(input==null || !"collect".equals(action)&&(input.discountMode()!=null||input.discountValue()!=null))throw MvpProblem.invalid();
        String operation = "TABLE_SESSION_"+action;
        var payload = Map.of("id",id,"input", input.discountMode()==null && input.discountValue()==null
            ? new LegacyCommand(input.expectedVersion(),input.billId(),input.receivedAmountVnd(),input.confirmedReceived(),input.reason())
            : input);
        if (authority.replay(scope,key,operation,payload)!=null) return detail(scope,id);
        // Settings lock is taken by all normal work/cancel commands before touching orders.
        // The additional booking lock serializes seating with legacy booking and table configuration.
        booking.lock(scope.store());
        var session = lockSession(scope,id,input.expectedVersion());
        UUID draft = (UUID) session.get("draft_quote_id");
        String reason = switch (action) {
            case "send" -> {
                requireState(session,"OPEN");
                if (draft==null) throw conflict("TABLE_DRAFT_REQUIRED");
                var table = lockTable(scope,(UUID)session.get("table_id"));
                pos.createTableBatch(auth,scope,key,draft,id,(String)table.get("label"),(String)session.get("draft_note"));
                authority.db.update("UPDATE table_service_sessions SET draft_quote_id=NULL,draft_note='',version=version+1 WHERE id=?",id);
                yield "Gửi đợt món đã xác nhận giá";
            }
            case "bill" -> {
                requireState(session,"OPEN");
                if (draft!=null || unsettled(id) || !exists("SELECT EXISTS(SELECT 1 FROM mvp_orders WHERE table_session_id=? AND state='COMPLETED')",id)) {
                    throw conflict("TABLE_WORK_UNSETTLED");
                }
                authority.db.update("INSERT INTO table_service_bills(id,session_id,total_vnd) VALUES (?,?,?)",UUID.randomUUID(),id,total(id));
                updateState(id,"PAYMENT_PENDING");
                yield "Chốt hóa đơn toàn bàn";
            }
            case "reopen" -> {
                requireState(session,"PAYMENT_PENDING");
                activeBill(id,input.billId());
                String why = MvpAuthority.text(input.reason(),240);
                authority.db.update("UPDATE table_service_bills SET voided_at=clock_timestamp() WHERE id=?",input.billId());
                updateState(id,"OPEN");
                yield why;
            }
            case "collect" -> {
                requireState(session,"PAYMENT_PENDING");
                var bill = activeBill(id,input.billId());
                if (!Boolean.TRUE.equals(scope.settings().get("cash_enabled"))) throw new MvpProblem(503,"MVP_CASH_NOT_CONFIGURED");
                var breakdown = CashDiscount.quote(((Number)bill.get("total_vnd")).longValue(),input.discountMode(),input.discountValue());
                if (!Boolean.TRUE.equals(input.confirmedReceived()) || input.receivedAmountVnd()==null
                    || Money.parse(input.receivedAmountVnd())!=breakdown.net()) {
                    throw new MvpProblem(422,"MVP_CASH_AMOUNT_MISMATCH");
                }
                Timestamp paidAt=clock();
                boolean discounted = breakdown.discount()>0;
                authority.db.update("""
                    UPDATE table_service_bills SET paid_at=?,discount_vnd=?,discount_mode=?,discount_value=?,discount_actor_id=? WHERE id=?
                    """,paidAt,breakdown.discount(),discounted?input.discountMode():null,
                    discounted?new java.math.BigDecimal(input.discountValue()):null,discounted?scope.actor():null,input.billId());
                updateState(id,"PAID");
                authority.db.update("UPDATE mvp_orders SET paid_at=?,version=version+1 WHERE table_session_id=? AND state='COMPLETED'",paidAt,id);
                authority.db.update("""
                    INSERT INTO mvp_cash_receipts(id,table_bill_id,cashier_id,amount_vnd,currency,kind,received_at)
                    VALUES (?,?,?,?,'VND','CASH',?)
                    """,UUID.randomUUID(),input.billId(),scope.actor(),breakdown.net(),paidAt);
                yield "Thu tiền mặt toàn bàn"+(discounted?" · Giảm "+breakdown.discount()+" VND":"");
            }
            case "release" -> {
                requireState(session,"PAID");
                close(session,id,"CLOSED");
                yield "Trả bàn đã thanh toán";
            }
            case "cancel" -> {
                requireState(session,"OPEN");
                if (draft!=null || exists("SELECT EXISTS(SELECT 1 FROM mvp_orders WHERE table_session_id=? AND state NOT IN ('CANCELLED','EXPIRED'))",id)) {
                    throw conflict("TABLE_WORK_UNSETTLED");
                }
                String why=MvpAuthority.text(input.reason(),240);
                close(session,id,"CANCELLED");
                yield why;
            }
            default -> throw MvpProblem.invalid();
        };
        record(scope,key,operation,payload,id,"TABLE_SESSION",reason);
        return detail(scope,id);
    }

    private void close(Map<String,Object> session, UUID id, String state) {
        authority.db.update("UPDATE table_service_sessions SET state=?,closed_at=clock_timestamp(),version=version+1 WHERE id=?",state,id);
        if(session.get("reservation_id")!=null) {
            authority.db.update("UPDATE table_service_reservations SET state='COMPLETED',version=version+1 WHERE id=?",session.get("reservation_id"));
        }
        if(session.get("legacy_booking_id")!=null) {
            authority.db.update("UPDATE table_bookings SET state='COMPLETED',version=version+1 WHERE id=?",session.get("legacy_booking_id"));
        }
    }

    private Map<String,Object> reservation(MvpAuthority.Access scope,UUID id) {
        return MvpAuthority.view(authority.one("SELECT * FROM table_service_reservations WHERE store_id=? AND id=?",scope.store(),id));
    }

    private Map<String,Object> lockTable(MvpAuthority.Access scope, UUID id) {
        return authority.one("SELECT * FROM cafe_tables WHERE store_id=? AND id=? FOR UPDATE",scope.store(),id);
    }

    private Map<String,Object> lockSession(MvpAuthority.Access scope, UUID id, String version) {
        var session = authority.one("SELECT * FROM table_service_sessions WHERE store_id=? AND id=? FOR UPDATE",scope.store(),id);
        MvpAuthority.expected(session,version);
        return session;
    }

    private Map<String,Object> activeBill(UUID session, UUID bill) {
        if (bill==null) throw MvpProblem.invalid();
        return authority.one("SELECT * FROM table_service_bills WHERE session_id=? AND id=? AND paid_at IS NULL AND voided_at IS NULL FOR UPDATE",session,bill);
    }

    private void updateState(UUID id,String state) {
        authority.db.update("UPDATE table_service_sessions SET state=?,version=version+1 WHERE id=?",state,id);
    }

    private void validateSeats(Map<String,Object> table,int people) {
        if(people<1 || people>((Number)table.get("seats")).intValue()) throw MvpProblem.invalid();
        if(!Boolean.TRUE.equals(table.get("active"))) throw conflict("TABLE_UNAVAILABLE");
    }

    private boolean active(UUID tableId) {
        return exists("SELECT EXISTS(SELECT 1 FROM table_service_sessions WHERE table_id=? AND closed_at IS NULL)",tableId);
    }

    private boolean overlap(MvpAuthority.Access scope,UUID table,Timestamp start,Timestamp end,UUID reservation,UUID legacy) {
        return exists("""
            SELECT EXISTS(SELECT 1 FROM table_service_reservations
                WHERE store_id=? AND table_id=? AND id IS DISTINCT FROM ? AND state IN ('CONFIRMED','CHECKED_IN')
                AND starts_at<? AND ends_at>?)
             OR EXISTS(SELECT 1 FROM table_bookings
                WHERE store_id=? AND table_id=? AND id IS DISTINCT FROM ?
                AND (state IN ('CONFIRMED','CHECKED_IN') OR (state='PENDING' AND hold_until>now()))
                AND starts_at<? AND ends_at>?)
            """,scope.store(),table,reservation,end,start,scope.store(),table,legacy,end,start);
    }

    private long total(UUID id) {
        return authority.db.queryForObject("""
            SELECT coalesce(sum(total_vnd),0)::bigint FROM mvp_orders
            WHERE table_session_id=? AND state NOT IN ('CANCELLED','EXPIRED')
            """,Long.class,id);
    }

    private boolean unsettled(UUID id) {
        return exists("SELECT EXISTS(SELECT 1 FROM mvp_orders WHERE table_session_id=? AND state NOT IN ('COMPLETED','CANCELLED','EXPIRED'))",id);
    }

    private boolean exists(String sql,Object... args) {
        return Boolean.TRUE.equals(authority.db.queryForObject(sql,Boolean.class,args));
    }

    private Timestamp clock() {
        return authority.db.queryForObject("SELECT clock_timestamp()",Timestamp.class);
    }

    private void record(MvpAuthority.Access scope,String key,String op,Object payload,UUID id,String type,String reason) {
        authority.receipt(scope,key,op,payload,id);
        authority.audit.record(scope.actor(),op,type,id,reason);
    }

    private static void requireState(Map<String,Object> session,String state) {
        if (!state.equals(session.get("state"))) throw conflict("TABLE_SESSION_STATE");
    }

    private static MvpProblem conflict(String code) {
        return new MvpProblem(409,code);
    }
}
