package vn.doancnpm.checkout.infrastructure;

import static vn.doancnpm.checkout.domain.CheckoutProblem.Code.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.domain.CheckoutProblem;

import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Repository
public class CheckoutStore {
    private final JdbcTemplate jdbc;
    private final CheckoutPolicy policy;
    private final JsonMapper json = JsonMapper.builder().build();

    public CheckoutStore(JdbcTemplate jdbc, CheckoutPolicy policy) {
        this.jdbc = jdbc;
        this.policy = policy;
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    public String json(Object value) {
        return json.writeValueAsString(value);
    }

    public <T> T decode(String value, Class<T> type) {
        return json.readValue(value, type);
    }

    public Map<String, Object> one(String sql, Object... args) {
        var r = jdbc.queryForList(sql, args);
        if (r.isEmpty()) throw new CheckoutProblem(NOT_FOUND);
        return r.getFirst();
    }

    public Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    /** Stable, actual DB time for a caller-owned read-only RR projection. Never client input. */
    public Instant snapshotTime() {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager
                        .isActualTransactionActive()
                || !org.springframework.transaction.support.TransactionSynchronizationManager
                        .isCurrentTransactionReadOnly()
                || !Integer.valueOf(4)
                        .equals(
                                org.springframework.transaction.support
                                        .TransactionSynchronizationManager
                                        .getCurrentTransactionIsolationLevel()))
            throw new IllegalStateException("Caller-owned read-only RR required");
        return jdbc.queryForObject("SELECT transaction_timestamp()", Timestamp.class).toInstant();
    }

    public static Timestamp ts(Instant value) {
        return Timestamp.from(value);
    }

    public static Instant time(Object value) {
        return value == null ? null : ((Timestamp) value).toInstant();
    }

    public static boolean same(String a, String b) {
        return a != null
                && b != null
                && MessageDigest.isEqual(
                        a.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        b.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    public void scope(CheckoutPolicy.Settings s) {
        var row = one("SELECT * FROM checkout_scopes WHERE id=?", s.scope());
        if (!s.inventoryScope().equals(row.get("inventory_scope"))
                || !s.resourceScope().equals(row.get("resource_scope")))
            throw new CheckoutProblem(FORBIDDEN);
    }

    public void grant(UUID actor, CheckoutPolicy.Settings s, String cap, boolean lock) {
        var rows =
                jdbc.queryForList(
                        "SELECT g.* FROM checkout_grants g JOIN users u ON u.id=g.subject_id WHERE"
                            + " g.scope_id=? AND g.subject_id=? AND g.capability=? AND"
                            + " u.status='ACTIVE' AND u.security_epoch=g.issued_epoch AND"
                            + " g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp()"
                            + " AND g.revoked_at IS NULL"
                                + (lock ? " FOR SHARE OF g" : ""),
                        s.scope(),
                        actor,
                        cap);
        if (rows.isEmpty()) throw new CheckoutProblem(FORBIDDEN);
    }

    public void readGrants(UUID actor, CheckoutPolicy.Settings s, boolean lock) {
        for (String table : List.of("inventory_grants", "resource_grants")) {
            UUID scope = table.equals("inventory_grants") ? s.inventoryScope() : s.resourceScope();
            if (jdbc.queryForList(
                            "SELECT g.id FROM "
                                    + table
                                    + " g JOIN users u ON u.id=g.subject_id WHERE g.scope_id=? AND"
                                    + " g.subject_id=? AND g.capability='B2_AVAILABILITY_READ' AND"
                                    + " u.status='ACTIVE' AND u.security_epoch=g.issued_epoch AND"
                                    + " g.created_at<=clock_timestamp() AND"
                                    + " g.valid_until>clock_timestamp() AND g.revoked_at IS NULL"
                                    + (lock ? " FOR SHARE OF g" : ""),
                            scope,
                            actor)
                    .isEmpty()) throw new CheckoutProblem(FORBIDDEN);
        }
    }

    public void machine(CheckoutPolicy.Settings s, boolean lock) {
        var rows =
                jdbc.queryForList(
                        "SELECT * FROM checkout_service_grants WHERE service_id=? AND scope_id=?"
                            + " AND created_at<=clock_timestamp() AND valid_until>clock_timestamp()"
                            + " AND revoked_at IS NULL"
                                + (lock ? " FOR SHARE" : ""),
                        s.expiryService(),
                        s.scope());
        if (rows.size() != 1
                || !same(
                        rows.getFirst().get("credential_mac").toString(),
                        policy.mac("c1:machine:v1", s.expiryService().toString())))
            throw new CheckoutProblem(FORBIDDEN);
    }

    public void machineThrough(CheckoutPolicy.Settings s, Instant deadline) {
        if (!Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM checkout_service_grants WHERE scope_id=? AND"
                                + " service_id=? AND revoked_at IS NULL AND valid_until>?)",
                        Boolean.class,
                        s.scope(),
                        s.expiryService(),
                        ts(deadline)))) throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);
    }

    private String domain(UUID scope, String actor, String op) {
        return "c1:key:v1:" + scope + ":" + actor + ":" + op;
    }

    public <T> Optional<T> replay(
            UUID scope, String actor, String op, String key, String body, Class<T> type) {
        String d = domain(scope, actor, op);
        var rows =
                jdbc.queryForList(
                        "SELECT * FROM checkout_receipts WHERE scope_id=? AND actor_ref=? AND"
                                + " kind=? AND key_mac=?",
                        scope,
                        actor,
                        op,
                        policy.mac(d, key));
        if (rows.isEmpty()) return Optional.empty();
        var r = rows.getFirst();
        if (!same(r.get("key_check").toString(), policy.mac(d + ":check", key))
                || !same(r.get("request_mac").toString(), policy.mac("c1:body:v1", body))
                || !same(r.get("body_check").toString(), policy.mac("c1:body:check:v1", body)))
            throw new CheckoutProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(decode(r.get("response").toString(), type));
    }

    public void receipt(
            UUID effect,
            UUID scope,
            String actor,
            String op,
            String key,
            String body,
            Object response) {
        String d = domain(scope, actor, op);
        jdbc.update(
                "INSERT INTO checkout_receipts VALUES (?,?,?,?,?,?,?,?::jsonb,?)",
                scope,
                actor,
                op,
                policy.mac(d, key),
                policy.mac(d + ":check", key),
                policy.mac("c1:body:v1", body),
                policy.mac("c1:body:check:v1", body),
                json(response),
                effect);
    }

    public void quota(UUID scope, String actor) {
        var r =
                jdbc.queryForMap(
                        "SELECT count(*) total,count(*) FILTER(WHERE"
                                + " completed_at>clock_timestamp()-interval '1 minute') recent FROM"
                                + " checkout_effects WHERE scope_id=? AND actor_ref=?",
                        scope,
                        actor);
        if (((Number) r.get("total")).longValue() >= 1000
                || ((Number) r.get("recent")).longValue() >= 30)
            throw new CheckoutProblem(RATE_LIMITED);
    }
}
