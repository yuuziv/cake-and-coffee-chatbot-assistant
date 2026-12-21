package vn.doancnpm.identity.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;
import vn.doancnpm.identity.domain.Role;
import java.util.*;

public interface RoleRepository extends JpaRepository<Role, UUID> {
    Optional<Role> findByCode(String code);
    List<Role> findByCodeIn(Collection<String> codes);
}
