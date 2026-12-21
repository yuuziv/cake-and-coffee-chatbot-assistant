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
public class DeliveryOutcomeController {
    private final DeliveryOutcome outcomes;private final VerifiedPickup pickup;
    public DeliveryOutcomeController(DeliveryOutcome outcomes,VerifiedPickup pickup){this.outcomes=outcomes;this.pickup=pickup;}
    @GetMapping("/api/v1/demo/fulfillment/delivery/orders/{order}") public ResponseEntity<DeliveryOutcome.Tracking> mine(Authentication a,@PathVariable UUID order){return response(outcomes.mine(a,order));}
    @PostMapping("/api/v1/demo/fulfillment/delivery/orders/{order}/proof") public ResponseEntity<VerifiedPickup.Proof> proof(Authentication a,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){if(!body.isObject()||body.size()!=0)throw invalid();return response(pickup.issueForDelivery(a,key,order));}
    @PostMapping("/api/v1/staff/operations/delivery/orders/{order}/collect") public ResponseEntity<OperationsStore.Result> collect(Authentication a,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){return response(outcomes.collect(a,key,order,version(b)));}
    @PostMapping("/api/v1/staff/operations/delivery/orders/{order}/transit") public ResponseEntity<OperationsStore.Result> transit(Authentication a,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){return response(outcomes.transit(a,key,order,version(b)));}
    @PostMapping("/api/v1/staff/operations/delivery/orders/{order}/deliver") public ResponseEntity<OperationsStore.Result> deliver(Authentication a,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){long v=version(b,"proofId","token");return response(outcomes.deliver(a,key,order,v,uuid(b,"proofId"),b.get("token").asString()));}
    @PostMapping("/api/v1/staff/operations/delivery/orders/{order}/fail") public ResponseEntity<OperationsStore.Result> fail(Authentication a,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){var d=decision(b);return response(outcomes.fail(a,key,order,d.version(),d.reason()));}
    @PostMapping("/api/v1/staff/operations/delivery/orders/{order}/incident") public ResponseEntity<OperationsStore.Result> incident(Authentication a,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){long v=version(b,"kind","reason");if(b.get("kind").asString().length()>32)throw invalid();return response(outcomes.incident(a,key,order,v,b.get("kind").asString(),b.get("reason").asString()));}
}
