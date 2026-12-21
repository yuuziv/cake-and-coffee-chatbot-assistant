package vn.doancnpm.identity.security;

import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

@Component
public class LoginRateLimiter {
    private record Bucket(Instant expiresAt, int count) {}
    private final Map<String, Bucket> buckets = new HashMap<>();
    private final Clock clock;
    private final IdentitySecurityProperties properties;
    public LoginRateLimiter(Clock clock, IdentitySecurityProperties properties) {
        this.clock = clock; this.properties = properties;
    }
    public synchronized boolean acquire(String operation, String identifier, String address) {
        Instant now = clock.instant();
        buckets.values().removeIf(bucket -> !now.isBefore(bucket.expiresAt()));
        String account = key(operation + ":account:" + identifier);
        String source = key(operation + ":address:" + address);
        int required = (buckets.containsKey(account) ? 0 : 1) + (buckets.containsKey(source) ? 0 : 1);
        if (buckets.size() + required > properties.maxBuckets()) return false;
        boolean allowed = count(account) < properties.loginMaxAttempts() && count(source) < properties.addressMaxAttempts();
        // Rejected attempts must not extend expiry indefinitely, or grow counters without bound.
        if (allowed) { increment(account, now); increment(source, now); }
        return allowed;
    }
    public synchronized void loginSucceeded(String normalizedEmail) { buckets.remove(key("login:account:" + normalizedEmail)); }
    public long retryAfterSeconds() { return properties.windowSeconds(); }
    private int count(String key) { Bucket value = buckets.get(key); return value == null ? 0 : value.count(); }
    private void increment(String key, Instant now) {
        Bucket old = buckets.get(key);
        buckets.put(key, new Bucket(old == null ? now.plusSeconds(properties.windowSeconds()) : old.expiresAt(), count(key) + 1));
    }
    public static String key(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }
}
