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
public class MvpController {
 private final MvpCafeService service;
 private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 public MvpController(MvpCafeService service){this.service=service;}
 private Map<String,Object> body(byte[] bytes,HttpServletRequest request,String...keys){
  try{var t=MediaType.parseMediaType(request.getContentType()==null?"application/octet-stream":request.getContentType());if(!t.getType().equals("application")||!t.getSubtype().equals("json")||t.getCharset()!=null&&!t.getCharset().equals(java.nio.charset.StandardCharsets.UTF_8))throw new IllegalArgumentException();}catch(IllegalArgumentException e){throw new MvpProblem(415,"UNSUPPORTED_MEDIA_TYPE");}
  try{var node=JSON.readTree(bytes);if(node==null||!node.isObject())throw MvpProblem.invalid();
  for(String field:node.propertyNames())if(!java.util.Arrays.asList(keys).contains(field))throw MvpProblem.invalid();
  var out=new TreeMap<String,Object>();for(String key:keys){var v=node.get(key);
  if("reason".equals(key)&&(v==null||v.isNull()||v.isString()&&v.asString().isBlank())){
   out.put(key,request.getRequestURI().endsWith("/failed")?"OTHER_REVIEW_REQUIRED":"Thao tác được ghi tự động");
   continue;
  }
  if(v==null)throw MvpProblem.invalid();if(v.isString())out.put(key,v.asString());else if(v.isBoolean())out.put(key,v.asBoolean());else throw MvpProblem.invalid();}return out;}catch(MvpProblem e){throw e;}catch(RuntimeException e){throw MvpProblem.invalid();}
 }
 private <T> ResponseEntity<T> ok(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
 @GetMapping("/context") public ResponseEntity<?> context(Authentication a){return ok(service.context(a));}
 @GetMapping("/stock") public ResponseEntity<?> stock(Authentication a){return ok(service.stock(a));}
 @GetMapping("/stock/movements") public ResponseEntity<?> movements(Authentication a){return ok(service.movements(a));}
 @PostMapping("/stock/receive") public ResponseEntity<?> receive(Authentication a,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.receive(a,key,body(b,r,"ingredientId","unitId","quantity","expiresAt","reference","reason","confirmedPhysical","sourceKind")));}
 @PostMapping("/stock/lots/{id}/count") public ResponseEntity<?> count(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.count(a,id,key,body(b,r,"expectedVersion","unitId","observedQuantity","reference","reason")));}
 @PostMapping("/stock/lots/{id}/qc") public ResponseEntity<?> qc(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.qc(a,id,key,body(b,r,"expectedVersion","reference","reason","confirmedQuality")));}
 @PostMapping("/requests/{id}/accept") public ResponseEntity<?> accept(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.accept(a,id,key,body(b,r,"expectedVersion")));}
 @GetMapping("/requests") public ResponseEntity<?> requests(Authentication a){return ok(service.requests(a));}
 @GetMapping("/requests/{id}") public ResponseEntity<?> request(Authentication a,@PathVariable UUID id){return ok(service.request(a,id));}
 @GetMapping("/orders") public ResponseEntity<?> orders(Authentication a){return ok(service.orders(a));}
 @GetMapping("/orders/{id}") public ResponseEntity<?> order(Authentication a,@PathVariable UUID id){return ok(service.order(a,id));}
 @GetMapping("/processing/orders") public ResponseEntity<?> processingOrders(Authentication a){return ok(service.processingOrders(a));}
 @GetMapping("/processing/orders/{id}") public ResponseEntity<?> processingOrder(Authentication a,@PathVariable UUID id){return ok(service.processingOrder(a,id));}
 @GetMapping("/assignees") public ResponseEntity<?> assignees(Authentication a){return ok(service.assignees(a));}
 @GetMapping("/orders/{id}/takeaway-cash-quote")
 public ResponseEntity<?> takeawayCashQuote(Authentication auth,@PathVariable UUID id,@RequestParam String version,
     @RequestParam(required=false) String mode,@RequestParam(required=false) String value,@RequestParam(required=false) String tender) {
    return ok(service.takeawayCashQuote(auth,id,version,mode,value,tender));
 }
 @PostMapping("/orders/{id}/takeaway-cash")
 public ResponseEntity<?> takeawayCash(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,
     @RequestBody byte[] bytes,HttpServletRequest request) {
    var fields=body(bytes,request,"expectedVersion","receivedAmountVnd","confirmedReceived","discountMode","discountValue");
    if(!(fields.get("discountMode") instanceof String)||!(fields.get("discountValue") instanceof String))throw MvpProblem.invalid();
    return ok(service.takeawayCash(auth,id,key,fields));
 }
 @PostMapping("/orders/{id}/cash") public ResponseEntity<?> cash(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.cash(a,id,key,body(b,r,"expectedVersion","receivedAmountVnd","confirmedReceived")));}
 @PostMapping("/orders/{id}/claim") public ResponseEntity<?> claim(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.assign(a,id,key,body(b,r,"expectedVersion"),true));}
 @PostMapping("/orders/{id}/assign") public ResponseEntity<?> assign(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.assign(a,id,key,body(b,r,"expectedVersion","assigneeId"),false));}
 @PostMapping("/orders/{id}/{operation:start|ready|handover|cancel}") public ResponseEntity<?> progress(Authentication a,@PathVariable UUID id,@PathVariable String operation,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var input=operation.equals("handover")?body(b,r,"expectedVersion","confirmedHandover"):body(b,r,"expectedVersion");return ok(operation.equals("cancel")?service.cancel(a,id,key,input):service.progress(a,id,operation.toUpperCase(Locale.ROOT),key,input));}

 @PostMapping("/orders/{id}/cancel-table-batch")
 public ResponseEntity<?> cancelTableBatch(Authentication a,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestBody TableService.ReservationAction input){
  return ok(service.cancel(a,id,key,Map.of("expectedVersion",MvpAuthority.version(input.expectedVersion())+"","reason",MvpAuthority.text(input.reason(),240))));
 }
 @PostMapping("/orders/{id}/lines/{line}/complete") public ResponseEntity<?> line(Authentication a,@PathVariable UUID id,@PathVariable int line,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.completeLine(a,id,line,key,body(b,r,"expectedVersion","expectedLineVersion")));}
 @PostMapping("/orders/{id}/delivery-assign") public ResponseEntity<?> deliveryAssign(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.assignDelivery(a,id,key,body(b,r,"expectedVersion","assigneeId")));}
 @GetMapping("/delivery/orders") public ResponseEntity<?> deliveryOrders(Authentication a){return ok(service.deliveryOrders(a));}
 @GetMapping("/delivery/orders/{id}") public ResponseEntity<?> deliveryOrder(Authentication a,@PathVariable UUID id){return ok(service.deliveryOrder(a,id));}
 @PostMapping("/delivery/orders/{id}/{operation:pickup|cod|delivered|failed}") public ResponseEntity<?> delivery(Authentication a,@PathVariable UUID id,@PathVariable String operation,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){var input=switch(operation){case "cod"->body(b,r,"expectedVersion","receivedAmountVnd","confirmedReceived");case "failed"->body(b,r,"expectedVersion","reason");default->body(b,r,"expectedVersion","confirmedHandover");};return ok(service.delivery(a,id,switch(operation){case "pickup"->"DELIVERY_PICKUP";case "failed"->"DELIVERY_FAILED";case "cod"->"COD";default->"DELIVERED";},key,input));}
 @PostMapping("/orders/{id}/delivery-review") public ResponseEntity<?> review(Authentication a,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.reviewDelivery(a,id,key,body(b,r,"expectedVersion","reason")));}
}
