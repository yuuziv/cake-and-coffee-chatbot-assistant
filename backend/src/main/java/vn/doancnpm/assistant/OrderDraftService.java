package vn.doancnpm.assistant;

import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.catalog.application.CatalogViews.*;
import vn.doancnpm.catalog.application.CatalogSelectionService.Choice;
import vn.doancnpm.catalog.domain.CatalogTypes.OptionMode;
import vn.doancnpm.catalog.domain.Money;

/** Read-only one-item configuration; no cart mutation dependency. */
@Service
public class OrderDraftService {
    private final CatalogReadService read;
    private final CatalogSelectionService selection;
    public OrderDraftService(CatalogReadService read,CatalogSelectionService selection){this.read=read;this.selection=selection;}
    record Pending(UUID productId,String productName,UUID variantId,String variantName,int quantity,List<Choice> choices){
        @Override public String toString(){return "Pending[redacted]";}
    }
    public record PreviewChoice(UUID valueId,String groupName,String valueName,int quantity){}
    public record Preview(UUID productId,String productName,UUID variantId,String variantName,int quantity,
        List<PreviewChoice> choices,String unitPriceVnd,String totalVnd){
        @Override public String toString(){return "Preview[redacted]";}
    }
    record Result(String message,Pending pending,Preview preview,UUID productId,String productName){}
    static Map<String,Object> state(CatalogRequest catalog,Pending pending){
        var result=new HashMap<>(CatalogRequest.stateData(catalog));
        if(pending!=null){
            result.put("orderPending",true);result.put("orderProduct",pending.productName());
            result.put("orderVariant",pending.variantName()==null?"":pending.variantName());result.put("orderQuantity",pending.quantity());
        }
        return Map.copyOf(result);
    }
    private static String norm(String value){
        return Normalizer.normalize(value,Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
    }
    private static boolean mentions(String current,String label){
        return java.util.regex.Pattern.compile("(?U)(?<![\\p{L}\\p{M}\\p{N}])"+
            java.util.regex.Pattern.quote(norm(label))+"(?![\\p{L}\\p{M}\\p{N}])").matcher(norm(current)).find();
    }
    private static boolean same(String a,String b){return a!=null&&b!=null&&norm(a).equals(norm(b));}
    private static boolean variantMatch(String proposed,String name){
        String p=norm(proposed),n=norm(name);
        return p.equals(n)||n.equals("ly "+p)||n.equals("size "+p)||p.equals("size "+n);
    }
    private static Result message(String message,Pending pending,ProductDetail detail){
        return new Result(message,pending,null,detail==null?null:detail.id(),detail==null?null:detail.name());
    }
    private static Result separateItems(){
        return message("Mèo soạn từng món một. Bạn chọn món đầu tiên và xác nhận riêng từng món trong giỏ nhé.",null,null);
    }
    private static String vnd(long v){return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(v)+" đ";}
    /** Only fully recognized public catalog requests take this local read-only path. */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5,noRollbackFor=CatalogProblem.class)
    public Optional<Result> tryLiteral(String current,CatalogRequest catalog){
        if(OrderEvidence.multipleItems(current))return Optional.of(separateItems());
        var parsed=OrderEvidence.literalOrder(current);
        if(parsed.isEmpty())return trySimple(current,catalog);
        var literal=parsed.get();
        var page=read.products(0,5,null,null,literal.product(),null,null,CatalogReadService.PriceSort.ASC);
        var exact=page.items().stream().filter(x->same(x.name(),literal.product())).toList();
        ProductSummary item;
        if(exact.size()==1&&page.totalElements()==page.items().size())item=exact.getFirst();
        else if(page.totalElements()==1&&page.items().size()==1&&OrderEvidence.literalProduct(current,page.items().getFirst().name()))
            item=page.items().getFirst();
        else return Optional.empty();
        ProductDetail detail;
        try{detail=read.product(item.id());}catch(CatalogProblem missing){
            if(missing.code()!=CatalogProblem.Code.NOT_FOUND)throw missing;
            return Optional.empty();
        }
        var variants=detail.variants().stream().filter(v->v.active()&&variantMatch(literal.size(),v.name())).toList();
        if(variants.size()!=1)return Optional.empty();
        var groups=variants.getFirst().groups().stream().filter(GroupView::active).toList();
        // Every suffix must be a real option label or the narrow price-request syntax.
        // Mixed instructions remain with normal semantic routing.
        for(String option:literal.options()){
            long matches=groups.stream().flatMap(g->g.values().stream().filter(ValueView::active)
                .filter(v->same(option,v.name())||same(option,g.name()+" "+v.name())||
                    same(option,g.name()+": "+v.name()))).count();
            if(matches!=1)return Optional.empty();
        }
        var state=new CatalogRequest(detail.name(),CatalogRequest.Kind.ANY,null,CatalogRequest.Mode.DETAIL,
            catalog==null?null:catalog.rememberedBudget()).withSelection(detail.id(),detail.name());
        var result=prepare(new OrderProposal(detail.name(),"",0,List.of()),state,null,current);
        if(literal.priceRequested()&&result.preview()!=null)
            result=new Result("Mèo không thể đổi giá theo yêu cầu; dùng giá thực đơn hiện tại. "+result.message(),
                result.pending(),result.preview(),result.productId(),result.productName());
        return Optional.of(result);
    }

