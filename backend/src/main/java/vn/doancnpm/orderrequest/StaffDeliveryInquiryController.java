package vn.doancnpm.orderrequest;

import java.util.Set;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/staff/delivery-inquiries")
class StaffDeliveryInquiryController {
    private final ManualDeliveryInquiryService inquiries;
    private final DeliveryAddressAdviceService advice;
    StaffDeliveryInquiryController(ManualDeliveryInquiryService inquiries,DeliveryAddressAdviceService advice){
        this.inquiries=inquiries;this.advice=advice;
    }
    @GetMapping
    ResponseEntity<?> list(Authentication auth,@RequestParam(defaultValue="0") int page,
                           @RequestParam(defaultValue="20") int size,@RequestParam(required=false) String state){
        return ManualDeliveryInquiryController.ok(inquiries.list(auth,true,page,size,state));
    }
    @GetMapping("/{id}")
    ResponseEntity<?> detail(Authentication auth,@PathVariable UUID id){
        return ManualDeliveryInquiryController.ok(inquiries.detail(auth,true,id));
    }
    @PostMapping("/{id}/{action:offer|decline|needs-address}")
    ResponseEntity<?> action(Authentication auth,HttpServletRequest request,@PathVariable UUID id,@PathVariable String action,
                             @RequestBody byte[] body,@RequestHeader(value="Idempotency-Key",required=false) String key){
        var node=OrderRequestController.body(body,request);
        boolean offer="offer".equals(action);
        String field="needs-address".equals(action)?"message":"reason";
        CustomerJson.keys(node,offer?Set.of("expectedVersion","distanceMetres","confirmedRoute"):
                Set.of("expectedVersion"),Set.of(field));
        Integer metres=null;
        if(offer){
            var distance=node.get("distanceMetres");
            if(!distance.isIntegralNumber()||!distance.canConvertToInt()||distance.intValue()<0||
               !node.get("confirmedRoute").isBoolean()||!node.get("confirmedRoute").asBoolean())throw OrderRequestProblem.invalid();
            metres=distance.intValue();
        }
        return ManualDeliveryInquiryController.ok(inquiries.act(auth,null,true,id,action,CustomerJson.text(node,"expectedVersion"),
                key,metres,CustomerJson.optional(node,field),null));
    }
    @PostMapping("/{id}/address-advice")
    ResponseEntity<?> advice(Authentication auth,HttpServletRequest request,@PathVariable UUID id,@RequestBody byte[] body){
        var node=OrderRequestController.body(body,request);
        CustomerJson.keys(node,Set.of("expectedVersion"),Set.of());
        return ManualDeliveryInquiryController.ok(advice.advise(auth,id,CustomerJson.text(node,"expectedVersion")));
    }
}
