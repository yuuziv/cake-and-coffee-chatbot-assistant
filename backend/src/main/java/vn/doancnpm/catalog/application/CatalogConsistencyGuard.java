package vn.doancnpm.catalog.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Every Catalog writer enters before any aggregate lock; Cart readers enter shared first. */
@Component
public class CatalogConsistencyGuard {
    private final JdbcTemplate jdbc;
    private final vn.doancnpm.identity.application.IdentityWriteFence identity;
    public CatalogConsistencyGuard(JdbcTemplate jdbc, vn.doancnpm.identity.application.IdentityWriteFence identity) { this.jdbc = jdbc; this.identity = identity; }
    @Transactional(propagation = Propagation.MANDATORY)
    public void shared() { jdbc.queryForObject("SELECT singleton FROM catalog_consistency_guard WHERE singleton FOR SHARE", Boolean.class); }
    /** User first: keep revocation serialized until the catalog transaction commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void exclusive(org.springframework.security.core.Authentication auth) {
        identity.lock(auth, java.util.Set.of());
        identity.requirePermission(auth, "CATALOG_MANAGE");
        exclusive();
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void exclusive() { jdbc.queryForObject("SELECT singleton FROM catalog_consistency_guard WHERE singleton FOR UPDATE", Boolean.class); }
}
