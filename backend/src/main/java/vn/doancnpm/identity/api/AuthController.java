package vn.doancnpm.identity.api;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.domain.TokenPurpose;

@RestController @RequestMapping("/api/v1/auth")
public class AuthController {
    public record CsrfView(String token, String headerName, String parameterName) {
        @Override public String toString() { return "CsrfView[redacted]"; }
    }
    public record Accepted(String code) {}
    private final vn.doancnpm.ownersecurity.OwnerSecurityPolicy ownerPolicy;
    private final AuthenticationService authentication;
    private final IdentityService identity;
    private final RecoveryService recovery;
    private final SessionAuthenticationStrategy sessions;
    private final HttpSessionSecurityContextRepository contexts;
    private final AuditWriter audit;
    private final java.util.List<SessionLoginListener> loginListeners;
    public AuthController(AuthenticationService authentication, IdentityService identity, RecoveryService recovery,
                          SessionAuthenticationStrategy sessions, HttpSessionSecurityContextRepository contexts, AuditWriter audit, java.util.List<SessionLoginListener> loginListeners,vn.doancnpm.ownersecurity.OwnerSecurityPolicy ownerPolicy) {this.ownerPolicy=ownerPolicy;
        this.authentication = authentication; this.identity = identity; this.recovery = recovery; this.sessions = sessions; this.contexts = contexts; this.audit = audit; this.loginListeners=loginListeners;
    }
    @GetMapping("/csrf")
    public ResponseEntity<CsrfView> csrf(HttpServletRequest request) {
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new CsrfView(token.getToken(), token.getHeaderName(), token.getParameterName()));
    }
    @PostMapping("/login")
    public ResponseEntity<UserView> login(@Valid @RequestBody IdentityRequests.Login body, HttpServletRequest request, HttpServletResponse response) {
        boolean replacingIdentity=SecurityContextHolder.getContext().getAuthentication()!=null
            && SecurityContextHolder.getContext().getAuthentication().getPrincipal() instanceof vn.doancnpm.identity.security.IdentityPrincipal;
        var auth = authentication.authenticate(body.email(), body.password(), request.getRemoteAddr());
        try {
            sessions.onAuthentication(auth, request, response);
            var context = SecurityContextHolder.createEmptyContext(); context.setAuthentication(auth);
            SecurityContextHolder.setContext(context); contexts.saveContext(context, request, response);
            UserView user = identity.current(auth);
            if(!ownerPolicy.bound(user.id())||ownerPolicy.active(user.id()))for(var listener:loginListeners) listener.authenticated(request.getSession(),auth,replacingIdentity);
            audit.security(user.id(), "LOGIN_SUCCEEDED", "SUCCESS");
            if(ownerPolicy.bound(user.id())&&!ownerPolicy.active(user.id()))response.setHeader("X-Owner-Security-Status","OWNER_EMAIL_ENROLLMENT_REQUIRED");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(user);
        } catch (RuntimeException failure) {
            // An audit/session failure must never leave a usable authenticated session behind a failed response.
            var session = request.getSession(false);
            if (session != null) session.invalidate();
            SecurityContextHolder.clearContext();
            new org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler("JSESSIONID").logout(request, response, auth);
            throw failure;
        }
    }
    @GetMapping("/me")
    public ResponseEntity<UserView> me(Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(identity.current(auth));
    }
    @PostMapping("/register")
    public ResponseEntity<Accepted> register(@Valid @RequestBody IdentityRequests.Register body, HttpServletRequest request) {
        recovery.register(body.email(), body.password(), body.displayName(), request.getRemoteAddr()); return accepted();
    }
    @PostMapping("/email-verification/request")
    public ResponseEntity<Accepted> verification(@Valid @RequestBody IdentityRequests.Email body, HttpServletRequest request) {
        recovery.request(body.email(), TokenPurpose.EMAIL_VERIFICATION, request.getRemoteAddr()); return accepted();
    }
    @PostMapping("/password-reset/request")
    public ResponseEntity<Accepted> resetRequest(@Valid @RequestBody IdentityRequests.Email body, HttpServletRequest request) {
        recovery.request(body.email(), TokenPurpose.PASSWORD_RESET, request.getRemoteAddr()); return accepted();
    }
    @PostMapping("/email-verification/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verify(@Valid @RequestBody IdentityRequests.Token body, HttpServletRequest request) {
        recovery.confirm(body.token(), TokenPurpose.EMAIL_VERIFICATION, null, request.getRemoteAddr());
    }
    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@Valid @RequestBody IdentityRequests.Reset body, HttpServletRequest request) {
        recovery.confirm(body.token(), TokenPurpose.PASSWORD_RESET, body.newPassword(), request.getRemoteAddr());
    }
    private ResponseEntity<Accepted> accepted() {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(new Accepted("REQUEST_ACCEPTED"));
    }
}
