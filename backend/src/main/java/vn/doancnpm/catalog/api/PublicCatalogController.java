package vn.doancnpm.catalog.api;

import org.springframework.web.bind.annotation.*;
import org.springframework.util.MultiValueMap;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.catalog.application.*;
import java.util.UUID;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@RestController @RequestMapping("/api/v1/catalog")
public class PublicCatalogController {
    private final CatalogReadService read;
    public PublicCatalogController(CatalogReadService read) {this.read=read;}
    @GetMapping("/categories") public PageView<CategoryView> categories(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return read.categories(page,size);}
    @GetMapping("/products") public PageView<ProductSummary> products(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
        @RequestParam(required=false) UUID categoryId,@RequestParam(required=false) ProductType type,@RequestParam(required=false) String q,
        @RequestParam(defaultValue="PUBLISHED") ProductStatus status, @RequestParam MultiValueMap<String,String> params) {
        if(status!=ProductStatus.PUBLISHED) throw CatalogProblem.invalid();
        String sort = single(params, "sort");
        var order = switch (sort == null ? "default" : sort) {
            case "default" -> CatalogReadService.PriceSort.DEFAULT;
            case "priceAsc" -> CatalogReadService.PriceSort.ASC;
            case "priceDesc" -> CatalogReadService.PriceSort.DESC;
            default -> throw CatalogProblem.invalid();
        };
        String delivery = single(params, "deliveryOnly");
        if (delivery != null && !delivery.equals("true") && !delivery.equals("false")) throw CatalogProblem.invalid();
        return read.products(page, size, categoryId, type, q,
            price(params, "minPriceVnd"), price(params, "maxPriceVnd"), order, "true".equals(delivery));
    }
    private static String single(MultiValueMap<String,String> params, String name) {
        var values = params.get(name);
        if (values == null) return null;
        if (values.size() != 1) throw CatalogProblem.invalid();
        return values.getFirst();
    }
    private static Long price(MultiValueMap<String,String> params, String name) {
        String value = single(params, name);
        if (value == null) return null;
        try {
            return Money.parse(value);
        } catch (IllegalArgumentException ex) {
            throw CatalogProblem.invalid();
        }
    }
    @GetMapping("/products/{id}") public ProductDetail product(@PathVariable UUID id) {return read.product(id);}
}
