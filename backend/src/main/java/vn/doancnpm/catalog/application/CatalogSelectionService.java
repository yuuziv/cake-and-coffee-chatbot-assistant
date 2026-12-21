package vn.doancnpm.catalog.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.infrastructure.CatalogSelectionReader;
import vn.doancnpm.catalog.domain.Money;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

/** Internal selection/price contract; deliberately no Cart/Checkout or public quote HTTP endpoint. */
@Service
public class CatalogSelectionService {
    public record Choice(UUID valueId,int quantity) {}
    public record Text(UUID groupId,String text) {}
    public record SelectedOption(UUID groupId,String groupName,UUID valueId,String valueName,int quantity,String surchargeVnd) {}
    public record SelectedText(UUID groupId,String groupName,String text,String surchargeVnd) {}
    public record Revisions(long categoryVersion,long productVersion,long variantVersion,Long recipeVersion) {}
    public record PriceSnapshot(UUID productId,UUID variantId,UUID categoryId,String productName,String variantName,ProductType type,
        String basePriceVnd,String surchargeVnd,String unitPriceVnd,List<SelectedOption> options,List<SelectedText> texts,
        Revisions revisions,UUID recipeVersionId,MaterialHandling materialHandling) {}
    private final CatalogConsistencyGuard guard;
    private final CatalogSelectionReader reader;
    public CatalogSelectionService(CatalogSelectionReader reader,CatalogConsistencyGuard guard) {this.reader=reader;this.guard=guard;}

    @Transactional
    public PriceSnapshot snapshot(UUID variantId,List<Choice> choices,List<Text> texts) {
        if(variantId==null) throw invalid();
        guard.shared();
        return validate(reader.lock(variantId),choices,texts);
    }
    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ, noRollbackFor=CatalogProblem.class)
    public PriceSnapshot preview(UUID variantId,List<Choice> choices,List<Text> texts) {
        if(variantId==null) throw invalid();
        return validate(reader.preview(variantId),choices,texts);
    }
    @Transactional
    public PriceSnapshot deliverySnapshot(UUID variantId,List<Choice> choices,List<Text> texts) {
        if (variantId==null) throw invalid();
        guard.shared();
        return validateDelivery(reader.lock(variantId),choices,texts);
    }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ, noRollbackFor=CatalogProblem.class)
    public PriceSnapshot deliveryPreview(UUID variantId,List<Choice> choices,List<Text> texts) {
        if (variantId==null) throw invalid();
        return validateDelivery(reader.preview(variantId),choices,texts);
    }

    private PriceSnapshot validateDelivery(CatalogSelectionReader.State state,List<Choice> choices,List<Text> texts) {
        if (!state.base().deliveryEnabled()) throw new CatalogProblem(CatalogProblem.Code.NOT_SELLABLE);
        return validate(state,choices,texts);
    }

    private PriceSnapshot validate(CatalogSelectionReader.State state,List<Choice> choices,List<Text> texts) {
        if(state==null||choices==null||texts==null||choices.size()>100||texts.size()>10) throw invalid();
        var base=state.base();
        if(!"PUBLISHED".equals(base.status())||!base.categoryActive()||!base.variantActive()||
            base.type()!=ProductType.FINISHED_STOCK_CAKE&&(state.recipe()==null||state.recipe().currentVersionId()==null)) throw new CatalogProblem(CatalogProblem.Code.NOT_SELLABLE);
        Map<UUID,GroupView> groups=new HashMap<>();Map<UUID,ValueView> values=new HashMap<>();Map<UUID,GroupView> owners=new HashMap<>();
        state.groups().forEach(g->{groups.put(g.id(),g);g.values().forEach(v->{values.put(v.id(),v);owners.put(v.id(),g);});});
        Set<UUID> selected=new HashSet<>();Set<UUID> textGroups=new HashSet<>();Map<UUID,Integer> counts=new HashMap<>();
        List<SelectedOption> selectedOptions=new ArrayList<>();List<SelectedText> selectedTexts=new ArrayList<>();long extras=0;
        try {
            for(Choice choice:choices) {
                if(choice==null||choice.valueId()==null||!selected.add(choice.valueId())) throw invalid();
                ValueView value=values.get(choice.valueId());GroupView group=owners.get(choice.valueId());
                if(value==null||group.mode()==OptionMode.TEXT||choice.quantity()<1||choice.quantity()>value.maxQuantity()) throw invalid();
                counts.merge(group.id(),choice.quantity(),Math::addExact);
                long price=Money.multiply(Money.parse(value.surchargeVnd()),choice.quantity());extras=Money.add(extras,price);
                selectedOptions.add(new SelectedOption(group.id(),group.name(),value.id(),value.name(),choice.quantity(),Money.format(price)));
            }
            for(Text text:texts) {
                if(text==null||text.groupId()==null||!textGroups.add(text.groupId())) throw invalid();
                GroupView group=groups.get(text.groupId());
                if(group==null||group.mode()!=OptionMode.TEXT||base.type()!=ProductType.SCHEDULED_CUSTOM_CAKE||text.text()==null||text.text().isBlank()) throw invalid();
                String content=text.text().strip();
                if(content.codePointCount(0,content.length())>group.maxTextLength()||content.codePoints().anyMatch(Character::isISOControl)) throw invalid();
                counts.put(group.id(),1);extras=Money.add(extras,Money.parse(group.textSurchargeVnd()));
                selectedTexts.add(new SelectedText(group.id(),group.name(),content,group.textSurchargeVnd()));
            }
            for(GroupView group:state.groups()) {
                int count=counts.getOrDefault(group.id(),0);
                if(count<group.minSelections()||count>group.maxSelections()) throw invalid();
            }
            for(ExclusionView pair:state.exclusions()) if(selected.contains(pair.firstValueId())&&selected.contains(pair.secondValueId())) throw invalid();
            long total=Money.add(base.price(),extras);
            selectedOptions.sort(Comparator.comparing(SelectedOption::valueId));selectedTexts.sort(Comparator.comparing(SelectedText::groupId));
            return new PriceSnapshot(base.productId(),base.variantId(),base.categoryId(),base.productName(),base.variantName(),base.type(),Money.format(base.price()),Money.format(extras),Money.format(total),
                List.copyOf(selectedOptions),List.copyOf(selectedTexts),new Revisions(base.categoryVersion(),base.productVersion(),base.variantVersion(),state.recipe()==null?null:state.recipe().version()),
                state.recipe()==null?null:state.recipe().currentVersionId(),base.type()==ProductType.FINISHED_STOCK_CAKE?MaterialHandling.FINISHED_GOODS:MaterialHandling.RECIPE_AT_PRODUCTION);
        } catch(ArithmeticException overflow) {throw new CatalogProblem(CatalogProblem.Code.PRICE_OVERFLOW);}
    }
    private CatalogProblem invalid() {return new CatalogProblem(CatalogProblem.Code.INVALID_SELECTION);}
}
