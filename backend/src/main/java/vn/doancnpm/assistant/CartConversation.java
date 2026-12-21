package vn.doancnpm.assistant;

import java.text.NumberFormat;
import java.util.*;
import java.util.regex.*;
import vn.doancnpm.cart.application.CartViews.*;
import vn.doancnpm.catalog.domain.Money;

/** Closed read/preview grammar; no writes, no model, no user-supplied IDs. */
final class CartConversation {
    private CartConversation(){}
    enum Action { READ, BUDGET, SET, INCREASE, DECREASE, REMOVE }
    record Request(Action action,String target,int quantity){}
    public record Preview(UUID cartId,String version,UUID lineId,String productName,String variantName,
        int oldQuantity,int quantity,String unitPriceVnd,String lineTotalVnd){}
    record Result(String message,Preview preview){}
    private static final Set<String> READ=Set.of("giỏ hàng","xem giỏ hàng","giỏ hàng của t","giỏ hàng của tôi",
        "giỏ hàng của mình","giỏ hàng có gì","giỏ hàng có gì rồi","giỏ hàng bao nhiêu tiền","tổng tiền giỏ hàng",
        "tổng giỏ hàng","giỏ hàng hiện tại","xem giỏ","giỏ của t có gì","giỏ của mình có gì");
    private static final Set<String> BUDGET=Set.of("còn bao nhiêu ngân sách","ngân sách còn lại","giỏ hàng có vượt ngân sách không",
        "giỏ hàng có vừa ngân sách không","còn bao nhiêu tiền trong ngân sách");
    private static final String TARGET="([\\p{L}\\p{M}\\p{N} -]{1,160})";
    private static final Pattern SET=Pattern.compile("^(?:đổi|chỉnh|sửa|tăng|giảm)\\s+(?:số lượng\\s+)?"+TARGET+"\\s+(?:thành|lên|xuống|còn)\\s+([0-9]{1,9})(?:\\s+ly)?$");
    private static final Pattern DELTA=Pattern.compile("^(tăng|giảm)\\s+"+TARGET+"\\s+(?:thêm|đi)\\s+([0-9]{1,9})(?:\\s+ly)?$");
    private static final Pattern REMOVE=Pattern.compile("^(?:xóa|xoá|bỏ)\\s+"+TARGET+"(?:\\s+khỏi giỏ(?: hàng)?)?$");
    private static final Pattern INDEX=Pattern.compile("^(?:món|dòng)\\s+([0-9]{1,3})$");
    static Optional<Request> parse(String current){
        String text=OrderEvidence.shortText(current);
        if(READ.contains(text))return Optional.of(new Request(Action.READ,"",0));
        if(BUDGET.contains(text))return Optional.of(new Request(Action.BUDGET,"",0));
        // Require explicit cart wording or numbered cart line; never hijack normal order corrections.
        if(text.endsWith(" trong giỏ hàng"))text=text.substring(0,text.length()-" trong giỏ hàng".length());
        else if(text.endsWith(" trong giỏ"))text=text.substring(0,text.length()-" trong giỏ".length());
        else if(text.endsWith(" khỏi giỏ hàng"))text=text.substring(0,text.length()-" khỏi giỏ hàng".length());
        else if(text.endsWith(" khỏi giỏ"))text=text.substring(0,text.length()-" khỏi giỏ".length());
        else if(!text.matches("^(?:đổi|chỉnh|sửa|tăng|giảm|xóa|xoá|bỏ)\\s+(?:số lượng\\s+)?(?:món|dòng)\\s+[0-9]{1,3}(?:\\s+.*)?$"))
            return Optional.empty();
        var set=SET.matcher(text);
        if(set.matches())return Optional.of(new Request(Action.SET,set.group(1).strip(),Integer.parseInt(set.group(2))));
        var delta=DELTA.matcher(text);
        if(delta.matches())return Optional.of(new Request(delta.group(1).equals("tăng")?Action.INCREASE:Action.DECREASE,delta.group(2).strip(),Integer.parseInt(delta.group(3))));
        var remove=REMOVE.matcher(text);
        if(remove.matches())return Optional.of(new Request(Action.REMOVE,remove.group(1).strip(),0));
        return Optional.empty();
    }
    private static Result say(String s){return new Result(s,null);}
    private static String vnd(long amount){return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(amount)+" đ";}
    private static String label(Line line){var p=line.currentPricing();return p.productName()+" ("+p.variantName()+")";}
    private static String list(View cart){
        var out=new StringBuilder("Giỏ hiện tại:\n");
        for(int i=0;i<cart.lines().size();i++){
            if(out.length()>3200){out.append("Còn các món khác, xem đầy đủ ở giỏ hàng.\n");break;}
            var line=cart.lines().get(i);
            out.append(i+1).append(". ").append(label(line)).append(" × ").append(line.quantity())
                .append(" — ").append(vnd(Money.parse(line.currentPricing().lineTotalVnd()))).append('\n');
        }
        return out.append("Tạm tính: ").append(vnd(Money.parse(cart.currentSubtotalVnd()))).append(". Chưa giữ hàng, chưa gồm phí.").toString();
    }
    static Result prepare(Request request,View cart,Long budget){
        if(!"ACTIVE".equals(cart.state())||!cart.issues().isEmpty()||cart.pendingGuestCart()!=null||
            cart.currentSubtotalVnd()==null||cart.lines().stream().anyMatch(l->l.currentPricing()==null))
            return say("Giỏ cần kiểm tra lại giá, cấu hình hoặc gộp giỏ. Bạn mở trang giỏ hàng để xử lý trước nhé.");
        if(request.action()==Action.BUDGET){
            if(budget==null)return say("Mèo chưa có ngân sách của bạn. Hãy nói mức ngân sách trước nhé.");
            long total=Money.parse(cart.currentSubtotalVnd());
            return say("Tạm tính giỏ: "+vnd(total)+". Ngân sách: "+vnd(budget)+". "+
                (total>budget?"Vượt "+vnd(total-budget):"Còn "+vnd(budget-total))+". Chưa gồm phí.");
        }
        if(cart.lines().isEmpty())return say("Giỏ hàng đang trống. Bạn chọn món muốn thêm nhé.");
        if(request.action()==Action.READ)return say(list(cart));
        List<Line> matches;var index=INDEX.matcher(request.target());
        if(index.matches()){
            int n=Integer.parseInt(index.group(1));
            matches=n>0&&n<=cart.lines().size()?List.of(cart.lines().get(n-1)):List.of();
        }else matches=cart.lines().stream().filter(l->OrderEvidence.norm(l.currentPricing().productName()).equals(request.target())||
            OrderEvidence.norm(l.currentPricing().productName()+" "+l.currentPricing().variantName()).equals(request.target())).toList();
        if(matches.size()!=1)return say("Mèo chưa xác định được đúng một dòng. Hãy dùng số thứ tự món trong giỏ.\n"+list(cart));
        var line=matches.getFirst();var pricing=line.currentPricing();
        if(cart.lines().stream().filter(l->l.variantId().equals(line.variantId())).count()>1)
            return say("Có nhiều dòng cùng size với tùy chọn khác nhau. Bạn mở giỏ hàng để xác định chính xác dòng cần chỉnh nhé.");
        long target=switch(request.action()){
            case SET -> request.quantity();
            case INCREASE -> (long)line.quantity()+request.quantity();
            case DECREASE -> (long)line.quantity()-request.quantity();
            case REMOVE -> 0;
            default -> throw new IllegalStateException();
        };
        if(request.action()!=Action.REMOVE&&(target<1||target>10))
            return say("Số lượng mỗi dòng phải từ 1 đến 10. Muốn bỏ hẳn món, hãy dùng lệnh xóa món.");
        if(target==line.quantity())return say("Số lượng món này đã đúng như yêu cầu. Giỏ chưa thay đổi.");
        if(cart.lines().stream().mapToInt(Line::quantity).sum()-line.quantity()+target>50)
            return say("Giỏ chỉ hỗ trợ tối đa 50 sản phẩm. Bạn giảm số lượng nhé.");
        if(cart.cartId()==null)return say("Chưa xác nhận được giỏ. Bạn tải lại giỏ nhé.");
        try{
            String total=Money.format(Money.multiply(Money.parse(pricing.unitPriceVnd()),(int)target));
            var preview=new Preview(cart.cartId(),cart.version(),line.lineId(),pricing.productName(),pricing.variantName(),
                line.quantity(),(int)target,pricing.unitPriceVnd(),total);
            return new Result((target==0?"Mèo chuẩn bị xóa ":"Mèo chuẩn bị chỉnh ")+label(line)+" từ "+line.quantity()+
                " thành "+target+". Kiểm tra và bấm xác nhận. Giỏ chưa thay đổi.",preview);
        }catch(ArithmeticException overflow){return say("Giá vượt giới hạn. Bạn giảm số lượng nhé.");}
    }
}
