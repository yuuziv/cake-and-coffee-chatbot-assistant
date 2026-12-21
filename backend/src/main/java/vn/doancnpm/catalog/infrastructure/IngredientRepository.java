package vn.doancnpm.catalog.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import vn.doancnpm.catalog.domain.Ingredient;
import java.util.*;

public interface IngredientRepository extends JpaRepository<Ingredient,UUID> {
    @EntityGraph(attributePaths="unit") Page<Ingredient> findAll(Pageable pageable);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select i from Ingredient i where i.id=:id") Optional<Ingredient> locked(UUID id);
}
