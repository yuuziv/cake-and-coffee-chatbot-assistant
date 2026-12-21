package vn.doancnpm.identity.api;

import jakarta.validation.constraints.*;
import vn.doancnpm.identity.domain.*;
import java.util.Set;
import tools.jackson.databind.annotation.JsonDeserialize;

public final class IdentityRequests {
    private IdentityRequests() {}
    public record Login(@NotBlank @Size(max = 254) String email, @NotNull @Size(min = 1) String password) {
        public Login { email = EmailAddress.normalize(email); }
        @Override public String toString() { return "Login[redacted]"; }
    }
    public record Register(@NotBlank @jakarta.validation.constraints.Email @Size(max = 254) @Pattern(regexp = "^[\\x21-\\x7E]+$") String email,
                           @NotBlank @Size(max = 120) String displayName, @NotNull @Size(min = 1) String password) {
        public Register { email = EmailAddress.normalize(email); }
        @Override public String toString() { return "Register[redacted]"; }
    }
    public record CreateUser(@NotBlank @jakarta.validation.constraints.Email @Size(max = 254) @Pattern(regexp = "^[\\x21-\\x7E]+$") String email,
                             @NotBlank @Size(max = 120) String displayName, @NotNull @Size(min = 1) String password,
                             @NotNull @Size(max = 8) Set<@NotBlank @Size(max = 40) String> roles) {
        public CreateUser { email = EmailAddress.normalize(email); }
        @Override public String toString() { return "CreateUser[redacted]"; }
    }
    public record RoleChange(@NotNull @Size(max = 8) Set<@NotBlank @Size(max = 40) String> roles,
                             @Size(max = 500) String reason, @NotNull @Min(0) @JsonDeserialize(using = IdentityJson.Version.class) Long version) {}
    public record StatusChange(@NotNull @JsonDeserialize(using = IdentityJson.Status.class) AccountStatus status,
                               @Size(max = 500) String reason,
                               @NotNull @Min(0) @JsonDeserialize(using = IdentityJson.Version.class) Long version) {}
    @JsonDeserialize(using = IdentityJson.Profile.class)
    public record ProfileChange(@NotBlank @Size(max = 120) String displayName,
                                @NotNull @Min(0) Long version) {
        @Override public String toString() { return "ProfileChange[redacted]"; }
    }
    public record Email(@NotBlank @jakarta.validation.constraints.Email @Size(max = 254) @Pattern(regexp = "^[\\x21-\\x7E]+$") String email) {
        public Email { email = EmailAddress.normalize(email); }
        @Override public String toString() { return "Email[redacted]"; }
    }
    public record Token(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {
        @Override public String toString() { return "Token[redacted]"; }
    }
    public record Reset(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                        @NotNull @Size(min = 1) String newPassword) {
        @Override public String toString() { return "Reset[redacted]"; }
    }
}
