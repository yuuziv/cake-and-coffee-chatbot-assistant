package vn.doancnpm.identity.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "identity_tokens")
public class IdentityToken {
    @Id private UUID id;
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 24) private TokenPurpose purpose;
    @Column(name = "token_hash", nullable = false, unique = true, length = 64) private String tokenHash;
    @Column(name = "issued_epoch", nullable = false) private long issuedEpoch;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "consumed_at") private Instant consumedAt;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    protected IdentityToken() {}
    public IdentityToken(UUID userId, TokenPurpose purpose, String tokenHash, long issuedEpoch, Instant now, Instant expiry) {
        id = UUID.randomUUID(); this.userId = userId; this.purpose = purpose; this.tokenHash = tokenHash;
        this.issuedEpoch = issuedEpoch; createdAt = now; expiresAt = expiry;
    }
    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public TokenPurpose getPurpose() { return purpose; }
    public long getIssuedEpoch() { return issuedEpoch; }
    public boolean usableAt(Instant now) { return consumedAt == null && now.isBefore(expiresAt); }
    public void consume(Instant now) { if (consumedAt == null) consumedAt = now; }
}
