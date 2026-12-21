package vn.doancnpm.settlement;

import static vn.doancnpm.checkout.infrastructure.CheckoutStore.*;
import static vn.doancnpm.payment.domain.PaymentModel.*;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.infrastructure.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.payment.application.PaymentPolicy;
import vn.doancnpm.payment.domain.*;
import vn.doancnpm.payment.infrastructure.PaymentStore;
import vn.doancnpm.resources.application.ResourceProjection;
import vn.doancnpm.resources.domain.ResourceCommand.ReadRequest;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/** Internal, synthetic-only. Explicit v1 command; never a side effect of REPORTED_CREDIT intake. */
@Service
public class SettlementCore {
    public record Result(
            UUID orderId,
            UUID inboxId,
            String outcome,
            String reason,
            UUID caseId,
            UUID effectId) {}

    private record Prepared(Set<UUID> links, UUID order, UUID owner) {}

    private final JdbcTemplate jdbc;
    private final vn.doancnpm.common.compatibility.SchemaCompatibility compatibility;
    private final SettlementPolicy policy;
    private final PaymentPolicy paymentPolicy;
    private final CheckoutPolicy checkoutPolicy;
    private final PaymentStore payments;
    private final CheckoutStore checkout;
    private final CheckoutLocks locks;
    private final IdentityWriteFence identity;
    private final CheckoutOccupancy occupancy;
    private final ResourceProjection resources;
    private final BusinessAudit audit;
    private final TransactionTemplate read, write;

    public SettlementCore(
            JdbcTemplate jdbc,
            vn.doancnpm.common.compatibility.SchemaCompatibility compatibility,
            SettlementPolicy policy,
            PaymentPolicy paymentPolicy,
            CheckoutPolicy checkoutPolicy,
            PaymentStore payments,
            CheckoutStore checkout,
            CheckoutLocks locks,
            IdentityWriteFence identity,
            CheckoutOccupancy occupancy,
            ResourceProjection resources,
            BusinessAudit audit,
            PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.compatibility = compatibility;
        this.policy = policy;
        this.paymentPolicy = paymentPolicy;
        this.checkoutPolicy = checkoutPolicy;
        this.payments = payments;
        this.checkout = checkout;
        this.locks = locks;
        this.identity = identity;
        this.occupancy = occupancy;
        this.resources = resources;
        this.audit = audit;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setTimeout(15);
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        write.setTimeout(15);
    }

    public boolean operationallyActivated() {
        return false;
    }

