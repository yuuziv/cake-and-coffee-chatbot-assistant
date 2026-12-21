package vn.doancnpm.identity.api;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.identity.application.*;
import java.net.URI;
import java.util.UUID;

@RestController @RequestMapping("/api/v1/identity/users")
public class IdentityController {
    private final IdentityService identity;
    public IdentityController(IdentityService identity) { this.identity = identity; }
    @GetMapping("/{id}") public UserView get(@PathVariable UUID id, Authentication auth) { return identity.get(id, auth); }
    @GetMapping public IdentityService.UserPage list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return identity.list(page, size);
    }
    @PostMapping public ResponseEntity<UserView> create(@Valid @RequestBody IdentityRequests.CreateUser body, Authentication auth) {
        UserView user = identity.create(body.email(), body.password(), body.displayName(), body.roles(), auth);
        return ResponseEntity.created(URI.create("/api/v1/identity/users/" + user.id())).body(user);
    }
    @PutMapping("/{id}/roles") public UserView roles(@PathVariable UUID id, @Valid @RequestBody IdentityRequests.RoleChange body, Authentication auth) {
        return identity.changeRoles(id, body.roles(), body.reason(), body.version(), auth);
    }
    @PutMapping("/{id}/status") public UserView status(@PathVariable UUID id, @Valid @RequestBody IdentityRequests.StatusChange body, Authentication auth) {
        return identity.changeStatus(id, body.status(), body.reason(), body.version(), auth);
    }
}
