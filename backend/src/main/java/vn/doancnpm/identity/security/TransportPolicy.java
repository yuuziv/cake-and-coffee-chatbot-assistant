package vn.doancnpm.identity.security;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class TransportPolicy {
    private final boolean local;
    public TransportPolicy(Environment environment) {
        Set<String> profiles = Set.of(environment.getActiveProfiles());
        local = profiles.contains("local");
        if (!local && environment.getProperty("identity.bootstrap.enabled", Boolean.class, false))
            throw new IllegalStateException("Initial credential bootstrap is local-only");
        if (!"JSESSIONID".equals(environment.getProperty("server.servlet.session.cookie.name", "JSESSIONID"))
            || !"/".equals(environment.getProperty("server.servlet.session.cookie.path", "/")))
            throw new IllegalStateException("Session cookie name/path must match the logout contract");
        if (local && (profiles.contains("prod") || profiles.contains("production"))) throw new IllegalStateException("Local security cannot be used in production");
        if (local && !Set.of("127.0.0.1", "::1").contains(environment.getProperty("server.address", "")))
            throw new IllegalStateException("Local security requires a loopback listener");
        if (!environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class, true))
            throw new IllegalStateException("Session cookies must be HttpOnly");
        if (!local && !environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, true))
            throw new IllegalStateException("Nonlocal session cookies must be Secure");
        if (!Set.of("lax", "strict").contains(environment.getProperty("server.servlet.session.cookie.same-site", "lax").toLowerCase(Locale.ROOT)))
            throw new IllegalStateException("Session cookies require SameSite Lax or Strict");
    }
    public boolean allowsLocalHttp() { return local; }
}
