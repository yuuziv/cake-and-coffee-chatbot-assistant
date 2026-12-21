package vn.doancnpm.identity.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.UUID;

@Service
public class AuditWriter {
    private final JdbcTemplate jdbc;
    public AuditWriter(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @Transactional(propagation = Propagation.MANDATORY)
    public void mutation(UUID actor, String action, UUID target, String reason) {
        insert(actor == null ? "ANONYMOUS" : actor.toString(), action, "USER", target.toString(), "SUCCESS", reason);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void deliveryFailure(UUID target) { insert("SYSTEM:IDENTITY_MAIL", "IDENTITY_MAIL_FAILED", "USER", target.toString(), "FAILURE", null); }
    @Transactional(propagation = Propagation.MANDATORY)
    public void bootstrap(UUID target, String action) { insert("SYSTEM:LOCAL_BOOTSTRAP", action, "USER", target.toString(), "SUCCESS", "Explicit local-only initialization"); }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void security(UUID actor, String action, String outcome) {
        insert(actor == null ? "ANONYMOUS" : actor.toString(), action, "AUTHENTICATION", actor == null ? "ANONYMOUS" : actor.toString(), outcome, null);
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void roleAssignmentDenied(UUID actor, UUID target) {
        insert(actor.toString(), "ROLE_ASSIGNMENT_DENIED", target == null ? "USER_PROVISIONING" : "USER",
            target == null ? "NEW_ACCOUNT" : target.toString(), "DENIED", "Sensitive role approval policy unresolved");
    }
    private void insert(String actor, String action, String type, String target, String outcome, String reason) {
        jdbc.update("INSERT INTO audit_events(actor_ref, action, resource_type, resource_ref, outcome, reason, trace_ref) VALUES (?, ?, ?, ?, ?, ?, ?)",
            actor, action, type, target, outcome, reason, UUID.randomUUID().toString());
    }
}
