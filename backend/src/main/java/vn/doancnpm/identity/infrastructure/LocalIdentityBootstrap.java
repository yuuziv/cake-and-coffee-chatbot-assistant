package vn.doancnpm.identity.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.domain.*;
import java.time.Clock;
import java.util.Set;

@Component @Profile("local") @ConditionalOnProperty(name = "identity.bootstrap.enabled", havingValue = "true")
public class LocalIdentityBootstrap implements ApplicationRunner {
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder encoder;
    private final AuditWriter audit;
    private final Clock clock;
    @Value("${identity.bootstrap.email:}") private String email;
    @Value("${identity.bootstrap.password:}") private String password;
    public LocalIdentityBootstrap(UserRepository users, RoleRepository roles, PasswordEncoder encoder, AuditWriter audit, Clock clock) {
        this.users = users; this.roles = roles; this.encoder = encoder; this.audit = audit; this.clock = clock;
    }
    @Override @Transactional public void run(ApplicationArguments args) {
        String normalized = EmailAddress.normalize(email);
        if (!normalized.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+") || normalized.length() > 254)
            throw new IllegalStateException("Configure a valid local bootstrap email");
        PasswordPolicy.validate(password);
        var existing = users.findByEmail(normalized);
        if (existing.isPresent()) {
            if (existing.get().getRoles().stream().noneMatch(role -> role.getCode().equals("SYSTEM_ADMIN")))
                throw new IllegalStateException("Existing identity cannot be elevated by bootstrap");
            return;
        }
        User user = users.saveAndFlush(new User(normalized, encoder.encode(password), "Local administrator", AccountStatus.ACTIVE,
            Set.of(roles.findByCode("SYSTEM_ADMIN").orElseThrow()), clock.instant()));
        audit.bootstrap(user.getId(), "LOCAL_ADMIN_BOOTSTRAPPED");
        audit.bootstrap(user.getId(), "ROLE_GRANTED:SYSTEM_ADMIN");
    }
}