    private void outermost() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Settlement requires outermost transaction");
    }

    private static String state(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause())
            if (t instanceof java.sql.SQLException x) return x.getSQLState();
        return "";
    }

    private <T> T run(Supplier<T> action) {
        try {
            return action.get();
        } catch (PaymentProblem e) {
            throw e;
        } catch (AccessDeniedException e) {
            throw new PaymentProblem(FORBIDDEN);
        } catch (vn.doancnpm.checkout.domain.CheckoutProblem e) {
            throw new PaymentProblem(
                    e.code().name().equals("IDEMPOTENCY_CONFLICT")
                            ? IDEMPOTENCY_CONFLICT
                            : REVISION_CONFLICT);
        } catch (vn.doancnpm.resources.domain.ResourceProblem e) {
            throw new PaymentProblem(REVISION_CONFLICT);
        } catch (CheckoutLocks.CurrentnessChanged e) {
            throw new PaymentProblem(REVISION_CONFLICT);
        } catch (org.springframework.dao.DataAccessException | TransactionException e) {
            throw new PaymentProblem(
                    Set.of("23514", "23505", "23503").contains(state(e))
                            ? REVISION_CONFLICT
                            : RETRY_REQUIRED);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new PaymentProblem(INVALID_REQUEST);
        }
    }

    private <T> T retry(Supplier<T> action) {
        for (int n = 0; ; n++)
            try {
                return action.get();
            } catch (RuntimeException e) {
                if (n < 2 && Set.of("40P01", "40001").contains(state(e))) continue;
                throw e;
            }
    }

    private PaymentPolicy.Settings settings(SettlementPolicy.Settings se) {
        return settings(se, false);
    }

    private PaymentPolicy.Settings settings(SettlementPolicy.Settings se, boolean recovery) {
        var p = paymentPolicy.require();
        var c = checkoutPolicy.require();
        if (!p.scope().equals(se.paymentScope())
                || !p.checkoutScope().equals(c.scope())
                || !p.inventoryScope().equals(c.inventoryScope())
                || !p.resourceScope().equals(c.resourceScope()))
            throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
        payments.scope(p, false);
        payments.one(
                "SELECT * FROM settlement_scopes WHERE id=? AND checkout_scope=? AND"
                    + " fixture_ref=? AND isolation_contract='SYNTHETIC_NO_EXECUTION_V11'"
                    + " AND created_at<=clock_timestamp()"
                        + (recovery ? "" : " AND valid_until>clock_timestamp()"),
                se.paymentScope(),
                c.scope(),
                se.fixtureRef());
        // Only exact reviewed tuples are accepted. This legacy writer never starts work;
        // downstream demo work additionally requires its own V15 gate/enrollment/authority.
        // Historical S-E scope markers and no-work receipts are preserved.
        try {
            compatibility.verify(jdbc);
        } catch (IllegalStateException e) {
            throw new PaymentProblem(CONFIGURATION_UNAVAILABLE);
        }
        return p;
    }

    private UUID machine(SettlementPolicy.Settings s, PaymentPolicy.Settings p, boolean lock) {
        var row =
                payments.one(
                        "SELECT g.* FROM settlement_service_grants g JOIN checkout_service_grants c"
                            + " ON c.service_id=g.service_id AND c.scope_id=g.checkout_scope WHERE"
                            + " g.scope_id=? AND g.service_id=? AND g.created_at<=clock_timestamp()"
                            + " AND g.valid_until>clock_timestamp() AND g.revoked_at IS NULL AND"
                            + " c.created_at<=clock_timestamp() AND c.valid_until>clock_timestamp()"
                            + " AND c.revoked_at IS NULL"
                                + (lock ? " FOR SHARE OF g,c" : ""),
                        s.paymentScope(),
                        s.serviceId());
        if (!same(
                row.get("credential_mac").toString(),
                policy.mac("se:machine:apply:v1", s.serviceId().toString())))
            throw new PaymentProblem(FORBIDDEN);
        payments.machine(p, "MATCH", lock);
        return (UUID) row.get("id");
    }

    private UUID human(Authentication auth, SettlementPolicy.Settings s, boolean lock) {
        identity.requireCurrent(auth);
        UUID actor = identity.actor(auth);
        var row =
                payments.one(
                        "SELECT g.id FROM settlement_grants g JOIN users u ON u.id=g.subject_id"
                            + " WHERE g.scope_id=? AND g.subject_id=? AND"
                            + " g.capability='DISPOSE_UNSTARTED' AND"
                            + " g.issued_epoch=u.security_epoch AND g.created_at<=clock_timestamp()"
                            + " AND g.valid_until>clock_timestamp() AND g.revoked_at IS NULL"
                                + (lock ? " FOR SHARE OF g" : ""),
                        s.paymentScope(),
                        actor);
        return (UUID) row.get("id");
    }

    private void source(UUID inbox, PaymentPolicy.Settings p, boolean lock) {
        payments.one(
                "SELECT k.id FROM payment_inbox i JOIN payment_source_keys k ON"
                    + " k.id=i.source_key AND k.scope_id=i.scope_id JOIN settlement_sources"
                    + " s ON s.source_key=k.id AND s.scope_id=k.scope_id WHERE i.id=? AND"
                    + " i.scope_id=? AND k.created_at<=clock_timestamp() AND"
                    + " k.valid_until>clock_timestamp() AND k.revoked_at IS NULL"
                        + (lock ? " FOR SHARE OF k" : ""),
                inbox,
                p.scope());
    }

    private Prepared prepare(PaymentPolicy.Settings p, UUID inbox, UUID order) {
        if (order == null) {
            var i =
                    payments.one(
                            "SELECT payload FROM payment_inbox WHERE id=? AND scope_id=?",
                            inbox,
                            p.scope());
            String reference =
                    JSON.readTree(i.get("payload").toString()).get("reference").asString();
            var hints =
                    jdbc.queryForList(
                            "SELECT order_id,owner_id FROM payment_intents WHERE scope_id=? AND"
                                    + " transfer_reference=?",
                            p.scope(),
                            reference);
            if (hints.isEmpty()) return new Prepared(Set.of(), null, null);
            order = (UUID) hints.getFirst().get("order_id");
        }
        var o =
                payments.one(
                        "SELECT owner_id FROM checkout_orders WHERE id=? AND scope_id=?",
                        order,
                        p.checkoutScope());
        return new Prepared(locks.participants(p.resourceScope()), order, (UUID) o.get("owner_id"));
    }

    private Map<String, Object> lock(
            PaymentPolicy.Settings p, Prepared prepared, Authentication auth) {
        jdbc.execute("SET LOCAL lock_timeout='5s'");
        jdbc.execute("SET LOCAL statement_timeout='15s'");
        Map<String, Object> o = null;
        if (prepared.order() != null) {
            var subjects = new HashSet<>(prepared.links());
            subjects.add(prepared.owner());
            if (auth == null) locks.machineSubjects(subjects);
            else locks.users(auth, subjects);
            locks.guards(p.inventoryScope(), p.resourceScope(), prepared.links());
            o =
                    payments.one(
                            "SELECT * FROM checkout_orders WHERE id=? AND scope_id=? FOR UPDATE",
                            prepared.order(),
                            p.checkoutScope());
            if (!prepared.owner().equals(o.get("owner_id")))
                throw new PaymentProblem(REVISION_CONFLICT);
        }
        payments.scope(p, true);
        return o;
    }

    private Optional<Result> replay(
            PaymentPolicy.Settings p, String actor, String key, String body, String success) {
        var r = checkout.replay(p.checkoutScope(), actor, success, key, body, Result.class);
        return r.isPresent()
                ? r
                : checkout.replay(
                        p.checkoutScope(), actor, "SETTLEMENT_REVIEW", key, body, Result.class);
    }

    /**
     * Explicit new command domain; case-only processing receipts are never
     * reinterpreted/backfilled.
     */
    public Result apply(String key, UUID inbox) {
        outermost();
        PaymentModel.key(key);
        if (inbox == null) throw new PaymentProblem(INVALID_REQUEST);
        return run(
                () ->
                        retry(
                                () -> {
                                    var s = policy.require();
                                    var prepared =
                                            read.execute(
                                                    t -> {
                                                        var p = settings(s);
                                                        machine(s, p, false);
                                                        source(inbox, p, false);
                                                        return prepare(p, inbox, null);
                                                    });
                                    return write.execute(
                                            t -> {
                                                var p = settings(s);
                                                var o = lock(p, prepared, null);
                                                UUID authority = machine(s, p, true);
                                                source(inbox, p, true);
                                                if (!Objects.equals(
                                                        prepareHint(p, inbox), prepared.order()))
                                                    throw new PaymentProblem(REVISION_CONFLICT);
                                                String body = "se:apply:v1:" + inbox;
                                                var old =
                                                        replay(
                                                                p,
                                                                "SYSTEM",
                                                                key,
                                                                body,
                                                                "ORDER_SETTLED");
                                                if (old.isPresent()) return old.get();
                                                if (o != null) {
                                                    var previous =
                                                            jdbc.queryForList(
                                                                    "SELECT transaction_id FROM"
                                                                        + " settlement_applications"
                                                                        + " WHERE order_id=?",
                                                                    prepared.order());
                                                    var incoming =
                                                            payments.one(
                                                                    "SELECT transaction_id FROM"
                                                                        + " payment_inbox WHERE"
                                                                        + " id=? AND scope_id=?",
                                                                    inbox,
                                                                    p.scope());
                                                    if (!previous.isEmpty()
                                                            && previous.getFirst()
                                                                    .get("transaction_id")
                                                                    .equals(
                                                                            incoming.get(
                                                                                    "transaction_id")))
                                                        throw new PaymentProblem(
                                                                IDEMPOTENCY_CONFLICT);
                                                }
                                                payments.quota(p.scope());
                                                quota(p.scope());
                                                Instant at = payments.now();
                                                String reason = eligibility(p, inbox, o, at);
                                                UUID effect = UUID.randomUUID();
                                                boolean applied = reason == null;
                                                if (applied) {
                                                    jdbc.queryForObject(
                                                            "SELECT checkout_validate_order(?)",
                                                            Object.class,
                                                            prepared.order());
                                                    String physical = physical(prepared.order());
                                                    var i =
                                                            payments.one(
                                                                    "SELECT * FROM payment_inbox"
                                                                            + " WHERE id=?",
                                                                    inbox);
                                                    var intent =
                                                            payments.one(
                                                                    "SELECT * FROM payment_intents"
                                                                            + " WHERE order_id=?",
                                                                    prepared.order());
                                                    jdbc.update(
                                                            "INSERT INTO settlement_applications"
                                                                + " VALUES"
                                                                + " (?,?,?,?,?,?,?,?,?,?,?,?::jsonb)",
                                                            effect,
                                                            p.scope(),
                                                            p.checkoutScope(),
                                                            prepared.order(),
                                                            intent.get("id"),
                                                            i.get("transaction_id"),
                                                            inbox,
                                                            i.get("source_key"),
                                                            intent.get("amount_vnd"),
                                                            ts(at),
                                                            s.fixtureRef(),
                                                            physical);
                                                    jdbc.update(
                                                            "UPDATE inventory_balances b SET"
                                                                + " held=held-a.q,committed=committed+a.q,version=version+1"
                                                                + " FROM (SELECT"
                                                                + " lot_id,sum(quantity) q FROM"
                                                                + " checkout_stock_allocations"
                                                                + " WHERE order_id=? GROUP BY"
                                                                + " lot_id) a WHERE"
                                                                + " b.lot_id=a.lot_id AND"
                                                                + " b.scope_id=?",
                                                            prepared.order(),
                                                            p.inventoryScope());
                                                    jdbc.update(
                                                            "UPDATE checkout_orders SET"
                                                                + " state='PAID_PENDING_REVIEW',version=1"
                                                                + " WHERE id=?",
                                                            prepared.order());
                                                    jdbc.update(
                                                            "INSERT INTO checkout_order_events"
                                                                + " VALUES"
                                                                + " (?,?,1,'PAID_PENDING_REVIEW',?)",
                                                            prepared.order(),
                                                            p.checkoutScope(),
                                                            effect);
                                                    // Same exact booking contribution: no
                                                    // unnecessary publication/pointer churn.
                                                    reason = "SYNTHETIC_PAYMENT_APPLIED";
                                                }
                                                var result =
                                                        complete(
                                                                s,
                                                                p,
                                                                effect,
                                                                "SYSTEM",
                                                                authority,
                                                                prepared.order(),
                                                                inbox,
                                                                "APPLY_V1",
                                                                applied
                                                                        ? "APPLIED"
                                                                        : "REVIEW_REQUIRED",
                                                                reason,
                                                                at,
                                                                key,
                                                                body,
                                                                applied
                                                                        ? 1
                                                                        : o == null
                                                                                ? 0
                                                                                : ((Number)
                                                                                                o
                                                                                                        .get(
                                                                                                                "version"))
                                                                                        .longValue());
                                                machine(s, p, false);
                                                source(inbox, p, false);
                                                settings(s);
                                                if (applied
                                                        && !payments.now()
                                                                .isBefore(
                                                                        time(o.get("expires_at"))))
                                                    throw new PaymentProblem(NOT_PAYABLE);
                                                return result;
                                            });
                                }));
    }

    private UUID prepareHint(PaymentPolicy.Settings p, UUID inbox) {
        var i =
                payments.one(
                        "SELECT payload FROM payment_inbox WHERE id=? AND scope_id=?",
                        inbox,
                        p.scope());
        var rows =
                jdbc.queryForList(
                        "SELECT order_id FROM payment_intents WHERE scope_id=? AND"
                                + " transfer_reference=?",
                        p.scope(),
                        JSON.readTree(i.get("payload").toString()).get("reference").asString());
        return rows.isEmpty() ? null : (UUID) rows.getFirst().get("order_id");
    }

    private String eligibility(
            PaymentPolicy.Settings p, UUID inbox, Map<String, Object> o, Instant at) {
        var i =
                payments.one(
                        "SELECT * FROM payment_inbox WHERE id=? AND scope_id=?", inbox, p.scope());
        var e =
                PaymentModel.parse(
                        i.get("payload")
                                .toString()
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        UUID txn = (UUID) i.get("transaction_id");
        if (jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM payment_cases c JOIN payment_case_events e ON"
                    + " e.case_id=c.id WHERE c.transaction_id=? AND e.reason='REVERSAL_REVIEW') OR"
                    + " EXISTS(SELECT 1 FROM payment_inbox WHERE transaction_id=? AND"
                    + " payload->>'status'='REVERSED')",
                Boolean.class,
                txn,
                txn)) return "REVERSAL_REVIEW";
        if (jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM payment_cases c JOIN payment_case_events e ON"
                        + " e.case_id=c.id WHERE c.transaction_id=? AND e.reason IN"
                        + " ('TAMPER','DUPLICATE_CONFLICT'))",
                Boolean.class,
                txn)) return "DUPLICATE_CONFLICT";
        for (var other :
                jdbc.queryForList(
                        "SELECT payload FROM payment_inbox WHERE transaction_id=?", txn)) {
            var n = JSON.readTree(other.get("payload").toString());
            if (!n.get("status").asString().equals("POSTED")) return "SOURCE_UNKNOWN";
            for (String field : List.of("amount", "currency", "recipient", "reference"))
                if (!n.get(field).equals(JSON.readTree(i.get("payload").toString()).get(field)))
                    return "DUPLICATE_CONFLICT";
        }
        if (!e.recipient()
                .equals(
                        payments.one("SELECT recipient FROM payment_scopes WHERE id=?", p.scope())
                                .get("recipient"))) return "WRONG_RECIPIENT";
        if (!e.currency().equals("VND")) return "WRONG_CURRENCY";
        Long amount = PaymentModel.exactVnd(e);
        if (amount == null) return "INVALID_AMOUNT";
        if (!e.status().equals("POSTED")) return "SOURCE_UNKNOWN";
        if (o == null) return "BAD_REFERENCE";
        var intent =
                payments.one(
                        "SELECT * FROM payment_intents WHERE order_id=? AND scope_id=?",
                        o.get("id"),
                        p.scope());
        long expected = ((Number) intent.get("amount_vnd")).longValue();
        if (amount < expected) return "UNDERPAID";
        if (amount > expected) return "OVERPAID";
        if (!o.get("state").equals("AWAITING_PAYMENT"))
            return o.get("state").equals("EXPIRED") ? "EXPIRED_ORDER" : o.get("state").equals("CANCELLED") ? "CANCELLED_ORDER" : "DUPLICATE_CONFLICT";
        if (!at.isBefore(time(o.get("expires_at")))) return "LATE_FUNDS";
        var sc = payments.one("SELECT created_at FROM settlement_scopes WHERE id=?", p.scope());
        if (time(i.get("observed_at")).isBefore(time(sc.get("created_at"))))
            return "HISTORICAL_SOURCE";
        if (e.postedAt() == null
                || e.postedAt().isBefore(time(intent.get("created_at")))
                || e.postedAt().isAfter(time(i.get("observed_at")))
                || time(i.get("observed_at")).isAfter(at)) return "TIME_UNCERTAIN";
        if (jdbc.queryForList(
                        "SELECT inbox_id FROM payment_processing WHERE inbox_id=? AND scope_id=?",
                        inbox,
                        p.scope())
                .isEmpty()) return "SOURCE_UNKNOWN";
        if (jdbc.queryForList(
                        "SELECT id FROM payment_financial_facts WHERE transaction_id=? AND"
                                + " kind='REPORTED_CREDIT' AND amount_vnd=? AND currency='VND'",
                        txn,
                        amount)
                .isEmpty()) return "SOURCE_UNKNOWN";
        if (jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM settlement_applications WHERE transaction_id=?)",
                Boolean.class,
                txn)) return "DUPLICATE_CONFLICT";
        return safeResources(p, (UUID) o.get("id"), at) ? null : "SOURCE_CHANGED";
    }

    private boolean safeResources(PaymentPolicy.Settings p, UUID order, Instant at) {
        if (jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM checkout_stock_allocations a JOIN inventory_balances b"
                    + " ON b.lot_id=a.lot_id JOIN inventory_lots l ON l.id=a.lot_id JOIN"
                    + " inventory_source_lines s ON s.id=l.source_line_id JOIN inventory_qc q ON"
                    + " q.lot_id=a.lot_id JOIN inventory_qc_events e ON e.id=q.event_id WHERE"
                    + " a.order_id=? AND (b.frozen OR e.outcome<>'ACCEPTED' OR"
                    + " e.valid_until<=a.required_until OR s.expires_at<=a.required_until))",
                Boolean.class,
                order)) return false;
        for (var a :
                jdbc.queryForList(
                        "SELECT * FROM checkout_resource_allocations WHERE order_id=? ORDER BY"
                                + " resource_id,start_at",
                        order)) {
            UUID id = (UUID) a.get("resource_id");
            Instant from = time(a.get("start_at")), until = time(a.get("end_at"));
            var r =
                    resources
                            .read(p.resourceScope(), at, new ReadRequest(List.of(id), from, until))
                            .resources()
                            .getFirst();
            if (!r.status().equals("ELIGIBLE")) return false;
            Instant covered = from;
            for (var segment : r.segments()) {
                if (!segment.start().equals(covered)
                        || Integer.parseInt(segment.units()) < ((Number) a.get("units")).intValue())
                    return false;
                covered = segment.end();
            }
            if (!covered.equals(until)) return false;
            for (var skill : JSON.readTree(a.get("skills").toString())) {
                UUID required = UUID.fromString(skill.get("id").asString());
                int level = skill.get("level").asInt();
                if (r.qualifications().stream()
                        .noneMatch(
                                q ->
                                        q.skillRef().equals(required)
                                                && Integer.parseInt(q.level()) >= level
                                                && !q.validFrom().isAfter(from)
                                                && !q.validUntil().isBefore(until))) return false;
            }
            jdbc.queryForObject("SELECT checkout_validate_resource(?)", Object.class, id);
        }
        return true;
    }

    private String physical(UUID order) {
        return jdbc.queryForObject("SELECT settlement_physical(?)::text", String.class, order);
    }

    /**
     * No customer self-cancel: separate current human authority and positive closed-scope no-work
     * proof.
     */
    public Result disposeUnstarted(
            Authentication auth, String key, UUID order, long expectedVersion, UUID noWorkFixture) {
        return disposeUnstarted(auth,key,order,expectedVersion,noWorkFixture,null);
    }

    /** Trusted application participant. Both disposition and order decision share this TX.
     * Participants may authorize/read and append their own facts after the existing User-first
     * lock protocol; they must not acquire new User/I/R/C/Order/Payment locks. */
    public interface DispositionParticipant {
        void authorize();
        void complete(Result disposition);
    }
    public Result disposeForOrderDecision(Authentication auth,String key,UUID order,long expectedVersion,
            UUID noWorkFixture,DispositionParticipant participant) {
        return disposeUnstarted(auth,key,order,expectedVersion,noWorkFixture,java.util.Objects.requireNonNull(participant));
    }
    private Result disposeUnstarted(Authentication auth,String key,UUID order,long expectedVersion,
            UUID noWorkFixture,DispositionParticipant participant) {
        outermost();
        PaymentModel.key(key);
        if (order == null || noWorkFixture == null || expectedVersion < 0)
            throw new PaymentProblem(INVALID_REQUEST);
        return run(
                () ->
                        retry(
                                () -> {
                                    var s = policy.require();
                                    var prepared =
                                            read.execute(
                                                    t -> {
                                                        var p = settings(s, true);
                                                        human(auth, s, false);
                                                        if(participant!=null)participant.authorize();
                                                        return prepare(p, null, order);
                                                    });
                                    return write.execute(
                                            t -> {
                                                var p = settings(s, true);
                                                var o = lock(p, prepared, auth);
                                                UUID authority = human(auth, s, true);
                                                if(participant!=null)participant.authorize();
                                                String actor = identity.actor(auth).toString();
                                                String body =
                                                        "se:dispose-unstarted:v1:"
                                                                + order
                                                                + ":"
                                                                + expectedVersion
                                                                + ":"
                                                                + noWorkFixture;
                                                var old =
                                                        replay(
                                                                p,
                                                                actor,
                                                                key,
                                                                body,
                                                                "ORDER_DISPOSED");
                                                if (old.isPresent()) {if(participant!=null)participant.complete(old.get());return old.get();}
                                                if (!o.get("state").equals("PAID_PENDING_REVIEW")
                                                        || ((Number) o.get("version")).longValue()
                                                                != expectedVersion)
                                                    throw new PaymentProblem(REVISION_CONFLICT);
                                                var app =
                                                        payments.one(
                                                                "SELECT * FROM"
                                                                        + " settlement_applications"
                                                                        + " WHERE order_id=? AND"
                                                                        + " scope_id=?",
                                                                order,
                                                                p.scope());
                                                UUID application = (UUID) app.get("effect_id"),
                                                        inbox = (UUID) app.get("inbox_id");
                                                dispositionQuota(p.scope(), actor);
                                                if (!jdbc.queryForList(
                                                                "SELECT effect_id FROM"
                                                                    + " settlement_commands WHERE"
                                                                    + " scope_id=? AND order_id=?"
                                                                    + " AND operation='DISPOSE_UNSTARTED_V1'"
                                                                    + " AND outcome='REVIEW_REQUIRED'",
                                                                p.scope(),
                                                                order)
                                                        .isEmpty())
                                                    throw new PaymentProblem(REVISION_CONFLICT);
                                                Instant at = payments.now();
                                                boolean safe =
                                                        noWorkFixture.equals(s.fixtureRef())
                                                                && noWorkFixture.equals(
                                                                        app.get("no_work_fixture"))
                                                                && JSON.readTree(physical(order))
                                                                        .equals(
                                                                                JSON.readTree(
                                                                                        app.get(
                                                                                                        "physical_snapshot")
                                                                                                .toString()))
                                                                && safeUnstartedOwnership(order)
                                                                && !jdbc.queryForObject(
                                                                        "SELECT EXISTS(SELECT 1"
                                                                            + " FROM payment_cases"
                                                                            + " c JOIN"
                                                                            + " payment_case_events"
                                                                            + " e ON e.case_id=c.id"
                                                                            + " WHERE"
                                                                            + " c.transaction_id=?"
                                                                            + " AND e.reason IN"
                                                                            + " ('TAMPER','DUPLICATE_CONFLICT','REVERSAL_REVIEW'))",
                                                                        Boolean.class,
                                                                        app.get("transaction_id"))
                                                                && !jdbc.queryForObject(
                                                                        "SELECT EXISTS(SELECT 1"
                                                                            + " FROM"
                                                                            + " settlement_incidents"
                                                                            + " WHERE"
                                                                            + " application_id=?)",
                                                                        Boolean.class,
                                                                        application);
                                                UUID effect = UUID.randomUUID();
                                                if (safe) {
                                                    jdbc.queryForObject(
                                                            "SELECT checkout_validate_order(?)",
                                                            Object.class,
                                                            order);
                                                    jdbc.update(
                                                            "UPDATE checkout_orders SET"
                                                                + " state='REJECTED_UNSTARTED',version=2"
                                                                + " WHERE id=?",
                                                            order);
                                                    jdbc.update(
                                                            "UPDATE inventory_balances b SET"
                                                                + " committed=committed-a.q,version=version+1"
                                                                + " FROM (SELECT"
                                                                + " lot_id,sum(quantity) q FROM"
                                                                + " checkout_stock_allocations"
                                                                + " WHERE order_id=? GROUP BY"
                                                                + " lot_id) a WHERE"
                                                                + " b.lot_id=a.lot_id AND"
                                                                + " b.scope_id=?",
                                                            order,
                                                            p.inventoryScope());
                                                    occupancy.publish(
                                                            checkoutPolicy.require(),
                                                            effect,
                                                            jdbc.queryForList(
                                                                    "SELECT DISTINCT resource_id"
                                                                        + " FROM"
                                                                        + " checkout_resource_allocations"
                                                                        + " WHERE order_id=? ORDER"
                                                                        + " BY resource_id",
                                                                    UUID.class,
                                                                    order));
                                                    jdbc.update(
                                                            "INSERT INTO checkout_order_events"
                                                                + " VALUES"
                                                                + " (?,?,2,'REJECTED_UNSTARTED',?)",
                                                            order,
                                                            p.checkoutScope(),
                                                            effect);
                                                    jdbc.update(
                                                            "INSERT INTO settlement_liabilities"
                                                                + " VALUES"
                                                                + " (?,?,?,'OPEN','FINANCIAL_DISPOSITION_REQUIRED','UNAPPLIED_SIMULATED',?)",
                                                            application,
                                                            p.scope(),
                                                            effect,
                                                            app.get("amount_vnd"));
                                                } else {
                                                    jdbc.update(
                                                            "INSERT INTO"
                                                                + " settlement_incidents(id,scope_id,application_id,command_id,reason)"
                                                                + " VALUES"
                                                                + " (?,?,?,?,'UNSAFE_NO_WORK')",
                                                            UUID.randomUUID(),
                                                            p.scope(),
                                                            application,
                                                            effect);
                                                }
                                                var result =
                                                        complete(
                                                                s,
                                                                p,
                                                                effect,
                                                                actor,
                                                                authority,
                                                                order,
                                                                inbox,
                                                                "DISPOSE_UNSTARTED_V1",
                                                                safe
                                                                        ? "DISPOSED"
                                                                        : "REVIEW_REQUIRED",
                                                                safe
                                                                        ? "FINANCIAL_DISPOSITION_REQUIRED"
                                                                        : "UNSAFE_NO_WORK",
                                                                at,
                                                                key,
                                                                body,
                                                                safe ? 2 : 1);
                                                if(participant!=null)participant.complete(result);
                                                human(auth, s, false);
                                                settings(s, true);
                                                return result;
                                            });
                                }));
    }

    private boolean safeUnstartedOwnership(UUID order) {
        // Closing positively attested unused obligations is not new work scheduling. Scheduled
        // windows or staff logins may have ended; immutable physical proof and retained ownership
        // still decide release. Frozen/unknown physical facts never pass this path.
        if (!Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT settlement_safe_stock(?)", Boolean.class, order)))
            return false;
        jdbc.queryForObject("SELECT checkout_validate_order(?)", Object.class, order);
        for (UUID resource :
                jdbc.queryForList(
                        "SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE"
                                + " order_id=? ORDER BY resource_id",
                        UUID.class,
                        order))
            jdbc.queryForObject("SELECT checkout_validate_resource(?)", Object.class, resource);
        return true;
    }

    public record CaseView(
            UUID caseId,
            UUID orderId,
            String status,
            String reason,
            String moneyClass,
            String amountVnd) {}

    /** Restricted review facts only; no raw source/PII and no resolve/refund operation. */
    public CaseView readCase(Authentication auth, UUID caseId) {
        outermost();
        if (caseId == null) throw new PaymentProblem(INVALID_REQUEST);
        return run(
                () ->
                        read.execute(
                                t -> {
                                    var s = policy.require();
                                    settings(s, true);
                                    human(auth, s, false);
                                    var c =
                                            payments.one(
                                                    "SELECT"
                                                        + " c.order_id,c.reason,l.money_class,l.amount_vnd"
                                                        + " FROM settlement_commands c LEFT JOIN"
                                                        + " settlement_liabilities l ON"
                                                        + " l.effect_id=c.effect_id WHERE"
                                                        + " c.effect_id=? AND c.scope_id=? AND"
                                                        + " c.outcome<>'APPLIED'",
                                                    caseId,
                                                    s.paymentScope());
                                    return new CaseView(
                                            caseId,
                                            (UUID) c.get("order_id"),
                                            "OPEN",
                                            c.get("reason").toString(),
                                            c.get("money_class") == null
                                                    ? "UNAPPLIED_SIMULATED"
                                                    : c.get("money_class").toString(),
                                            c.get("amount_vnd") == null
                                                    ? null
                                                    : c.get("amount_vnd").toString());
                                }));
    }

    private Result complete(
            SettlementPolicy.Settings s,
            PaymentPolicy.Settings p,
            UUID effect,
            String actor,
            UUID authority,
            UUID order,
            UUID inbox,
            String operation,
            String outcome,
            String reason,
            Instant at,
            String key,
            String body,
            long version) {
        String kind =
                outcome.equals("APPLIED")
                        ? "ORDER_SETTLED"
                        : outcome.equals("DISPOSED") ? "ORDER_DISPOSED" : "SETTLEMENT_REVIEW";
        jdbc.update(
                "INSERT INTO settlement_commands VALUES (?,?,?,?,?,?,?,?,?,?)",
                effect,
                p.scope(),
                p.checkoutScope(),
                order,
                inbox,
                authority,
                operation,
                outcome,
                reason,
                ts(at));
        UUID caseId = outcome.equals("APPLIED") ? null : effect;
        var result = new Result(order, inbox, outcome, reason, caseId, effect);
        jdbc.update(
                "INSERT INTO checkout_effects VALUES (?,?,?,?,?,?,?,?)",
                effect,
                p.checkoutScope(),
                kind,
                actor,
                actor.equals("SYSTEM") ? s.serviceId() : null,
                order == null ? inbox : order,
                ts(at),
                version);
        checkout.receipt(effect, p.checkoutScope(), actor, kind, key, body, result);
        audit.record(
                new BusinessAudit.Actor(actor),
                "C1_" + kind,
                "CHECKOUT_EFFECT",
                effect,
                "SIMULATED settlement/no-work disposition; no real funds or payout");
        jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
        return result;
    }

    private void dispositionQuota(UUID scope, String actor) {
        // Recovery must not inherit an exhausted lifetime issuance quota. A transient human
        // throttle bounds new commands; one unsafe review per application bounds incident growth.
        if (jdbc.queryForObject(
                        "SELECT count(*) FROM settlement_commands c JOIN checkout_effects e ON"
                            + " e.id=c.effect_id WHERE c.scope_id=? AND"
                            + " c.operation='DISPOSE_UNSTARTED_V1' AND e.actor_ref=? AND"
                            + " c.decision_at>clock_timestamp()-interval '1 minute'",
                        Long.class,
                        scope,
                        actor)
                >= 30) throw new PaymentProblem(RATE_LIMITED);
    }

    private void quota(UUID scope) {
        if (jdbc.queryForObject(
                                "SELECT count(*) FROM settlement_commands WHERE scope_id=?",
                                Long.class,
                                scope)
                        >= 10000
                || jdbc.queryForObject(
                                "SELECT count(*) FROM settlement_commands WHERE scope_id=? AND"
                                        + " decision_at>clock_timestamp()-interval '1 minute'",
                                Long.class,
                                scope)
                        >= 2000) throw new PaymentProblem(RATE_LIMITED);
    }
}
