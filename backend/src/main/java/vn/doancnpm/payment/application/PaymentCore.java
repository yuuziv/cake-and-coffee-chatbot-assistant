package vn.doancnpm.payment.application;

import static vn.doancnpm.checkout.infrastructure.CheckoutStore.*;
import static vn.doancnpm.payment.domain.PaymentModel.*;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

import vn.doancnpm.checkout.infrastructure.CheckoutLocks;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.payment.domain.*;
import vn.doancnpm.payment.infrastructure.PaymentStore;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/**
 * Internal synthetic P-E. Every observation remains UNAPPLIED; settlement is deliberately absent.
 */
@Service
public class PaymentCore {
    private final PaymentStore db;
    private final PaymentPolicy policy;
    private final CheckoutLocks locks;
    private final IdentityWriteFence identities;
    private final BusinessAudit audit;
    private final TransactionTemplate read, write;

    private record Hint(UUID intent, UUID order, UUID owner) {}

    private record Prepared(Set<UUID> links, Hint hint) {}

    /** Not constructible by another module/caller. Only raw-byte verification produces this. */
    private record Verified(Envelope envelope, Event event, String digest, String envelopeDigest) {}

    public PaymentCore(
            PaymentStore db,
            PaymentPolicy policy,
            CheckoutLocks locks,
            IdentityWriteFence identities,
            BusinessAudit audit,
            PlatformTransactionManager manager) {
        this.db = db;
        this.policy = policy;
        this.locks = locks;
        this.identities = identities;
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

    public String settlementCapability() {
        return "DEFERRED_IN_P_E_USE_EXPLICIT_S_E_SYNTHETIC_V1";
    }

    private void outermost() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Payment requires outermost transaction");
    }

    private <T> T run(Supplier<T> action) {
        try {
            return action.get();
        } catch (PaymentProblem e) {
            throw e;
        } catch (AccessDeniedException e) {
            throw new PaymentProblem(FORBIDDEN);
        } catch (CheckoutLocks.CurrentnessChanged e) {
            throw new PaymentProblem(REVISION_CONFLICT);
        } catch (org.springframework.dao.DataAccessException | TransactionException e) {
            throw new PaymentProblem(
                    Set.of("23505", "23503", "23514").contains(state(e))
                            ? REVISION_CONFLICT
                            : RETRY_REQUIRED);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new PaymentProblem(INVALID_REQUEST);
        }
    }

    private static String state(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause())
            if (c instanceof java.sql.SQLException s) return s.getSQLState();
        return "";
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

