package vn.doancnpm.catalog.application;

import vn.doancnpm.catalog.domain.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.springframework.data.domain.Page;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

public final class CatalogViews {
    private CatalogViews() {}
    public record PageView<T>(List<T> items,int page,int size,long totalElements,int totalPages) {}
    public static <E,T> PageView<T> page(Page<E> page,Function<E,T> mapping) {return new PageView<>(page.map(mapping).toList(),page.getNumber(),page.getSize(),page.getTotalElements(),page.getTotalPages());}
    public record CategoryView(UUID id,String name,String slug,boolean active,long version) {}
    public record ImageView(UUID id,String url,String storageKey,String altText,int sortOrder,boolean primaryImage) {}
    public record ValueView(UUID id,String name,String surchargeVnd,int maxQuantity,boolean active,int sortOrder) {}
    public record GroupView(UUID id,String name,OptionMode mode,int minSelections,int maxSelections,Integer maxTextLength,
        String textSurchargeVnd,boolean active,int sortOrder,List<ValueView> values) {}
    public record ExclusionView(UUID firstValueId,UUID secondValueId) {}
    public record VariantView(UUID id,String sku,String name,String priceVnd,boolean active,long version,List<GroupView> groups,List<ExclusionView> exclusions) {}
    public record ProductSummary(UUID id,String name,String slug,UUID categoryId,String categoryName,ProductType type,String minimumBasePriceBeforeOptionsVnd,long version,ImageView cover,boolean deliveryEnabled) {
        public ProductSummary(UUID id,String name,String slug,UUID categoryId,String categoryName,ProductType type,String minimumBasePriceBeforeOptionsVnd,long version,ImageView cover) {
            this(id,name,slug,categoryId,categoryName,type,minimumBasePriceBeforeOptionsVnd,version,cover,false);
        }
    }
    public record ProductDetail(UUID id,String name,String slug,String description,UUID categoryId,String categoryName,ProductType type,
        long version,List<VariantView> variants,List<ImageView> images,boolean deliveryEnabled) {
        public ProductDetail(UUID id,String name,String slug,String description,UUID categoryId,String categoryName,ProductType type,
            long version,List<VariantView> variants,List<ImageView> images) {
            this(id,name,slug,description,categoryId,categoryName,type,version,variants,images,false);
        }
    }
    public record StaffProduct(UUID id,String name,String slug,String description,UUID categoryId,ProductType type,ProductStatus status,
        long version,UUID createdBy,Instant createdAt,UUID updatedBy,Instant updatedAt,List<VariantView> variants,List<ImageView> images,boolean deliveryEnabled) {}
    public record StaffHeader(UUID id,String name,String slug,UUID categoryId,ProductType type,ProductStatus status,long version) {}
    public record VersionHeader(UUID id,UUID recipeId,int number,RecipeStatus status,long version,Instant createdAt,Instant publishedAt) {}
    public record UnitView(UUID id,String code,String name,Dimension dimension,long version) {}
    public record IngredientView(UUID id,String code,String name,boolean active,UUID unitId,String unitCode,long version) {}
    public record RecipeView(UUID id,UUID variantId,String name,UUID currentVersionId,long version) {}
    public record LineView(UUID ingredientId,String ingredientName,String unitCode,String unitName,BigDecimal quantity) {}
    public record VersionView(UUID id,UUID recipeId,int number,RecipeStatus status,long version,long recipeVersion,String reason,
        UUID createdBy,Instant createdAt,UUID publishedBy,Instant publishedAt,List<LineView> lines) {}

