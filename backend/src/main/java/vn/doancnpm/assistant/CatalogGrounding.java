package vn.doancnpm.assistant;

import java.text.NumberFormat;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.catalog.application.CatalogReadService;
import vn.doancnpm.catalog.application.CatalogProblem;
import vn.doancnpm.catalog.application.CatalogViews.*;
import vn.doancnpm.catalog.domain.CatalogTypes.ProductType;
import vn.doancnpm.catalog.domain.CatalogTypes.OptionMode;
import vn.doancnpm.catalog.domain.Money;

/** Reuses public catalog visibility. No direct SQL, staff/recipe/inventory APIs, or business writes. */
@Service
public class CatalogGrounding {
    static final int LIMIT=5;
    private final CatalogReadService read;
    public CatalogGrounding(CatalogReadService read){this.read=read;}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
    public OllamaAssistant.Reply lookup(CatalogRequest request) {
        return lookupWithState(request).reply();
    }
    record Result(OllamaAssistant.Reply reply,CatalogRequest state){}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
    public OllamaAssistant.Reply compare(String first,String second){
        var out=new StringBuilder("Mèo đối chiếu giá và lựa chọn công khai:\n");
        for(String name:List.of(first,second)){
            var publicMatches=read.products(0,LIMIT,null,null,name,null,null,CatalogReadService.PriceSort.ASC).items();
            var exact=publicMatches.stream().filter(item->item.name().equalsIgnoreCase(name)).toList();
            if(exact.size()!=1)
                return new OllamaAssistant.Reply("Mèo cần tên chính xác của cả hai món đang có trên thực đơn để so sánh.");
            appendDetail(out,read.product(exact.getFirst().id()),null);
            out.append('\n');
        }
        return reply(out.append("Giá chưa gồm tùy chọn hoặc phí. Bạn kiểm tra cấu hình trước khi tính tổng."));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
    public Result lookupWithState(CatalogRequest request) {
        if(request.mode()==CatalogRequest.Mode.UPDATE_BUDGET&&request.selectedId()==null){
            return result(new StringBuilder(budgetMessage(request.rememberedBudget())),request,null,null);
        }
        if(request.selectedId()!=null){
            ProductDetail detail;
            try{detail=read.product(request.selectedId());}
            catch(CatalogProblem missing){
                if(missing.code()!=CatalogProblem.Code.NOT_FOUND)throw missing;
                String prefix=request.mode()==CatalogRequest.Mode.UPDATE_BUDGET?budgetMessage(request.rememberedBudget())+" ":"";
                return result(new StringBuilder(prefix+"Món vừa chọn không còn hiển thị trên thực đơn công khai. Bạn chọn món khác nhé."),
                    request.withCandidates(List.of()),null,null);
            }
            StringBuilder out=new StringBuilder();
            if(request.mode()==CatalogRequest.Mode.UPDATE_BUDGET)out.append(budgetMessage(request.rememberedBudget())).append('\n');
            Long budget=request.mode()==CatalogRequest.Mode.UPDATE_BUDGET?request.rememberedBudget():request.maxPriceVnd();
            if(request.mode()==CatalogRequest.Mode.CHECK_BUDGET||request.mode()==CatalogRequest.Mode.UPDATE_BUDGET){
                if(budget!=null)appendBudget(out,detail,budget);
                else out.append(label(detail.name())).append(" vẫn có trên thực đơn công khai.");
            }else{
                appendDetail(out,detail,null);
                out.append("Giá chưa gồm tùy chọn/phí; xem cấu hình trên trang món.");
            }
            return result(out,request,detail.id(),detail.name());
        }
        String query=request.query().isEmpty()?null:request.query();
        var types=switch(request.kind()){
            case ANY -> Collections.<ProductType>singletonList(null);
            case DRINK -> List.of(ProductType.MADE_TO_ORDER_DRINK);
            case CAKE -> List.of(ProductType.FINISHED_STOCK_CAKE,ProductType.SCHEDULED_CUSTOM_CAKE);
        };
        var found=search(types,query,request.maxPriceVnd(),request.mode());
        var items=found.items();
        long total=found.total();
        if(items.isEmpty()&&request.maxPriceVnd()!=null&&query!=null){
            var outside=search(types,query,null,request.mode());
            if(!outside.items().isEmpty()){
                StringBuilder over=new StringBuilder("Mèo tìm thấy món liên quan, nhưng giá cơ bản thấp nhất vượt ngân sách ")
                    .append(vnd(request.maxPriceVnd())).append(":\n");
                appendList(over,outside.items());
                over.append("Giá chưa gồm tùy chọn/phí. Bạn muốn tăng ngân sách hay đổi món?");
                var only=outside.total()==1&&outside.items().size()==1?outside.items().getFirst():null;
                return result(over,request,only==null?null:only.id(),only==null?null:only.name());
            }
        }
        StringBuilder out=new StringBuilder("Mèo vừa tra thực đơn công khai");
        if(query!=null)out.append(request.mode()==CatalogRequest.Mode.RELATED?" liên quan “":" theo tên “").append(query).append("”");
        if(request.kind()==CatalogRequest.Kind.DRINK)out.append(", nhóm đồ uống");
        if(request.kind()==CatalogRequest.Kind.CAKE)out.append(", nhóm bánh");
        if(request.maxPriceVnd()!=null)out.append(", giá cơ bản tối đa ").append(vnd(request.maxPriceVnd()));
        out.append(".\n");
        if(items.isEmpty()){
            out.append("Chưa tìm thấy món khớp bộ lọc này. Bạn thử tên khác hoặc xem toàn bộ thực đơn nhé.");
            return result(out,request,null,null);
        }
        if(request.mode()==CatalogRequest.Mode.LOWEST){
            var minimum=items.getFirst();
            out.append("Một món có giá cơ bản thấp nhất trong nhóm đang xem:\n");
            appendList(out,List.of(minimum));
            out.append("Giá chưa gồm tùy chọn hoặc phí.");
            return result(out,request,minimum.id(),minimum.name());
        }
        var only=total==1&&items.size()==1?items.getFirst():null;
        if(query==null||only==null||request.mode()==CatalogRequest.Mode.RELATED)
            request=request.withCandidates(items.stream().limit(LIMIT)
                .map(item->new CatalogRequest.Candidate(item.id(),label(item.name()))).toList());
        if(query!=null&&only!=null&&request.mode()!=CatalogRequest.Mode.RELATED){
            ProductDetail detail=read.product(items.getFirst().id());
            if(request.mode()==CatalogRequest.Mode.CHECK_BUDGET&&request.maxPriceVnd()!=null)
                appendBudget(out,detail,request.maxPriceVnd());
            else appendDetail(out,detail,request.maxPriceVnd());
        }else{
            out.append("Một số món phù hợp bộ lọc:\n");
            appendList(out,items);
            if(total>LIMIT)out.append("Còn kết quả khác trong thực đơn.\n");
            out.append("Bạn muốn xem biến thể và tùy chọn của món nào?\n");
        }
        if(request.mode()==CatalogRequest.Mode.RELATED)
            out.append("Khớp tên/mô tả/tùy chọn công khai, không xác nhận thành phần thực tế.\n");
        out.append("Giá trên chưa gồm tùy chọn/phí; kiểm tra cấu hình thật trên trang món.");
        return result(out,request,only==null?null:only.id(),only==null?null:only.name());
    }
    private static Result result(StringBuilder out,CatalogRequest request,UUID id,String name){
        // Only a public catalog row may supply the selected identifier.
        String safeName=name==null?null:label(name);
        return new Result(reply(out),request.withSelection(id,safeName));
    }
    private static String budgetMessage(Long budget){
        return budget==null?"Mèo đã bỏ giới hạn ngân sách.":"Mèo đã cập nhật ngân sách của bạn lên "+vnd(budget)+".";
    }
    private static void appendBudget(StringBuilder out,ProductDetail detail,long budget){
        long minimum=detail.variants().stream().filter(VariantView::active)
            .mapToLong(v->Money.parse(v.priceVnd())).min().orElseThrow();
        out.append(label(detail.name())).append(" có giá cơ bản từ ").append(vnd(minimum)).append(". ");
        if(minimum>budget)out.append("Vượt ngân sách ").append(vnd(budget)).append(" của bạn ").append(vnd(minimum-budget)).append(".");
        else out.append("Giá cơ bản nằm trong ngân sách ").append(vnd(budget)).append(".");
        out.append(" Chưa tính tùy chọn/phí; kiểm tra cấu hình khi chọn món.");
    }
    private record Matches(List<ProductSummary> items,long total){}
    private Matches search(List<ProductType> types,String query,Long budget,CatalogRequest.Mode mode){
        var items=new ArrayList<ProductSummary>();long total=0;
        for(var type:types){
            var page=mode==CatalogRequest.Mode.RELATED
                ? read.relatedProducts(0,LIMIT,type,query,budget)
                : read.products(0,LIMIT,null,type,query,null,budget,CatalogReadService.PriceSort.ASC);
            items.addAll(page.items());total+=page.totalElements();
        }
        items.sort(Comparator.comparingLong((ProductSummary item)->Money.parse(item.minimumBasePriceBeforeOptionsVnd()))
            .thenComparing(ProductSummary::name).thenComparing(ProductSummary::id));
        return new Matches(List.copyOf(items),total);
    }
    private static void appendList(StringBuilder out,List<ProductSummary> items){
        for(var item:items.stream().limit(LIMIT).toList())
            out.append("• ").append(label(item.name())).append(" — từ ")
                .append(vnd(Money.parse(item.minimumBasePriceBeforeOptionsVnd()))).append('\n');
    }
    private static void appendDetail(StringBuilder out,ProductDetail detail,Long budget){
        out.append(label(detail.name())).append(":\n");
        var variants=detail.variants().stream().filter(VariantView::active)
            .filter(v->budget==null||Money.parse(v.priceVnd())<=budget)
            .sorted(Comparator.comparingLong(v->Money.parse(v.priceVnd()))).toList();
        for(var variant:variants.stream().limit(3).toList()){
            out.append("• ").append(label(variant.name())).append(" — ").append(vnd(Money.parse(variant.priceVnd()))).append('\n');
            var groups=variant.groups().stream().filter(GroupView::active).toList();
            for(var group:groups.stream().limit(2).toList()){
                out.append("  ").append(label(group.name())).append(group.minSelections()>0?" (bắt buộc)":" (tùy chọn)").append(": ");
                if(group.mode()==OptionMode.TEXT){
                    out.append("nhập chữ, phụ thu ").append(vnd(Money.parse(group.textSurchargeVnd())));
                }else{
                    var values=group.values().stream().filter(ValueView::active).toList();
                    if(values.isEmpty())out.append("chưa có lựa chọn hiển thị");
                    for(int i=0;i<Math.min(values.size(),3);i++){
                        if(i>0)out.append("; ");
                        var value=values.get(i);
                        out.append(label(value.name())).append(" +").append(vnd(Money.parse(value.surchargeVnd())));
                    }
                    if(values.size()>3)out.append("; …");
                }
                out.append('\n');
            }
            if(groups.size()>2||!variant.exclusions().isEmpty())out.append("  Còn tùy chọn hoặc ràng buộc kết hợp; xem chi tiết món.\n");
        }
        if(variants.size()>3)out.append("Còn biến thể khác; xem chi tiết món.\n");
    }
    private static String label(String value){
        if(value==null||value.isBlank()||!ContextBuilder.safeText(value))
            throw new OllamaAssistant.Failure(503,"ASSISTANT_UNAVAILABLE");
        // Catalog labels are displayed as literal text, never interpolated into system instructions.
        String clean=value.replaceAll("\\s+"," ").strip();
        if(clean.length()>80){
            int end=clean.offsetByCodePoints(0,Math.min(clean.codePointCount(0,clean.length()),60));
            return clean.substring(0,end)+"…";
        }
        return clean;
    }
    private static String vnd(long amount){
        return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(amount)+" đ";
    }
    private static OllamaAssistant.Reply reply(StringBuilder text){
        String result=text.toString();
        if(result.length()>4096||!ContextBuilder.safeText(result))
            throw new OllamaAssistant.Failure(503,"ASSISTANT_UNAVAILABLE");
        return new OllamaAssistant.Reply(result);
    }
}
