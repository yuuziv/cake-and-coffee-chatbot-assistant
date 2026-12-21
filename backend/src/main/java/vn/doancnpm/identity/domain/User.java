package vn.doancnpm.identity.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity @Table(name = "users")
public class User {
    @Id private UUID id;
    @Column(nullable = false, unique = true, length = 254) private String email;
    @Column(name = "password_hash", nullable = false, length = 255) private String passwordHash;
    @Column(name = "display_name", nullable = false, length = 120) private String displayName;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 24) private AccountStatus status;
    @Column(name = "email_verified_at") private Instant emailVerifiedAt;
    @Column(name = "security_epoch", nullable = false) private long securityEpoch;
    @Version private Long version;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @ManyToMany
    @JoinTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"),
        inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    protected User() {}
    public User(String email, String passwordHash, String displayName, AccountStatus status, Set<Role> roles, Instant now) {
        this.id = UUID.randomUUID();
        this.email = EmailAddress.normalize(email);
        this.passwordHash = passwordHash;
        this.displayName = displayName.strip();
        this.status = status;
        this.roles.addAll(roles);
        this.createdAt = now;
    }
    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getDisplayName() { return displayName; }
    public AccountStatus getStatus() { return status; }
    public Instant getEmailVerifiedAt() { return emailVerifiedAt; }
    public long getSecurityEpoch() { return securityEpoch; }
    // Preserve null until persistence: Spring Data uses it to distinguish a new assigned-UUID entity from a merge.
    public Long getVersion() { return version; }
    public Set<Role> getRoles() { return Set.copyOf(roles); }
    public void changeRoles(Set<Role> roles) {
        this.roles.clear(); this.roles.addAll(roles); securityEpoch++;
    }
    public void changeStatus(AccountStatus status) { this.status = status; securityEpoch++; }
    public void verifyEmail(Instant now) {
        emailVerifiedAt = now;
        if (status == AccountStatus.PENDING_VERIFICATION) status = AccountStatus.ACTIVE;
        securityEpoch++;
    }
    public void changePassword(String encoded) { passwordHash = encoded; securityEpoch++; }
    public void changeDisplayName(String displayName) { this.displayName = displayName.strip(); }
}
