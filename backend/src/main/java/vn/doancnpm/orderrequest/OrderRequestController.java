package vn.doancnpm.orderrequest;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.cart.application.CartSession;
import vn.doancnpm.cart.domain.CartSelection;

@RestController
@RequestMapping("/api/v1/order-requests")
public class OrderRequestController {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final OrderRequestService service;
    private final CartSession sessions;
    public OrderRequestController(OrderRequestService service,CartSession sessions){this.service=service;this.sessions=sessions;}
    @PostMapping
    public ResponseEntity<OrderRequestService.View> submit(@RequestBody byte[] bytes,
            @RequestHeader(value="Idempotency-Key",required=false) String key,HttpServletRequest request,Authentication auth) {
        var body=body(bytes,request);
        if((body.size()!=2&&body.size()!=3)||body.size()==3&&!body.has("quoteId")||!body.has("cartId")||!body.has("expectedCartVersion"))throw OrderRequestProblem.invalid();
        String raw=text(body,"cartId"),version=text(body,"expectedCartVersion");
        if(!raw.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))throw OrderRequestProblem.invalid();
        CartSelection.version(version);
        var result=service.submit(auth,sessions.owner(request,auth,false),UUID.fromString(raw),version,key,body.has("quoteId")?CustomerJson.uuid(body,"quoteId"):null);
        return ResponseEntity.status(result.replayed()?200:201).location(URI.create("/api/v1/order-requests/"+result.request().id()))
            .cacheControl(CacheControl.noStore()).body(result.request());
    }
    @GetMapping
    public ResponseEntity<OrderRequestService.Page> history(Authentication auth,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.history(auth,page,size));
    }
    @GetMapping("/{id}")
    public ResponseEntity<OrderRequestService.View> detail(Authentication auth,@PathVariable UUID id) {
        return ok(service.detail(auth,id));
    }
    @PostMapping("/{id}/cancel")
    public ResponseEntity<OrderRequestService.View> cancel(Authentication auth,@PathVariable UUID id,@RequestBody byte[] bytes,HttpServletRequest request) {
        var body=body(bytes,request);
        if(body.size()!=1||!body.has("expectedVersion"))throw OrderRequestProblem.invalid();
        return ok(service.cancel(auth,id,text(body,"expectedVersion")));
    }
    static JsonNode body(byte[] bytes,HttpServletRequest request) {
        try {
            var type=MediaType.parseMediaType(request.getContentType()==null?"application/octet-stream":request.getContentType());
            if(!type.getType().equals("application")||!type.getSubtype().equals("json")
                ||type.getCharset()!=null&&!type.getCharset().equals(java.nio.charset.StandardCharsets.UTF_8))
                throw new IllegalArgumentException("JSON required");
        } catch(IllegalArgumentException invalid){throw new OrderRequestProblem(415,"UNSUPPORTED_MEDIA_TYPE");}
        try {var body=JSON.readTree(bytes);if(body==null||!body.isObject())throw OrderRequestProblem.invalid();return body;}
        catch(Exception invalid){throw OrderRequestProblem.invalid();}
    }
    static String text(JsonNode body,String field) {
        var value=body.get(field);if(value==null||!value.isString())throw OrderRequestProblem.invalid();return value.asString();
    }
    private static ResponseEntity<OrderRequestService.View> ok(OrderRequestService.View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
