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
@RequestMapping("/api/v1/staff/operations")
public class MaterialWorkController {
    private final MaterialWork materials;
    public MaterialWorkController(MaterialWork materials){this.materials=materials;}
    @PostMapping("/work/{task}/start") public ResponseEntity<OperationsStore.Result> start(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return response(materials.start(auth,key,task,version(body)));}
    @PostMapping("/work/{task}/finish") public ResponseEntity<OperationsStore.Result> finish(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        if(!body.isObject()||body.size()!=4||!body.has("qcOutcome")||!body.get("qcOutcome").isString()||!body.has("packingChecked")||!body.get("packingChecked").isBoolean()||!body.has("note")||!body.get("note").isString())throw invalid();
        return response(materials.finish(auth,key,task,versionField(body),body.get("qcOutcome").asString(),body.get("packingChecked").asBoolean(),body.get("note").asString()));
    }
    @PostMapping("/work/{task}/pack") public ResponseEntity<OperationsStore.Result> pack(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){long v=version(body,"note");return response(materials.pack(auth,key,task,v,body.get("note").asString()));}
    @PostMapping("/work/{task}/incidents") public ResponseEntity<OperationsStore.Result> incident(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){long v=version(body,"kind","reason");return response(materials.incident(auth,key,task,v,body.get("kind").asString(),body.get("reason").asString()));}
    @PostMapping("/orders/{order}/ready") public ResponseEntity<OperationsStore.Result> ready(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return response(materials.ready(auth,key,order,version(body)));}
    @GetMapping("/orders/{order}/work/status") public ResponseEntity<MaterialWork.Status> status(Authentication auth,@PathVariable UUID order){return response(materials.status(auth,order));}
}
