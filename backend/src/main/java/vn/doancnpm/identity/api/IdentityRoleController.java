package vn.doancnpm.identity.api;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.doancnpm.identity.application.IdentityWriteFence;
@RestController @RequestMapping("/api/v1/identity/roles")
public class IdentityRoleController {
 private final IdentityWriteFence identity;private final JdbcTemplate db;
 public IdentityRoleController(IdentityWriteFence identity,JdbcTemplate db){this.identity=identity;this.db=db;}
 @GetMapping @Transactional public ResponseEntity<?> list(Authentication auth){identity.lock(auth,Set.of());identity.requirePermission(auth,"IDENTITY_ROLES_ASSIGN");var roles=db.queryForList("SELECT id,code FROM roles ORDER BY code");for(var role:roles)role.put("permissions",db.queryForList("SELECT p.code FROM permissions p JOIN role_permissions rp ON rp.permission_id=p.id WHERE rp.role_id=? ORDER BY p.code",String.class,role.get("id")));return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(roles);}
}
