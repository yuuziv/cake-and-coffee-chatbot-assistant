package vn.doancnpm.catalog.application;

import org.springframework.stereotype.Component;
import vn.doancnpm.catalog.domain.*;
import vn.doancnpm.catalog.infrastructure.*;
import vn.doancnpm.common.pagination.PaginationBounds;
import java.net.URI;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

@Component
public class CatalogRules {
    private final RecipeRepository recipes;
    public CatalogRules(RecipeRepository recipes) {this.recipes=recipes;}
    public static void expected(VersionedEntity entity,Long expected) {
        if(expected==null || expected<0) throw CatalogProblem.invalid();
        if(!expected.equals(entity.getVersion())) throw CatalogProblem.conflict();
    }
    public static long money(String input) {try {return Money.parse(input);} catch(IllegalArgumentException failure) {throw CatalogProblem.invalid();}}
    public static void page(int page,int size) {if(!PaginationBounds.valid(page,size)) throw CatalogProblem.invalid();}
    public static void groupShape(OptionMode mode,int min,int max,Integer length,long textPrice) {
        if(min<0||max<1||max>20||min>max|| (mode!=OptionMode.MULTI_CHOICE && max!=1)) throw CatalogProblem.invalid();
        if(mode==OptionMode.TEXT ? length==null||length<1||length>200 : length!=null||textPrice!=0) throw CatalogProblem.invalid();
    }
    public static void image(String url,String key) {
        if((url==null)==(key==null)) throw CatalogProblem.invalid();
        if(url!=null) {
            // A single ASCII WebP filename, never decoded or resolved before validation.
            if(url.matches("/images/products/[a-z0-9]+(?:-[a-z0-9]+)*\\.webp")) return;
            try {
                URI uri=URI.create(url);
                if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getPort()>65535||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null) throw CatalogProblem.invalid();
            } catch(IllegalArgumentException failure) {throw CatalogProblem.invalid();}
        } else if(!key.matches("[A-Za-z0-9][A-Za-z0-9_./-]{0,255}")||Arrays.asList(key.split("/",-1)).contains("..")) throw CatalogProblem.invalid();
    }
    public void validate(Product p,boolean publication) {
        List<Variant> active=p.getVariants().stream().filter(Variant::isActive).toList();
        if(publication && (!p.getCategory().isActive()||active.isEmpty())) throw CatalogProblem.conflict();
        for(Variant v:active) {
            if(p.getType()!=ProductType.FINISHED_STOCK_CAKE && recipes.findByVariant_Id(v.getId()).map(Recipe::getCurrentVersionId).isEmpty()) throw CatalogProblem.conflict();
            for(OptionGroup g:v.getGroups().stream().filter(OptionGroup::isActive).toList()) {
                groupShape(g.getMode(),g.getMinSelections(),g.getMaxSelections(),g.getMaxTextLength(),g.getTextSurchargeVnd());
                List<OptionValue> values=g.getValues().stream().filter(OptionValue::isActive).toList();
                if(g.getMode()==OptionMode.TEXT) {
                    if(p.getType()!=ProductType.SCHEDULED_CUSTOM_CAKE||!values.isEmpty()) throw CatalogProblem.invalid();
                } else {
                    if(values.isEmpty()||values.stream().mapToInt(OptionValue::getMaxQuantity).sum()<g.getMinSelections()) throw CatalogProblem.conflict();
                    if(g.getMode()==OptionMode.SINGLE_CHOICE && values.stream().anyMatch(value->value.getMaxQuantity()!=1)) throw CatalogProblem.invalid();
                }
            }
            compatibleRequiredSelection(v);
        }
    }

    /**
     * Conservative publication gate: construct one compatible minimum selection without backtracking.
     * Stable display order (then UUID) makes the outcome reproducible. Optional groups are omitted;
     * required TEXT groups can supply one bounded nonblank character after shape validation above.
     * O(V^2 + E) work for bounded values/exclusions; failure is 409, even if another ordering could work.
     */
    private void compatibleRequiredSelection(Variant variant) {
        try { compatibleRequiredPrice(variant); }
        catch(ArithmeticException overflow) { throw CatalogProblem.conflict(); }
    }
    private void compatibleRequiredPrice(Variant variant) {
        long price=variant.getPriceVnd();
        Map<UUID,Set<UUID>> incompatible=new HashMap<>();
        for(OptionExclusion pair:variant.getExclusions()) {
            incompatible.computeIfAbsent(pair.getFirstValueId(),id->new HashSet<>()).add(pair.getSecondValueId());
            incompatible.computeIfAbsent(pair.getSecondValueId(),id->new HashSet<>()).add(pair.getFirstValueId());
        }
        Set<UUID> selected=new HashSet<>();
        List<OptionGroup> required=variant.getGroups().stream()
            .filter(g->g.isActive()&&g.getMinSelections()>0)
            .sorted(Comparator.comparingInt(OptionGroup::getSortOrder).thenComparing(OptionGroup::getId)).toList();
        for(OptionGroup group:required) {
            if(group.getMode()==OptionMode.TEXT) {
                price=Money.add(price,group.getTextSurchargeVnd());
                continue;
            }
            int remaining=group.getMinSelections();
            List<OptionValue> values=group.getValues().stream().filter(OptionValue::isActive)
                .sorted(Comparator.comparingInt(OptionValue::getSortOrder).thenComparing(OptionValue::getId)).toList();
            for(OptionValue value:values) {
                if(!Collections.disjoint(selected,incompatible.getOrDefault(value.getId(),Set.of()))) continue;
                selected.add(value.getId());
                int quantity=Math.min(remaining,value.getMaxQuantity());
                price=Money.add(price,Money.multiply(value.getSurchargeVnd(),quantity));
                remaining-=quantity;
                if(remaining==0) break;
            }
            if(remaining>0) throw CatalogProblem.conflict();
        }
    }
}
