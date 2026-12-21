package vn.doancnpm.orderrequest;
import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.cart.application.CartSession;
@RestController @RequestMapping("/api/v1/customer/checkout")
public class CustomerCheckoutController {
 private final CustomerCheckoutService service;private final CartSession sessions;
 public CustomerCheckoutController(CustomerCheckoutService service,CartSession sessions){this.service=service;this.sessions=sessions;}
 @PostMapping("/quote") public ResponseEntity<?> quote(Authentication auth,HttpServletRequest r,@RequestBody byte[] bytes){var n=OrderRequestController.body(bytes,r);CustomerJson.keys(n,Set.of("cartId","expectedCartVersion","fulfillment"),Set.of("addressId","paymentMethod"));var in=new CustomerCheckoutService.Input(CustomerJson.uuid(n,"cartId"),CustomerJson.text(n,"expectedCartVersion"),CustomerJson.text(n,"fulfillment"),!n.has("addressId")||n.get("addressId").isNull()?null:CustomerJson.uuid(n,"addressId"),n.has("paymentMethod")?CustomerJson.text(n,"paymentMethod"):null);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.quote(auth,sessions.owner(r,auth,false),in));}
}
