package vn.doancnpm.identity.security;

import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import vn.doancnpm.identity.domain.User;
import java.io.Serial;
import java.io.Serializable;
import java.util.*;

public final class IdentityPrincipal implements UserDetails, CredentialsContainer, Serializable {
    @Serial private static final long serialVersionUID = 1L;
    private final UUID id;
    private final String email;
    private final long securityEpoch;
    private final Set<String> permissions;
    private String password;

    public IdentityPrincipal(User user) {
        id = user.getId(); email = user.getEmail(); securityEpoch = user.getSecurityEpoch();
        password = user.getPasswordHash();
        var codes = new HashSet<String>();
        user.getRoles().forEach(role -> role.getPermissions().forEach(permission -> codes.add(permission.getCode())));
        permissions = Set.copyOf(codes);
    }
    public UUID id() { return id; }
    public long securityEpoch() { return securityEpoch; }
    public Set<String> permissions() { return permissions; }
    @Override public String getUsername() { return email; }
    @Override public String getPassword() { return password; }
    @Override public Collection<SimpleGrantedAuthority> getAuthorities() {
        return permissions.stream().sorted().map(SimpleGrantedAuthority::new).toList();
    }
    @Override public void eraseCredentials() { password = null; }
    @Override public String toString() { return "IdentityPrincipal[redacted]"; }
}
