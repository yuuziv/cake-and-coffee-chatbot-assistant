package vn.doancnpm.operations.api;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.operations.*;
import static vn.doancnpm.operations.api.OrderOperationsController.*;
import static vn.doancnpm.operations.api.WorkOperationsController.*;
@RestController
@ConditionalOnProperty(name="operations.demo-http.enabled",havingValue="true")
@RequestMapping("/api/v1/staff/operations/delivery")
public class DeliveryDispatchController {
    private final DeliveryDispatch delivery;
    public DeliveryDispatchController(DeliveryDispatch delivery){this.delivery=delivery;}
    @GetMapping("/orders") public ResponseEntity<DeliveryDispatch.Page> queue(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return response(delivery.queue(auth,page,size));}
    @GetMapping("/orders/{order}") public ResponseEntity<DeliveryDispatch.Job> status(Authentication auth,@PathVariable UUID order){return response(delivery.status(auth,order));}
    @GetMapping("/candidates") public ResponseEntity<DeliveryDispatch.Candidates> candidates(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return response(delivery.candidates(auth,page,size));}
    @GetMapping("/mine") public ResponseEntity<DeliveryDispatch.Page> mine(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return response(delivery.mine(auth,page,size));}
    @PostMapping("/orders/{order}/assign") public ResponseEntity<OperationsStore.Result> assign(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){long version=version(body,"employeeId","accountId","reason");return response(delivery.assign(auth,key,order,version,uuid(body,"employeeId"),uuid(body,"accountId"),body.get("reason").asString()));}
    @PostMapping("/orders/{order}/withdraw") public ResponseEntity<OperationsStore.Result> withdraw(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){var d=decision(body);return response(delivery.withdraw(auth,key,order,d.version(),d.reason()));}
    @PostMapping("/orders/{order}/claim") public ResponseEntity<OperationsStore.Result> claim(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return response(delivery.claim(auth,key,order,version(body)));}
}
