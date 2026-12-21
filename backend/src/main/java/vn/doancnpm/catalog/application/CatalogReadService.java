package vn.doancnpm.catalog.application;

import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.catalog.domain.*;
import vn.doancnpm.catalog.infrastructure.*;
import jakarta.persistence.criteria.*;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class CatalogReadService {
    private final ProductRepository products;
    private final CategoryRepository categories;
    public CatalogReadService(ProductRepository products,CategoryRepository categories) {this.products=products;this.categories=categories;}
    public PageView<CategoryView> categories(int page,int size) {
        CatalogRules.page(page,size);return CatalogViews.page(categories.findByActiveTrue(PageRequest.of(page,size,Sort.by("name","id"))),CatalogViews::category);
    }
    public enum PriceSort { DEFAULT, ASC, DESC }

    public PageView<ProductSummary> products(int page,int size,UUID categoryId,ProductType type,String search,
        Long minPrice, Long maxPrice, PriceSort order) {
        return searchProducts(page,size,categoryId,type,search,minPrice,maxPrice,order,false,false);
    }
    public PageView<ProductSummary> products(int page,int size,UUID categoryId,ProductType type,String search,
        Long minPrice,Long maxPrice,PriceSort order,boolean deliveryOnly) {
        return searchProducts(page,size,categoryId,type,search,minPrice,maxPrice,order,false,deliveryOnly);
    }

    /** Assistant-only expanded public search; existing HTTP name search remains unchanged. */
    public PageView<ProductSummary> relatedProducts(int page,int size,ProductType type,String search,Long maxPrice) {
        return searchProducts(page,size,null,type,search,null,maxPrice,PriceSort.ASC,true,false);
    }
    private PageView<ProductSummary> searchProducts(int page,int size,UUID categoryId,ProductType type,String search,
        Long minPrice,Long maxPrice,PriceSort order,boolean related,boolean deliveryOnly) {
        CatalogRules.page(page,size);
        if(search!=null && search.length()>120) throw CatalogProblem.invalid();
        Specification<Product> specification=visible();
        if (deliveryOnly) specification=specification.and((root,query,builder)->builder.isTrue(root.get("deliveryEnabled")));
        if(categoryId!=null) specification=specification.and((r,q,b)->b.equal(r.get("category").get("id"),categoryId));
        if(type!=null) specification=specification.and((r,q,b)->b.equal(r.get("type"),type));
        if(search!=null && !search.isBlank()) {
            String escaped=search.strip().toLowerCase(Locale.ROOT).replace("\\","\\\\").replace("%","\\%").replace("_","\\_");
            String pattern="%"+escaped+"%";
            specification=specification.and((r,q,b)->{
                Predicate name=b.like(b.lower(r.<String>get("name")),pattern,'\\');
                if(!related)return name;
                Subquery<UUID> match=q.subquery(UUID.class);
                Root<Variant> v=match.from(Variant.class);
                Join<Variant,OptionGroup> g=v.join("groups",JoinType.LEFT);
                Join<OptionGroup,OptionValue> value=g.join("values",JoinType.LEFT);
                match.select(v.get("id")).where(b.equal(v.get("product"),r),b.isTrue(v.get("active")),
                    b.or(b.like(b.lower(v.<String>get("name")),pattern,'\\'),
                        b.and(b.isTrue(g.get("active")),b.like(b.lower(g.<String>get("name")),pattern,'\\')),
                        b.and(b.isTrue(g.get("active")),b.isTrue(value.get("active")),
                            b.like(b.lower(value.<String>get("name")),pattern,'\\'))));
                return b.or(name,b.like(b.lower(r.<String>get("description")),pattern,'\\'),b.exists(match));
            });
        }
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) throw CatalogProblem.invalid();
        if (minPrice != null || maxPrice != null || order != PriceSort.DEFAULT) {
            specification = specification.and((root, query, builder) -> {
                // Match CatalogViews.summary: the least expensive active variant before options.
                Subquery<Long> minimum = query.subquery(Long.class);
                Root<Variant> variant = minimum.from(Variant.class);
                minimum.select(builder.min(variant.<Long>get("priceVnd")))
                    .where(builder.equal(variant.get("product"), root), builder.isTrue(variant.get("active")));
                if (order != PriceSort.DEFAULT && !isCount(query)) {
                    query.orderBy(order == PriceSort.ASC ? builder.asc(minimum) : builder.desc(minimum),
                        builder.asc(root.get("name")), builder.asc(root.get("id")));
                }
                Predicate bounds = builder.conjunction();
                if (minPrice != null) bounds = builder.and(bounds, builder.ge(minimum, minPrice));
                if (maxPrice != null) bounds = builder.and(bounds, builder.le(minimum, maxPrice));
                return bounds;
            });
        }
        Sort sort = order == PriceSort.DEFAULT ? Sort.by("name", "id") : Sort.unsorted();
        return CatalogViews.page(products.findAll(specification, PageRequest.of(page, size, sort)), CatalogViews::summary);
    }
    private static boolean isCount(CriteriaQuery<?> query) {
        return query.getResultType() == Long.class || query.getResultType() == long.class;
    }

    public ProductDetail product(UUID id) {return CatalogViews.detail(products.findOne(visible().and((r,q,b)->b.equal(r.get("id"),id))).orElseThrow(CatalogProblem::missing));}
    private Specification<Product> visible() {
        return (root,query,builder)-> {
            if(!isCount(query)) root.fetch("category",JoinType.INNER);
            Subquery<UUID> active=query.subquery(UUID.class);Root<Variant> variant=active.from(Variant.class);
            active.select(variant.get("id")).where(builder.equal(variant.get("product"),root),builder.isTrue(variant.get("active")));
            return builder.and(builder.equal(root.get("status"),ProductStatus.PUBLISHED),builder.isTrue(root.get("category").get("active")),builder.exists(active));
        };
    }
}
