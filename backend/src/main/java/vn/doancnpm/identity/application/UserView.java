package vn.doancnpm.identity.application;

import vn.doancnpm.identity.domain.*;
import java.util.*;

public record UserView(UUID id, String email, String displayName, AccountStatus status, long version,
                       List<String> roles, List<String> permissions) {
    public static UserView from(User user) {
        return new UserView(user.getId(), user.getEmail(), user.getDisplayName(), user.getStatus(), user.getVersion(),
            user.getRoles().stream().map(Role::getCode).sorted().toList(),
            user.getRoles().stream().flatMap(role -> role.getPermissions().stream()).map(Permission::getCode).distinct().sorted().toList());
    }
}
