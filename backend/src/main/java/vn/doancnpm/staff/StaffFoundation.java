package vn.doancnpm.staff;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.common.pagination.PaginationBounds;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.resources.application.ResourcePolicy;
import vn.doancnpm.resources.domain.ResourceProblem;
import vn.doancnpm.resources.infrastructure.ResourceStore;
import static vn.doancnpm.resources.domain.ResourceProblem.Code.*;

/** R foundation only: no HRM, task release, dispatch writer, financial logic or automatic relinking. */
@Service
public class StaffFoundation {
    public enum State { ELIGIBLE, UNLINKED, FROZEN, ACCOUNT_INACTIVE, UNVERIFIED, RELINK_REQUIRED, PROVISIONING_REQUIRED }
    public record Member(UUID employeeId, UUID userId, long resourceVersion, Long userVersion,
                         Long issuedEpoch, Long currentEpoch, UUID linkEventId, Long linkVersion, State state) {}
    public record Page(List<Member> items, int page, int size, long totalElements) {}
    public record Provisioned(Member member, boolean roleAdded) {}
    private final JdbcTemplate jdbc;
    private final StaffPolicy policy;
    private final ResourcePolicy resourcesPolicy;
    private final ResourceStore resources;
    private final IdentityWriteFence identity;
    private final IdentityService identities;
    private final SchemaCompatibility schema;
    private final StaffAssignments assignments;
    private final TransactionTemplate read, write;

