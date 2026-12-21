package vn.doancnpm.identity.application;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.security.IdentityPrincipal;

/** Shared User-first write boundary. Reads fresh scalar SQL, never a cached JPA graph. */
@Service
public class IdentityWriteFence {
    private final JdbcTemplate jdbc;
    public IdentityWriteFence(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public UUID actor(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof IdentityPrincipal p))
            throw new AccessDeniedException("Current identity required");
        return ((IdentityPrincipal) auth.getPrincipal()).id();
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void lock(Authentication auth, Collection<UUID> subjects) {
        jdbc.execute("SET LOCAL lock_timeout='5s'");
        jdbc.execute("SET LOCAL statement_timeout='15s'");
        var ids = new HashSet<UUID>(subjects); ids.add(actor(auth));
        if (ids.contains(null)) throw new IllegalArgumentException("Null fence identity");
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        // ORDER BY is PostgreSQL UUID order, not Java UUID's signed comparison.
        // Serialize identity writers without conflicting with FK checks from business rows.
        // Notifications can reference a customer after the transaction has locked an order.
        jdbc.queryForList("SELECT id FROM users WHERE id IN ("+placeholders+") ORDER BY id FOR NO KEY UPDATE", ids.toArray());
        requireCurrent(auth);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void requireCurrent(Authentication auth) {
        var principal = (IdentityPrincipal) requirePrincipal(auth);
        Boolean current = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE' AND security_epoch=?)",
            Boolean.class, principal.id(), principal.securityEpoch());
        if (!Boolean.TRUE.equals(current)) throw new AccessDeniedException("Current identity required");
    }
    private Object requirePrincipal(Authentication auth) { actor(auth); return auth.getPrincipal(); }
    @Transactional(propagation=Propagation.MANDATORY)
    public void requirePermission(Authentication auth, String permission) {
        requireCurrent(auth);
        requireOwnerEnrollment(actor(auth));
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=? AND p.code=?)", Boolean.class, actor(auth), permission)))
            throw new AccessDeniedException("Permission required");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public boolean normalPermission(UUID subject,String permission) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT store_job_permission(?,?)",Boolean.class,subject,permission));
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void requireNormalPermission(Authentication auth,String permission) {
        requireCurrent(auth);
        requireOwnerEnrollment(actor(auth));
        if(!normalPermission(actor(auth),permission))throw new AccessDeniedException("Current scoped job permission required");
    }
    private void requireOwnerEnrollment(UUID user){
        var policy=new vn.doancnpm.ownersecurity.OwnerSecurityPolicy(jdbc);
        if(policy.bound(user)&&!policy.active(user))throw new org.springframework.security.access.AccessDeniedException("Owner email enrollment required");
    }
}
