package vn.doancnpm.identity.application;

import org.springframework.data.domain.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import vn.doancnpm.common.pagination.PaginationBounds;
import vn.doancnpm.identity.domain.*;
import vn.doancnpm.identity.infrastructure.*;
import java.time.Clock;
import java.util.*;

@Service
public class IdentityService {
    public record UserPage(List<UserView> items, int page, int size, long totalElements, int totalPages) {}
    private final StoreBusinessAuthority business;
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder encoder;
    private final PermissionService permissions;
    private final AuditWriter audit;
    private final RoleAssignmentPolicy roleAssignments;
    private final Clock clock;
    private final IdentityWriteFence writeFence;
    private final List<IdentityEligibilityListener> eligibilityListeners;
    public IdentityService(UserRepository users, RoleRepository roles, PasswordEncoder encoder,
                           PermissionService permissions, AuditWriter audit, Clock clock, RoleAssignmentPolicy roleAssignments, IdentityWriteFence writeFence, List<IdentityEligibilityListener> eligibilityListeners, StoreBusinessAuthority business) {
        this.business=business;
        this.users = users; this.roles = roles; this.encoder = encoder; this.permissions = permissions; this.audit = audit; this.clock = clock;
        this.roleAssignments = roleAssignments; this.writeFence=writeFence; this.eligibilityListeners=List.copyOf(eligibilityListeners);
    }
    @Transactional(readOnly = true)
    public UserView current(Authentication auth) { return UserView.from(requireUser(permissions.actor(auth))); }