    private String mac(String domain, String value) {
        return policy.mac("pe:" + domain, value);
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void local() {
        db.jdbc().execute("SET LOCAL lock_timeout='5s'");
        db.jdbc().execute("SET LOCAL statement_timeout='15s'");
    }

    private UUID human(Authentication auth, PaymentPolicy.Settings s, String cap, boolean lock) {
        identities.requireCurrent(auth);
        UUID actor = identities.actor(auth);
        db.scope(s, false);
        db.human(actor, s, cap, lock);
        return actor;
    }

    private Map<String, Object> own(Authentication auth, PaymentPolicy.Settings s, UUID order) {
        UUID actor = identities.actor(auth);
        return db.one(
                "SELECT * FROM checkout_orders WHERE id=? AND scope_id=? AND owner_id=?",
                order,
                s.checkoutScope(),
                actor);
    }

    private Hint orderHint(Map<String, Object> row) {
        return new Hint(null, (UUID) row.get("id"), (UUID) row.get("owner_id"));
    }

    private Map<String, Object> orderLock(
            PaymentPolicy.Settings s, Hint hint, Set<UUID> links, Authentication auth) {
        var subjects = new HashSet<>(links);
        subjects.add(hint.owner());
        if (auth == null) locks.machineSubjects(subjects);
        else locks.users(auth, subjects);
        locks.guards(s.inventoryScope(), s.resourceScope(), links);
        var order =
                db.one(
                        "SELECT * FROM checkout_orders WHERE id=? AND scope_id=? FOR UPDATE",
                        hint.order(),
                        s.checkoutScope());
        if (!hint.owner().equals(order.get("owner_id")))
            throw new PaymentProblem(REVISION_CONFLICT);
        return order;
    }

    private void complete(
            PaymentPolicy.Settings s,
            UUID effect,
            String actor,
            String op,
            UUID target,
            String cap,
            String key,
            String body,
            Object response) {
        UUID service =
                cap == null ? null : cap.equals("INTAKE") ? s.intakeService() : s.matchService();
        db.jdbc()
                .update(
                        "INSERT INTO payment_effects VALUES (?,?,?,?,?,?,?,?)",
                        effect,
                        s.scope(),
                        op,
                        actor,
                        service,
                        cap,
                        target,
                        ts(db.now()));
        db.receipt(s, effect, actor, op, key, body, response);
        audit.record(
                new BusinessAudit.Actor(actor),
                "PE_" + op,
                "PAYMENT_EFFECT",
                effect,
                "SIMULATED internal payment; restricted evidence");
        db.jdbc().execute("SET CONSTRAINTS ALL IMMEDIATE");
    }

    public Intent createIntent(
            Authentication auth, String key, UUID orderId, long expectedVersion) {
        outermost();
        key(key);
        if (orderId == null || expectedVersion < 0) invalid();
        return run(
                () -> {
                    var s = policy.require();
                    String body = orderId + ":" + expectedVersion;
                    var old =
                            read.execute(
                                    t -> {
                                        UUID a = human(auth, s, "INTENT", false);
                                        own(auth, s, orderId);
                                        return db.replay(
                                                s,
                                                a.toString(),
                                                "INTENT_ISSUED",
                                                key,
                                                body,
                                                Intent.class);
                                    });
                    if (old.isPresent()) return old.get();
                    return retry(
                            () -> {
                                var p =
                                        read.execute(
                                                t -> {
                                                    human(auth, s, "INTENT", false);
                                                    return new Prepared(
                                                            locks.participants(s.resourceScope()),
                                                            orderHint(own(auth, s, orderId)));
                                                });
                                return write.execute(
                                        t -> {
                                            var o = orderLock(s, p.hint(), p.links(), auth);
                                            db.scope(s, true);
                                            UUID a = human(auth, s, "INTENT", true);
                                            var previous =
                                                    db.replay(
                                                            s,
                                                            a.toString(),
                                                            "INTENT_ISSUED",
                                                            key,
                                                            body,
                                                            Intent.class);
                                            if (previous.isPresent()) return previous.get();
                                            if (!db.jdbc()
                                                    .queryForList(
                                                            "SELECT id FROM payment_intents WHERE"
                                                                    + " order_id=?",
                                                            orderId)
                                                    .isEmpty())
                                                throw new PaymentProblem(IDEMPOTENCY_CONFLICT);
                                            Instant at = db.now(),
                                                    expiry = time(o.get("expires_at"));
                                            long amount =
                                                    ((Number) o.get("amount_vnd")).longValue();
                                            if (!o.get("state").equals("AWAITING_PAYMENT")
                                                    || ((Number) o.get("version")).longValue()
                                                            != expectedVersion
                                                    || !at.isBefore(expiry)
                                                    || amount <= 0)
                                                throw new PaymentProblem(NOT_PAYABLE);
                                            db.humanQuota(s.scope(), a, "INTENT_ISSUED");
                                            UUID id = UUID.randomUUID(), effect = UUID.randomUUID();
                                            String ref = "PE-" + mac("reference:1", id.toString());
                                            var result =
                                                    new Intent(
                                                            id,
                                                            orderId,
                                                            Long.toString(amount),
                                                            ref,
                                                            expiry,
                                                            "SIMULATED / NOT REAL PAYMENT /"
                                                                    + " NON-PAYABLE TOKEN",
                                                            effect);
                                            db.jdbc()
                                                    .update(
                                                            "INSERT INTO payment_intents VALUES"
                                                                    + " (?,?,?,?,?,?,?,?,?,?,?)",
                                                            id,
                                                            s.scope(),
                                                            s.checkoutScope(),
                                                            orderId,
                                                            a,
                                                            expectedVersion,
                                                            amount,
                                                            ref,
                                                            ts(at),
                                                            ts(expiry),
                                                            effect);
                                            complete(
                                                    s,
                                                    effect,
                                                    a.toString(),
                                                    "INTENT_ISSUED",
                                                    id,
                                                    null,
                                                    key,
                                                    body,
                                                    result);
                                            human(auth, s, "INTENT", false);
                                            if (!db.now().isBefore(expiry))
                                                throw new PaymentProblem(NOT_PAYABLE);
                                            return result;
                                        });
                            });
                });
    }

    public Intent readIntent(Authentication auth, UUID orderId) {
        outermost();
        if (orderId == null) invalid();
        return run(
                () ->
                        read.execute(
                                t -> {
                                    var s = policy.require();
                                    human(auth, s, "INTENT", false);
                                    own(auth, s, orderId);
                                    var r =
                                            db.one(
                                                    "SELECT r.response FROM payment_intents i JOIN"
                                                            + " payment_receipts r ON"
                                                            + " r.effect_id=i.effect_id WHERE"
                                                            + " i.order_id=? AND i.scope_id=?",
                                                    orderId,
                                                    s.scope());
                                    return JSON.readValue(
                                            r.get("response").toString(), Intent.class);
                                }));
    }

    public Status ownStatus(Authentication auth, UUID orderId) {
        outermost();
        if (orderId == null) invalid();
        return run(
                () ->
                        read.execute(
                                t -> {
                                    var s = policy.require();
                                    human(auth, s, "INTENT", false);
                                    var o = own(auth, s, orderId);
                                    boolean intent =
                                            !db.jdbc()
                                                    .queryForList(
                                                            "SELECT id FROM payment_intents WHERE"
                                                                    + " order_id=? AND scope_id=?",
                                                            orderId,
                                                            s.scope())
                                                    .isEmpty();
                                    boolean review =
                                            Boolean.TRUE.equals(
                                                    db.jdbc()
                                                            .queryForObject(
                                                                    "SELECT EXISTS(SELECT 1 FROM"
                                                                        + " payment_case_events e"
                                                                        + " JOIN payment_intents i"
                                                                        + " ON i.id=e.intent_id"
                                                                        + " WHERE i.order_id=? AND"
                                                                        + " e.scope_id=?)",
                                                                    Boolean.class,
                                                                    orderId,
                                                                    s.scope()));
                                    boolean applied =
                                            Boolean.TRUE.equals(
                                                            db.jdbc()
                                                                    .queryForObject(
                                                                            "SELECT"
                                                                                + " to_regclass('settlement_applications')"
                                                                                + " IS NOT NULL",
                                                                            Boolean.class))
                                                    && !db.jdbc()
                                                            .queryForList(
                                                                    "SELECT effect_id FROM"
                                                                        + " settlement_applications"
                                                                        + " WHERE order_id=? AND"
                                                                        + " scope_id=?",
                                                                    orderId,
                                                                    s.scope())
                                                            .isEmpty();
                                    return new Status(
                                            orderId,
                                            o.get("state").toString(),
                                            applied
                                                    ? "SIMULATED_PAYMENT_APPLIED"
                                                    : review
                                                            ? "RECONCILIATION_REQUIRED"
                                                            : intent ? "INTENT_ISSUED" : "NONE",
                                            review);
                                }));
    }

    private Map<String, Object> source(PaymentPolicy.Settings s, UUID key, boolean lock) {
        var rows =
                db.jdbc()
                        .queryForList(
                                "SELECT * FROM payment_source_keys WHERE id=? AND scope_id=? AND"
                                        + " created_at<=clock_timestamp() AND"
                                        + " valid_until>clock_timestamp() AND revoked_at IS NULL"
                                        + (lock ? " FOR SHARE" : ""),
                                key,
                                s.scope());
        if (rows.size() != 1) throw new PaymentProblem(INVALID_SOURCE);
        return rows.getFirst();
    }

    private Verified verify(PaymentPolicy.Settings s, Envelope e) {
        if (e == null
                || e.keyId() == null
                || e.sentAt() == null
                || e.raw() == null
                || e.raw().length == 0
                || e.raw().length > 8192
                || e.nonce() == null
                || !e.nonce().matches("[A-Za-z0-9_-]{16,96}")
                || e.signature() == null
                || !e.signature().matches("[a-f0-9]{128}"))
            throw new PaymentProblem(INVALID_SOURCE);
        time(e.sentAt());
        UUID keyRef =
                read.execute(
                        t -> {
                            db.scope(s, false);
                            db.machine(s, "INTAKE", false);
                            return (UUID) source(s, e.keyId(), false).get("key_ref");
                        });
        if (!policy.verify(keyRef, signed(e), e.signature()))
            throw new PaymentProblem(INVALID_SOURCE);
        return new Verified(e, parse(e.raw()), digest(e.raw()), digest(signed(e)));
    }

    private String descriptor(Event e) {
        return mac(
                "descriptor:1",
                db.json(List.of(e.amount(), e.currency(), e.recipient(), e.reference())));
    }

    /** ACK means durable inbox or a checked exact duplicate. Matching is a SEPARATE transaction. */
    public Delivery intake(Envelope envelope) {
        outermost();
        return run(
                () -> {
                    var s = policy.require();
                    var verified = verify(s, envelope);
                    return retry(() -> write.execute(t -> accept(s, verified)));
                });
    }

    private Delivery accept(PaymentPolicy.Settings s, Verified v) {
        local();
        db.scope(s, true);
        db.machine(s, "INTAKE", true);
        source(s, v.envelope().keyId(), true);
        var e = v.envelope();
        String nonce = mac("nonce:1", e.nonce()), nonceCheck = mac("nonce:check:1", e.nonce());
        var old =
                db.jdbc()
                        .queryForList(
                                "SELECT * FROM payment_deliveries WHERE scope_id=? AND nonce_mac=?",
                                s.scope(),
                                nonce);
        String receiptKey = nonce, body = v.envelopeDigest();
        if (!old.isEmpty()) {
            var row = old.getFirst();
            if (!same(nonceCheck, row.get("nonce_check").toString())
                    || !same(body, row.get("envelope_digest").toString())) {
                // A validly signed reused nonce with different content is a durable incident.
                String faultKey = "nonce-conflict:" + nonce + ":" + body;
                var replay = db.replay(s, "SYSTEM", "SOURCE_FAULT", faultKey, body, Delivery.class);
                if (replay.isPresent()) return replay.get();
                db.quota(s.scope());
                UUID effect = UUID.randomUUID(), inbox = (UUID) row.get("inbox_id");
                UUID transaction =
                        (UUID)
                                db.one("SELECT transaction_id FROM payment_inbox WHERE id=?", inbox)
                                        .get("transaction_id");
                UUID event =
                        caseEvent(
                                s,
                                caseFor(s, transaction, null),
                                "TAMPER",
                                null,
                                inbox,
                                null,
                                null,
                                effect,
                                "OPEN");
                var result = new Delivery((UUID) row.get("id"), inbox, "TAMPER", effect);
                complete(
                        s,
                        effect,
                        "SYSTEM",
                        "SOURCE_FAULT",
                        event,
                        "INTAKE",
                        faultKey,
                        body,
                        result);
                db.machine(s, "INTAKE", false);
                source(s, e.keyId(), false);
                return result;
            }
            return db.replay(s, "SYSTEM", "DELIVERY_RECORDED", receiptKey, body, Delivery.class)
                    .orElseThrow();
        }
        Instant at = db.now();
        if (e.sentAt().isBefore(at.minusSeconds(300)) || e.sentAt().isAfter(at.plusSeconds(30)))
            throw new PaymentProblem(INVALID_SOURCE);
        db.quota(s.scope());
        Event event = v.event();
        String eventMac = mac("event:1", event.eventId()),
                eventCheck = mac("event:check:1", event.eventId());
        var previous =
                db.jdbc()
                        .queryForList(
                                "SELECT * FROM payment_inbox WHERE scope_id=? AND event_mac=? AND"
                                        + " revision=?",
                                s.scope(),
                                eventMac,
                                event.revision());
        // Revisions of one source event cannot silently rename the financial transaction.
        if (previous.isEmpty()) {
            var family =
                    db.jdbc()
                            .queryForList(
                                    "SELECT i.*,t.identity_mac,t.identity_check FROM payment_inbox"
                                        + " i JOIN payment_transactions t ON t.id=i.transaction_id"
                                        + " WHERE i.scope_id=? AND i.event_mac=? ORDER BY"
                                        + " i.revision LIMIT 1",
                                    s.scope(),
                                    eventMac);
            if (!family.isEmpty()) {
                var first = family.getFirst();
                if (!same(eventCheck, first.get("event_check").toString())
                        || !same(
                                mac("transaction:1", event.transactionId()),
                                first.get("identity_mac").toString())
                        || !same(
                                mac("transaction:check:1", event.transactionId()),
                                first.get("identity_check").toString())) previous = family;
            }
        }
        UUID inbox;
        String outcome;
        if (!previous.isEmpty()) {
            var row = previous.getFirst();
            inbox = (UUID) row.get("id");
            outcome =
                    same(eventCheck, row.get("event_check").toString())
                                    && same(v.digest(), row.get("raw_digest").toString())
                            ? "DUPLICATE"
                            : "TAMPER";
        } else {
            String identity = mac("transaction:1", event.transactionId()),
                    check = mac("transaction:check:1", event.transactionId());
            var existing =
                    db.jdbc()
                            .queryForList(
                                    "SELECT * FROM payment_transactions WHERE scope_id=? AND"
                                            + " identity_mac=?",
                                    s.scope(),
                                    identity);
            UUID transaction;
            if (existing.isEmpty()) {
                transaction = UUID.randomUUID();
                db.jdbc()
                        .update(
                                "INSERT INTO payment_transactions VALUES (?,?,?,?,?)",
                                transaction,
                                s.scope(),
                                identity,
                                check,
                                descriptor(event));
            } else {
                var row = existing.getFirst();
                if (!same(check, row.get("identity_check").toString()))
                    throw new PaymentProblem(IDEMPOTENCY_CONFLICT);
                transaction = (UUID) row.get("id");
            }
            inbox = UUID.randomUUID();
            outcome = "RECORDED";
            db.jdbc()
                    .update(
                            "INSERT INTO payment_inbox VALUES (?,?,?,?,?,?,?,?,?::jsonb,?)",
                            inbox,
                            s.scope(),
                            e.keyId(),
                            transaction,
                            eventMac,
                            eventCheck,
                            event.revision(),
                            v.digest(),
                            new String(e.raw(), StandardCharsets.UTF_8),
                            ts(at));
        }
        UUID delivery = UUID.randomUUID(), effect = UUID.randomUUID();
        db.jdbc()
                .update(
                        "INSERT INTO payment_deliveries VALUES (?,?,?,?,?,?,?,?,?)",
                        delivery,
                        s.scope(),
                        e.keyId(),
                        nonce,
                        nonceCheck,
                        body,
                        inbox,
                        outcome,
                        effect);
        if (outcome.equals("TAMPER")) {
            UUID transaction =
                    (UUID)
                            db.one("SELECT transaction_id FROM payment_inbox WHERE id=?", inbox)
                                    .get("transaction_id");
            caseEvent(
                    s,
                    caseFor(s, transaction, null),
                    "TAMPER",
                    null,
                    inbox,
                    null,
                    null,
                    effect,
                    "OPEN");
        }
        var result = new Delivery(delivery, inbox, outcome, effect);
        complete(
                s,
                effect,
                "SYSTEM",
                "DELIVERY_RECORDED",
                delivery,
                "INTAKE",
                receiptKey,
                body,
                result);
        db.machine(s, "INTAKE", false);
        source(s, e.keyId(), false);
        return result;
    }

    private Event event(Map<String, Object> inbox) {
        return parse(inbox.get("payload").toString().getBytes(StandardCharsets.UTF_8));
    }

    private Hint matchHint(PaymentPolicy.Settings s, Map<String, Object> inbox) {
        var e = event(inbox);
        var transaction =
                db.one(
                        "SELECT * FROM payment_transactions WHERE id=? AND scope_id=?",
                        inbox.get("transaction_id"),
                        s.scope());
        if (!same(descriptor(e), transaction.get("descriptor").toString())) return null;
        var rows =
                db.jdbc()
                        .queryForList(
                                "SELECT i.id intent,i.order_id,i.owner_id FROM payment_intents i"
                                        + " WHERE i.scope_id=? AND i.transfer_reference=?",
                                s.scope(),
                                e.reference());
        if (rows.isEmpty()) return null;
        var i = rows.getFirst();
        return new Hint((UUID) i.get("intent"), (UUID) i.get("order_id"), (UUID) i.get("owner_id"));
    }

    public Result process(UUID inboxId) {
        outermost();
        if (inboxId == null) invalid();
        return run(
                () -> {
                    var s = policy.require();
                    return retry(
                            () -> {
                                var p =
                                        read.execute(
                                                t -> {
                                                    db.scope(s, false);
                                                    db.machine(s, "MATCH", false);
                                                    var i =
                                                            db.one(
                                                                    "SELECT * FROM payment_inbox"
                                                                            + " WHERE id=? AND"
                                                                            + " scope_id=?",
                                                                    inboxId,
                                                                    s.scope());
                                                    return new Prepared(
                                                            locks.participants(s.resourceScope()),
                                                            matchHint(s, i));
                                                });
                                return write.execute(t -> reconcile(s, inboxId, p));
                            });
                });
    }

    /** Restart-safe bounded discovery; each immutable inbox gets its own complete transaction. */
    public int processPending(int limit) {
        outermost();
        if (limit < 1 || limit > 50) invalid();
        var ids =
                run(
                        () ->
                                read.execute(
                                        t -> {
                                            var s = policy.require();
                                            db.scope(s, false);
                                            db.machine(s, "MATCH", false);
                                            return db.jdbc()
                                                    .queryForList(
                                                            "SELECT i.id FROM payment_inbox i WHERE"
                                                                    + " i.scope_id=? AND NOT"
                                                                    + " EXISTS(SELECT 1 FROM"
                                                                    + " payment_processing p WHERE"
                                                                    + " p.inbox_id=i.id) ORDER BY"
                                                                    + " i.observed_at,i.id LIMIT ?",
                                                            UUID.class,
                                                            s.scope(),
                                                            limit);
                                        }));
        for (UUID id : ids) process(id);
        return ids.size();
    }

    private Result reconcile(PaymentPolicy.Settings s, UUID inboxId, Prepared p) {
        local();
        Map<String, Object> order = null;
        if (p.hint() != null) order = orderLock(s, p.hint(), p.links(), null);
        db.scope(s, true);
        db.machine(s, "MATCH", true);
        var inbox =
                db.one("SELECT * FROM payment_inbox WHERE id=? AND scope_id=?", inboxId, s.scope());
        Hint current = matchHint(s, inbox);
        if (!Objects.equals(current, p.hint())) throw new PaymentProblem(REVISION_CONFLICT);
        String key = inboxId.toString();
        var old = db.replay(s, "SYSTEM", "EVENT_RECONCILED", key, key, Result.class);
        if (old.isPresent()) return old.get();
        db.quota(s.scope());
        var e = event(inbox);
        UUID txn = (UUID) inbox.get("transaction_id"), effect = UUID.randomUUID();
        var transaction =
                db.one(
                        "SELECT * FROM payment_transactions WHERE id=? AND scope_id=?",
                        txn,
                        s.scope());
        boolean consistent = same(descriptor(e), transaction.get("descriptor").toString());
        if (consistent && Set.of("POSTED", "REVERSED").contains(e.status())) {
            String kind = e.status().equals("POSTED") ? "REPORTED_CREDIT" : "REVERSAL_NOTICE";
            if (db.jdbc()
                    .queryForList(
                            "SELECT id FROM payment_financial_facts WHERE transaction_id=? AND"
                                    + " kind=?",
                            txn,
                            kind)
                    .isEmpty())
                db.jdbc()
                        .update(
                                "INSERT INTO payment_financial_facts VALUES (?,?,?,?,?,?,?,?,?)",
                                UUID.randomUUID(),
                                s.scope(),
                                txn,
                                inboxId,
                                kind,
                                e.amount(),
                                e.currency(),
                                exactVnd(e),
                                effect);
        }
        UUID intent = current == null ? null : current.intent();
        String reason = reason(s, e, consistent, order, current);
        if (consistent
                && db.jdbc()
                        .queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM payment_financial_facts WHERE"
                                        + " transaction_id=? AND kind='REVERSAL_NOTICE')",
                                Boolean.class,
                                txn)) reason = "REVERSAL_REVIEW";
        UUID caseId = caseFor(s, txn, null);
        Boolean disabled =
                order == null
                        ? null
                        : !db.jdbc()
                                .queryForObject(
                                        "SELECT status='ACTIVE' FROM users WHERE id=?",
                                        Boolean.class,
                                        order.get("owner_id"));
        UUID event =
                caseEvent(
                        s,
                        caseId,
                        reason,
                        intent,
                        inboxId,
                        order == null ? null : order.get("state").toString(),
                        disabled,
                        effect,
                        "OPEN");
        long version =
                ((Number)
                                db.one("SELECT version FROM payment_case_events WHERE id=?", event)
                                        .get("version"))
                        .longValue();
        db.jdbc()
                .update(
                        "INSERT INTO payment_processing VALUES (?,?,?,?)",
                        inboxId,
                        s.scope(),
                        event,
                        effect);
        var result = new Result(inboxId, caseId, version, reason, effect);
        complete(s, effect, "SYSTEM", "EVENT_RECONCILED", inboxId, "MATCH", key, key, result);
        db.machine(s, "MATCH", false);
        return result;
    }

