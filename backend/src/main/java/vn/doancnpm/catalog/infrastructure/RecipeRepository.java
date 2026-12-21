package vn.doancnpm.catalog.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import vn.doancnpm.catalog.domain.Recipe;
import java.util.*;

public interface RecipeRepository extends JpaRepository<Recipe,UUID> {
    Optional<Recipe> findByVariant_Id(UUID id);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select r from Recipe r where r.id=:id") Optional<Recipe> locked(UUID id);
}
