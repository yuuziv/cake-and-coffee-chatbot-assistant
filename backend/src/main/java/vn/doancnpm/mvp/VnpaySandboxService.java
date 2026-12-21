package vn.doancnpm.mvp;

import java.net.URI;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.doancnpm.common.audit.BusinessAudit;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.payment.vnpay.VnpayCodec;

@Service
public class VnpaySandboxService {
    public static final String METHOD = "VNPAY_SANDBOX";
    private final MvpAuthority authority;
    private final VnpayCodec codec;
    private final URI returnUrl;
    private final String marker;
    private final String merchant;
    private final TransactionTemplate transactions;
    private final VnpayQueryClient queryClient;
    private final VnpayQrClient qrClient;

    VnpaySandboxService(MvpAuthority authority, PlatformTransactionManager manager, VnpayQueryClient queryClient, VnpayQrClient qrClient,
            @Value("${vnpay.sandbox.enabled:false}") boolean enabled,
            @Value("${vnpay.sandbox.merchant:}") String merchant,
            @Value("${vnpay.sandbox.hash-secret:}") String secret,
            @Value("${vnpay.sandbox.return-url:}") String returnUrl,
            @Value("${vnpay.sandbox.demo-marker:}") String marker) {
        this.authority = authority;
        this.transactions = new TransactionTemplate(manager);
        this.queryClient = queryClient;
        this.qrClient = qrClient;
        this.marker = marker;
        this.merchant = merchant;
        if (enabled && !marker.matches("DOANCNPM_FULL_DEMO_V1:[a-f0-9]{32}"))
            throw new IllegalArgumentException("VNPay Sandbox requires a Full Demo marker");
        this.codec = enabled ? new VnpayCodec(merchant, secret) : null;
        if (enabled && returnUrl.isBlank()) throw new IllegalArgumentException("VNPay Sandbox requires a return URL");
        this.returnUrl = enabled ? URI.create(returnUrl) : null;
    }

    public boolean available() {
        return codec != null && Boolean.TRUE.equals(authority.db.queryForObject("""
                SELECT shobj_description(d.oid,'pg_database')=? AND shobj_description(r.oid,'pg_authid')=?
                   AND r.rolname=current_user AND NOT(r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolbypassrls OR r.rolreplication)
                   AND to_regclass('full_demo.seed_state') IS NOT NULL
                   AND to_regclass('public.mvp_vnpay_evidence') IS NOT NULL
                FROM pg_database d JOIN pg_roles r ON r.oid=d.datdba WHERE d.datname=current_database()
                """, Boolean.class, marker, marker));
    }

    private void requireAvailable() {
        if (!available()) throw new MvpProblem(503, "VNPAY_SANDBOX_UNAVAILABLE");
    }

