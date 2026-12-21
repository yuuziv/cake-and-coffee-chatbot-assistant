package vn.doancnpm.identity.api;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.identity.application.*;

@RestController
@RequestMapping("/api/v1/auth/profile")
public class CustomerProfileController {
    private final CustomerProfile profile;
    public CustomerProfileController(CustomerProfile profile) { this.profile = profile; }
    @PutMapping
    public ResponseEntity<UserView> update(Authentication auth, @Valid @RequestBody IdentityRequests.ProfileChange command) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(profile.update(auth, command.displayName(), command.version()));
    }
}
