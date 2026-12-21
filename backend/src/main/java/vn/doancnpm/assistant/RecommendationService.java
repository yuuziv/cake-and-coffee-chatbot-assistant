package vn.doancnpm.assistant;

import java.text.NumberFormat;
import java.util.*;
import java.util.regex.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.cart.application.CartViews;
import vn.doancnpm.catalog.application.CatalogReadService;
import vn.doancnpm.catalog.application.CatalogViews.ProductSummary;
import vn.doancnpm.catalog.domain.CatalogTypes.ProductType;
import vn.doancnpm.catalog.domain.Money;

/** Bounded public catalog recommendations; no analytics, model prices or cart writes. */
@Service
public class RecommendationService {
    static final int MAX_COUNT=5, LIMIT=20;
    private final CatalogReadService read;
    public RecommendationService(CatalogReadService read){this.read=read;}

    record Suggestion(UUID id,String name,String category,long basePrice){}
    record State(int count,List<Suggestion> items,CatalogRequest.Kind kind){
        State(int count,List<Suggestion> items){this(count,items,CatalogRequest.Kind.DRINK);}
        State {items=List.copyOf(items);}
        @Override public String toString(){return "RecommendationState[redacted]";}
    }
    record Result(String message,State state){}
    private static final List<String> WORDS=List.of("một","hai","ba","bốn","năm","sáu","bảy","tám","chín","mười");
    private static final String COUNT="([0-9]{1,9}|"+String.join("|",WORDS)+")";
    private static final Pattern REQUEST=Pattern.compile(
        "^(?:mèo ơi[, ]+)?(?:cho|gợi ý|đề xuất|chọn|tư vấn)\\s+(?:(?:t|tao|tôi|mình|em|anh|chị|bạn)\\s+)?"+
        "(?:thêm\\s+)?(?:"+COUNT+"\\s+)?(món đồ uống|món nước uống|đồ uống|nước uống|ly nước|món bánh|bánh|món)"+
        "(?:\\s+(?:(?:bạn|mèo)\\s+(?:cho là|cho rằng|thấy|nghĩ là)\\s+)?(?:ổn|ngon|tốt|phù hợp)(?:\\s+nhất)?|\\s+bất\\s+k[ìỳy])?"+
        "(?:\\s+nào)?(?:\\s+vào giỏ(?: hàng)?)?(?:\\s+(?:giúp|gíup)\\s+(?:mình|tôi|t|em|anh|chị))?$");
    private static final Pattern CHOOSE=Pattern.compile("^(?:chọn|lấy|cho mình|cho t)\\s+(?:món\\s+)?gợi ý\\s+([0-9]{1,3})$");
    private static final Set<String> AGAIN=Set.of("gợi ý","gợi ý lại","gợi ý tiếp","đề xuất","đề xuất lại");
    static Optional<Integer> parse(String current,State prior){
        String text=OrderEvidence.shortText(current);
        if(prior!=null&&AGAIN.contains(text))return Optional.of(prior.count());
        var match=REQUEST.matcher(text);
        if(!match.matches())return Optional.empty();
        String count=match.group(1);
        if(count==null)return Optional.of(2);
        int word=WORDS.indexOf(count);
        return Optional.of(word>=0?word+1:Integer.parseInt(count));
    }
    static CatalogRequest.Kind kind(String current,State prior){
        var match=REQUEST.matcher(OrderEvidence.shortText(current));
        if(!match.matches())return prior==null?CatalogRequest.Kind.ANY:prior.kind();
        String category=match.group(2);
        if(category.equals("món"))return CatalogRequest.Kind.ANY;
        return category.contains("bánh")?CatalogRequest.Kind.CAKE:CatalogRequest.Kind.DRINK;
    }
    static Optional<Integer> choice(String current){
        var match=CHOOSE.matcher(OrderEvidence.shortText(current));
        return match.matches()?Optional.of(Integer.parseInt(match.group(1))):Optional.empty();
    }
    private static String vnd(long value){return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(value)+" đ";}
    private static boolean reliable(CartViews.View cart){
        return "ACTIVE".equals(cart.state())&&cart.issues().isEmpty()&&cart.pendingGuestCart()==null&&cart.currentSubtotalVnd()!=null;
    }
    private static boolean safeLabel(String text,int max){
        return text!=null&&!text.isBlank()&&text.length()<=max&&ContextBuilder.safeText(text)&&
            text.codePoints().noneMatch(Character::isISOControl);
    }
    private static Result empty(String text,int count,CatalogRequest.Kind kind){return new Result(text,new State(count,List.of(),kind));}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
    public Result recommend(int count,Long budget,CartViews.View cart){
        return recommend(count,budget,cart,CatalogRequest.Kind.DRINK);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
    public Result recommend(int count,Long budget,CartViews.View cart,CatalogRequest.Kind kind){
        String noun=kind==CatalogRequest.Kind.DRINK?"đồ uống":kind==CatalogRequest.Kind.CAKE?"món bánh":"món";
        if(count<1||count>MAX_COUNT)return empty("Mèo có thể gợi ý từ 1 đến 5 món mỗi lượt. Bạn chọn lại số lượng nhé.",2,kind);
        if(!reliable(cart))return empty("Mèo chưa xác nhận được giỏ hiện tại. Bạn kiểm tra giỏ trước để Mèo tính ngân sách chính xác nhé.",count,kind);
        long subtotal=Money.parse(cart.currentSubtotalVnd());
        long available=budget==null?Long.MAX_VALUE:Math.max(0,budget-subtotal);
        if(budget!=null&&subtotal>budget)return empty("Giỏ hiện tại đã vượt ngân sách "+vnd(subtotal-budget)+". Bạn điều chỉnh giỏ hoặc ngân sách trước nhé.",count,kind);
        // Only published, active-category products with active variants; no name search for generic drinks.
        var candidates=new ArrayList<ProductSummary>();
        var seen=new HashSet<UUID>();
        var types=switch(kind){
            case DRINK -> List.of(ProductType.MADE_TO_ORDER_DRINK);
            case CAKE -> List.of(ProductType.FINISHED_STOCK_CAKE,ProductType.SCHEDULED_CUSTOM_CAKE);
            case ANY -> List.of(ProductType.MADE_TO_ORDER_DRINK,ProductType.FINISHED_STOCK_CAKE,ProductType.SCHEDULED_CUSTOM_CAKE);
        };
        for(var type:types){
            var page=read.products(0,LIMIT,null,type,null,null,
                budget==null?null:available,CatalogReadService.PriceSort.ASC);
            for(var item:page.items()){
                if(item.type()!=type||!safeLabel(item.name(),160)||!safeLabel(item.categoryName(),120)||!seen.add(item.id()))continue;
                if(Money.parse(item.minimumBasePriceBeforeOptionsVnd())<=available)candidates.add(item);
            }
        }
        candidates.sort(Comparator.comparingLong((ProductSummary i)->Money.parse(i.minimumBasePriceBeforeOptionsVnd()))
            .thenComparing(ProductSummary::name).thenComparing(ProductSummary::id));
        int feasible=0;long left=available;
        for(var item:candidates){
            if(feasible==count)break;
            long price=Money.parse(item.minimumBasePriceBeforeOptionsVnd());
            if(price>left)break;
            left-=price;feasible++;
        }
        if(feasible==0)return empty(budget==null?"Chưa có "+noun+" phù hợp trong thực đơn công khai.":
            "Chưa tìm được "+noun+" có giá cơ bản trong ngân sách còn lại "+vnd(available)+".",count,kind);
        // Prefer category variety, but reserve enough for the cheapest remaining items.
        var chosen=new ArrayList<ProductSummary>();var categories=new HashSet<UUID>();
        left=available;
        for(int i=0;i<feasible;i++){
            int tail=feasible-i-1;
            ProductSummary pick=null;
            for(var candidate:candidates){
                if(chosen.contains(candidate)||!fits(candidate,candidates,chosen,left,tail))continue;
                if(pick==null)pick=candidate;
                if(!categories.contains(candidate.categoryId())){pick=candidate;break;}
            }
            if(pick==null)break;
            chosen.add(pick);categories.add(pick.categoryId());left-=Money.parse(pick.minimumBasePriceBeforeOptionsVnd());
        }
        var items=new ArrayList<Suggestion>();var out=new StringBuilder();
        if(budget!=null)out.append("Ngân sách còn lại sau giỏ hiện tại: ").append(vnd(available)).append(".\n");
        else out.append("Bạn chưa đặt ngân sách; Mèo ưu tiên giá cơ bản thấp và đa dạng nhóm.\n");
        if(chosen.size()<count)out.append("Mèo tìm được ").append(chosen.size()).append("/").append(count)
            .append(" món theo bộ lọc và ngân sách hiện tại.\n");
        else out.append("Mèo gợi ý ").append(chosen.size()).append(" ").append(noun).append(" từ thực đơn thật:\n");
        var usedCategories=new HashSet<UUID>();long total=0;
        for(var item:chosen){
            long price=Money.parse(item.minimumBasePriceBeforeOptionsVnd());
            items.add(new Suggestion(item.id(),item.name(),item.categoryName(),price));
            total=Money.add(total,price);
            out.append(items.size()).append(". ").append(item.name()).append(" — từ ").append(vnd(price))
                .append(" (").append(item.categoryName()).append("). ")
                .append(usedCategories.add(item.categoryId())?"Ưu tiên một lựa chọn thuộc nhóm này với giá phù hợp.":"Thêm lựa chọn khác có giá phù hợp.").append('\n');
        }
        out.append("Tổng giá cơ bản từ ").append(vnd(total)).append(" cho mỗi món 1 phần. ");
        out.append("Chưa gồm tùy chọn/phí; không phải xếp hạng bán chạy hay cam kết tồn kho. ");
        out.append("Bạn nhắn \"Chọn gợi ý 1\" hoặc số gợi ý khác để Mèo hỏi size/tùy chọn và xác nhận từng món. Giỏ chưa thay đổi.");
        return new Result(out.toString(),new State(count,items,kind));
    }
    private static boolean fits(ProductSummary candidate,List<ProductSummary> sorted,List<ProductSummary> chosen,long remaining,int tail){
        long price=Money.parse(candidate.minimumBasePriceBeforeOptionsVnd());
        if(price>remaining)return false;
        remaining-=price;
        for(var other:sorted){
            if(tail==0)return true;
            if(other.equals(candidate)||chosen.contains(other))continue;
            long cost=Money.parse(other.minimumBasePriceBeforeOptionsVnd());
            if(cost>remaining)return false;
            remaining-=cost;tail--;
        }
        return tail==0;
    }
}
