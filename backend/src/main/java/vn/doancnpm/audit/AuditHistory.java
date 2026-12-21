package vn.doancnpm.audit;

import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.identity.application.IdentityWriteFence;

/** Read-only metadata projection. Permission and data share one fresh PostgreSQL snapshot. */
@Service
public class AuditHistory {
    public record Reference(String kind, String value) {}
    public record Event(String id, Instant occurredAt, Reference actor, String action,
                        String resourceType, Reference resource, String outcome) {}
    public record Page(String domain, String coverage, List<Event> items, String nextAfter) {}
    public record Query(String domain, LocalDate from, LocalDate through, long after, int limit) {
        public Query {
            if (domain == null || !AuditEventRegistry.DOMAINS.containsKey(domain) || from == null || through == null
                || from.getYear() < 1 || through.getYear() > 9999 || through.isBefore(from)
                || ChronoUnit.DAYS.between(from, through) >= 31 || after < 0 || limit < 1 || limit > 100)
                throw new IllegalArgumentException("Invalid audit query");
        }
    }
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate jdbc;
    private final IdentityWriteFence identity;
    private final TransactionTemplate read;
    public AuditHistory(JdbcTemplate jdbc, IdentityWriteFence identity, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.identity = identity;
        read = new TransactionTemplate(manager); read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); read.setTimeout(10);
    }
    public Page read(Authentication auth, Query query) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Audit history requires a fresh outermost read transaction");
        Objects.requireNonNull(query);
        return read.execute(status -> {
            identity.requirePermission(auth, "AUDIT_" + query.domain() + "_READ");
            var pairs = AuditEventRegistry.DOMAINS.get(query.domain());
            var args = new ArrayList<Object>();
            args.add(Timestamp.from(query.from().atStartOfDay(ZONE).toInstant()));
            args.add(Timestamp.from(query.through().plusDays(1).atStartOfDay(ZONE).toInstant()));
            args.add(query.after());
            for (var pair : pairs) { args.add(pair.action()); args.add(pair.resource()); }
            args.add(query.limit() + 1);
            // No reason, metadata, trace or identity joins, even in the database projection.
            var rows = jdbc.query("SELECT id,occurred_at,actor_ref,action,resource_type,resource_ref,outcome"
                + " FROM audit_events WHERE occurred_at>=? AND occurred_at<? AND id>?"
                + " AND (action,resource_type) IN (" + String.join(",", Collections.nCopies(pairs.size(), "(?,?)")) + ")"
                + " AND outcome IN ('SUCCESS','FAILURE','DENIED') ORDER BY id LIMIT ?",
                (rs, n) -> new Event(Long.toString(rs.getLong("id")), rs.getTimestamp("occurred_at").toInstant(),
                    reference(rs.getString("actor_ref"), true), rs.getString("action"), rs.getString("resource_type"),
                    reference(rs.getString("resource_ref"), false), rs.getString("outcome")), args.toArray());
            boolean more = rows.size() > query.limit();
            var items = List.copyOf(rows.subList(0, Math.min(rows.size(), query.limit())));
            return new Page(query.domain(), AuditEventRegistry.COVERAGE, items,
                more ? items.getLast().id() : null);
        });
    }
    private static Reference reference(String value, boolean actor) {
        if (value != null && value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
            return new Reference("UUID", value);
        Set<String> known = actor ? Set.of("ANONYMOUS", "SYSTEM", "SYSTEM:IDENTITY_MAIL", "SYSTEM:LOCAL_BOOTSTRAP")
            : Set.of("ANONYMOUS", "NEW_ACCOUNT");
        return value != null && known.contains(value) ? new Reference("TECHNICAL", value) : new Reference("REDACTED", null);
    }
}
