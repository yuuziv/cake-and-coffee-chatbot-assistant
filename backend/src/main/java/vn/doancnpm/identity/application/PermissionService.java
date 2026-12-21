package vn.doancnpm.identity.application;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.domain.AccountStatus;
import vn.doancnpm.identity.infrastructure.UserRepository;
import vn.doancnpm.identity.security.IdentityPrincipal;
import java.util.UUID;

@Service("permissionService")
public class PermissionService {
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final UserRepository users;
    public PermissionService(UserRepository users, org.springframework.jdbc.core.JdbcTemplate db) { this.users = users;this.db=db; }
    @Transactional(readOnly = true)
    public boolean has(Authentication authentication, String permission) {
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) return false;
        var policy=new vn.doancnpm.ownersecurity.OwnerSecurityPolicy(db);
        if(policy.bound(principal.id())&&!policy.active(principal.id()))return false;
        boolean base=users.findById(principal.id())
            .filter(user -> user.getStatus() == AccountStatus.ACTIVE && user.getSecurityEpoch() == principal.securityEpoch())
            .map(user -> user.getRoles().stream().flatMap(role -> role.getPermissions().stream())
                .anyMatch(grant -> grant.getCode().equals(permission))).orElse(false);
        if(base)return true;
        var request=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if(!(request instanceof org.springframework.web.context.request.ServletRequestAttributes a))return false;
        String path=a.getRequest().getRequestURI();
        if(!(path.startsWith("/api/v1/mvp/")||path.startsWith("/api/v1/staff/order-requests")))return false;
        return users.findById(principal.id()).filter(u->u.getStatus()==AccountStatus.ACTIVE&&u.getSecurityEpoch()==principal.securityEpoch()).isPresent()
            && Boolean.TRUE.equals(db.queryForObject("SELECT to_regprocedure('store_job_permission(uuid,text)') IS NOT NULL",Boolean.class))
            && Boolean.TRUE.equals(db.queryForObject("SELECT store_job_permission(?,?)",Boolean.class,principal.id(),permission));
    }
    public boolean owns(Authentication authentication, UUID resourceOwner) {
        return authentication != null && authentication.isAuthenticated() && authentication.getPrincipal() instanceof IdentityPrincipal principal
            && principal.id().equals(resourceOwner);
    }
    public UUID actor(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated() && authentication.getPrincipal() instanceof IdentityPrincipal principal) return principal.id();
        throw new org.springframework.security.authentication.AuthenticationCredentialsNotFoundException("Authentication required");
    }
}
