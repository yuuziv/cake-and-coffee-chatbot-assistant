package vn.doancnpm.catalog.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import vn.doancnpm.catalog.domain.Category;
import java.util.*;

public interface CategoryRepository extends JpaRepository<Category,UUID> {
    Page<Category> findByActiveTrue(Pageable pageable);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select c from Category c where c.id=:id") Optional<Category> locked(UUID id);
}
