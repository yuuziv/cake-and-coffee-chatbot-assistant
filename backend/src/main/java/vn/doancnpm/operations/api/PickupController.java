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
public class PickupController {
    private final VerifiedPickup pickup;
    public PickupController(VerifiedPickup pickup){this.pickup=pickup;}
    @GetMapping("/api/v1/demo/fulfillment/orders/{order}/pickup") public ResponseEntity<VerifiedPickup.Status> mine(Authentication auth,@PathVariable UUID order){return response(pickup.mine(auth,order));}
    @PostMapping("/api/v1/demo/fulfillment/orders/{order}/pickup/proofs") public ResponseEntity<VerifiedPickup.Proof> proof(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){if(!body.isObject()||body.size()!=0)throw invalid();return response(pickup.issue(auth,key,order));}
    @GetMapping("/api/v1/staff/operations/orders/{order}/pickup") public ResponseEntity<VerifiedPickup.Status> status(Authentication auth,@PathVariable UUID order){return response(pickup.status(auth,order));}
    @PostMapping("/api/v1/staff/operations/orders/{order}/pickup/handover") public ResponseEntity<VerifiedPickup.Result> handover(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){long version=version(body,"proofId","token");UUID proof;try{proof=UUID.fromString(body.get("proofId").asString());}catch(IllegalArgumentException e){throw invalid();}return response(pickup.handover(auth,key,order,version,proof,body.get("token").asString()));}
}
