package vn.doancnpm.inventory.domain;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Closed engineering v1. Always parse at the application boundary, including internal callers. */
public final class InventoryCommand {
    public static final BigDecimal MAX=new BigDecimal("999999999999999999.999999");
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public enum Operation {
        CREATE_RECEIPT,REVISE_RECEIPT,POST_RECEIPT,VOID_RECEIPT,REVIEW_QC,RECORD_INCIDENT,CORRECT_SOURCE;
        public String kind() {return switch(this) {
            case CREATE_RECEIPT->"RECEIPT_DRAFTED";case REVISE_RECEIPT->"RECEIPT_REVISED";
            case POST_RECEIPT->"RECEIPT_POSTED";case VOID_RECEIPT->"RECEIPT_VOIDED";
            case REVIEW_QC->"QC_REVIEWED";case RECORD_INCIDENT->"INCIDENT_RECORDED";case CORRECT_SOURCE->"SOURCE_CORRECTED";};}
        public String capability() {return switch(this) {
            case CREATE_RECEIPT,REVISE_RECEIPT,VOID_RECEIPT->"B2_RECEIPT_DRAFT";
            case POST_RECEIPT->"B2_RECEIPT_POST";case REVIEW_QC->"B2_QC_REVIEW";
            case RECORD_INCIDENT->"B2_INCIDENT_RECORD";case CORRECT_SOURCE->"B2_CORRECTION_REQUEST";};}
    }
    public record Line(UUID lineRef,String kind,UUID ingredientId,UUID variantId,UUID locationId,String quantity,
                       UUID unitId,UUID batchRef,Instant expiresAt,UUID evidenceRef) {}
    private final Operation operation;
    private final long expected;
    private final Map<String,Object> payload;
    private final String canonical;
    private InventoryCommand(Operation operation,long expected,SortedMap<String,Object> payload,String reason) {
        this.operation=operation;this.expected=expected;this.payload=Collections.unmodifiableMap(payload);
        var body=new TreeMap<String,Object>();body.put("contractVersion","1");body.put("command",operation.name());
        body.put("expectedVersion",Long.toString(expected));body.put("payload",payload);body.put("reason",reason);
        // Every nested object is sorted, all scalar representations are already normalized.
        this.canonical=JSON.writeValueAsString(sorted(JSON.readValue(JSON.writeValueAsString(body),Object.class)));
    }
    private static Object sorted(Object value) {
        if(value instanceof Map<?,?> map) {var out=new TreeMap<String,Object>();map.forEach((k,v)->out.put((String)k,sorted(v)));return out;}
        if(value instanceof List<?> list)return list.stream().map(InventoryCommand::sorted).toList();return value;
    }
    public Operation operation() {return operation;}
    public long expected() {return expected;}
    public String canonical() {return canonical;}
    public UUID id(String key) {return (UUID)payload.get(key);}
    public String text(String key) {return (String)payload.get(key);}
    public Instant time(String key) {return (Instant)payload.get(key);}
    public BigDecimal quantity(String key) {return new BigDecimal(text(key));}
    @SuppressWarnings("unchecked") public List<Line> lines() {return (List<Line>)payload.get("lines");}
    public static void key(String key) {if(key==null||!key.matches("[!-~]{1,128}"))throw InventoryProblem.invalid();}
    public static InventoryCommand parse(String body) {
        try {
            Map<String,Object> root=object(parseJson(body));fields(root,"contractVersion","command","expectedVersion","payload","reason");
            if(!"1".equals(string(root.get("contractVersion"))))throw InventoryProblem.invalid();
            Operation op=Operation.valueOf(string(root.get("command")));long version=version(root.get("expectedVersion"));
            var p=new TreeMap<String,Object>();Map<String,Object> input=object(root.get("payload"));
            switch(op) {
                case CREATE_RECEIPT,REVISE_RECEIPT -> {
                    if(op==Operation.REVISE_RECEIPT) {fields(input,"receiptId","sourceKind","sourcePartyRef","documentRef","occurrenceRef","cutoffAt","receivedAt","lines");p.put("receiptId",uuid(input.get("receiptId")));}
                    else {fields(input,"sourceKind","sourcePartyRef","documentRef","occurrenceRef","cutoffAt","receivedAt","lines");if(version!=0)throw InventoryProblem.invalid();}
                    String kind=string(input.get("sourceKind"));
                    if(!Set.of("OPENING_STOCKTAKE","EXTERNAL_DELIVERY","INTERNAL_FINISHED_BATCH").contains(kind))throw InventoryProblem.invalid();
                    p.put("sourceKind",kind);for(String k:List.of("sourcePartyRef","documentRef","occurrenceRef"))p.put(k,uuid(input.get(k)));
                    p.put("receivedAt",instant(input.get("receivedAt")));p.put("cutoffAt",input.get("cutoffAt")==null?null:instant(input.get("cutoffAt")));
                    if(kind.equals("OPENING_STOCKTAKE")!=(p.get("cutoffAt")!=null))throw InventoryProblem.invalid();
                    List<?> values=list(input.get("lines"));if(values.isEmpty()||values.size()>20)throw InventoryProblem.invalid();
                    var lines=new ArrayList<Line>();var unique=new HashSet<UUID>();
                    for(Object value:values) {
                        Map<String,Object> l=object(value);fields(l,"lineRef","kind","ingredientId","variantId","locationId","quantity","unitId","batchRef","expiresAt","evidenceRef");
                        String lk=string(l.get("kind"));boolean raw=lk.equals("INGREDIENT");if(!raw&&!lk.equals("FINISHED"))throw InventoryProblem.invalid();
                        UUID ingredient=l.get("ingredientId")==null?null:uuid(l.get("ingredientId")),variant=l.get("variantId")==null?null:uuid(l.get("variantId"));
                        if(raw?(ingredient==null||variant!=null):(variant==null||ingredient!=null))throw InventoryProblem.invalid();
                        String quantity=decimal(l.get("quantity"),false);if(!raw&&(new BigDecimal(quantity).stripTrailingZeros().scale()>0||new BigDecimal(quantity).compareTo(new BigDecimal("1000000000"))>0))throw InventoryProblem.invalid();
                        Line line=new Line(uuid(l.get("lineRef")),lk,ingredient,variant,uuid(l.get("locationId")),quantity,uuid(l.get("unitId")),uuid(l.get("batchRef")),instant(l.get("expiresAt")),uuid(l.get("evidenceRef")));
                        if(!unique.add(line.lineRef()))throw InventoryProblem.invalid();lines.add(line);
                    }
                    lines.sort(Comparator.comparing(l->l.lineRef().toString()));p.put("lines",List.copyOf(lines));
                }
                case POST_RECEIPT,VOID_RECEIPT -> {fields(input,"receiptId");p.put("receiptId",uuid(input.get("receiptId")));}
                case REVIEW_QC -> {
                    fields(input,"lotId","outcome","evidenceRef","validUntil");p.put("lotId",uuid(input.get("lotId")));p.put("evidenceRef",uuid(input.get("evidenceRef")));
                    String outcome=string(input.get("outcome"));if(!Set.of("ACCEPTED","QUARANTINED","REJECTED").contains(outcome))throw InventoryProblem.invalid();
                    p.put("outcome",outcome);p.put("validUntil",input.get("validUntil")==null?null:instant(input.get("validUntil")));
                    if(outcome.equals("ACCEPTED")!=(p.get("validUntil")!=null))throw InventoryProblem.invalid();
                }
                case RECORD_INCIDENT -> {
                    fields(input,"lotId","locationId","observedQty","cutoffAt","evidenceRef","kind");
                    for(String k:List.of("lotId","locationId","evidenceRef"))p.put(k,uuid(input.get(k)));
                    String kind=string(input.get("kind"));if(!Set.of("COUNT_SHORTAGE","QUALITY_LOSS","MISSING_GOODS").contains(kind))throw InventoryProblem.invalid();
                    p.put("kind",kind);p.put("observedQty",decimal(input.get("observedQty"),true));p.put("cutoffAt",instant(input.get("cutoffAt")));
                }
                case CORRECT_SOURCE -> {
                    fields(input,"originalMovementId","correctionOccurrenceRef","quantity","evidenceRef","approvalRef");
                    for(String k:List.of("originalMovementId","correctionOccurrenceRef","evidenceRef","approvalRef"))p.put(k,uuid(input.get(k)));
                    p.put("quantity",decimal(input.get("quantity"),false));
                }
            }
            return new InventoryCommand(op,version,p,text(root.get("reason"),500));
        } catch(InventoryProblem p) {throw p;} catch(RuntimeException invalid) {throw InventoryProblem.invalid();}
    }
    static Object parseJson(String body) {
        if(body==null||body.getBytes(StandardCharsets.UTF_8).length>32768)throw InventoryProblem.invalid();
        return JSON.readValue(body,Object.class);
    }
    @SuppressWarnings("unchecked") static Map<String,Object> object(Object object) {if(!(object instanceof Map<?,?>))throw InventoryProblem.invalid();return (Map<String,Object>)object;}
    static List<?> list(Object value) {if(!(value instanceof List<?> l))throw InventoryProblem.invalid();return l;}
    static void fields(Map<String,Object> map,String... fields) {if(!map.keySet().equals(Set.of(fields)))throw InventoryProblem.invalid();}
    static String string(Object value) {if(!(value instanceof String s))throw InventoryProblem.invalid();return s;}
    public static UUID uuid(Object value) {String s=string(value);if(!s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))throw InventoryProblem.invalid();return UUID.fromString(s);}
    public static Instant instant(Object value) {String s=string(value);if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,6})?Z"))throw InventoryProblem.invalid();return Instant.parse(s);}
    public static String decimal(Object value,boolean zeroAllowed) {
        String s=string(value);if(!s.matches("(?:0|[1-9][0-9]{0,17})(?:\\.[0-9]{1,6})?"))throw InventoryProblem.invalid();
        BigDecimal q=new BigDecimal(s);if(q.compareTo(MAX)>0||(!zeroAllowed&&q.signum()==0))throw InventoryProblem.invalid();return q.stripTrailingZeros().toPlainString();
    }
    static long version(Object value) {String s=string(value);if(!s.matches("0|[1-9][0-9]{0,18}"))throw InventoryProblem.invalid();return Long.parseLong(s);}
    static String text(Object value,int max) {String s=Normalizer.normalize(string(value).strip(),Normalizer.Form.NFC);if(s.isBlank()||s.codePointCount(0,s.length())>max||s.codePoints().anyMatch(c->Character.isISOControl(c)||c>=0xd800&&c<=0xdfff))throw InventoryProblem.invalid();return s;}
    @Override public String toString() {return "InventoryCommand[redacted]";}
    public record ReadRequest(List<UUID> lots,Instant from,Instant until) {
        public static ReadRequest parse(String body) {
            try {
                var r=object(parseJson(body));fields(r,"contractVersion","lotIds","resourceIds","requiredFrom","requiredUntil");
                if(!"1".equals(string(r.get("contractVersion")))||!list(r.get("resourceIds")).isEmpty())throw InventoryProblem.invalid();
                List<UUID> ids=list(r.get("lotIds")).stream().map(InventoryCommand::uuid).toList();
                Instant from=instant(r.get("requiredFrom")),until=instant(r.get("requiredUntil"));
                if(ids.size()>100||new HashSet<>(ids).size()!=ids.size()||!until.isAfter(from)||Duration.between(from,until).compareTo(Duration.ofDays(31))>0)throw InventoryProblem.invalid();
                return new ReadRequest(ids,from,until);
            }catch(InventoryProblem p){throw p;}catch(RuntimeException e){throw InventoryProblem.invalid();}
        }
    }
}
