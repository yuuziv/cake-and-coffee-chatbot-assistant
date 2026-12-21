package vn.doancnpm.catalog.infrastructure;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import vn.doancnpm.catalog.domain.RecipeVersion;
import java.util.*;

public interface RecipeVersionRepository extends JpaRepository<RecipeVersion,UUID> {
    @Query("select v.recipe.id from RecipeVersion v where v.id=:id") Optional<UUID> recipeId(UUID id);
    Page<RecipeVersion> findByRecipe_Id(UUID recipeId,Pageable pageable);
}