    private String reason(
            PaymentPolicy.Settings s,
            Event e,
            boolean consistent,
            Map<String, Object> order,
            Hint hint) {
        if (!consistent) return "DUPLICATE_CONFLICT";
        if (!e.recipient()
                .equals(
                        db.one("SELECT recipient FROM payment_scopes WHERE id=?", s.scope())
                                .get("recipient"))) return "WRONG_RECIPIENT";
        if (!e.currency().equals("VND")) return "WRONG_CURRENCY";
        Long amount = exactVnd(e);
        if (amount == null) return "INVALID_AMOUNT";
        if (!e.status().equals("POSTED"))
            return e.status().equals("REVERSED") ? "REVERSAL_REVIEW" : "SOURCE_UNKNOWN";
        if (hint == null) return "BAD_REFERENCE";
        var intent = db.one("SELECT * FROM payment_intents WHERE id=?", hint.intent());
        long expected = ((Number) intent.get("amount_vnd")).longValue();
        if (amount < expected) return "UNDERPAID";
        if (amount > expected) return "OVERPAID";
        if (!order.get("state").equals("AWAITING_PAYMENT"))
            return order.get("state").equals("EXPIRED") ? "EXPIRED_ORDER" : order.get("state").equals("CANCELLED") ? "CANCELLED_ORDER" : "DUPLICATE_CONFLICT";
        Instant now = db.now();
        if (!now.isBefore(time(order.get("expires_at")))) return "LATE_FUNDS";
        if (e.postedAt() == null
                || e.postedAt().isAfter(now)
                || e.postedAt().isBefore(time(intent.get("created_at")))) return "TIME_UNCERTAIN";
        return "SETTLEMENT_BLOCKED";
    }

