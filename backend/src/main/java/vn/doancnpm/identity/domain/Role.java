package vn.doancnpm.identity.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.util.Set;
import java.util.UUID;

@Entity @Table(name = "roles") @Immutable
public class Role {
    @Id private UUID id;
    @Column(nullable = false, unique = true, length = 40) private String code;
    @ManyToMany
    @JoinTable(name = "role_permissions", joinColumns = @JoinColumn(name = "role_id"),
        inverseJoinColumns = @JoinColumn(name = "permission_id"))
    private Set<Permission> permissions;
    protected Role() {}
    public UUID getId() { return id; }
    public String getCode() { return code; }
    public Set<Permission> getPermissions() { return Set.copyOf(permissions); }
    @Override public boolean equals(Object other) { return other instanceof Role role && id.equals(role.getId()); }
    @Override public int hashCode() { return id.hashCode(); }
}
