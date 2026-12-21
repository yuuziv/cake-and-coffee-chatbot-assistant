package vn.doancnpm.delivery.authority.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityEligibilityListener;

/** No grant minting. Identity has already fenced Users before this O lock. */
@Component
public class AuthorityEligibilityListener implements IdentityEligibilityListener {
    private final JdbcTemplate jdbc;
    private final BusinessAudit audit;
    public AuthorityEligibilityListener(JdbcTemplate jdbc, BusinessAudit audit) { this.jdbc=jdbc; this.audit=audit; }
    @Override @Transactional(propagation=Propagation.MANDATORY)
    public void eligibilityChanged(UUID actor, UUID subject) {
        // Avoid serializing ordinary Identity writes when no delivery grants exist.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_authority_grants WHERE subject_id=? AND revoked_at IS NULL)",Boolean.class,subject))) return;
        jdbc.queryForObject("SELECT singleton FROM delivery_authority_guard WHERE singleton FOR UPDATE",Boolean.class);
        var revoked=jdbc.queryForList("SELECT g.id FROM delivery_authority_grants g WHERE g.subject_id=? AND g.revoked_at IS NULL AND (NOT EXISTS(SELECT 1 FROM users u WHERE u.id=g.subject_id AND u.status='ACTIVE') OR NOT EXISTS(SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=g.subject_id AND r.code=g.required_role)) ORDER BY g.id FOR UPDATE",UUID.class,subject);
        for (UUID id:revoked) {
            jdbc.update("UPDATE delivery_authority_grants SET revoked_at=clock_timestamp() WHERE id=? AND revoked_at IS NULL",id);
            audit.record(actor,"AUTHORITY_ELIGIBILITY_REVOKED","DELIVERY_GRANT",id,"Identity eligibility changed");
        }
    }
}
