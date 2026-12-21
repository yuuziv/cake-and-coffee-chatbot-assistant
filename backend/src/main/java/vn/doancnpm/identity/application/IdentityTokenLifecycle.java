package vn.doancnpm.identity.application;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.domain.*;
import vn.doancnpm.identity.infrastructure.*;
import vn.doancnpm.identity.security.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;

@Service
public class IdentityTokenLifecycle {
    public record Delivery(UUID tokenId, String recipient, TokenPurpose purpose, String token) {
        @Override public String toString() { return "IdentityTokenDelivery[redacted]"; }
    }
    private final vn.doancnpm.ownersecurity.OwnerSecurityPolicy ownerPolicy;
    private final UserRepository users;
    private final RoleRepository roles;
    private final IdentityTokenRepository tokens;
    private final PasswordEncoder encoder;
    private final AuditWriter audit;
    private final Clock clock;
    private final IdentitySecurityProperties properties;
    private final SecureRandom random = new SecureRandom();
    public IdentityTokenLifecycle(UserRepository users, RoleRepository roles, IdentityTokenRepository tokens,
                                  PasswordEncoder encoder, AuditWriter audit, Clock clock, IdentitySecurityProperties properties,vn.doancnpm.ownersecurity.OwnerSecurityPolicy ownerPolicy) {this.ownerPolicy=ownerPolicy;
        this.users = users; this.roles = roles; this.tokens = tokens; this.encoder = encoder; this.audit = audit; this.clock = clock; this.properties = properties;
    }
    @Transactional
    public Optional<Delivery> register(String email, String password, String name) {
        PasswordPolicy.validate(password);
        // Encode for duplicates too; never overwrite a registered identity or reveal it in the response.
        String encoded = encoder.encode(password);
        if (users.findByEmail(email).isPresent()) return Optional.empty();
        Role customer = roles.findByCode("CUSTOMER").orElseThrow();
        User user = users.saveAndFlush(new User(email, encoded, name, AccountStatus.PENDING_VERIFICATION, Set.of(customer), clock.instant()));
        audit.mutation(null, "CUSTOMER_REGISTERED", user.getId(), null);
        audit.mutation(null, "ROLE_GRANTED:CUSTOMER", user.getId(), "Self registration");
        return Optional.of(issue(user, TokenPurpose.EMAIL_VERIFICATION));
    }
    @Transactional
    public Optional<Delivery> request(String email, TokenPurpose purpose) {
        var candidate = users.findIdByEmail(email);
        if (candidate.isEmpty()) return Optional.empty();
        User user = users.lockById(candidate.get()).orElseThrow();
        if(ownerPolicy.bound(user.getId())&&(purpose!=TokenPurpose.PASSWORD_RESET||!ownerPolicy.active(user.getId())))return Optional.empty();
        if (user.getStatus() == AccountStatus.DISABLED) return Optional.empty();
        if (purpose == TokenPurpose.PASSWORD_RESET
            && (user.getStatus() != AccountStatus.ACTIVE || user.getEmailVerifiedAt() == null)) return Optional.empty();
        if (purpose == TokenPurpose.EMAIL_VERIFICATION && user.getEmailVerifiedAt() != null) return Optional.empty();
        return Optional.of(issue(user, purpose));
    }
    private Delivery issue(User user, TokenPurpose purpose) {
        Instant now = clock.instant();
        tokens.retireUnused(user.getId(), purpose, now);
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long ttl = purpose == TokenPurpose.EMAIL_VERIFICATION ? properties.verificationTtlSeconds() : properties.resetTtlSeconds();
        IdentityToken token = tokens.saveAndFlush(new IdentityToken(user.getId(), purpose, LoginRateLimiter.key(raw), user.getSecurityEpoch(), now, now.plusSeconds(ttl)));
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        UUID actor = auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof IdentityPrincipal principal ? principal.id() : null;
        audit.mutation(actor, purpose + "_REQUESTED", user.getId(), null);
        return new Delivery(token.getId(), user.getEmail(), purpose, raw);
    }
    @Transactional(readOnly = true)
    public boolean registered(String email) { return users.findByEmail(email).isPresent(); }
    @Transactional
    public void confirm(String raw, TokenPurpose purpose, String newPassword) {
        if (purpose == TokenPurpose.PASSWORD_RESET) PasswordPolicy.validate(newPassword);
        var candidate = tokens.referenceByHash(LoginRateLimiter.key(raw)).orElseThrow(this::invalidToken);
        // Stable user -> token lock order also serializes reset/reissue/disable races.
        User user = users.lockById(candidate.getUserId()).orElseThrow(this::invalidToken);
        IdentityToken token = tokens.lockById(candidate.getId()).orElseThrow(this::invalidToken);
        if(ownerPolicy.bound(user.getId())){if(purpose!=TokenPurpose.PASSWORD_RESET||!ownerPolicy.active(user.getId()))throw invalidToken();ownerPolicy.validateNewPassword(user.getId(),newPassword);}
        if (token.getPurpose() != purpose || !token.usableAt(clock.instant()) || token.getIssuedEpoch() != user.getSecurityEpoch()
            || user.getStatus() == AccountStatus.DISABLED) throw invalidToken();
        if (purpose == TokenPurpose.PASSWORD_RESET) {
            if (user.getStatus() != AccountStatus.ACTIVE || user.getEmailVerifiedAt() == null) throw invalidToken();
            user.changePassword(encoder.encode(newPassword));
        } else {
            if (user.getEmailVerifiedAt() != null) throw invalidToken();
            user.verifyEmail(clock.instant());
        }
        token.consume(clock.instant());
        users.flush(); tokens.flush();
        audit.mutation(user.getId(), purpose + "_CONFIRMED", user.getId(), "Verified single-use channel credential");
    }
    @Transactional
    public void deliveryFailed(UUID tokenId) {
        IdentityToken token = tokens.lockById(tokenId).orElseThrow(this::invalidToken);
        token.consume(clock.instant());
        audit.deliveryFailure(token.getUserId());
    }
    private IdentityProblem invalidToken() { return new IdentityProblem(IdentityProblem.Code.INVALID_TOKEN); }
}
