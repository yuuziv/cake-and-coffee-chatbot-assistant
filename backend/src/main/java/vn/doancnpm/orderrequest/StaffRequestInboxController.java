package vn.doancnpm.orderrequest;

import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/staff/order-requests")
public class StaffRequestInboxController {
    private final StaffRequestInboxService service;
    public StaffRequestInboxController(StaffRequestInboxService service){this.service=service;}
    @GetMapping
    public ResponseEntity<StaffRequestInboxService.Page> list(Authentication auth,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="UNADMITTED") String state, @RequestParam(defaultValue="false") boolean full) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(auth,page,size,state,full));
    }
    @GetMapping("/{id}")
    public ResponseEntity<StaffRequestInboxService.View> detail(Authentication auth,@PathVariable UUID id, @RequestParam(defaultValue="false") boolean full) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.detail(auth,id,full));
    }
    @PostMapping("/{id}/decline")
    public ResponseEntity<StaffRequestInboxService.View> decline(Authentication auth,@PathVariable UUID id,
            @RequestBody byte[] bytes,jakarta.servlet.http.HttpServletRequest request) {
        var body=OrderRequestController.body(bytes,request);
        CustomerJson.keys(body,java.util.Set.of("expectedVersion"),java.util.Set.of("reason"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.decline(auth,id,OrderRequestController.text(body,"expectedVersion"),CustomerJson.optional(body,"reason")));
    }
}
