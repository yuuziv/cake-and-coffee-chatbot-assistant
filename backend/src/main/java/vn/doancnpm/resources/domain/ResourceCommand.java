package vn.doancnpm.resources.domain;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Internal v1, independent of the unchanged V7 Inventory v1. Only parsed instances are accepted. */
public final class ResourceCommand {
    static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    public enum Operation {
        REGISTER_RESOURCE,LINK_EMPLOYEE_ACCOUNT,UNLINK_EMPLOYEE_ACCOUNT,PUBLISH_QUALIFICATIONS,PUBLISH_CALENDAR,FREEZE_RESOURCE;
        public String kind(){return switch(this){
            case REGISTER_RESOURCE->"RESOURCE_REGISTERED";case LINK_EMPLOYEE_ACCOUNT->"EMPLOYEE_LINKED";
            case UNLINK_EMPLOYEE_ACCOUNT->"EMPLOYEE_UNLINKED";case PUBLISH_QUALIFICATIONS->"QUALIFICATIONS_PUBLISHED";
            case PUBLISH_CALENDAR->"CALENDAR_PUBLISHED";case FREEZE_RESOURCE->"RESOURCE_FROZEN";};}
        public String capability(){return switch(this){
            case REGISTER_RESOURCE,FREEZE_RESOURCE->"B2_RESOURCE_MANAGE";
            case LINK_EMPLOYEE_ACCOUNT,UNLINK_EMPLOYEE_ACCOUNT->"B2_EMPLOYEE_LINK";
            case PUBLISH_QUALIFICATIONS->"B2_QUALIFICATION_PUBLISH";case PUBLISH_CALENDAR->"B2_CALENDAR_PUBLISH";};}
    }
    public record Qualification(UUID skillRef,int level,UUID evidenceRef,Instant validFrom,Instant validUntil) {}
    public record Segment(Instant start,Instant end,int units,String kind,UUID evidenceRef) {
        public boolean covers(Instant from,Instant until){return !start.isAfter(from)&&!end.isBefore(until);}
        public boolean closed(){return !kind.equals("OPEN");}
    }
    private final Operation operation;private final long expected;private final Map<String,Object> payload;private final String canonical;
    private ResourceCommand(Operation operation,long expected,Map<String,Object> payload,String reason){
        this.operation=operation;this.expected=expected;this.payload=Collections.unmodifiableMap(payload);
        this.canonical=JSON.writeValueAsString(sort(JSON.readValue(JSON.writeValueAsString(Map.of("contractVersion","1","command",operation.name(),
            "expectedVersion",Long.toString(expected),"payload",payload,"reason",reason)),Object.class)));
    }
    public Operation operation(){return operation;}public long expected(){return expected;}public String canonical(){return canonical;}
    public UUID id(String key){return (UUID)payload.get(key);}public String text(String key){return (String)payload.get(key);}
    public int number(String key){return (Integer)payload.get(key);}public Instant time(String key){return (Instant)payload.get(key);}
    @SuppressWarnings("unchecked") public List<Qualification> qualifications(){return (List<Qualification>)payload.get("entries");}
    @SuppressWarnings("unchecked") public List<Segment> segments(){return (List<Segment>)payload.get("segments");}
    @Override public String toString(){return "ResourceCommand[restricted]";}
    public static void key(String value){if(value==null||!value.matches("[!-~]{1,128}"))throw ResourceProblem.invalid();}
    public static ResourceCommand parse(String body){
        try{
            var r=object(parseJson(body));fields(r,"contractVersion","command","expectedVersion","payload","reason");
            if(!"1".equals(string(r.get("contractVersion"))))throw ResourceProblem.invalid();
            Operation op=Operation.valueOf(string(r.get("command")));long version=version(r.get("expectedVersion"));
            var input=object(r.get("payload"));var p=new TreeMap<String,Object>();
            switch(op){
                case REGISTER_RESOURCE->{
                    fields(input,"physicalRef","kind","unitCode","units","evidenceRef");if(version!=0)throw ResourceProblem.invalid();
                    String kind=choice(input.get("kind"),"STAFF","STATION","MACHINE","COOLING","STORAGE","PACKING","HANDOFF");
                    String unit=string(input.get("unitCode"));if(!unit.matches("[A-Z][A-Z0-9_]{0,23}"))throw ResourceProblem.invalid();
                    int units=integer(input.get("units"),1000);if(kind.equals("STAFF")&&units!=1)throw ResourceProblem.invalid();
                    p.put("physicalRef",uuid(input.get("physicalRef")));p.put("kind",kind);p.put("unitCode",unit);p.put("units",units);p.put("evidenceRef",uuid(input.get("evidenceRef")));
                }
                case LINK_EMPLOYEE_ACCOUNT,UNLINK_EMPLOYEE_ACCOUNT->{
                    fields(input,"resourceId","userId","evidenceRef");for(String k:List.of("resourceId","userId","evidenceRef"))p.put(k,uuid(input.get(k)));
                }
                case FREEZE_RESOURCE->{fields(input,"resourceId","evidenceRef");for(String k:List.of("resourceId","evidenceRef"))p.put(k,uuid(input.get(k)));}
                case PUBLISH_QUALIFICATIONS->{
                    fields(input,"resourceId","entries");p.put("resourceId",uuid(input.get("resourceId")));
                    var values=list(input.get("entries"));if(values.size()>20)throw ResourceProblem.invalid();
                    var entries=new ArrayList<Qualification>();var seen=new HashSet<UUID>();
                    for(Object value:values){
                        var q=object(value);fields(q,"skillRef","level","evidenceRef","validFrom","validUntil");
                        var entry=new Qualification(uuid(q.get("skillRef")),integer(q.get("level"),100),uuid(q.get("evidenceRef")),instant(q.get("validFrom")),instant(q.get("validUntil")));
                        if(!entry.validUntil().isAfter(entry.validFrom())||!seen.add(entry.skillRef()))throw ResourceProblem.invalid();entries.add(entry);
                    }
                    entries.sort(Comparator.comparing(q->q.skillRef().toString()));p.put("entries",List.copyOf(entries));
                }
                case PUBLISH_CALENDAR->{
                    fields(input,"calendarId","resourceId","kind","effectiveFrom","effectiveUntil","timezone","segments","baseVersionId");
                    p.put("calendarId",uuid(input.get("calendarId")));p.put("resourceId",input.get("resourceId")==null?null:uuid(input.get("resourceId")));
                    String kind=choice(input.get("kind"),"SERVICE","PRODUCTION","STAFF_SHIFT","EQUIPMENT","STORAGE");
                    if(Set.of("SERVICE","PRODUCTION").contains(kind)!=(p.get("resourceId")==null)||!"Asia/Ho_Chi_Minh".equals(string(input.get("timezone"))))throw ResourceProblem.invalid();
                    Instant from=instant(input.get("effectiveFrom")),until=instant(input.get("effectiveUntil"));interval(from,until);
                    var values=list(input.get("segments"));if(values.size()>100)throw ResourceProblem.invalid();
                    var segments=new ArrayList<Segment>();var seen=new HashSet<String>();
                    for(Object value:values){
                        var q=object(value);fields(q,"start","end","units","kind","evidenceRef");
                        String sk=choice(q.get("kind"),"OPEN","CLOSED","BREAK","LEAVE");int units=zeroInteger(q.get("units"),1000);
                        var segment=new Segment(instant(q.get("start")),instant(q.get("end")),units,sk,uuid(q.get("evidenceRef")));
                        if(!segment.end().isAfter(segment.start())||segment.start().isBefore(from)||segment.end().isAfter(until)
                            ||(sk.equals("OPEN")!=(units>0))||!seen.add(segment.start()+"/"+segment.end()+"/"+sk))throw ResourceProblem.invalid();
                        if(kind.equals("SERVICE")&&sk.equals("OPEN")){
                            var start=segment.start().atZone(ZONE);var end=segment.end().atZone(ZONE);
                            if(!start.toLocalDate().equals(end.toLocalDate())||start.toLocalTime().isBefore(LocalTime.of(8,0))||end.toLocalTime().isAfter(LocalTime.of(20,0)))throw ResourceProblem.invalid();
                        }
                        segments.add(segment);
                    }
                    segments.sort(Comparator.comparing(Segment::start).thenComparing(Segment::end).thenComparing(Segment::kind).thenComparing(s->s.evidenceRef().toString()));
                    for(int i=0;i<segments.size();i++)for(int j=i+1;j<segments.size();j++){
                        var a=segments.get(i);var b=segments.get(j);
                        if(!a.closed()&&!b.closed()&&a.units()!=b.units()&&a.start().isBefore(b.end())&&b.start().isBefore(a.end()))throw ResourceProblem.invalid();
                    }
                    p.put("kind",kind);p.put("effectiveFrom",from);p.put("effectiveUntil",until);p.put("timezone","Asia/Ho_Chi_Minh");p.put("segments",List.copyOf(segments));
                    p.put("baseVersionId",input.get("baseVersionId")==null?null:uuid(input.get("baseVersionId")));
                }
            }
            return new ResourceCommand(op,version,p,text(r.get("reason"),500));
        }catch(ResourceProblem p){throw p;}catch(RuntimeException e){throw ResourceProblem.invalid();}
    }
    private static Object sort(Object value){
        if(value instanceof Map<?,?> m){var result=new TreeMap<String,Object>();m.forEach((k,v)->result.put((String)k,sort(v)));return result;}
        if(value instanceof List<?> l)return l.stream().map(ResourceCommand::sort).toList();return value;
    }
    static Object parseJson(String body){if(body==null||body.getBytes(StandardCharsets.UTF_8).length>32768)throw ResourceProblem.invalid();return JSON.readValue(body,Object.class);}
    @SuppressWarnings("unchecked") static Map<String,Object> object(Object value){if(!(value instanceof Map<?,?>))throw ResourceProblem.invalid();return (Map<String,Object>)value;}
    static List<?> list(Object value){if(!(value instanceof List<?> l))throw ResourceProblem.invalid();return l;}
    static void fields(Map<String,Object> value,String... names){if(!value.keySet().equals(Set.of(names)))throw ResourceProblem.invalid();}
    static String string(Object value){if(!(value instanceof String s))throw ResourceProblem.invalid();return s;}
    static String choice(Object value,String... choices){String s=string(value);if(!Set.of(choices).contains(s))throw ResourceProblem.invalid();return s;}
    static UUID uuid(Object value){String s=string(value);if(!s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))throw ResourceProblem.invalid();return UUID.fromString(s);}
    static Instant instant(Object value){String s=string(value);if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,6})?Z"))throw ResourceProblem.invalid();return Instant.parse(s);}
    static long version(Object value){String s=string(value);if(!s.matches("0|[1-9][0-9]{0,18}"))throw ResourceProblem.invalid();return Long.parseLong(s);}
    static int zeroInteger(Object value,int max){String s=string(value);if(!s.matches("0|[1-9][0-9]{0,3}"))throw ResourceProblem.invalid();int n=Integer.parseInt(s);if(n>max)throw ResourceProblem.invalid();return n;}
    static int integer(Object value,int max){int n=zeroInteger(value,max);if(n==0)throw ResourceProblem.invalid();return n;}
    static String text(Object value,int max){String s=Normalizer.normalize(string(value).strip(),Normalizer.Form.NFC);if(s.isBlank()||s.codePointCount(0,s.length())>max||s.codePoints().anyMatch(c->Character.isISOControl(c)||c>=0xd800&&c<=0xdfff))throw ResourceProblem.invalid();return s;}
    static void interval(Instant from,Instant until){if(!until.isAfter(from)||Duration.between(from,until).compareTo(Duration.ofDays(31))>0)throw ResourceProblem.invalid();}
    public record ReadRequest(List<UUID> resources,Instant from,Instant until){
        public static ReadRequest parse(String body){try{
            var r=object(parseJson(body));fields(r,"contractVersion","resourceIds","requiredFrom","requiredUntil");
            if(!"1".equals(string(r.get("contractVersion"))))throw ResourceProblem.invalid();
            List<UUID> ids=list(r.get("resourceIds")).stream().map(ResourceCommand::uuid).sorted(Comparator.comparing(UUID::toString)).toList();
            if(ids.size()>100||new HashSet<>(ids).size()!=ids.size())throw ResourceProblem.invalid();
            Instant from=instant(r.get("requiredFrom")),until=instant(r.get("requiredUntil"));interval(from,until);return new ReadRequest(ids,from,until);
        }catch(ResourceProblem p){throw p;}catch(RuntimeException e){throw ResourceProblem.invalid();}}
    }
}
