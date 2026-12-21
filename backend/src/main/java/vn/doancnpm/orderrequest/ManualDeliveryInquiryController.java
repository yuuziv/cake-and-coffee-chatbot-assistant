package vn.doancnpm.orderrequest;

import java.util.Set;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.cart.application.CartSession;

@RestController
@RequestMapping("/api/v1/customer/delivery-inquiries")
class ManualDeliveryInquiryController {
    private final ManualDeliveryInquiryService inquiries;
    private final CartSession sessions;
    ManualDeliveryInquiryController(ManualDeliveryInquiryService inquiries,CartSession sessions){
        this.inquiries=inquiries;this.sessions=sessions;
    }
    @GetMapping("/readiness")
    ResponseEntity<?> readiness(Authentication auth){return ok(inquiries.readiness(auth));}
    @GetMapping
    ResponseEntity<?> list(Authentication auth,@RequestParam(defaultValue="0") int page,
                           @RequestParam(defaultValue="20") int size,@RequestParam(required=false) String state){
        return ok(inquiries.list(auth,false,page,size,state));
    }
    @GetMapping("/{id}")
    ResponseEntity<?> detail(Authentication auth,@PathVariable UUID id){return ok(inquiries.detail(auth,false,id));}
    @PostMapping
    ResponseEntity<?> create(Authentication auth,HttpServletRequest request,@RequestBody byte[] body,
                             @RequestHeader(value="Idempotency-Key",required=false) String key){
        var node=OrderRequestController.body(body,request);
        CustomerJson.keys(node,Set.of("cartId","expectedCartVersion","addressId","paymentMethod"),Set.of());
        var input=new ManualDeliveryInquiryService.Create(CustomerJson.uuid(node,"cartId"),
                CustomerJson.text(node,"expectedCartVersion"),CustomerJson.uuid(node,"addressId"),CustomerJson.text(node,"paymentMethod"));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(
                inquiries.create(auth,sessions.owner(request,auth,false),key,input));
    }
    @PostMapping("/{id}/{action:confirm|cancel}")
    ResponseEntity<?> action(Authentication auth,HttpServletRequest request,@PathVariable UUID id,@PathVariable String action,
                             @RequestBody byte[] body,@RequestHeader(value="Idempotency-Key",required=false) String key){
        var node=OrderRequestController.body(body,request);
        boolean confirm="confirm".equals(action);
        CustomerJson.keys(node,confirm?Set.of("expectedVersion","offerId"):Set.of("expectedVersion"),Set.of());
        return ok(inquiries.act(auth,confirm?sessions.owner(request,auth,false):null,false,id,action,
                CustomerJson.text(node,"expectedVersion"),key,null,null,confirm?CustomerJson.uuid(node,"offerId"):null));
    }
    @PostMapping("/{id}/replace-address")
    ResponseEntity<?> replaceAddress(Authentication auth,HttpServletRequest request,@PathVariable UUID id,
                                     @RequestBody byte[] body,@RequestHeader(value="Idempotency-Key",required=false) String key){
        var node=OrderRequestController.body(body,request);
        CustomerJson.keys(node,Set.of("expectedVersion","addressId"),Set.of());
        return ok(inquiries.replaceAddress(auth,sessions.owner(request,auth,false),id,CustomerJson.text(node,"expectedVersion"),
                CustomerJson.uuid(node,"addressId"),key));
    }
    static ResponseEntity<?> ok(Object body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
}
