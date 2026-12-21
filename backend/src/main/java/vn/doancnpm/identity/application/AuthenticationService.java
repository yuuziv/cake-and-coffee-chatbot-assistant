package vn.doancnpm.identity.application;

import org.springframework.security.authentication.*;
import org.springframework.security.core.*;
import org.springframework.stereotype.Service;
import vn.doancnpm.identity.domain.*;
import vn.doancnpm.identity.infrastructure.UserRepository;
import vn.doancnpm.identity.security.*;

@Service
public class AuthenticationService {
    private final AuthenticationManager manager;
    private final LoginRateLimiter limiter;
    private final AuditWriter audit;
    private final UserRepository users;
    public AuthenticationService(AuthenticationManager manager, LoginRateLimiter limiter, AuditWriter audit, UserRepository users) {
        this.manager = manager; this.limiter = limiter; this.audit = audit; this.users = users;
    }
    public Authentication authenticate(String email, String password, String address) {
        String normalized = EmailAddress.normalize(email);
        if (!limiter.acquire("login", normalized, address)) {
            audit.security(null, "LOGIN_THROTTLED", "DENIED");
            throw new IdentityProblem(IdentityProblem.Code.RATE_LIMITED);
        }
        try {
            PasswordPolicy.validate(password);
            var authentication = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(normalized, password));
            var principal = (IdentityPrincipal) authentication.getPrincipal();
            boolean current = users.findById(principal.id()).filter(user -> user.getStatus() == AccountStatus.ACTIVE
                && user.getSecurityEpoch() == principal.securityEpoch()).isPresent();
            if (!current) throw new BadCredentialsException("Invalid credentials");
            audit.security(principal.id(), "CREDENTIALS_VERIFIED", "SUCCESS");
            limiter.loginSucceeded(normalized);
            return authentication;
        } catch (AuthenticationException failure) {
            audit.security(null, "LOGIN_FAILED", "FAILURE");
            throw new BadCredentialsException("Invalid credentials");
        }
    }
}