    public static CategoryView category(Category c) {return new CategoryView(c.getId(),c.getName(),c.getSlug(),c.isActive(),c.getVersion());}
    public static ImageView image(ProductImage i) {return new ImageView(i.getId(),i.getUrl(),i.getStorageKey(),i.getAltText(),i.getSortOrder(),i.isPrimaryImage());}
    public static List<ImageView> images(Product p) {return p.getImages().stream().filter(ProductImage::isActive).sorted(Comparator.comparingInt(ProductImage::getSortOrder).thenComparing(ProductImage::getId)).map(CatalogViews::image).toList();}
    public static VariantView variant(Variant v,boolean onlyActive) {
        List<GroupView> groups=v.getGroups().stream().filter(g->!onlyActive||g.isActive()).sorted(Comparator.comparingInt(OptionGroup::getSortOrder).thenComparing(OptionGroup::getId)).map(g->
            new GroupView(g.getId(),g.getName(),g.getMode(),g.getMinSelections(),g.getMaxSelections(),g.getMaxTextLength(),Money.format(g.getTextSurchargeVnd()),g.isActive(),g.getSortOrder(),
                g.getValues().stream().filter(value->!onlyActive||value.isActive()).sorted(Comparator.comparingInt(OptionValue::getSortOrder).thenComparing(OptionValue::getId)).map(value->
                    new ValueView(value.getId(),value.getName(),Money.format(value.getSurchargeVnd()),value.getMaxQuantity(),value.isActive(),value.getSortOrder())).toList())).toList();
        Set<UUID> visible=new HashSet<>();groups.forEach(g->g.values().forEach(value->visible.add(value.id())));
        return new VariantView(v.getId(),v.getSku(),v.getName(),Money.format(v.getPriceVnd()),v.isActive(),v.getVersion(),groups,
            v.getExclusions().stream().filter(e->!onlyActive||(visible.contains(e.getFirstValueId())&&visible.contains(e.getSecondValueId())))
                .sorted(Comparator.comparing(OptionExclusion::getFirstValueId).thenComparing(OptionExclusion::getSecondValueId)).map(e->new ExclusionView(e.getFirstValueId(),e.getSecondValueId())).toList());
    }
    public static ProductDetail detail(Product p) {return new ProductDetail(p.getId(),p.getName(),p.getSlug(),p.getDescription(),p.getCategory().getId(),p.getCategory().getName(),p.getType(),p.getVersion(),
        p.getVariants().stream().filter(Variant::isActive).sorted(Comparator.comparing(Variant::getSku)).map(v->variant(v,true)).toList(),images(p),p.isDeliveryEnabled());}
    public static ProductSummary summary(Product p) {return new ProductSummary(p.getId(),p.getName(),p.getSlug(),p.getCategory().getId(),p.getCategory().getName(),p.getType(),
        Money.format(p.getVariants().stream().filter(Variant::isActive).mapToLong(Variant::getPriceVnd).min().orElseThrow()),p.getVersion(),images(p).stream().filter(ImageView::primaryImage).findFirst().orElse(null),p.isDeliveryEnabled());}
    public static StaffProduct staff(Product p) {return new StaffProduct(p.getId(),p.getName(),p.getSlug(),p.getDescription(),p.getCategory().getId(),p.getType(),p.getStatus(),p.getVersion(),p.getCreatedBy(),p.getCreatedAt(),p.getUpdatedBy(),p.getUpdatedAt(),
        p.getVariants().stream().sorted(Comparator.comparing(Variant::getSku)).map(v->variant(v,false)).toList(),images(p),p.isDeliveryEnabled());}
    public static UnitView unit(MeasurementUnit u) {return new UnitView(u.getId(),u.getCode(),u.getName(),u.getDimension(),u.getVersion());}
    public static IngredientView ingredient(Ingredient i) {return new IngredientView(i.getId(),i.getCode(),i.getName(),i.isActive(),i.getUnit().getId(),i.getUnit().getCode(),i.getVersion());}
    public static RecipeView recipe(Recipe r) {return new RecipeView(r.getId(),r.getVariant().getId(),r.getName(),r.getCurrentVersionId(),r.getVersion());}
    public static VersionView version(RecipeVersion v) {return new VersionView(v.getId(),v.getRecipe().getId(),v.getNumber(),v.getStatus(),v.getVersion(),v.getRecipe().getVersion(),v.getReason(),v.getCreatedBy(),v.getCreatedAt(),v.getPublishedBy(),v.getPublishedAt(),
        v.getLines().stream().sorted(Comparator.comparing(line->line.getIngredient().getId())).map(l->new LineView(l.getIngredient().getId(),l.getIngredientName(),l.getUnitCode(),l.getUnitName(),l.getQuantity())).toList());}
}
