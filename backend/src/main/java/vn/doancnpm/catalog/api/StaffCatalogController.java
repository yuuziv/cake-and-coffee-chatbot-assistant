package vn.doancnpm.catalog.api;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.catalog.application.*;
import java.util.UUID;
import static vn.doancnpm.catalog.application.CatalogInputs.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@RestController @RequestMapping("/api/v1/staff/catalog")
public class StaffCatalogController {
    private final CatalogWriteService write;private final CatalogStaffQueries query;private final RecipeMasterService masters;private final RecipeService recipes;
    public StaffCatalogController(CatalogWriteService write,CatalogStaffQueries query,RecipeMasterService masters,RecipeService recipes) {this.write=write;this.query=query;this.masters=masters;this.recipes=recipes;}
    @GetMapping("/categories") public PageView<CategoryView> categories(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return query.categories(page,size);}
    @PostMapping("/categories") @ResponseStatus(HttpStatus.CREATED) public CategoryView category(@Valid @RequestBody CategoryInput body,Authentication auth) {return write.createCategory(body,auth);}
    @PutMapping("/categories/{id}") public CategoryView category(@PathVariable UUID id,@Valid @RequestBody CategoryInput body,Authentication auth) {return write.editCategory(id,body,auth);}
    @GetMapping("/products") public PageView<StaffHeader> products(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return query.products(page,size);}
    @GetMapping("/products/{id}") public StaffProduct product(@PathVariable UUID id) {return query.product(id);}
    @PostMapping("/products") @ResponseStatus(HttpStatus.CREATED) public StaffProduct product(@Valid @RequestBody CreateProduct body,Authentication auth) {return write.createProduct(body,auth);}
    @PutMapping("/products/{id}") public StaffProduct product(@PathVariable UUID id,@Valid @RequestBody EditProduct body,Authentication auth) {return write.editProduct(id,body,auth);}
    @PostMapping("/products/{id}/publish") public StaffProduct publish(@PathVariable UUID id,@Valid @RequestBody Transition body,Authentication auth) {return write.publish(id,body,auth);}
    @PostMapping("/products/{id}/unpublish") public StaffProduct unpublish(@PathVariable UUID id,@Valid @RequestBody Transition body,Authentication auth) {return write.unpublish(id,body,auth);}
    @PostMapping("/products/{id}/variants") @ResponseStatus(HttpStatus.CREATED) public StaffProduct variant(@PathVariable UUID id,@Valid @RequestBody VariantInput body,Authentication auth) {return write.createVariant(id,body,auth);}
    @PutMapping("/variants/{id}") public StaffProduct editVariant(@PathVariable UUID id,@Valid @RequestBody VariantInput body,Authentication auth) {return write.editVariant(id,body,auth);}
    @PostMapping("/variants/{id}/option-groups") @ResponseStatus(HttpStatus.CREATED) public StaffProduct group(@PathVariable UUID id,@Valid @RequestBody GroupInput body,Authentication auth) {return write.createGroup(id,body,auth);}
    @PutMapping("/variants/{id}/option-groups/{groupId}") public StaffProduct group(@PathVariable UUID id,@PathVariable UUID groupId,@Valid @RequestBody GroupInput body,Authentication auth) {return write.editGroup(id,groupId,body,auth);}
    @PostMapping("/variants/{id}/option-groups/{groupId}/values") @ResponseStatus(HttpStatus.CREATED) public StaffProduct value(@PathVariable UUID id,@PathVariable UUID groupId,@Valid @RequestBody ValueInput body,Authentication auth) {return write.createValue(id,groupId,body,auth);}
    @PutMapping("/variants/{id}/option-groups/{groupId}/values/{valueId}") public StaffProduct value(@PathVariable UUID id,@PathVariable UUID groupId,@PathVariable UUID valueId,@Valid @RequestBody ValueInput body,Authentication auth) {return write.editValue(id,groupId,valueId,body,auth);}
    @PutMapping("/variants/{id}/option-exclusions") public StaffProduct exclusions(@PathVariable UUID id,@Valid @RequestBody ExclusionsInput body,Authentication auth) {return write.exclusions(id,body,auth);}
    @PutMapping("/products/{id}/images") public StaffProduct images(@PathVariable UUID id,@Valid @RequestBody ImagesInput body,Authentication auth) {return write.images(id,body,auth);}
    @GetMapping("/measurement-units") public PageView<UnitView> units(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return query.units(page,size);}
    @PostMapping("/measurement-units") @ResponseStatus(HttpStatus.CREATED) public UnitView unit(@Valid @RequestBody UnitInput body,Authentication auth) {return masters.createUnit(body,auth);}
    @GetMapping("/ingredients") public PageView<IngredientView> ingredients(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return query.ingredients(page,size);}
    @PostMapping("/ingredients") @ResponseStatus(HttpStatus.CREATED) public IngredientView ingredient(@Valid @RequestBody IngredientInput body,Authentication auth) {return masters.createIngredient(body,auth);}
    @PutMapping("/ingredients/{id}") public IngredientView ingredient(@PathVariable UUID id,@Valid @RequestBody IngredientEdit body,Authentication auth) {return masters.editIngredient(id,body,auth);}
    @PostMapping("/variants/{id}/recipe") @ResponseStatus(HttpStatus.CREATED) public RecipeView recipe(@PathVariable UUID id,@Valid @RequestBody RecipeInput body,Authentication auth) {return recipes.create(id,body,auth);}
    @GetMapping("/variants/{id}/recipe") public RecipeView variantRecipe(@PathVariable UUID id) {return query.variantRecipe(id);}
    @GetMapping("/recipes/{id}") public RecipeView recipe(@PathVariable UUID id) {return query.recipe(id);}
    @GetMapping("/recipes/{id}/versions") public PageView<VersionHeader> versions(@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return query.versions(id,page,size);}
    @PostMapping("/recipes/{id}/versions") @ResponseStatus(HttpStatus.CREATED) public VersionView draft(@PathVariable UUID id,@Valid @RequestBody DraftInput body,Authentication auth) {return recipes.createDraft(id,body,auth);}
    @GetMapping("/recipe-versions/{id}") public VersionView version(@PathVariable UUID id) {return query.version(id);}
    @PutMapping("/recipe-versions/{id}") public VersionView editDraft(@PathVariable UUID id,@Valid @RequestBody DraftInput body,Authentication auth) {return recipes.editDraft(id,body,auth);}
    @PostMapping("/recipe-versions/{id}/publish") public VersionView publishRecipe(@PathVariable UUID id,@Valid @RequestBody PublishRecipe body,Authentication auth) {return recipes.publish(id,body,auth);}
}
