package vn.doancnpm.assistant;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Entire-message shortcuts only, for unambiguous public read-only follow-ups. */
final class CatalogFollowUp {
    private CatalogFollowUp(){}
    // Match an explicit replacement target, never copy the old product or old action.
    private static final Pattern SWITCH=Pattern.compile(
        "(?:(?:à thôi|à|thôi|vậy thì|vậy)[, ]+)?(?:đổi|chuyển) (?:món )?(?:sang|qua) ([\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} ]{0,79})");
    private static final Pattern EXPLICIT_CORRECTION=Pattern.compile(
        "(?:à )?không[, ]+ý (?:t|tôi|mình|em) là ([\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} ]{0,79})");
    private static final Pattern UPDATE=Pattern.compile("(?:à |thôi |à thôi )?(?:tăng|giảm|đổi|cập nhật) ngân sách (?:lên |xuống |thành |còn |sang )?(\\d{1,9})\\s*(k|nghìn|ngàn|đ|vnd)(?: rồi)?");
    private static final Set<String> CLEAR_BUDGET=Set.of("không giới hạn tiền nữa",
        "không giới hạn ngân sách nữa","bỏ giới hạn ngân sách","bỏ giới hạn ngân sách đi");
    private static final Set<String> CAKE_FOLLOW_UP=Set.of("thế bánh thì sao","còn bánh thì sao","xem menu bánh");
    private static final Pattern CHECK=Pattern.compile("(?:với )?(\\d{1,9})\\s*(k|nghìn|ngàn|đ|vnd) (?:thì )?(?:có )?mua (?:được )?món đó (?:được )?không");
    private static final Pattern DETAIL=Pattern.compile("(?:món đó|món này|ly đó|ly này|cái đó|cái này) có (?:những )?(?:size|kích cỡ|topping|tùy chọn)(?: nào| gì| không)?");
    private static final Pattern ORDINAL_PRICE=Pattern.compile(
        "(?:(?:chon|lay|cho (?:t|toi|minh|em)) )?mon thu (nhat|hai|ba|tu|bon|nam|[1-9][0-9]?)(?: gia)?(?: (?:bao nhieu|bn))?");
    private static final Map<String,Integer> ORDINALS=Map.of("nhat",1,"hai",2,"ba",3,"tu",4,"bon",4,"nam",5);
    private static final Pattern COFFEE_DISCOVERY=Pattern.compile(
        "^(?:(?:ok|vay|the) )?(?:(?:co )?ca phe nao (?:khong|ko)(?: (?:m|meo|ban))?|(?:goi y|tu van|tim) (?:mon )?ca phe(?: (?:di|nhe|nha))?)$");
    private static final Pattern BROWSE_CATEGORY=Pattern.compile(
        "^(?:cho )?xem (?:menu |thuc don )?(do uong|nuoc uong|banh)(?: (?:nhe|di))?$");
    private static final String AMOUNT="\\d[\\d.]*\\s*(?:k|nghìn|ngàn|đồng|đ|vnd)";
    private static final Pattern DRINK_BUDGET=Pattern.compile(
        "^(?:(?:(?:t|tôi|tao|mình|em|anh|chị) )?(?:có|còn|mang) "+AMOUNT
        +"\\s*[,;]?\\s*(?:thì )?uống (?:gì|món gì)(?: ngon| được| phù hợp)?"
        +"|(?:có |tìm |gợi ý )?(?:đồ uống|nước uống|thức uống)(?: nào)? (?:dưới|trong|tầm|khoảng|tối đa) "
        +AMOUNT+"(?: không| nhé)?)$");
    private static final Pattern LOWEST_PRICE=Pattern.compile(
        "^(?:món|đồ uống|nước uống|bánh) nào (?:rẻ|giá thấp) nhất$");
    private static final Pattern COMPARISON=Pattern.compile(
        "^so sánh ([\\p{L}\\p{M}\\p{N} -]{1,80}?) và ([\\p{L}\\p{M}\\p{N} -]{1,80})$");
    private static final Pattern PRICE_REFERENCE=Pattern.compile(
        "^(?:(?:mon|cai|ly) (?:do|nay) )?(?:gia )?(?:bao nhieu|bn)(?: (?:vay|the|meo))?$");
    private static final Pattern NAMED_PRICE=Pattern.compile(
        "^(?:(?:cho (?:t|tôi|mình|em) |hỏi |xem )?([^\\p{P}\\p{S}]{1,80}?) giá (?:bao nhiêu|bây giờ|thật|hiện tại)|(?:xem |cho (?:t|tôi|mình|em) )?giá (?:của )?([\\p{L}\\p{M}\\p{N} ]{1,80}) (?:đi|nhé|bao nhiêu))$");
    static OptionalInt ordinal(String current){
        var match=ORDINAL_PRICE.matcher(AssistantServiceGuidance.syntax(current));
        if(!match.matches())return OptionalInt.empty();
        String value=match.group(1);
        return OptionalInt.of(ORDINALS.containsKey(value)?ORDINALS.get(value):Integer.parseInt(value));
    }
    static boolean priceReference(String current){
        return PRICE_REFERENCE.matcher(AssistantServiceGuidance.syntax(current)).matches();
    }
    record Comparison(String first,String second){}
    static Optional<Comparison> comparison(String current){
        var match=COMPARISON.matcher(normalize(current));
        if(!match.matches())return Optional.empty();
        String first=match.group(1).strip(),second=match.group(2).strip();
        return first.isEmpty()||second.isEmpty()||first.equals(second)?Optional.empty():
            Optional.of(new Comparison(first,second));
    }
    private static String normalize(String text){
        return Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .strip().replaceAll("[?!.]+$","").strip().replaceAll("\\s+"," ");
    }
    private static long money(Matcher m){
        long number=Long.parseLong(m.group(1));
        return switch(m.group(2)){case "k","nghìn","ngàn"->number*1000;default->number;};
    }
    /** Called only after the router allows CATALOG. The target is a literal public search term. */
    static Optional<CatalogRequest> switchProduct(String current,CatalogRequest previous){
        return replacement(SWITCH.matcher(normalize(current)),previous);
    }
    private static Optional<CatalogRequest> replacement(Matcher match,CatalogRequest previous){
        if(!match.matches())return Optional.empty();
        String query=match.group(1).replaceFirst("(?: đi mèo| nhé mèo| nha mèo| đi| nhé| nha| mèo)$","").strip();
        if(query.isEmpty()||query.length()>80||query.equals("món khác")||query.equals("món mới")||
            query.equals("món đó")||query.equals("món này")||query.equals("ngân sách"))return Optional.empty();
        Long budget=previous==null?null:previous.rememberedBudget();
        return Optional.of(new CatalogRequest(query,CatalogRequest.Kind.ANY,budget,
            budget==null?CatalogRequest.Mode.EXISTENCE:CatalogRequest.Mode.BUDGET,budget));
    }
    static Optional<CatalogRequest> resolve(String current,CatalogRequest previous){
        String text=normalize(current);
        var correction=replacement(EXPLICIT_CORRECTION.matcher(text),previous);
        if(correction.isPresent())return correction;
        Long remembered=previous==null?null:previous.rememberedBudget();
        if(DRINK_BUDGET.matcher(text).matches()){
            var budget=CatalogRequest.statedBudget(text);
            if(budget.isPresent())return Optional.of(new CatalogRequest("",CatalogRequest.Kind.DRINK,
                budget.getAsLong(),CatalogRequest.Mode.BUDGET,budget.getAsLong()));
        }
        if(LOWEST_PRICE.matcher(text).matches()){
            var kind=text.startsWith("bánh")?CatalogRequest.Kind.CAKE:
                text.startsWith("món")?CatalogRequest.Kind.ANY:CatalogRequest.Kind.DRINK;
            return Optional.of(new CatalogRequest("",kind,null,CatalogRequest.Mode.LOWEST,remembered));
        }
        String syntax=AssistantServiceGuidance.syntax(text);
        var browse=BROWSE_CATEGORY.matcher(syntax);
        if(browse.matches())
            return Optional.of(new CatalogRequest("",browse.group(1).equals("banh")?CatalogRequest.Kind.CAKE:CatalogRequest.Kind.DRINK,
                null,CatalogRequest.Mode.BROWSE,remembered));
        if(COFFEE_DISCOVERY.matcher(syntax).matches())
            return Optional.of(new CatalogRequest("cà phê",CatalogRequest.Kind.DRINK,remembered,
                remembered==null?CatalogRequest.Mode.BROWSE:CatalogRequest.Mode.BUDGET,remembered));
        var namedPrice=NAMED_PRICE.matcher(text);
        if(namedPrice.matches()){
            String name=namedPrice.group(1)==null?namedPrice.group(2):namedPrice.group(1);
            return Optional.of(new CatalogRequest(name.strip(),CatalogRequest.Kind.ANY,null,
                CatalogRequest.Mode.DETAIL,remembered));
        }
        if(CAKE_FOLLOW_UP.contains(text)){
            Long budget=previous==null?null:previous.rememberedBudget();
            return Optional.of(new CatalogRequest("",CatalogRequest.Kind.CAKE,budget,
                budget==null?CatalogRequest.Mode.BROWSE:CatalogRequest.Mode.BUDGET,budget));
        }
        var ordinal=ordinal(text);
        if(ordinal.isPresent()&&previous!=null&&ordinal.getAsInt()<=previous.candidates().size()){
            var candidate=previous.candidates().get(ordinal.getAsInt()-1);
            return Optional.of(new CatalogRequest(candidate.name(),previous.kind(),null,CatalogRequest.Mode.DETAIL,
                previous.rememberedBudget(),candidate.id(),candidate.name()).withCandidates(previous.candidates()));
        }
        if(CLEAR_BUDGET.contains(text)){
            return Optional.of(new CatalogRequest(previous==null?"":previous.query(),
                previous==null?CatalogRequest.Kind.ANY:previous.kind(),null,CatalogRequest.Mode.UPDATE_BUDGET,null,
                previous==null?null:previous.selectedId(),previous==null?null:previous.selectedName()));
        }
        var update=UPDATE.matcher(text);
        if(update.matches()){
            return Optional.of(new CatalogRequest(previous==null?"":previous.query(),
                previous==null?CatalogRequest.Kind.ANY:previous.kind(),null,CatalogRequest.Mode.UPDATE_BUDGET,money(update),
                previous==null?null:previous.selectedId(),previous==null?null:previous.selectedName()));
        }
        if(previous==null||previous.selectedId()==null||previous.selectedName()==null)return Optional.empty();
        var check=CHECK.matcher(text);
        CatalogRequest.Mode mode;Long applied=null;
        if(check.matches()){mode=CatalogRequest.Mode.CHECK_BUDGET;applied=money(check);}
        else if(DETAIL.matcher(text).matches()||priceReference(text)){mode=CatalogRequest.Mode.DETAIL;}
        else {
            String name=normalize(previous.selectedName());
            if(!Set.of(name+" có không",name+" có không ta","có "+name+" không","có "+name+" không ta").contains(text))return Optional.empty();
            mode=CatalogRequest.Mode.EXISTENCE;
        }
        return Optional.of(new CatalogRequest(previous.selectedName(),previous.kind(),applied,mode,
            previous.rememberedBudget(),previous.selectedId(),previous.selectedName()).withCandidates(previous.candidates()));
    }
}
