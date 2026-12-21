package vn.doancnpm.payment.infrastructure;

import static vn.doancnpm.checkout.infrastructure.CheckoutStore.*;
import static vn.doancnpm.payment.domain.PaymentProblem.Code.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import vn.doancnpm.payment.application.PaymentPolicy;
import vn.doancnpm.payment.domain.*;

import java.time.Instant;
import java.util.*;

@Repository
public class PaymentStore {
    private final JdbcTemplate jdbc;

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    private final PaymentPolicy policy;

    public PaymentStore(JdbcTemplate jdbc, PaymentPolicy policy) {
        this.jdbc = jdbc;
        this.policy = policy;
    }

    public Map<String, Object> one(String sql, Object... args) {
        var rows = jdbc.queryForList(sql, args);
        if (rows.isEmpty()) throw new PaymentProblem(NOT_FOUND);
        return rows.getFirst();
    }

    public Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class)
                .toInstant();
    }

    public String json(Object value) {
        return PaymentModel.JSON.writeValueAsString(value);
    }

    public void scope(PaymentPolicy.Settings s, boolean lock) {
        var row =
                one(
                        "SELECT * FROM payment_scopes WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                        s.scope());
        if (!s.checkoutScope().equals(row.get("checkout_scope"))
                || !s.inventoryScope().equals(row.get("inventory_scope"))
                || !s.resourceScope().equals(row.get("resource_scope")))
            throw new PaymentProblem(FORBIDDEN);
    }

    public void human(UUID actor, PaymentPolicy.Settings s, String cap, boolean lock) {
        if (jdbc.queryForList(
                        "SELECT g.id FROM payment_grants g JOIN users u ON u.id=g.subject_id WHERE"
                            + " g.scope_id=? AND g.subject_id=? AND g.capability=? AND"
                            + " u.status='ACTIVE' AND u.security_epoch=g.issued_epoch AND"
                            + " g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp()"
                            + " AND g.revoked_at IS NULL"
                                + (lock ? " FOR SHARE OF g" : ""),
                        s.scope(),
                        actor,
                        cap)
                .isEmpty()) throw new PaymentProblem(FORBIDDEN);
    }

    public void machine(PaymentPolicy.Settings s, String cap, boolean lock) {
        UUID service = cap.equals("INTAKE") ? s.intakeService() : s.matchService();
        var rows =
                jdbc.queryForList(
                        "SELECT credential_mac FROM payment_service_grants WHERE scope_id=? AND"
                            + " service_id=? AND capability=? AND created_at<=clock_timestamp() AND"
                            + " valid_until>clock_timestamp() AND revoked_at IS NULL"
                                + (lock ? " FOR SHARE" : ""),
                        s.scope(),
                        service,
                        cap);
        if (rows.size() != 1
                || !same(
                        rows.getFirst().get("credential_mac").toString(),
                        policy.mac("pe:machine:" + cap, service.toString())))
            throw new PaymentProblem(FORBIDDEN);
    }

    public <T> Optional<T> replay(
            PaymentPolicy.Settings s,
            String actor,
            String op,
            String key,
            String body,
            Class<T> type) {
        String domain = "pe:key:1:" + s.scope() + ":" + actor + ":" + op;
        var rows =
                jdbc.queryForList(
                        "SELECT * FROM payment_receipts WHERE scope_id=? AND actor_ref=? AND kind=?"
                                + " AND key_mac=?",
                        s.scope(),
                        actor,
                        op,
                        policy.mac(domain, key));
        if (rows.isEmpty()) return Optional.empty();
        var r = rows.getFirst();
        if (!same(r.get("key_check").toString(), policy.mac(domain + ":check", key))
                || !same(r.get("request_mac").toString(), policy.mac("pe:body:1", body))
                || !same(r.get("body_check").toString(), policy.mac("pe:body:check:1", body)))
            throw new PaymentProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(PaymentModel.JSON.readValue(r.get("response").toString(), type));
    }

    public void receipt(
            PaymentPolicy.Settings s,
            UUID effect,
            String actor,
            String op,
            String key,
            String body,
            Object response) {
        String domain = "pe:key:1:" + s.scope() + ":" + actor + ":" + op;
        jdbc.update(
                "INSERT INTO payment_receipts VALUES (?,?,?,?,?,?,?,?::jsonb,?)",
                s.scope(),
                actor,
                op,
                policy.mac(domain, key),
                policy.mac(domain + ":check", key),
                policy.mac("pe:body:1", body),
                policy.mac("pe:body:check:1", body),
                json(response),
                effect);
    }

    public void humanQuota(UUID scope, UUID actor, String kind) {
        quota(scope);
        if (jdbc.queryForObject(
                        "SELECT count(*) FROM payment_effects WHERE scope_id=? AND actor_ref=? AND"
                            + " kind=? AND completed_at>clock_timestamp()-interval '1 minute'",
                        Long.class,
                        scope,
                        actor.toString(),
                        kind)
                >= 30) throw new PaymentProblem(RATE_LIMITED);
    }

    public void quota(UUID scope) {
        if (jdbc.queryForObject(
                                "SELECT count(*) FROM payment_effects WHERE scope_id=? AND"
                                        + " completed_at>clock_timestamp()-interval '1 minute'",
                                Long.class,
                                scope)
                        >= 2000
                || jdbc.queryForObject(
                                "SELECT count(*) FROM payment_effects WHERE scope_id=?",
                                Long.class,
                                scope)
                        >= 10000) throw new PaymentProblem(RATE_LIMITED);
    }
}
