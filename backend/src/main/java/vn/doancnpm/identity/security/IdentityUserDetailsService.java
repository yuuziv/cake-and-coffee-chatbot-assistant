package vn.doancnpm.identity.security;

import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.domain.*;
import vn.doancnpm.identity.infrastructure.UserRepository;

@Service
public class IdentityUserDetailsService implements UserDetailsService {
    private final UserRepository users;
    public IdentityUserDetailsService(UserRepository users) { this.users = users; }
    @Override @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        // Disabled/pending accounts take the provider's same dummy-hash path as an unknown account.
        return users.findByEmail(EmailAddress.normalize(username))
            .filter(user -> user.getStatus() == AccountStatus.ACTIVE)
            .map(IdentityPrincipal::new)
            .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
    }
}