    private UUID caseFor(PaymentPolicy.Settings s, UUID transaction, UUID fault) {
        var rows =
                transaction == null
                        ? db.jdbc()
                                .queryForList(
                                        "SELECT id FROM payment_cases WHERE scope_id=? AND"
                                                + " fault_ref=?",
                                        s.scope(),
                                        fault)
                        : db.jdbc()
                                .queryForList(
                                        "SELECT id FROM payment_cases WHERE scope_id=? AND"
                                                + " transaction_id=?",
                                        s.scope(),
                                        transaction);
        if (!rows.isEmpty()) return (UUID) rows.getFirst().get("id");
        UUID id = UUID.randomUUID();
        db.jdbc()
                .update(
                        "INSERT INTO payment_cases VALUES (?,?,?,?)",
                        id,
                        s.scope(),
                        transaction,
                        fault);
        return id;
    }

    private UUID caseEvent(
            PaymentPolicy.Settings s,
            UUID caseId,
            String reason,
            UUID intent,
            UUID inbox,
            String state,
            Boolean disabled,
            UUID effect,
            String status) {
        long version =
                db.jdbc()
                        .queryForObject(
                                "SELECT coalesce(max(version)+1,0) FROM payment_case_events WHERE"
                                        + " case_id=?",
                                Long.class,
                                caseId);
        UUID id = UUID.randomUUID();
        db.jdbc()
                .update(
                        "INSERT INTO payment_case_events VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                        id,
                        s.scope(),
                        caseId,
                        version,
                        status,
                        reason,
                        intent,
                        inbox,
                        state,
                        disabled,
                        ts(db.now()),
                        effect);
        return id;
    }

