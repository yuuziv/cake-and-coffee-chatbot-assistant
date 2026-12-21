package vn.doancnpm.orderrequest;

import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/backoffice/store-settings")
class StoreDeliverySettingsController {
    private final StoreDeliverySettings settings;
    StoreDeliverySettingsController(StoreDeliverySettings settings){this.settings=settings;}

    @GetMapping
    ResponseEntity<?> get(Authentication auth){return ok(settings.get(auth));}

    @PutMapping
    ResponseEntity<?> put(Authentication auth,HttpServletRequest request,@RequestBody byte[] body,
                          @RequestHeader(value="Idempotency-Key",required=false) String key){
        var node=OrderRequestController.body(body,request);
        CustomerJson.keys(node,Set.of("expectedVersion","address","deliveryEnabled","feeMode","codEnabled","vnpayDeliveryEnabled"),
                Set.of("reason","fee"));
        return ok(settings.save(auth,key,new StoreDeliverySettings.Change(CustomerJson.text(node,"expectedVersion"),address(node.get("address")),
                bool(node,"deliveryEnabled"),
                CustomerJson.text(node,"feeMode"),bool(node,"codEnabled"),bool(node,"vnpayDeliveryEnabled"),CustomerJson.optional(node,"reason"),fee(node.get("fee")))));
    }

    private static StoreDeliveryPolicy.Fee fee(JsonNode node){
        if(node==null)return null;
        CustomerJson.keys(node,Set.of("freeMetres","maxMetres","stepMetres","feePerStepVnd"),Set.of());
        return new StoreDeliveryPolicy.Fee(integer(node,"freeMetres"),integer(node,"maxMetres"),
                integer(node,"stepMetres"),integer(node,"feePerStepVnd"));
    }
    private static int integer(JsonNode node,String key){
        var value=node.get(key);
        if(!value.isIntegralNumber()||!value.canConvertToInt())throw OrderRequestProblem.invalid();
        return value.intValue();
    }
    private static boolean bool(JsonNode n,String field){
        if(!n.get(field).isBoolean())throw OrderRequestProblem.invalid();
        return n.get(field).asBoolean();
    }
    private static StoreDeliverySettings.Address address(JsonNode n){
        if(n==null||!n.isObject())throw OrderRequestProblem.invalid();
        CustomerJson.keys(n,Set.of("provinceOrCity","wardOrCommune","detailAddress"),Set.of("districtOrArea","handoffNote"));
        return new StoreDeliverySettings.Address(CustomerJson.text(n,"provinceOrCity"),CustomerJson.text(n,"wardOrCommune"),
                CustomerJson.optional(n,"districtOrArea"),CustomerJson.text(n,"detailAddress"),CustomerJson.optional(n,"handoffNote"));
    }
    private static ResponseEntity<?> ok(Object value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
}
