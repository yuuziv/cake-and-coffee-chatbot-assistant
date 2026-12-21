package vn.doancnpm.cart.api;

import jakarta.validation.constraints.*;
import java.util.*;
import tools.jackson.databind.annotation.JsonDeserialize;
import vn.doancnpm.catalog.application.CatalogJson;
import jakarta.validation.Valid;
import vn.doancnpm.catalog.application.CatalogSelectionService;

public final class CartRequests {
    private CartRequests() {}
    public record Choice(@NotNull UUID valueId,@NotNull @Min(1) @Max(20) @JsonDeserialize(using=CartInteger.class) Integer quantity) {}
    public record Text(@NotNull UUID groupId,@NotNull String text) {@Override public String toString(){return "Text[redacted]";}}
    public record Add(@NotNull UUID variantId,@NotNull @Size(max=100) List<@NotNull @Valid Choice> choices,
        @NotNull @Size(max=10) List<@NotNull @Valid Text> texts,@NotNull @Min(1) @Max(10) @JsonDeserialize(using=CartInteger.class) Integer quantity,
        @NotNull @JsonDeserialize(using=CatalogJson.VndString.class) String expectedVersion,
        @JsonDeserialize(using=CatalogJson.VndString.class) String expectedUnitPriceVnd,UUID expectedCartId) {
        public Add(UUID variantId,List<Choice> choices,List<Text> texts,Integer quantity,String expectedVersion){
            this(variantId,choices,texts,quantity,expectedVersion,null,null);
        }
    }
    public record Edit(@NotNull @Size(max=100) List<@NotNull @Valid Choice> choices,@NotNull @Size(max=10) List<@NotNull @Valid Text> texts,
        @NotNull @Min(1) @Max(10) @JsonDeserialize(using=CartInteger.class) Integer quantity,@NotNull @JsonDeserialize(using=CatalogJson.VndString.class) String expectedVersion,
        @JsonDeserialize(using=CatalogJson.VndString.class) String expectedUnitPriceVnd) {
        public Edit(List<Choice> choices,List<Text> texts,Integer quantity,String expectedVersion){
            this(choices,texts,quantity,expectedVersion,null);
        }
    }
    public record Merge(@NotNull @JsonDeserialize(using=CatalogJson.VndString.class) String expectedVersion) {}
    static List<CatalogSelectionService.Choice> choices(List<Choice> values) {return values.stream().map(c->new CatalogSelectionService.Choice(c.valueId(),c.quantity())).toList();}
    static List<CatalogSelectionService.Text> texts(List<Text> values) {return values.stream().map(t->new CatalogSelectionService.Text(t.groupId(),t.text())).toList();}
}