    @Transactional(readOnly = true)
    public UserView get(UUID id, Authentication auth) {
        if (!permissions.has(auth, "IDENTITY_USERS_READ")
            && !(permissions.has(auth, "IDENTITY_SELF_READ") && permissions.owns(auth, id))) {
            audit.security(permissions.actor(auth), "IDENTITY_OWNERSHIP_DENIED", "DENIED");
            throw new IdentityProblem(IdentityProblem.Code.NOT_FOUND);
        }
        return UserView.from(requireUser(id));
    }
    @PreAuthorize("@permissionService.has(authentication, 'IDENTITY_USERS_READ')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserPage list(int page, int size) {
        if (!PaginationBounds.valid(page,size)) throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        Page<UUID> result = users.findPageIds(PageRequest.of(page, size, Sort.by("id")));
        Map<UUID,User> loaded=new HashMap<>();
        if(!result.isEmpty()) users.findWithGrantsByIds(result.getContent()).forEach(user->loaded.put(user.getId(),user));
        // Preserve PostgreSQL UUID order from the ID page, not the unordered graph query or Java's signed UUID comparison.
        return new UserPage(result.stream().map(id->UserView.from(loaded.get(id))).toList(), page, size, result.getTotalElements(), result.getTotalPages());
    }
    @PreAuthorize("@permissionService.has(authentication, 'IDENTITY_USERS_CREATE')")
    @Transactional
    public UserView create(String email, String password, String displayName, Set<String> roleCodes, Authentication auth) {
        writeFence.lock(auth, Set.of());
        writeFence.requirePermission(auth, "IDENTITY_USERS_CREATE");
        business.protectTechnicalActor(permissions.actor(auth));
        PasswordPolicy.validate(password);
        String normalized = EmailAddress.normalize(email);
        if (users.findByEmail(normalized).isPresent()) throw new IdentityProblem(IdentityProblem.Code.CONFLICT);
        Set<Role> assigned = resolveRoles(roleCodes);
        requireOrdinaryRoleChanges(Set.of(), assigned, null, auth);
        // Provisioning proves the administrator's authority, not ownership of the recipient's mailbox.
        User user = new User(normalized, encoder.encode(password), displayName, AccountStatus.PENDING_VERIFICATION, assigned, clock.instant());
        user = users.saveAndFlush(user);
        UUID actor = permissions.actor(auth);
        audit.mutation(actor, "USER_CREATED", user.getId(), null);
        UUID createdId = user.getId();
        user.getRoles().stream().map(Role::getCode).sorted().forEach(code -> audit.mutation(actor, "ROLE_GRANTED:" + code, createdId, "Initial assignment"));
        return UserView.from(user);
    }
    @PreAuthorize("@permissionService.has(authentication, 'IDENTITY_ROLES_ASSIGN')")
    @Transactional
    public UserView changeRoles(UUID id, Set<String> requested, String reason, long version, Authentication auth) {
        String note = auditNote(reason);
        writeFence.lock(auth, Set.of(id));
        writeFence.requirePermission(auth, "IDENTITY_ROLES_ASSIGN");
        business.protectTechnicalActor(permissions.actor(auth));
        business.protectIdentity(id);
        User user = locked(id, version);
        Set<Role> desired = resolveRoles(requested);
        requireOrdinaryRoleChanges(user.getRoles(), desired, id, auth);
        Set<String> before = new HashSet<>(); user.getRoles().forEach(role -> before.add(role.getCode()));
        if (before.equals(requested)) return UserView.from(user);
        user.changeRoles(desired);
        users.flush();
        eligibilityListeners.forEach(listener -> listener.eligibilityChanged(permissions.actor(auth), id));
        UUID actor = permissions.actor(auth);
        requested.stream().filter(code -> !before.contains(code)).sorted()
            .forEach(code -> audit.mutation(actor, "ROLE_GRANTED:" + code, id, note));
        before.stream().filter(code -> !requested.contains(code)).sorted()
            .forEach(code -> audit.mutation(actor, "ROLE_REVOKED:" + code, id, note));
        return UserView.from(user);
    }
    @PreAuthorize("@permissionService.has(authentication, 'IDENTITY_USERS_STATUS')")
    @Transactional
    public UserView changeStatus(UUID id, AccountStatus status, String reason, long version, Authentication auth) {
        String note = auditNote(reason);
        writeFence.lock(auth, Set.of(id));
        writeFence.requirePermission(auth, "IDENTITY_USERS_STATUS");
        business.protectTechnicalActor(permissions.actor(auth));
        if (status == AccountStatus.PENDING_VERIFICATION) throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        business.protectIdentity(id);
        User user = locked(id, version);
        if (status == AccountStatus.ACTIVE && user.getEmailVerifiedAt() == null)
            throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        if (user.getStatus() != status) {
            user.changeStatus(status); users.flush();
            eligibilityListeners.forEach(listener -> listener.eligibilityChanged(permissions.actor(auth), id));
            audit.mutation(permissions.actor(auth), "USER_STATUS:" + status, id, note);
        }
        return UserView.from(user);
    }
    private User locked(UUID id, long version) {
        User user = users.lockById(id).orElseThrow(() -> new IdentityProblem(IdentityProblem.Code.NOT_FOUND));
        if (user.getVersion() != version) throw new IdentityProblem(IdentityProblem.Code.CONFLICT);
        return user;
    }
    private void requireOrdinaryRoleChanges(Set<Role> before, Set<Role> after, UUID target, Authentication auth) {
        if (!roleAssignments.permits(before, after)) {
            // Separate transaction preserves DENIED evidence while the enclosing mutation rolls back.
            audit.roleAssignmentDenied(permissions.actor(auth), target);
            throw new IdentityProblem(IdentityProblem.Code.ROLE_APPROVAL_REQUIRED);
        }
    }
    private String auditNote(String reason) {
        if (reason == null || reason.isBlank()) return "Thay đổi quản trị được ghi tự động";
        if (reason.length() > 500 || reason.codePoints().anyMatch(Character::isISOControl))
            throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        return reason.strip();
    }
    private User requireUser(UUID id) { return users.findById(id).orElseThrow(() -> new IdentityProblem(IdentityProblem.Code.NOT_FOUND)); }
    private Set<Role> resolveRoles(Set<String> codes) {
        var selected = new HashSet<>(roles.findByCodeIn(codes));
        if (selected.size() != codes.size()) throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        return selected;
    }
}