    public StaffFoundation(JdbcTemplate jdbc, StaffPolicy policy, ResourcePolicy resourcesPolicy,
            ResourceStore resources, IdentityWriteFence identity, IdentityService identities,
            SchemaCompatibility schema, StaffAssignments assignments, PlatformTransactionManager manager) {
        this.jdbc=jdbc; this.policy=policy; this.resourcesPolicy=resourcesPolicy; this.resources=resources;
        this.identity=identity; this.identities=identities; this.schema=schema; this.assignments=assignments;
        read=new TransactionTemplate(manager); read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); read.setTimeout(15);
        write=new TransactionTemplate(manager); write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED); write.setTimeout(15);
    }
    public boolean operationallyActivated() { return false; }
    private void outermost() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Staff foundation requires an outermost transaction");
    }
    private UUID scope() {
        UUID scope=policy.require().resourceScope();
        if (!scope.equals(resourcesPolicy.require().fixedScope())) throw new ResourceProblem(CONFIGURATION_UNAVAILABLE);
        try { schema.verify(jdbc); }
        catch (IllegalStateException e) { throw new ResourceProblem(CONFIGURATION_UNAVAILABLE); }
        return scope;
    }
    private static long number(Object value) { return ((Number)value).longValue(); }
    private static Long nullableNumber(Object value) { return value == null ? null : number(value); }
    private static final String MEMBERS = " FROM resources r LEFT JOIN resource_account_links l"
            + " ON l.resource_id=r.id AND l.scope_id=r.scope_id AND l.state='ACTIVE'"
            + " LEFT JOIN users u ON u.id=l.user_id WHERE r.scope_id=? AND r.kind='STAFF'";
    private static final String FIELDS = "SELECT r.id employee,r.version resource_version,r.frozen,"
            + " l.user_id,l.issued_epoch,l.event_id,l.version link_version,u.security_epoch,u.version user_version,u.status,u.email_verified_at,"
            + " EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id"
            + " JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=u.id"
            + " AND p.code='DELIVERY_ASSIGNED_UPDATE') delivery_capability";
    private Member member(Map<String,Object> r) {
        State state;
        if (Boolean.TRUE.equals(r.get("frozen"))) state=State.FROZEN;
        else if (r.get("user_id")==null) state=State.UNLINKED;
        else if (!"ACTIVE".equals(r.get("status"))) state=State.ACCOUNT_INACTIVE;
        else if (r.get("email_verified_at")==null) state=State.UNVERIFIED;
        else if (!Objects.equals(nullableNumber(r.get("issued_epoch")),nullableNumber(r.get("security_epoch")))) state=State.RELINK_REQUIRED;
        else if (!Boolean.TRUE.equals(r.get("delivery_capability"))) state=State.PROVISIONING_REQUIRED;
        else state=State.ELIGIBLE;
        return new Member((UUID)r.get("employee"),(UUID)r.get("user_id"),number(r.get("resource_version")),
                nullableNumber(r.get("user_version")),nullableNumber(r.get("issued_epoch")),nullableNumber(r.get("security_epoch")),
                (UUID)r.get("event_id"),nullableNumber(r.get("link_version")),state);
    }
    private Member target(UUID scope, UUID employee, UUID account) {
        if (employee==null || account==null) throw new ResourceProblem(INPUT_INVALID);
        var rows=jdbc.queryForList(FIELDS+MEMBERS+" AND r.id=? AND l.user_id=?",scope,employee,account);
        if (rows.size()!=1) throw new ResourceProblem(NOT_FOUND);
        return member(rows.getFirst());
    }
    /** Minimum personnel identifiers/versions only; a technical IAM administrator is not a roster reader. */
    public Page candidates(Authentication auth, int page, int size) {
        outermost();
        if (!PaginationBounds.valid(page,size)) throw new ResourceProblem(INPUT_INVALID);
        return read.execute(tx -> {
            identity.requireCurrent(auth); UUID scope=scope();
            resources.currentAccount(identity.actor(auth));
            resources.grant(identity.actor(auth),scope,"B2_AVAILABILITY_READ");
            long total=jdbc.queryForObject("SELECT count(*)"+MEMBERS,Long.class,scope);
            var items=jdbc.queryForList(FIELDS+MEMBERS+" ORDER BY r.id,l.user_id NULLS FIRST LIMIT ? OFFSET ?",
                    scope,size,(long)page*size).stream().map(this::member).toList();
            return new Page(items,page,size,total);
        });
    }
    /** State-based role provisioning through the existing audited Identity/version protocol. */
    public Provisioned provisionDelivery(Authentication auth, UUID employee, UUID account,
            long expectedResourceVersion, long expectedUserVersion, String reason) {
        outermost();
        if (employee==null || account==null || expectedResourceVersion<0 || expectedUserVersion<0
                || reason==null || reason.isBlank() || reason.length()>500) throw new ResourceProblem(INPUT_INVALID);
        return write.execute(tx -> {
            identity.lock(auth,Set.of(account)); identity.requirePermission(auth,"IDENTITY_ROLES_ASSIGN");
            resources.currentAccount(identity.actor(auth));
            UUID scope=scope(); resources.lockScope(scope);
            identity.requirePermission(auth,"IDENTITY_ROLES_ASSIGN");
            var before=target(scope,employee,account);
            if (before.resourceVersion()!=expectedResourceVersion || before.userVersion()!=expectedUserVersion)
                throw new ResourceProblem(REVISION_CONFLICT);
            if (before.state()!=State.ELIGIBLE && before.state()!=State.PROVISIONING_REQUIRED)
                throw new ResourceProblem(FORBIDDEN);
            if (before.state()==State.ELIGIBLE) return new Provisioned(before,false);
            Set<String> roles=new HashSet<>(jdbc.queryForList("SELECT r.code FROM roles r JOIN user_roles ur"
                    + " ON ur.role_id=r.id WHERE ur.user_id=?",String.class,account));
            roles.add("DELIVERY_STAFF");
            identities.changeRoles(account,roles,reason,expectedUserVersion,auth);
            // Identity bumps epoch. V8's old link is deliberately NOT revived or rewritten here.
            return new Provisioned(target(scope,employee,account),true);
        });
    }
    /** RR read authorization only. Future mutation owners must add their certified write/lock protocol. */
    public Member assignedDelivery(Authentication auth, UUID assignmentId) {
        outermost();
        if (assignmentId==null) throw new ResourceProblem(INPUT_INVALID);
        return read.execute(tx -> {
            identity.requireCurrent(auth); identity.requirePermission(auth,"DELIVERY_ASSIGNED_UPDATE");
            UUID scope=scope(); UUID actor=identity.actor(auth);
            var a=assignments.current(scope,assignmentId).orElseThrow(() -> new ResourceProblem(NOT_FOUND));
            if (!a.active() || !scope.equals(a.shop()) || !actor.equals(a.account()) || a.revision()<0)
                throw new ResourceProblem(NOT_FOUND);
            var member=target(scope,a.employee(),actor);
            if (member.state()!=State.ELIGIBLE || !a.membershipEvent().equals(member.linkEventId())
                    || member.currentEpoch()!=a.issuedEpoch()) throw new ResourceProblem(FORBIDDEN);
            return member;
        });
    }
}
