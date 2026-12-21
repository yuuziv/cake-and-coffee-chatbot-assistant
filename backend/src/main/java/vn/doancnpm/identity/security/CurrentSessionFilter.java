package vn.doancnpm.identity.security;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.doancnpm.identity.application.AuditWriter;
import vn.doancnpm.identity.domain.AccountStatus;
import vn.doancnpm.identity.infrastructure.UserRepository;
import java.io.IOException;

public class CurrentSessionFilter extends OncePerRequestFilter {
    private final UserRepository users;
    private final AuditWriter audit;
    public CurrentSessionFilter(UserRepository users, AuditWriter audit) { this.users = users; this.audit = audit; }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof IdentityPrincipal principal) {
            boolean valid = users.findById(principal.id()).filter(user -> user.getStatus() == AccountStatus.ACTIVE
                && user.getSecurityEpoch() == principal.securityEpoch()).isPresent();
            if (!valid) {
                var session = request.getSession(false);
                if (session != null) session.invalidate();
                SecurityContextHolder.clearContext();
                new CookieClearingLogoutHandler("JSESSIONID").logout(request, response, authentication);
                audit.security(principal.id(), "SESSION_REVOKED", "SUCCESS");
            }
        }
        chain.doFilter(request, response);
    }
}
