package vn.doancnpm.mvp;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.core.StreamReadFeature;
@RestController @RequestMapping("/api/v1/backoffice")
public class BackofficeController {
 private final BackofficeService service;private final JsonMapper json=JsonMapper.builder().disable(tools.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 public BackofficeController(BackofficeService service){this.service=service;}
 private ResponseEntity<?> ok(Object v){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);}
 private <T>T body(byte[] b,HttpServletRequest r,Class<T> type){try{var media=MediaType.parseMediaType(r.getContentType());if(!media.isCompatibleWith(MediaType.APPLICATION_JSON)||media.getCharset()!=null&&!media.getCharset().equals(java.nio.charset.StandardCharsets.UTF_8)||b.length>65536)throw MvpProblem.invalid();var decoder=java.nio.charset.StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT);return json.readValue(decoder.decode(java.nio.ByteBuffer.wrap(b)).toString(),type);}catch(Exception e){throw MvpProblem.invalid();}}
 @GetMapping("/context") public ResponseEntity<?> context(Authentication a){return ok(service.context(a));}
 @GetMapping("/supervision/orders/{id}") public ResponseEntity<?> detail(Authentication a,@PathVariable UUID id){return ok(service.supervisedOrder(a,id));}
 @GetMapping("/supervision") public ResponseEntity<?> supervision(Authentication a){return ok(service.supervision(a));}
 public record QuoteBody(List<BackofficeService.Line> lines){}
 @PostMapping("/pos/quote") public ResponseEntity<?> quote(Authentication a,@RequestBody byte[] b,HttpServletRequest r){return ok(service.quote(a,body(b,r,QuoteBody.class).lines()));}
 public record ReconcileBody(UUID quoteId,String key){}
 @PostMapping("/pos/reconcile") public ResponseEntity<?> reconcile(Authentication a,@RequestBody byte[] b,HttpServletRequest r){var input=body(b,r,ReconcileBody.class);return ok(service.reconcile(a,input.quoteId(),input.key()));}
 @PostMapping("/pos/orders") public ResponseEntity<?> create(Authentication a,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody byte[] b,HttpServletRequest r){return ok(service.create(a,key,body(b,r,BackofficeService.Create.class)));}
}
