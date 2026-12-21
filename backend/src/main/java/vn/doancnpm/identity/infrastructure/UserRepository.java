package vn.doancnpm.identity.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import vn.doancnpm.identity.domain.User;
import java.util.Optional;
import java.util.UUID;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface UserRepository extends JpaRepository<User, UUID> {
    @EntityGraph(attributePaths = {"roles", "roles.permissions"})
    Optional<User> findByEmail(String email);
    @Query("select u.id from User u where u.email = :email")
    Optional<UUID> findIdByEmail(String email);
    @Query(value="select u.id from User u",countQuery="select count(u) from User u")
    Page<UUID> findPageIds(Pageable pageable);
    // Collection fetching is deliberately separate from pagination; the IN list is at most 100 IDs.
    @EntityGraph(attributePaths={"roles","roles.permissions"})
    @Query("select distinct u from User u where u.id in :ids")
    List<User> findWithGrantsByIds(Collection<UUID> ids);
    @Override @EntityGraph(attributePaths = {"roles", "roles.permissions"})
    Optional<User> findById(UUID id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockById(UUID id);
}
