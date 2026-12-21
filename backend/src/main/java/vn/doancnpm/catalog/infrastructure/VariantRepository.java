package vn.doancnpm.catalog.infrastructure;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import vn.doancnpm.catalog.domain.Variant;
import java.util.*;

public interface VariantRepository extends JpaRepository<Variant,UUID> {
    @Query("select v.product.id from Variant v where v.id=:id") Optional<UUID> productId(UUID id);
}