    private Optional<Result> trySimple(String current,CatalogRequest catalog){
        var parsed=OrderEvidence.simpleOrder(current);
        if(parsed.isEmpty())return Optional.empty();
        var order=parsed.get();
        var page=read.products(0,5,null,null,order.product(),null,null,CatalogReadService.PriceSort.ASC);
        // Exact full product name only. Do not treat mixed instructions as an order.
        var matches=page.items().stream().filter(x->same(x.name(),order.product())).toList();
        if(matches.size()!=1||page.totalElements()!=page.items().size())return Optional.empty();
        var item=matches.getFirst();
        if(order.quantity()<1)return Optional.of(message("Mỗi món chỉ hỗ trợ số lượng từ 1 đến 10. Bạn ghi lại số lượng hợp lệ nhé.",null,null));
        var selected=new CatalogRequest(item.name(),CatalogRequest.Kind.ANY,null,CatalogRequest.Mode.DETAIL,
            catalog==null?null:catalog.rememberedBudget()).withSelection(item.id(),item.name());
        // Canonical text only uses the exact catalog name and explicitly parsed quantity.
        return Optional.of(prepare(new OrderProposal(item.name(),"",0,List.of()),selected,null,
            "Cho mình "+order.quantity()+" phần "+item.name()));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5,noRollbackFor=CatalogProblem.class)
    public Result prepare(OrderProposal proposal,CatalogRequest catalog,Pending previous,String current){
        if(OrderEvidence.multipleItems(current))return separateItems();
        Integer explicitQuantity=OrderEvidence.quantity(current);
        boolean invalidQuantity=explicitQuantity!=null&&explicitQuantity<1;
        String quantityError="Mỗi món chỉ hỗ trợ số lượng từ 1 đến 10. Bạn ghi lại số lượng hợp lệ nhé.";
        if(OrderEvidence.negated(current)&&!OrderEvidence.configurationCorrection(current))
            return message("Mèo chưa chắc bạn muốn giữ hay bỏ tùy chọn nào. Bạn ghi rõ cấu hình muốn chọn, hoặc chọn trực tiếp trên trang món nhé.",null,null);
        boolean fresh=OrderEvidence.newOrder(current);
        String proposed=proposal.product();
        UUID productId=null;
        // Product labels are the only model-proposed field used. A stale label
        // cannot displace the known product during a configuration-only turn.
        if(previous!=null&&OrderEvidence.literalProduct(current,previous.productName()))
            productId=previous.productId();
        else if(catalog!=null&&catalog.selectedId()!=null&&OrderEvidence.literalProduct(current,catalog.selectedName()))
            productId=catalog.selectedId();
        else if(!proposed.isBlank()&&OrderEvidence.literalProduct(current,proposed)){
            var page=read.products(0,5,null,null,proposed,null,null,CatalogReadService.PriceSort.ASC);
            var exact=page.items().stream().filter(x->same(x.name(),proposed)).toList();
            if(exact.size()==1&&page.totalElements()==page.items().size())productId=exact.getFirst().id();
            else if(page.totalElements()==1&&page.items().size()==1)productId=page.items().getFirst().id();
        }else if(!fresh||OrderEvidence.reference(current)){
            if(previous!=null)productId=previous.productId();
            else if(catalog!=null)productId=catalog.selectedId();
        }
        if(productId==null)return message(invalidQuantity?quantityError:
            "Bạn muốn thêm món nào? Hãy nói tên một món cụ thể trong thực đơn nhé.",null,null);
        ProductDetail detail;
        try{detail=read.product(productId);}catch(CatalogProblem missing){
            if(missing.code()!=CatalogProblem.Code.NOT_FOUND)throw missing;
            return message("Món này không còn hiển thị trên thực đơn công khai. Bạn chọn món khác nhé.",null,null);
        }
        if(invalidQuantity)return message(quantityError,null,detail);
        boolean continuing=!fresh&&previous!=null&&previous.productId().equals(detail.id());
        int quantity=explicitQuantity!=null?explicitQuantity:continuing?previous.quantity():1;
        var variants=detail.variants().stream().filter(VariantView::active).toList();
        var sizes=OrderEvidence.sizes(current);
        List<VariantView> matches;
        if(sizes.size()>1)
            return message("Bạn chọn đúng một size cho món này nhé.",null,detail);
        if(sizes.size()==1)matches=variants.stream().filter(v->variantMatch(sizes.getFirst(),v.name())).toList();
        else {
            var named=variants.stream().filter(v->OrderEvidence.mentions(current,v.name())).toList();
            if(!named.isEmpty())matches=named;
            else if(continuing&&previous.variantId()!=null)matches=variants.stream().filter(v->v.id().equals(previous.variantId())).toList();
            else matches=variants.size()==1?variants:List.of();
        }
        if(matches.size()!=1){
            String names=variants.stream().limit(8).map(VariantView::name).reduce((a,b)->a+", "+b).orElse("chưa có");
            return message((sizes.isEmpty()?"Bạn chọn size/biến thể của "+detail.name()+" nhé: ":"Size yêu cầu không có hoặc chưa rõ. Size của "+detail.name()+": ")+names+". Sau đó chọn tùy chọn nếu có.",
                new Pending(detail.id(),detail.name(),null,null,quantity,List.of()),detail);
        }
        var variant=matches.getFirst();
        var groups=variant.groups().stream().filter(GroupView::active).toList();
        if(groups.stream().anyMatch(g->g.mode()==OptionMode.TEXT))
            return message("Món này có tùy chọn nội dung chữ. Hãy cấu hình trực tiếp trên trang món để kiểm tra đầy đủ.",null,detail);
        var activeValues=new HashMap<UUID,ValueView>();var owners=new HashMap<UUID,GroupView>();
        for(var group:groups)for(var value:group.values())if(value.active()){activeValues.put(value.id(),value);owners.put(value.id(),group);}
        var choices=new LinkedHashMap<UUID,Choice>();
        if(continuing&&variant.id().equals(previous.variantId()))
            for(var choice:previous.choices()){
                if(!activeValues.containsKey(choice.valueId()))
                    return message("Tùy chọn trước đã thay đổi. Bạn chọn lại tùy chọn cho món này nhé.",
                        new Pending(detail.id(),detail.name(),variant.id(),variant.name(),quantity,List.of()),detail);
                choices.put(choice.valueId(),choice);
            }
        var changes=new LinkedHashMap<UUID,Choice>();var touched=new HashSet<UUID>();
        // Catalog values, not extractor output, are the authoritative vocabulary.
        // Iterate in catalog order so repeated runs produce identical selections.
        String optionText=OrderEvidence.norm(current).replace(OrderEvidence.norm(detail.name())," ");
        for(var group:groups)for(var value:group.values()){
            if(!value.active()||!OrderEvidence.mentions(optionText,value.name()))continue;
            var named=activeValues.values().stream().filter(v->same(v.name(),value.name())).toList();
            if(named.size()>1){
                var qualified=named.stream().filter(v->
                    OrderEvidence.mentions(optionText,owners.get(v.id()).name()+" "+v.name())||
                    OrderEvidence.mentions(optionText,owners.get(v.id()).name()+": "+v.name())).toList();
                if(qualified.isEmpty())return message("Lựa chọn “"+value.name()+"” có ở nhiều nhóm. Bạn ghi rõ tên nhóm nhé.",
                    new Pending(detail.id(),detail.name(),variant.id(),variant.name(),quantity,List.copyOf(choices.values())),detail);
                if(qualified.stream().noneMatch(v->v.id().equals(value.id())))continue;
            }
            // Phase 5A accepts one unit per selected option. Explicit multi-unit
            // topping requests must use the normal product configurator.
            if(java.util.regex.Pattern.compile("(?U)(?<![\\p{L}\\p{N}])(?:[0-9]+|hai|ba|bốn|năm)\\s*(?:phần|lần|x)?\\s*"+
                java.util.regex.Pattern.quote(OrderEvidence.norm(value.name()))+"(?![\\p{L}\\p{N}])").matcher(optionText).find())
                return message("Tùy chọn có số lượng riêng cần được cấu hình trên trang món nhé.",null,detail);
            changes.put(value.id(),new Choice(value.id(),1));touched.add(group.id());
        }
        // Unknown explicit options must not be silently dropped if the model
        // identifies a value the customer really mentioned.
        for(var option:proposal.options()){
            if(OrderEvidence.mentions(optionText,option.value())&&
                activeValues.values().stream().noneMatch(v->same(v.name(),option.value())))
                return message("Mèo chưa xác định được tùy chọn “"+option.value()+"”. Bạn chọn theo tên trong thực đơn nhé.",
                    new Pending(detail.id(),detail.name(),variant.id(),variant.name(),quantity,List.copyOf(choices.values())),detail);
        }
        choices.entrySet().removeIf(e->touched.contains(owners.get(e.getKey()).id()));
        choices.putAll(changes);
        var pending=new Pending(detail.id(),detail.name(),variant.id(),variant.name(),quantity,List.copyOf(choices.values()));
        var missing=new ArrayList<String>();
        for(var group:groups){
            int count=choices.values().stream().filter(c->owners.get(c.valueId()).id().equals(group.id())).mapToInt(Choice::quantity).sum();
            if(count<group.minSelections()||count>group.maxSelections()){
                String values=group.values().stream().filter(ValueView::active).limit(8).map(ValueView::name).reduce((a,b)->a+" / "+b).orElse("chưa có");
                missing.add(group.name()+" ("+values+")");
            }
        }
        if(!missing.isEmpty())return message("Bạn chọn lại hoặc bổ sung: "+String.join("; ",missing)+". Mèo chưa thêm gì vào giỏ.",pending,detail);
        if(continuing&&changes.isEmpty()&&explicitQuantity==null&&sizes.isEmpty()&&
            variants.stream().noneMatch(v->OrderEvidence.mentions(current,v.name())))
            return message("Bạn ghi rõ size, số lượng hoặc tên tùy chọn muốn thay đổi nhé. Mèo chưa thêm gì vào giỏ.",pending,detail);
        try{
            var price=selection.deliveryPreview(variant.id(),pending.choices(),List.of());
            if(!detail.id().equals(price.productId())||!variant.id().equals(price.variantId()))throw new IllegalStateException("Catalog changed");
            long total=Money.multiply(Money.parse(price.unitPriceVnd()),quantity);
            var preview=new Preview(price.productId(),price.productName(),price.variantId(),price.variantName(),quantity,
                price.options().stream().map(o->new PreviewChoice(o.valueId(),o.groupName(),o.valueName(),o.quantity())).toList(),
                price.unitPriceVnd(),Money.format(total));
            String budget=catalog!=null&&catalog.rememberedBudget()!=null&&total>catalog.rememberedBudget()
                ?" Vượt ngân sách đã nhớ "+vnd(total-catalog.rememberedBudget())+".":"";
            return new Result("Mèo đã chuẩn bị "+quantity+" × "+price.productName()+" ("+price.variantName()+"), tạm tính "+vnd(total)+"."+budget+
                " Kiểm tra cấu hình bên dưới và bấm xác nhận thêm giỏ. Chưa giữ hàng, chưa đặt đơn.",pending,preview,detail.id(),detail.name());
        }catch(CatalogProblem invalid){
            return message("Cấu hình này chưa hợp lệ hoặc món chưa thể bán. Bạn kiểm tra lại tùy chọn trên trang món nhé.",null,detail);
        }catch(ArithmeticException overflow){
            return message("Giá cấu hình vượt giới hạn hỗ trợ. Bạn giảm số lượng hoặc chọn lại món nhé.",null,detail);
        }
    }
}
