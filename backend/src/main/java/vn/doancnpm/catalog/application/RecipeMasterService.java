package vn.doancnpm.catalog.application;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.domain.*;
import vn.doancnpm.catalog.infrastructure.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.PermissionService;
import java.time.Clock;
import java.util.UUID;
import static vn.doancnpm.catalog.application.CatalogInputs.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@Service @Transactional
@PreAuthorize("@permissionService.has(authentication, 'CATALOG_MANAGE')")
public class RecipeMasterService {
    private final CatalogConsistencyGuard guard;
    private final UnitRepository units;private final IngredientRepository ingredients;private final BusinessAudit audit;private final PermissionService permissions;private final Clock clock;
    public RecipeMasterService(UnitRepository units,IngredientRepository ingredients,BusinessAudit audit,PermissionService permissions,Clock clock,CatalogConsistencyGuard guard) {
        this.guard=guard;this.units=units;this.ingredients=ingredients;this.audit=audit;this.permissions=permissions;this.clock=clock;}
    public UnitView createUnit(UnitInput input,Authentication auth) {
        guard.exclusive(auth);
        MeasurementUnit unit=units.saveAndFlush(new MeasurementUnit(input.code(),input.name(),input.dimension(),clock.instant()));
        audit.record(permissions.actor(auth),"CATALOG_UNIT_CREATED","UNIT",unit.getId(),CatalogWriteService.auditNote(input.reason(),"CATALOG_UNIT_CREATED"));return unit(unit);
    }
    public IngredientView createIngredient(IngredientInput input,Authentication auth) {
        guard.exclusive(auth);
        MeasurementUnit unit=units.findById(input.unitId()).orElseThrow(CatalogProblem::missing);
        Ingredient ingredient=ingredients.saveAndFlush(new Ingredient(unit,input.code(),input.name(),input.active(),clock.instant()));
        audit.record(permissions.actor(auth),"CATALOG_INGREDIENT_CREATED","INGREDIENT",ingredient.getId(),CatalogWriteService.auditNote(input.reason(),"CATALOG_INGREDIENT_CREATED"));return ingredient(ingredient);
    }
    public IngredientView editIngredient(UUID id,IngredientEdit input,Authentication auth) {
        guard.exclusive(auth);
        Ingredient ingredient=ingredients.locked(id).orElseThrow(CatalogProblem::missing);CatalogRules.expected(ingredient,input.version());
        ingredient.revise(input.name(),input.active());ingredients.flush();
        audit.record(permissions.actor(auth),"CATALOG_INGREDIENT_UPDATED","INGREDIENT",id,CatalogWriteService.auditNote(input.reason(),"CATALOG_INGREDIENT_UPDATED"));return ingredient(ingredient);
    }
}