    /** POS QR is an explicit Full Demo extension; V46/V47 cannot issue it. */
    boolean posEnabled() {
        return available() && Boolean.TRUE.equals(authority.db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM pg_constraint WHERE conrelid='order_requests'::regclass AND conname IN ('order_requests_payment_method_v48','order_requests_payment_method_v51'))",
                Boolean.class));
    }

    private MvpAuthority.Access posAccess(Authentication auth) {
        var scope = authority.access(auth, java.util.Set.of(), "can_accept", "ORDER_CONFIRM");
        authority.identity.requireNormalPermission(auth, "ORDER_STORE_READ");
        if (authority.business.owner(scope.actor(), scope.store()))
            throw new org.springframework.security.access.AccessDeniedException("Owner supervision only");
        return scope;
    }

    @Transactional
    public boolean posAvailable(Authentication auth) {
        var scope = posAccess(auth);
        return Boolean.TRUE.equals(scope.member().get("can_cash")) && posEnabled();
    }

    private Map<String,Object> lockPosOrder(Authentication auth, UUID orderId) {
        var scope = posAccess(auth);
        if (!Boolean.TRUE.equals(scope.member().get("can_cash")))
            throw new org.springframework.security.access.AccessDeniedException("Current cash-handling capability required");
        if (!posEnabled()) throw new MvpProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
        var order = authority.one("""
                SELECT o.*,o.expires_at>clock_timestamp() AS unexpired FROM mvp_orders o
                JOIN order_requests r ON r.id=o.request_id
                WHERE o.id=? AND o.store_id=? AND o.customer_id IS NULL
                  AND r.intake_source='WALK_IN' AND o.fulfillment='PICKUP'
                  AND o.intended_payment_method='VNPAY_SANDBOX' FOR UPDATE OF o
                """, orderId, scope.store());
        return order;
    }

    @Transactional
    public Map<String,String> issuePos(Authentication auth, UUID orderId, String ip) {
        return issueLocked(orderId, lockPosOrder(auth,orderId), ip, returnUrl.resolve("/backoffice/orders?id=" + orderId), false);
    }

    private Map<String,Object> lockCustomerOrder(Authentication auth, UUID orderId) {
        requireAvailable();
        authority.identity.lock(auth, java.util.Set.of());
        authority.identity.requireNormalPermission(auth, "ORDER_OWN_READ");
        UUID actor = authority.identity.actor(auth);
        authority.one("SELECT id FROM mvp_orders WHERE id=? AND customer_id=?",orderId,actor);
        lockStore(orderId);
        var order = authority.one("""
                SELECT *,expires_at>clock_timestamp() AS unexpired FROM mvp_orders
                WHERE id=? AND customer_id=? AND intended_payment_method='VNPAY_SANDBOX' FOR UPDATE
                """, orderId, actor);
        return order;
    }

    @Transactional
    public Map<String,String> issue(Authentication auth, UUID orderId, String ip) {
        var order=lockCustomerOrder(auth,orderId);
        return issueLocked(orderId, order, ip, returnUrl.resolve("/orders/" + order.get("request_id")), false);
    }

    private boolean qrSchemaAvailable() {
        return Boolean.TRUE.equals(authority.db.queryForObject(
                "SELECT to_regclass('public.mvp_vnpay_hosted_qr') IS NOT NULL",Boolean.class));
    }

    private void waiting(Map<String,Object> order) {
        if (!"WAITING_PAYMENT".equals(order.get("state")) || !Boolean.TRUE.equals(order.get("unexpired")))
            throw new MvpProblem(409,"MVP_ORDER_STATE");
    }

    private record QrPlan(URI url, String content, Instant expires) {}

    // A transaction commits the unique attempt/QR claim before touching the provider.
    // An uncertain provider result is not re-issued or silently switched to PAY.
    public Map<String,String> issueQr(Authentication auth, UUID orderId, String ip, boolean pos) {
        requireAvailable();
        if (!qrSchemaAvailable()) throw new MvpProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
        var plan = transactions.execute(status -> {
            var order = pos ? lockPosOrder(auth,orderId) : lockCustomerOrder(auth,orderId);
            waiting(order);
            var attempts = authority.db.queryForList("SELECT * FROM mvp_vnpay_attempts WHERE order_id=?",orderId);
            if (!attempts.isEmpty()) {
                var attempt=attempts.getFirst();
                if (!merchant.equals(attempt.get("merchant"))) throw new MvpProblem(409,"VNPAY_QR_MODE_CONFLICT");
                var qr=authority.db.queryForList("SELECT qr_content FROM mvp_vnpay_hosted_qr WHERE order_id=?",orderId);
                if (qr.isEmpty()) throw new MvpProblem(409,"VNPAY_QR_MODE_CONFLICT");
                if (!instant(attempt,"expires_at").isAfter(authority.db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant()))
                    throw new MvpProblem(409,"VNPAY_QR_EXPIRED");
                String content=(String)qr.getFirst().get("qr_content");
                if (content==null) throw new MvpProblem(409,"VNPAY_QR_PENDING");
                return new QrPlan(null,content,instant(attempt,"expires_at"));
            }
            authority.db.update("""
                INSERT INTO mvp_vnpay_attempts(order_id,reference,merchant,created_at,expires_at)
                VALUES (?,?,?,clock_timestamp(),least(?,clock_timestamp()+interval '15 minutes'))
                """,orderId,UUID.randomUUID().toString().replace("-",""),merchant,order.get("expires_at"));
            authority.db.update("INSERT INTO mvp_vnpay_hosted_qr(order_id) VALUES (?)",orderId);
            var attempt=authority.one("SELECT * FROM mvp_vnpay_attempts WHERE order_id=?",orderId);
            var callback=pos ? returnUrl.resolve("/backoffice/orders?id="+orderId) : returnUrl.resolve("/orders/"+order.get("request_id"));
            try {
                URI url=codec.qrRequest((String)attempt.get("reference"),number(order,"total_vnd"),
                        instant(attempt,"created_at"),instant(attempt,"expires_at"),ip,callback);
                return new QrPlan(url,null,instant(attempt,"expires_at"));
            } catch (IllegalArgumentException invalid) {
                throw new MvpProblem(422,"VNPAY_SANDBOX_INVALID_PAYMENT");
            }
        });
        String content=plan.content();
        if (content==null) {
            content=qrClient.fetch(plan.url());
            final String received=content;
            // Recheck current authority and order/expiry after the network call.
            transactions.executeWithoutResult(status -> {
                waiting(pos ? lockPosOrder(auth,orderId) : lockCustomerOrder(auth,orderId));
                if (!plan.expires().isAfter(authority.db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant()))
                    throw new MvpProblem(409,"VNPAY_QR_EXPIRED");
                if (authority.db.update("UPDATE mvp_vnpay_hosted_qr SET qr_content=? WHERE order_id=? AND qr_content IS NULL",received,orderId)!=1)
                    throw new MvpProblem(409,"VNPAY_QR_PENDING");
            });
        }
        return Map.of("qrPng", VnpayQrClient.png(content), "expiresAt",plan.expires().toString());
    }

    private Map<String,String> issueLocked(UUID orderId, Map<String,Object> order, String ip, URI callback, boolean qrOnly) {
        if (qrSchemaAvailable() && Boolean.TRUE.equals(authority.db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM mvp_vnpay_hosted_qr WHERE order_id=?)",Boolean.class,orderId)))
            throw new MvpProblem(409,"VNPAY_QR_MODE_CONFLICT");
        if (!"WAITING_PAYMENT".equals(order.get("state")) || !Boolean.TRUE.equals(order.get("unexpired")))
            throw new MvpProblem(409, "MVP_ORDER_STATE");
        authority.db.update("""
                INSERT INTO mvp_vnpay_attempts(order_id,reference,merchant,created_at,expires_at)
                VALUES (?,?,?,clock_timestamp(),?) ON CONFLICT (order_id) DO NOTHING
                """, orderId, UUID.randomUUID().toString().replace("-", ""), merchant, order.get("expires_at"));
        var attempt = authority.one("SELECT * FROM mvp_vnpay_attempts WHERE order_id=? AND merchant=?", orderId, merchant);
        try {
            return Map.of("url", codec.paymentUrl((String) attempt.get("reference"), number(order,"total_vnd"),
                    instant(attempt,"created_at"), instant(attempt,"expires_at"), ip,
                    callback, qrOnly).toASCIIString());
        } catch (IllegalArgumentException invalid) {
            throw new MvpProblem(422, "VNPAY_SANDBOX_INVALID_PAYMENT");
        }
    }

    @Transactional
    public String ipn(Map<String, List<String>> input) {
        requireAvailable();
        return apply(codec.verifyIpn(input));
    }

    @Transactional
    public List<Map<String,Object>> ownerEvidence(Authentication auth) {
        requireAvailable();
        UUID store = authority.owner(auth).store();
        return authority.db.queryForList("""
                SELECT a.order_id AS "orderId",a.reference,e.provider_no AS "providerTransaction",
                       coalesce(e.amount_minor::text,(o.total_vnd::numeric*100)::text) AS "amountMinor",
                       coalesce(e.disposition,'PENDING') AS disposition,
                       e.transaction_status AS "transactionStatus",coalesce(e.received_at,a.created_at) AS "receivedAt"
                FROM mvp_vnpay_attempts a JOIN mvp_orders o ON o.id=a.order_id
                LEFT JOIN mvp_vnpay_evidence e ON e.order_id=o.id
                WHERE o.store_id=? ORDER BY coalesce(e.received_at,a.created_at) DESC,e.id LIMIT 200
                """, store).stream().map(MvpAuthority::view).toList();
    }

    public Map<String,String> reconcile(Authentication auth, UUID orderId, String serverIp) {
        requireAvailable();
        var attempt = transactions.execute(status -> {
            UUID store = authority.owner(auth).store();
            var row = authority.one("""
                    SELECT a.* FROM mvp_vnpay_attempts a JOIN mvp_orders o ON o.id=a.order_id
                    WHERE a.order_id=? AND o.store_id=? AND a.merchant=?
                    """, orderId, store, merchant);
            if (authority.db.update("""
                    INSERT INTO mvp_vnpay_query_limits(order_id,queried_at) VALUES (?,clock_timestamp())
                    ON CONFLICT (order_id) DO UPDATE SET queried_at=EXCLUDED.queried_at
                    WHERE mvp_vnpay_query_limits.queried_at<clock_timestamp()-interval '30 seconds'
                    """,orderId)!=1) throw new MvpProblem(429,"VNPAY_QUERY_RATE_LIMITED");
            return row;
        });
        String reference = (String) attempt.get("reference");
        var query = codec.queryRequest(UUID.randomUUID().toString().replace("-", ""),reference,
                instant(attempt,"created_at"),Instant.now(),serverIp);
        VnpayCodec.Evidence evidence;
        try {
            evidence = codec.verifyQueryResponse(queryClient.fetch(query),reference);
        } catch (VnpayCodec.InvalidEvidence invalid) {
            throw new MvpProblem(502,"VNPAY_QUERY_UNAVAILABLE");
        }
        return transactions.execute(status -> {
            UUID store = authority.owner(auth).store();
            authority.one("SELECT id FROM mvp_orders WHERE id=? AND store_id=?",orderId,store);
            return Map.of("code",apply(evidence));
        });
    }

    String apply(VnpayCodec.Evidence evidence) {
        var attempts = authority.db.queryForList("SELECT order_id,expires_at FROM mvp_vnpay_attempts WHERE reference=? AND merchant=?",
                evidence.reference(), merchant);
        if (attempts.isEmpty()) return "01";
        UUID orderId = (UUID) attempts.getFirst().get("order_id");
        lockStore(orderId);
        var order = authority.one("""
                SELECT * FROM mvp_orders WHERE id=? FOR UPDATE
                """, orderId);
        var db = authority.db;
        var prior = db.queryForList("""
                SELECT disposition FROM mvp_vnpay_evidence
                WHERE order_id=? AND provider_no=? AND amount_minor=? AND response_code=? AND transaction_status=?
                """, orderId,evidence.providerTransaction(),evidence.amountMinor(),evidence.responseCode(),evidence.transactionStatus());
        boolean sameAmount = number(order,"total_vnd") == evidence.amountMinor() / 100 && evidence.amountMinor() % 100 == 0;
        if (!prior.isEmpty()) return sameAmount ? "02" : "04";
        if (evidence.successful())
            db.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", "vnpay:"+merchant+":"+evidence.providerTransaction());
        boolean transactionUsed = evidence.successful() && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM mvp_vnpay_evidence WHERE merchant=? AND provider_no=? AND (disposition='APPLIED' OR
                       (response_code='00' AND transaction_status='00' AND (order_id<>? OR amount_minor<>?))))
                """,Boolean.class,merchant,evidence.providerTransaction(),orderId,evidence.amountMinor()));
        Timestamp now = db.queryForObject("SELECT clock_timestamp()",Timestamp.class);
        boolean apply = evidence.successful() && sameAmount && !transactionUsed
                && "WAITING_PAYMENT".equals(order.get("state")) && now.toInstant().isBefore(instant(order,"expires_at"))
                && now.toInstant().isBefore(instant(attempts.getFirst(),"expires_at"));
        String disposition = apply ? "APPLIED" : evidence.successful() || !sameAmount ? "RECONCILIATION" : "DECLINED";
        db.update("""
                INSERT INTO mvp_vnpay_evidence(id,order_id,merchant,provider_no,amount_minor,response_code,transaction_status,disposition,received_at)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,UUID.randomUUID(),orderId,merchant,evidence.providerTransaction(),evidence.amountMinor(),evidence.responseCode(),evidence.transactionStatus(),disposition,now);
        authority.audit.record(new BusinessAudit.Actor("SYSTEM"),"MVP_VNPAY_SANDBOX_EVIDENCE",
                "MVP_ORDER",orderId,disposition);
        if (apply) {
            db.update("UPDATE mvp_orders SET state='READY_TO_PREPARE',paid_at=?,version=version+1 WHERE id=?",now,orderId);
            db.update("INSERT INTO mvp_order_events(id,order_id,state,actor_ref,note) VALUES (?,?,'READY_TO_PREPARE','SYSTEM',?)",
                    UUID.randomUUID(),orderId,"Đã xác nhận thanh toán VNPay Sandbox");
        }
        return sameAmount ? "00" : "04";
    }

    private void lockStore(UUID orderId) {
        authority.one("""
                SELECT s.store_id FROM mvp_store_settings s JOIN mvp_orders o USING(store_id) WHERE o.id=? FOR UPDATE OF s
                """, orderId);
    }

    private static long number(Map<String,Object> row,String field) {
        return ((Number) row.get(field)).longValue();
    }

    private static Instant instant(Map<String,Object> row,String field) {
        return ((Timestamp) row.get(field)).toInstant();
    }
}
