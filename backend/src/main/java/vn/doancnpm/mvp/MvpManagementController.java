package vn.doancnpm.mvp;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

@RestController @RequestMapping("/api/v1/mvp")
public class MvpManagementController {
 private final MvpDecisionService decisions;private final MvpStaffService staff;private final MvpReportService reports;private final MvpInventoryReviewService stock;
 private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 private final MvpStoreAdminService admin;
 public MvpManagementController(MvpStaffService staff,MvpReportService reports,MvpInventoryReviewService stock,MvpDecisionService decisions,MvpStoreAdminService admin){this.admin=admin;this.decisions=decisions;this.staff=staff;this.reports=reports;this.stock=stock;}
 private JsonNode body(byte[] bytes,HttpServletRequest r,String...keys){try{var t=MediaType.parseMediaType(r.getContentType()==null?"":r.getContentType());if((!t.getType().equals("application")||!t.getSubtype().equals("json"))||t.getCharset()!=null&&!t.getCharset().equals(java.nio.charset.StandardCharsets.UTF_8))throw new IllegalArgumentException();}catch(RuntimeException e){throw new MvpProblem(415,"UNSUPPORTED_MEDIA_TYPE");}if(bytes.length>8192)throw new MvpProblem(413,"PAYLOAD_TOO_LARGE");try{var decoder=java.nio.charset.StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT);var n=JSON.readTree(decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString());if(n==null||!n.isObject())throw MvpProblem.invalid();
 for(String field:n.propertyNames())if(!java.util.Arrays.asList(keys).contains(field))throw MvpProblem.invalid();
 for(var k:keys)if(!"reason".equals(k)&&!n.has(k))throw MvpProblem.invalid();
 if(java.util.Arrays.asList(keys).contains("reason")&&(!n.hasNonNull("reason")||n.get("reason").isString()&&n.get("reason").asString().isBlank()))
     ((tools.jackson.databind.node.ObjectNode)n).put("reason",r.getRequestURI().endsWith("/decline")
             ?"Quán chưa thể tiếp nhận yêu cầu này.":"Thao tác được ghi tự động");
 return n;}catch(Exception e){throw MvpProblem.invalid();}}
 private String text(JsonNode n,String k){if(!n.get(k).isString())throw MvpProblem.invalid();return n.get(k).asString();}
 private ResponseEntity<?> ok(Object v){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);}
 @GetMapping("/staff") public ResponseEntity<?> list(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return ok(staff.list(a,page,size));}
 @GetMapping("/staff/{id}") public ResponseEntity<?> detail(Authentication a,@PathVariable UUID id){return ok(staff.detail(a,id));}
 @GetMapping("/staff/{id}/history") public ResponseEntity<?> history(Authentication a,@PathVariable UUID id,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return ok(staff.history(a,id,page,size));}
 private Object save(Authentication a,UUID id,String key,byte[] bytes,HttpServletRequest r,boolean create){var n=body(bytes,r,"expectedVersion","active","capabilities","reason");if(!n.get("active").isBoolean()||!n.get("capabilities").isObject())throw MvpProblem.invalid();var caps=new TreeMap<String,Boolean>();for(var k:MvpStaffService.CAPS.keySet()){var v=n.get("capabilities").get(k);if(v==null||!v.isBoolean())throw MvpProblem.invalid();caps.put(k,v.asBoolean());}if(caps.size()!=n.get("capabilities").size())throw MvpProblem.invalid();return staff.save(a,id,key,create,text(n,"expectedVersion"),n.get("active").asBoolean(),caps,text(n,"reason"));}
 @PostMapping("/staff/{id}") public ResponseEntity<?> enroll(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(save(a,id,key,b,r,true));}
 @PutMapping("/staff/{id}") public ResponseEntity<?> update(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(save(a,id,key,b,r,false));}
 @GetMapping("/reports") public ResponseEntity<?> reports(Authentication a,@RequestParam String from,@RequestParam String through,@RequestParam(defaultValue="20")int limit){return ok(reports.report(a,from,through,limit));}
 @GetMapping("/exceptions") public ResponseEntity<?> exceptions(Authentication a,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return ok(reports.exceptions(a,page,size));}
 @PostMapping("/orders/{id}/exception-reviews") public ResponseEntity<?> review(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion","decision","reason");return ok(reports.review(a,id,key,text(n,"expectedVersion"),text(n,"decision"),text(n,"reason")));}
 @GetMapping("/stock/ledger") public ResponseEntity<?> ledger(Authentication a,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return ok(stock.ledger(a,page,size));}
 @GetMapping("/stock/alerts") public ResponseEntity<?> alerts(Authentication a,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return ok(stock.alerts(a,page,size));}
 @GetMapping("/stock/waste") public ResponseEntity<?> waste(Authentication a,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return ok(stock.list(a,page,size));}
 @PostMapping("/stock/lots/{id}/waste") public ResponseEntity<?> waste(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion","quantity","evidenceReference","reason");return ok(stock.request(a,id,key,text(n,"expectedVersion"),text(n,"quantity"),text(n,"evidenceReference"),text(n,"reason")));}
 @PostMapping("/stock/waste/{id}/approve") public ResponseEntity<?> approve(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion");return ok(stock.approve(a,id,key,text(n,"expectedVersion")));}
 @PostMapping("/requests/{id}/decline") public ResponseEntity<?> decline(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion","reason");return ok(decisions.decline(a,id,key,text(n,"expectedVersion"),text(n,"reason")));}
 @PostMapping("/orders/{id}/escalations") public ResponseEntity<?> escalate(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion","reason");return ok(decisions.escalate(a,id,key,text(n,"expectedVersion"),text(n,"reason")));}

 @GetMapping("/authority") public ResponseEntity<?> authority(Authentication a){return ok(admin.authority(a));}
 @PostMapping("/managers/{id}") public ResponseEntity<?> manager(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion","active","ceiling","validUntil","reason");if(!n.get("active").isBoolean()||!n.get("ceiling").isArray())throw MvpProblem.invalid();var caps=new ArrayList<String>();for(var c:n.get("ceiling")){if(!c.isString())throw MvpProblem.invalid();caps.add(c.asString());}return ok(admin.manager(a,id,key,text(n,"expectedVersion"),n.get("active").asBoolean(),caps,text(n,"validUntil"),text(n,"reason")));}
 @GetMapping("/staff/{id}/authority-history") public ResponseEntity<?> authorityHistory(Authentication a,@PathVariable UUID id,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){return ok(admin.history(a,id,page,size));}
 @PostMapping("/staff/{id}/password-reset") public ResponseEntity<?> reset(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var n=body(b,r,"expectedVersion","reason");return ok(admin.reset(a,id,key,text(n,"expectedVersion"),text(n,"reason")));}
}
