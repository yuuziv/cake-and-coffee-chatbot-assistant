package vn.doancnpm.operations.api;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.operations.*;
import static vn.doancnpm.operations.api.OrderOperationsController.*;
@RestController
@ConditionalOnProperty(name="operations.demo-http.enabled",havingValue="true")
@RequestMapping("/api/v1/staff/operations")
public class WorkOperationsController {
    private final WorkOperations work;
    public WorkOperationsController(WorkOperations work){this.work=work;}
    static long version(JsonNode body,String...otherFields){
        var keys=new HashSet<>(Arrays.asList(otherFields));keys.add("expectedVersion");
        if(!body.isObject()||body.size()!=keys.size())throw invalid();
        for(String key:keys)if(!body.has(key)||!body.get(key).isString())throw invalid();
        return versionField(body);
    }
    static long versionField(JsonNode body){
        if(!body.isObject()||!body.has("expectedVersion")||!body.get("expectedVersion").isString())throw invalid();
        String v=body.get("expectedVersion").asString();if(!v.matches("0|[1-9][0-9]{0,18}"))throw invalid();try{return Long.parseLong(v);}catch(NumberFormatException e){throw invalid();}
    }
    static UUID uuid(JsonNode body,String field){try{String s=body.get(field).asString();var id=UUID.fromString(s);if(!id.toString().equalsIgnoreCase(s))throw invalid();return id;}catch(IllegalArgumentException e){throw invalid();}}
    @GetMapping("/orders/{order}/work") public ResponseEntity<List<WorkOperations.TaskView>> order(Authentication auth,@PathVariable UUID order){return response(work.orderTasks(auth,order));}
    @PostMapping("/orders/{order}/work/release") public ResponseEntity<OperationsStore.Result> release(Authentication auth,@PathVariable UUID order,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return response(work.release(auth,key,order,version(body)));}
    @GetMapping("/work/mine") public ResponseEntity<WorkOperations.Page> mine(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return response(work.mine(auth,page,size));}
    @GetMapping("/work/{task}/instructions") public ResponseEntity<WorkOperations.Instructions> instructions(Authentication auth,@PathVariable UUID task){return response(work.instructions(auth,task));}
    @GetMapping("/work/{task}/candidates") public ResponseEntity<List<WorkOperations.Candidate>> candidates(Authentication auth,@PathVariable UUID task){return response(work.candidates(auth,task));}
    @PostMapping("/work/{task}/assign") public ResponseEntity<OperationsStore.Result> assign(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){long v=version(body,"employeeId","accountId");return response(work.assign(auth,key,task,v,uuid(body,"employeeId"),uuid(body,"accountId")));}
    @PostMapping("/work/{task}/unassign") public ResponseEntity<OperationsStore.Result> unassign(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return response(work.unassign(auth,key,task,version(body)));}
    @PostMapping("/work/{task}/claim") public ResponseEntity<OperationsStore.Result> claim(Authentication auth,@PathVariable UUID task,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return response(work.claim(auth,key,task,version(body)));}
}
