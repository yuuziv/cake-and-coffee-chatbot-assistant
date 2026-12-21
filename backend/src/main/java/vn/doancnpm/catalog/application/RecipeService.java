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
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;
import static vn.doancnpm.catalog.application.CatalogInputs.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@Service @Transactional
@PreAuthorize("@permissionService.has(authentication, 'CATALOG_MANAGE')")
public class RecipeService {
    private final CatalogConsistencyGuard guard;
    private final ProductRepository products;private final VariantRepository variants;private final RecipeRepository recipes;
    private final RecipeVersionRepository versions;private final IngredientRepository ingredients;
    private final PermissionService permissions;private final BusinessAudit audit;private final Clock clock;
    public RecipeService(ProductRepository products,VariantRepository variants,RecipeRepository recipes,RecipeVersionRepository versions,IngredientRepository ingredients,
        PermissionService permissions,BusinessAudit audit,Clock clock,CatalogConsistencyGuard guard) {
        this.guard=guard;
        this.products=products;this.variants=variants;this.recipes=recipes;this.versions=versions;this.ingredients=ingredients;this.permissions=permissions;this.audit=audit;this.clock=clock;
    }
    public RecipeView create(UUID variantId,RecipeInput input,Authentication auth) {
        guard.exclusive(auth);
        Product product=products.locked(variants.productId(variantId).orElseThrow(CatalogProblem::missing)).orElseThrow(CatalogProblem::missing);
        CatalogRules.expected(product,input.version());
        if(recipes.findByVariant_Id(variantId).isPresent()) throw CatalogProblem.conflict();
        Variant variant=product.getVariants().stream().filter(v->v.getId().equals(variantId)).findFirst().orElseThrow(CatalogProblem::missing);
        Recipe recipe=recipes.saveAndFlush(new Recipe(variant,input.name(),clock.instant()));
        product.touch(permissions.actor(auth),clock.instant());versions.flush();record(auth,"CREATED",recipe.getId(),input.reason());return recipe(recipe);
    }
    public VersionView createDraft(UUID recipeId,DraftInput input,Authentication auth) {
        guard.exclusive(auth);
        Recipe recipe=recipes.locked(recipeId).orElseThrow(CatalogProblem::missing);CatalogRules.expected(recipe,input.version());
        RecipeVersion version=new RecipeVersion(recipe,recipe.allocateNumber(),CatalogWriteService.auditNote(input.reason(),"CATALOG_RECIPE_DRAFT_CREATED"),permissions.actor(auth),clock.instant());
        version.revise(CatalogWriteService.auditNote(input.reason(),"CATALOG_RECIPE_DRAFT_CREATED"),lines(version,input.lines()));version=versions.saveAndFlush(version);
        record(auth,"DRAFT_CREATED",version.getId(),input.reason());return version(version);
    }
    public VersionView editDraft(UUID id,DraftInput input,Authentication auth) {
        guard.exclusive(auth);
        Recipe recipe=lockOwner(id);RecipeVersion version=versions.findById(id).orElseThrow(CatalogProblem::missing);
        if(version.getStatus()!=RecipeStatus.DRAFT) throw new CatalogProblem(CatalogProblem.Code.IMMUTABLE_RECIPE);
        CatalogRules.expected(version,input.version());List<RecipeLine> replacement=lines(version,input.lines());
        // Retire old draft lines before inserting replacements with the same ingredient uniqueness key.
        version.revise(CatalogWriteService.auditNote(input.reason(),"CATALOG_RECIPE_DRAFT_UPDATED"),List.of());versions.flush();version.revise(CatalogWriteService.auditNote(input.reason(),"CATALOG_RECIPE_DRAFT_UPDATED"),replacement);recipe.touch();versions.flush();
        record(auth,"DRAFT_UPDATED",id,input.reason());return version(version);
    }
    public VersionView publish(UUID id,PublishRecipe input,Authentication auth) {
        guard.exclusive(auth);
        Recipe recipe=lockOwner(id);RecipeVersion version=versions.findById(id).orElseThrow(CatalogProblem::missing);
        CatalogRules.expected(recipe,input.recipeVersion());CatalogRules.expected(version,input.version());
        if(version.getStatus()!=RecipeStatus.DRAFT) throw new CatalogProblem(CatalogProblem.Code.IMMUTABLE_RECIPE);
        if(version.getLines().isEmpty()||version.getLines().stream().anyMatch(l->!l.getIngredient().isActive())) throw CatalogProblem.conflict();
        version.publish(permissions.actor(auth),clock.instant());versions.flush();recipe.makeCurrent(id);versions.flush();
        record(auth,"VERSION_PUBLISHED",id,input.reason());return version(version);
    }
    private Recipe lockOwner(UUID versionId) {return recipes.locked(versions.recipeId(versionId).orElseThrow(CatalogProblem::missing)).orElseThrow(CatalogProblem::missing);}
    private List<RecipeLine> lines(RecipeVersion owner,List<LineInput> input) {
        if(input==null||input.isEmpty()||input.size()>200) throw CatalogProblem.invalid();
        Set<UUID> ids=new HashSet<>();List<RecipeLine> result=new ArrayList<>();
        for(LineInput line:input) {
            if(!ids.add(line.ingredientId())||line.quantity()==null||line.quantity().signum()<=0||line.quantity().scale()>6||line.quantity().precision()-line.quantity().scale()>12) throw CatalogProblem.invalid();
            Ingredient ingredient=ingredients.findById(line.ingredientId()).orElseThrow(CatalogProblem::missing);
            if(!ingredient.isActive()) throw CatalogProblem.conflict();result.add(new RecipeLine(owner,ingredient,line.quantity()));
        }
        return result;
    }
    private void record(Authentication auth,String action,UUID id,String reason) {audit.record(permissions.actor(auth),"CATALOG_RECIPE_"+action,"RECIPE",id,CatalogWriteService.auditNote(reason,"CATALOG_RECIPE_"+action));}
}
