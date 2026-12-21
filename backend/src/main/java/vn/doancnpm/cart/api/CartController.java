package vn.doancnpm.cart.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.cart.application.*;
import vn.doancnpm.cart.domain.*;

@RestController @RequestMapping("/api/v1/cart")
public class CartController {
    private final CartSession session;
    private final CartReadService reads;
    private final CartMutationService writes;
    public CartController(CartSession session,CartReadService reads,CartMutationService writes) {this.session=session;this.reads=reads;this.writes=writes;}
    @GetMapping public ResponseEntity<CartViews.View> get(HttpServletRequest request,Authentication auth) {return ok(reads.current(session.owner(request,auth,false)));}
    @PostMapping("/items") public ResponseEntity<CartViews.View> add(@Valid @RequestBody CartRequests.Add body,
            @RequestHeader(value="Idempotency-Key",required=false) String key,HttpServletRequest request,Authentication auth) {
        return ok(writes.mutate(session.owner(request,auth,true),key,"POST",null,CartSelection.of(body.variantId(),CartRequests.choices(body.choices()),CartRequests.texts(body.texts())),body.quantity(),body.expectedVersion(),body.expectedUnitPriceVnd(),body.expectedCartId()));
    }
    @PatchMapping("/items/{id}") public ResponseEntity<CartViews.View> edit(@PathVariable UUID id,@Valid @RequestBody CartRequests.Edit body,
            @RequestHeader(value="Idempotency-Key",required=false) String key,HttpServletRequest request,Authentication auth) {
        return ok(writes.mutate(session.owner(request,auth,true),key,"PATCH",id,CartSelection.configuration(CartRequests.choices(body.choices()),CartRequests.texts(body.texts())),body.quantity(),body.expectedVersion(),body.expectedUnitPriceVnd()));
    }
    @DeleteMapping("/items/{id}") public ResponseEntity<CartViews.View> remove(@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestHeader(value="If-Match",required=false) String match,
            @RequestBody(required=false) byte[] body,HttpServletRequest request,Authentication auth) {
        if(body!=null&&body.length!=0) throw CartProblem.invalid();
        if(match==null||!match.matches("\"(0|[1-9][0-9]{0,18})\"")) throw CartProblem.invalid();
        return ok(writes.mutate(session.owner(request,auth,true),key,"DELETE",id,null,0,match.substring(1,match.length()-1)));
    }
    @PostMapping("/merge") public ResponseEntity<CartViews.View> merge(@Valid @RequestBody CartRequests.Merge body,
            @RequestHeader(value="Idempotency-Key",required=false) String key,HttpServletRequest request,Authentication auth) {
        return ok(writes.mutate(session.owner(request,auth,true),key,"MERGE",null,null,0,body.expectedVersion()));
    }
    private ResponseEntity<CartViews.View> ok(CartViews.View view) {return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);}
}
