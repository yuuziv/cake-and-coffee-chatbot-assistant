package vn.doancnpm.operations.api;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.operations.*;
import vn.doancnpm.payment.domain.PaymentProblem;

/** Explicit demo flag registers transport only. Policy, scope, grants and current membership still deny by default. */
@RestController
@ConditionalOnProperty(name="operations.demo-http.enabled",havingValue="true")
@RequestMapping("/api/v1/staff/operations")
public class OrderOperationsController {
    private final OrderOperations orders;
    public OrderOperationsController(OrderOperations orders){this.orders=orders;}
    @GetMapping("/orders") public ResponseEntity<OrderOperations.Page> queue(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return response(orders.queue(auth,page,size));}
    record Decision(long version,String reason) {}
    static Decision decision(JsonNode body){
        if(!body.isObject()||body.size()!=2||!body.has("expectedVersion")||!body.has("reason")||!body.get("expectedVersion").isString()||!body.get("reason").isString())throw invalid();
        String version=body.get("expectedVersion").asString(),reason=body.get("reason").asString();
        if(!version.matches("0|[1-9][0-9]{0,18}")||reason.isBlank()||reason.length()>500)throw invalid();
        try{return new Decision(Long.parseLong(version),reason);}catch(NumberFormatException e){throw invalid();}
    }
    static PaymentProblem invalid(){return new PaymentProblem(PaymentProblem.Code.INVALID_REQUEST);}
    static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    @PostMapping("/orders/{order}/accept") public ResponseEntity<OperationsStore.Result> accept(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){var input=decision(body);return response(orders.accept(auth,key,order,input.version(),input.reason()));}
    @PostMapping("/orders/{order}/reject") public ResponseEntity<OperationsStore.Result> reject(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){var input=decision(body);return response(orders.reject(auth,key,order,input.version(),input.reason()));}
}
