package vn.doancnpm.identity.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.*;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import java.time.Clock;
import java.util.Map;

@Configuration @EnableConfigurationProperties(IdentitySecurityProperties.class)
public class IdentityConfiguration {
    @Bean Clock identityClock() { return Clock.systemUTC(); }
    @Bean PasswordEncoder passwordEncoder() {
        return new ResourceBoundPasswordEncoder(new DelegatingPasswordEncoder("argon2id", Map.of("argon2id", new Argon2PasswordEncoder(16,32,1,19456,2), "bcrypt", new BCryptPasswordEncoder(12))));
    }
}
