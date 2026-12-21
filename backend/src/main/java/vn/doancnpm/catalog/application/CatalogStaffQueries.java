package vn.doancnpm.catalog.application;

import org.springframework.data.domain.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.infrastructure.*;
import java.util.UUID;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@Service @Transactional(readOnly=true)
@PreAuthorize("@permissionService.has(authentication, 'CATALOG_MANAGE')")
public class CatalogStaffQueries {
    private final ProductRepository products;private final CategoryRepository categories;private final UnitRepository units;private final IngredientRepository ingredients;
    private final RecipeRepository recipes;private final RecipeVersionRepository versions;
    public CatalogStaffQueries(ProductRepository products,CategoryRepository categories,UnitRepository units,IngredientRepository ingredients,RecipeRepository recipes,RecipeVersionRepository versions) {
        this.products=products;this.categories=categories;this.units=units;this.ingredients=ingredients;this.recipes=recipes;this.versions=versions;
    }
    private Pageable pageable(int page,int size,String key) {CatalogRules.page(page,size);return PageRequest.of(page,size,Sort.by(key,"id"));}
    public PageView<CategoryView> categories(int page,int size) {return CatalogViews.page(categories.findAll(pageable(page,size,"name")),CatalogViews::category);}
    public PageView<StaffHeader> products(int page,int size) {return CatalogViews.page(products.findAll(pageable(page,size,"name")),p->new StaffHeader(p.getId(),p.getName(),p.getSlug(),p.getCategory().getId(),p.getType(),p.getStatus(),p.getVersion()));}
    public StaffProduct product(UUID id) {return staff(products.findById(id).orElseThrow(CatalogProblem::missing));}
    public PageView<UnitView> units(int page,int size) {return CatalogViews.page(units.findAll(pageable(page,size,"code")),CatalogViews::unit);}
    public PageView<IngredientView> ingredients(int page,int size) {return CatalogViews.page(ingredients.findAll(pageable(page,size,"code")),CatalogViews::ingredient);}
    public RecipeView recipe(UUID id) {return CatalogViews.recipe(recipes.findById(id).orElseThrow(CatalogProblem::missing));}
    public RecipeView variantRecipe(UUID id) {return CatalogViews.recipe(recipes.findByVariant_Id(id).orElseThrow(CatalogProblem::missing));}
    public VersionView version(UUID id) {return CatalogViews.version(versions.findById(id).orElseThrow(CatalogProblem::missing));}
    public PageView<VersionHeader> versions(UUID id,int page,int size) {
        if(!recipes.existsById(id)) throw CatalogProblem.missing();
        return CatalogViews.page(versions.findByRecipe_Id(id,pageable(page,size,"number")),v->new VersionHeader(v.getId(),v.getRecipe().getId(),v.getNumber(),v.getStatus(),v.getVersion(),v.getCreatedAt(),v.getPublishedAt()));
    }
}