    public CaseView readCase(Authentication auth, UUID caseId) {
        outermost();
        if (caseId == null) invalid();
        return run(
                () ->
                        read.execute(
                                t -> {
                                    var s = policy.require();
                                    human(auth, s, "READ", false);
                                    db.one(
                                            "SELECT id FROM payment_cases WHERE id=? AND"
                                                    + " scope_id=?",
                                            caseId,
                                            s.scope());
                                    return caseView(caseId);
                                }));
    }

    private CaseView caseView(UUID id) {
        var row =
                db.one(
                        "SELECT version,status FROM payment_case_events WHERE case_id=? ORDER BY"
                                + " version DESC LIMIT 1",
                        id);
        var reasons =
                new ArrayList<>(
                        db.jdbc()
                                .queryForList(
                                        "SELECT reason FROM payment_case_events WHERE case_id=?"
                                                + " ORDER BY version DESC LIMIT 100",
                                        String.class,
                                        id));
        Collections.reverse(reasons);
        long version = ((Number) row.get("version")).longValue();
        return new CaseView(
                id, version, row.get("status").toString(), List.copyOf(reasons), version >= 100);
    }

    public CaseView review(
            Authentication auth, String key, UUID caseId, long expected, String decision) {
        outermost();
        key(key);
        if (caseId == null
                || expected < 0
                || !Set.of("ACKNOWLEDGED", "ESCALATED").contains(decision)) invalid();
        return run(
                () -> {
                    var s = policy.require();
                    String body = caseId + ":" + expected + ":" + decision;
                    return retry(
                            () ->
                                    write.execute(
                                            t -> {
                                                locks.users(auth, List.of());
                                                db.scope(s, true);
                                                UUID actor = human(auth, s, "REVIEW", true);
                                                var old =
                                                        db.replay(
                                                                s,
                                                                actor.toString(),
                                                                "CASE_REVIEWED",
                                                                key,
                                                                body,
                                                                CaseView.class);
                                                if (old.isPresent()) return old.get();
                                                db.one(
                                                        "SELECT id FROM payment_cases WHERE id=?"
                                                                + " AND scope_id=?",
                                                        caseId,
                                                        s.scope());
                                                if (caseView(caseId).version() != expected)
                                                    throw new PaymentProblem(REVISION_CONFLICT);
                                                db.humanQuota(s.scope(), actor, "CASE_REVIEWED");
                                                UUID effect = UUID.randomUUID();
                                                UUID event =
                                                        caseEvent(
                                                                s, caseId, decision, null, null,
                                                                null, null, effect, decision);
                                                var result = caseView(caseId);
                                                complete(
                                                        s,
                                                        effect,
                                                        actor.toString(),
                                                        "CASE_REVIEWED",
                                                        event,
                                                        null,
                                                        key,
                                                        body,
                                                        result);
                                                human(auth, s, "REVIEW", false);
                                                return result;
                                            }));
                });
    }

