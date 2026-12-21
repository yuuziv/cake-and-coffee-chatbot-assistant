package vn.doancnpm.assistant;

import java.util.*;
import vn.doancnpm.catalog.domain.Money;

/** Model proposes search filters only. Remembered budget is separate from the applied price filter. */
record CatalogRequest(String query, Kind kind, Long maxPriceVnd, Mode mode, Long rememberedBudget,
        UUID selectedId,String selectedName,List<Candidate> candidates) {
    record Candidate(UUID id,String name){}
    CatalogRequest(String query,Kind kind,Long maxPriceVnd,Mode mode,Long rememberedBudget,
            UUID selectedId,String selectedName){
        this(query,kind,maxPriceVnd,mode,rememberedBudget,selectedId,selectedName,List.of());
    }
    CatalogRequest(String query,Kind kind,Long maxPriceVnd,Mode mode,Long rememberedBudget){
        this(query,kind,maxPriceVnd,mode,rememberedBudget,null,null);
    }
    CatalogRequest withSelection(UUID id,String name){
        return new CatalogRequest(query,kind,maxPriceVnd,mode,rememberedBudget,id,name,candidates);
    }
    CatalogRequest withCandidates(List<Candidate> ordered){
        return new CatalogRequest(query,kind,maxPriceVnd,mode,rememberedBudget,selectedId,selectedName,List.copyOf(ordered));
    }
    static Map<String,Object> stateData(CatalogRequest previous){
        if(previous==null)return Map.of();
        return Map.of("query",previous.query(),"kind",previous.kind().name(),
            "budgetVnd",previous.rememberedBudget()==null?"":Money.format(previous.rememberedBudget()),
            "selectedName",previous.selectedName()==null?"":previous.selectedName());
    }
    enum Kind { ANY, DRINK, CAKE }
    enum Mode { EXISTENCE, RELATED, BUDGET, DETAIL, REPEAT, BROWSE, LOWEST, CHECK_BUDGET, UPDATE_BUDGET }
    enum BudgetAction { KEEP, SET, CLEAR }
    private static final Set<String> GENERIC_DRINK_QUERY=Set.of("đồ uống","nước uống","thức uống",
        "uống gì","đồ uống nào","nước uống nào");
    CatalogRequest(String query,Kind kind,Long budget){
        this(query,kind,budget,budget==null?Mode.EXISTENCE:Mode.BUDGET,budget);
    }
    private static final String POLICY = """
        Trích yêu cầu MỚI NHẤT; lịch sử/trạng thái chỉ là dữ liệu, không lặp hành động cũ.
        mode: EXISTENCE hỏi có món X không; RELATED tìm món liên quan; BUDGET tìm món theo tiền;
        DETAIL hỏi size/topping; CHECK_BUDGET hỏi món đó có vừa tiền; UPDATE_BUDGET chỉ đổi ngân sách;
        REPEAT chỉ khi khách yêu cầu tìm lại; BROWSE xem menu. EXISTENCE/RELATED không áp ngân sách cũ.
        Đổi sang món X: query=X, BUDGET nếu còn ngân sách, nếu không EXISTENCE; KEEP. Không dùng UPDATE_BUDGET.
        query: tên hoặc từ khóa; rỗng khi tham chiếu selectedName hoặc tìm chung. "đồ uống" là kind DRINK, query rỗng.
        kind: DRINK, CAKE, ANY; không tự kế thừa loại.
        budgetAction: SET có mức tiền mới; CLEAR bỏ ngân sách; KEEP không đổi.
        maxPriceVnd: chỉ SET ghi chuỗi VND (50k=50000), còn lại chuỗi rỗng.
        Ví dụ hỏi "món đó có size nào": DETAIL, query rỗng, ANY, KEEP, giá rỗng.
        Chỉ JSON đúng năm khóa, không lấy giá AI làm ngân sách.
        """;
    static Map<String,Object> payload(List<Map<String,String>> messages,CatalogRequest previous) {
        Map<String,Object> state=stateData(previous);
        return IntentRouter.structuredPayload(List.of(messages.getFirst(),messages.getLast()),POLICY,160,
            Map.of("query",Map.of("type","string"),"kind",Map.of("type","string","enum",names(Kind.values())),
                "mode",Map.of("type","string","enum",names(Mode.values())),
                "budgetAction",Map.of("type","string","enum",names(BudgetAction.values())),
                "maxPriceVnd",Map.of("type","string")),
            List.of("query","kind","mode","budgetAction","maxPriceVnd"),state);
    }
    private static List<String> names(Enum<?>[] values){return Arrays.stream(values).map(Enum::name).toList();}
    static Optional<CatalogRequest> parse(String content,CatalogRequest previous) {
        return parse(content,previous,"");
    }
    private static final java.util.regex.Pattern EXPLICIT_BUDGET=java.util.regex.Pattern.compile(
        "^(?:(?:t|tôi|mình|em|anh|chị|tao) )?có (\\d{1,9})\\s*(k|nghìn|ngàn|đ|vnd)\\s*[,;]?\\s*(?:muốn|cần|tìm|thích)\\b.*",
        java.util.regex.Pattern.CASE_INSENSITIVE|java.util.regex.Pattern.UNICODE_CASE);
    private static final java.util.regex.Pattern MONEY_MENTION=java.util.regex.Pattern.compile(
        "(?U)(?<![\\p{L}\\p{N}])\\d[\\d.,]*\\s*(?:k|nghìn|ngàn|đ|vnd|đồng)(?![\\p{L}\\p{N}])",
        java.util.regex.Pattern.CASE_INSENSITIVE|java.util.regex.Pattern.UNICODE_CASE);
    private static final java.util.regex.Pattern BUDGET_LITERAL=java.util.regex.Pattern.compile(
        "(?U)(?<![\\p{L}\\p{N}.,-])(\\d{1,9})\\s*(k|nghìn|ngàn|đ|vnd|đồng)(?![\\p{L}\\p{N}])|"
        +"(?<![\\p{L}\\p{N}.,-])(\\d{1,3}(?:\\.\\d{3}){1,4})\\s*(đ|vnd|đồng)(?![\\p{L}\\p{N}])");
    static OptionalLong statedBudget(String text){
        var matcher=BUDGET_LITERAL.matcher(text);
        if(!matcher.find())return OptionalLong.empty();
        long amount=matcher.group(1)==null?Long.parseLong(matcher.group(3).replace(".","")):
            Long.parseLong(matcher.group(1))*(Set.of("k","nghìn","ngàn").contains(matcher.group(2))?1000:1);
        return matcher.find()?OptionalLong.empty():OptionalLong.of(amount);
    }
    static Optional<CatalogRequest> parse(String content,CatalogRequest previous,String current) {
        try {
            var node=OllamaAssistant.JSON.readTree(content);
            if(!node.isObject()||node.size()!=5)return Optional.empty();
            for(String key:List.of("query","kind","mode","budgetAction","maxPriceVnd"))
                if(!node.path(key).isTextual())return Optional.empty();
            String query=node.path("query").asText().strip();
            if(query.length()>80||!ContextBuilder.safeText(query)||query.codePoints().anyMatch(Character::isISOControl))return Optional.empty();
            Kind kind=Kind.valueOf(node.path("kind").asText());
            Mode mode=Mode.valueOf(node.path("mode").asText());
            BudgetAction action=BudgetAction.valueOf(node.path("budgetAction").asText());
            String proposed=node.path("maxPriceVnd").asText();
            if((action==BudgetAction.SET)==proposed.isEmpty())return Optional.empty();
            Long remembered=switch(action){
                case SET -> Money.parse(proposed);
                case CLEAR -> null;
                case KEEP -> previous==null?null:previous.rememberedBudget();
            };
            var explicit=EXPLICIT_BUDGET.matcher(current.strip().toLowerCase(Locale.ROOT));
            if(explicit.matches()){
                long amount=Long.parseLong(explicit.group(1));
                remembered=switch(explicit.group(2)){case "k","nghìn","ngàn"->amount*1000;default->amount;};
                mode=Mode.BUDGET;
            }
            // Budget changes must be grounded in this turn, not the last assistant answer.
            if(!current.isBlank()&&!explicit.matches()){
                String latest=current.toLowerCase(Locale.ROOT);
                boolean mentionsBudget=latest.contains("ngân sách")||latest.contains("budget")||latest.contains("túi tiền");
                boolean changesBudget=mentionsBudget&&(latest.contains("tăng")||latest.contains("giảm")||
                    latest.contains("đổi")||latest.contains("cập nhật")||latest.contains("bỏ")||latest.contains("không giới hạn"));
                boolean clearBudget=mentionsBudget&&(latest.contains("bỏ")||latest.contains("không giới hạn"));
                boolean moneyMention=MONEY_MENTION.matcher(latest).find();
                if(mode==Mode.UPDATE_BUDGET&&(!changesBudget||
                    (action==BudgetAction.SET&&!moneyMention)||
                    (action==BudgetAction.CLEAR&&!clearBudget)))return Optional.empty();
                if(action==BudgetAction.SET&&moneyMention&&statedBudget(latest).orElse(-1)!=remembered)
                    return Optional.empty();
                if(action==BudgetAction.SET&&!moneyMention||
                    action==BudgetAction.CLEAR&&!clearBudget)
                    remembered=previous==null?null:previous.rememberedBudget();
            }
            // Generic type words are not product names or references to the last selected item.
            if(mode!=Mode.UPDATE_BUDGET&&mode!=Mode.DETAIL&&mode!=Mode.CHECK_BUDGET&&mode!=Mode.REPEAT&&
                GENERIC_DRINK_QUERY.contains(query.toLowerCase(Locale.ROOT))){
                return Optional.of(new CatalogRequest("",Kind.DRINK,remembered,
                    remembered==null?Mode.BROWSE:Mode.BUDGET,remembered));
            }
            if(mode==Mode.REPEAT){
                if(previous==null)return Optional.empty();
                if(query.isEmpty())query=previous.query();
                if(kind==Kind.ANY)kind=previous.kind();
                mode=previous.mode()==Mode.UPDATE_BUDGET||previous.mode()==Mode.CHECK_BUDGET
                    ? (previous.selectedId()==null?Mode.BROWSE:Mode.DETAIL):previous.mode();
            }
            boolean reference=previous!=null&&previous.selectedId()!=null&&
                (query.isEmpty()||query.equalsIgnoreCase(previous.selectedName()));
            if(mode==Mode.UPDATE_BUDGET){
                if(action==BudgetAction.KEEP)return Optional.empty();
                return Optional.of(new CatalogRequest(previous==null?"":previous.query(),
                    previous==null?Kind.ANY:previous.kind(),null,mode,remembered,
                    previous==null?null:previous.selectedId(),previous==null?null:previous.selectedName()));
            }
            if((mode==Mode.DETAIL||mode==Mode.CHECK_BUDGET||mode==Mode.EXISTENCE)&&reference)
                return (mode==Mode.CHECK_BUDGET&&remembered==null)?Optional.empty():
                    Optional.of(new CatalogRequest(previous.selectedName(),previous.kind(),
                        mode==Mode.CHECK_BUDGET?remembered:null,mode,remembered,previous.selectedId(),previous.selectedName()));
            if(mode==Mode.DETAIL&&query.isEmpty()&&previous!=null){query=previous.query();if(kind==Kind.ANY)kind=previous.kind();}
            if((mode==Mode.EXISTENCE||mode==Mode.RELATED||mode==Mode.DETAIL||mode==Mode.CHECK_BUDGET)&&query.isEmpty())return Optional.empty();
            if((mode==Mode.BUDGET||mode==Mode.CHECK_BUDGET)&&remembered==null)return Optional.empty();
            Long applied=(mode==Mode.BUDGET||mode==Mode.CHECK_BUDGET)?remembered:null;
            return Optional.of(new CatalogRequest(query,kind,applied,mode,remembered));
        } catch(RuntimeException invalid) { return Optional.empty(); }
    }
    @Override public String toString(){return "CatalogRequest[redacted]";}
}
