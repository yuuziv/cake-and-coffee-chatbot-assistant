package vn.doancnpm.identity.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import vn.doancnpm.identity.domain.*;
import java.time.Instant;
import java.util.*;

public interface IdentityTokenRepository extends JpaRepository<IdentityToken, UUID> {
    interface TokenReference { UUID getId(); UUID getUserId(); }
    @Query("select t.id as id, t.userId as userId from IdentityToken t where t.tokenHash = :hash")
    Optional<TokenReference> referenceByHash(String hash);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from IdentityToken t where t.id = :id")
    Optional<IdentityToken> lockById(UUID id);
    @Modifying(flushAutomatically = true)
    @Query("update IdentityToken t set t.consumedAt = :now where t.userId = :userId and t.purpose = :purpose and t.consumedAt is null")
    int retireUnused(UUID userId, TokenPurpose purpose, Instant now);
}
