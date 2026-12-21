package vn.doancnpm.catalog.application;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.math.BigDecimal;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

public final class CatalogInputs {
    private CatalogInputs() {}
    public record CategoryInput(@NotBlank @Size(max=120) String name,@NotBlank @Size(max=160) @Pattern(regexp="[a-z0-9]+(-[a-z0-9]+)*") String slug,
        @NotNull Boolean active,@Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record CreateProduct(@NotNull UUID categoryId,@NotBlank @Size(max=160) String name,
        @NotBlank @Size(max=180) @Pattern(regexp="[a-z0-9]+(-[a-z0-9]+)*") String slug,@Size(max=4000) String description,
        @NotNull @JsonDeserialize(using=CatalogJson.ProductTypeString.class) ProductType type,@Size(max=500) String reason) {}
    public record EditProduct(@NotNull UUID categoryId,@NotBlank @Size(max=160) String name,
        @NotBlank @Size(max=180) @Pattern(regexp="[a-z0-9]+(-[a-z0-9]+)*") String slug,@Size(max=4000) String description,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason,
        @JsonDeserialize(using=CatalogJson.BooleanToken.class) Boolean deliveryEnabled) {
        public EditProduct(UUID categoryId,String name,String slug,String description,Long version,String reason) {
            this(categoryId,name,slug,description,version,reason,null);
        }
    }
    public record Transition(@NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record VariantInput(@NotBlank @Size(max=80) @Pattern(regexp="[A-Z0-9]+(-[A-Z0-9]+)*") String sku,
        @NotBlank @Size(max=120) String name,@NotBlank @Pattern(regexp="0|[1-9][0-9]{0,18}") @JsonDeserialize(using=CatalogJson.VndString.class) String priceVnd,
        @NotNull @JsonDeserialize(using=CatalogJson.BooleanToken.class) Boolean active,@NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record GroupInput(@NotBlank @Size(max=120) String name,@NotNull @JsonDeserialize(using=CatalogJson.OptionModeString.class) OptionMode mode,
        @NotNull @Min(0) @Max(20) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer minSelections,@NotNull @Min(1) @Max(20) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer maxSelections,
        @Min(1) @Max(200) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer maxTextLength,@NotBlank @Pattern(regexp="0|[1-9][0-9]{0,18}") @JsonDeserialize(using=CatalogJson.VndString.class) String textSurchargeVnd,
        @NotNull Boolean active,@NotNull @Min(0) @Max(10000) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer sortOrder,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record ValueInput(@NotBlank @Size(max=120) String name,@NotBlank @Pattern(regexp="0|[1-9][0-9]{0,18}") @JsonDeserialize(using=CatalogJson.VndString.class) String surchargeVnd,
        @NotNull @Min(1) @Max(20) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer maxQuantity,@NotNull Boolean active,@NotNull @Min(0) @Max(10000) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer sortOrder,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record ExcludedPair(@NotNull UUID firstValueId,@NotNull UUID secondValueId) {}
    public record ExclusionsInput(@NotNull @Size(max=200) List<@NotNull @Valid ExcludedPair> pairs,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record ImageInput(@Size(max=1000) String url,@Size(max=256) String storageKey,@NotBlank @Size(max=240) @JsonDeserialize(using=CatalogJson.StringToken.class) String altText,
        @NotNull @Min(0) @Max(10000) @JsonDeserialize(using=CatalogJson.IntegerNumber.class) Integer sortOrder,@NotNull @JsonDeserialize(using=CatalogJson.BooleanToken.class) Boolean primaryImage) {}
    public record ImagesInput(@NotNull @Size(max=10) List<@NotNull @Valid ImageInput> images,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record UnitInput(@NotBlank @Size(max=24) @Pattern(regexp="[A-Z][A-Z0-9_]*") String code,@NotBlank @Size(max=80) String name,
        @NotNull @JsonDeserialize(using=CatalogJson.DimensionString.class) Dimension dimension,@Size(max=500) String reason) {}
    public record IngredientInput(@NotNull UUID unitId,@NotBlank @Size(max=40) @Pattern(regexp="[A-Z][A-Z0-9_]*") String code,
        @NotBlank @Size(max=120) @JsonDeserialize(using=CatalogJson.StringToken.class) String name,@NotNull @JsonDeserialize(using=CatalogJson.BooleanToken.class) Boolean active,@Size(max=500) @JsonDeserialize(using=CatalogJson.StringToken.class) String reason) {}
    public record IngredientEdit(@NotBlank @Size(max=120) @JsonDeserialize(using=CatalogJson.StringToken.class) String name,@NotNull @JsonDeserialize(using=CatalogJson.BooleanToken.class) Boolean active,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) @JsonDeserialize(using=CatalogJson.StringToken.class) String reason) {}
    public record RecipeInput(@NotBlank @Size(max=160) String name,@NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record LineInput(@NotNull UUID ingredientId,@NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=12,fraction=6) BigDecimal quantity) {}
    public record DraftInput(@NotNull @Size(min=1,max=200) List<@NotNull @Valid LineInput> lines,
        @NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
    public record PublishRecipe(@NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long recipeVersion,@NotNull @Min(0) @JsonDeserialize(using=CatalogJson.RevisionNumber.class) Long version,@Size(max=500) String reason) {}
}