    /** Operational incident only: never fabricates a bank transaction or a credit. */
    public CaseView sourceUnavailable(UUID faultRef) {
        outermost();
        if (faultRef == null) invalid();
        return run(
                () -> {
                    var s = policy.require();
                    String key = faultRef.toString();
                    return retry(
                            () ->
                                    write.execute(
                                            t -> {
                                                local();
                                                db.scope(s, true);
                                                db.machine(s, "INTAKE", true);
                                                var old =
                                                        db.replay(
                                                                s,
                                                                "SYSTEM",
                                                                "SOURCE_FAULT",
                                                                key,
                                                                key,
                                                                CaseView.class);
                                                if (old.isPresent()) return old.get();
                                                db.quota(s.scope());
                                                UUID id = caseFor(s, null, faultRef),
                                                        effect = UUID.randomUUID();
                                                UUID event =
                                                        caseEvent(
                                                                s,
                                                                id,
                                                                "PROVIDER_UNAVAILABLE",
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                effect,
                                                                "OPEN");
                                                var result = caseView(id);
                                                complete(
                                                        s,
                                                        effect,
                                                        "SYSTEM",
                                                        "SOURCE_FAULT",
                                                        event,
                                                        "INTAKE",
                                                        key,
                                                        key,
                                                        result);
                                                db.machine(s, "INTAKE", false);
                                                return result;
                                            }));
                });
    }
}
