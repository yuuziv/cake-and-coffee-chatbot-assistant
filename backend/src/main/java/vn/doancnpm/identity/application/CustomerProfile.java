package vn.doancnpm.identity.application;

import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.identity.infrastructure.UserRepository;

/** Owner-approved name-only update; an independent User-first write transaction. */
@Service
public class CustomerProfile {
    private final IdentityWriteFence identity;
    private final UserRepository users;
    private final AuditWriter audit;
    private final TransactionTemplate write;

    public CustomerProfile(IdentityWriteFence identity, UserRepository users, AuditWriter audit,
                           PlatformTransactionManager transactions) {
        this.identity = identity; this.users = users; this.audit = audit;
        write = new TransactionTemplate(transactions);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        write.setTimeout(15);
    }

    public UserView update(Authentication auth, String displayName, long version) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Profile update requires a fresh outermost transaction");
        if (displayName == null || displayName.isBlank() || displayName.length() > 120 || version < 0)
            throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        String name = displayName.strip();
        return write.execute(tx -> {
            identity.lock(auth, Set.of());
            var id = identity.actor(auth);
            var user = users.lockById(id).orElseThrow(() -> new AccessDeniedException("Current customer required"));
            if (user.getEmailVerifiedAt() == null || user.getRoles().stream().noneMatch(role -> role.getCode().equals("CUSTOMER")))
                throw new AccessDeniedException("Verified customer required");
            if (user.getVersion() != version) throw new IdentityProblem(IdentityProblem.Code.CONFLICT);
            if (!user.getDisplayName().equals(name)) {
                user.changeDisplayName(name);
                users.flush();
                audit.mutation(id, "USER_PROFILE_UPDATED", id, null);
            }
            return UserView.from(user);
        });
    }
}
