package vn.doancnpm.orderrequest;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/customer/addresses")
public class CustomerAddressController {
 private final CustomerAddressService s;public CustomerAddressController(CustomerAddressService s){this.s=s;}
 private <T> ResponseEntity<T> ok(T v){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);}
 private CustomerAddressService.Input input(byte[] bytes,HttpServletRequest request,boolean update){var n=OrderRequestController.body(bytes,request);var required=new HashSet<>(Set.of("recipientName","recipientPhone","provinceOrCity","wardOrCommune","detailAddress","isDefault"));if(update)required.add("expectedVersion");CustomerJson.keys(n,required,Set.of("districtOrArea","note"));if(!n.get("isDefault").isBoolean())throw OrderRequestProblem.invalid();return new CustomerAddressService.Input(CustomerJson.text(n,"recipientName"),CustomerJson.text(n,"recipientPhone"),CustomerJson.text(n,"provinceOrCity"),CustomerJson.text(n,"wardOrCommune"),CustomerJson.optional(n,"districtOrArea"),CustomerJson.text(n,"detailAddress"),CustomerJson.optional(n,"note"),n.get("isDefault").asBoolean(),update?CustomerJson.text(n,"expectedVersion"):null);}
 private String version(byte[] bytes,HttpServletRequest request){var n=OrderRequestController.body(bytes,request);CustomerJson.keys(n,Set.of("expectedVersion"),Set.of());return CustomerJson.text(n,"expectedVersion");}
 @GetMapping public ResponseEntity<?> list(Authentication a){return ok(s.list(a));}
 @PostMapping public ResponseEntity<?> create(Authentication a,HttpServletRequest r,@RequestBody byte[] b){return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(s.save(a,null,input(b,r,false)));}
 @PutMapping("/{id}") public ResponseEntity<?> update(Authentication a,@PathVariable UUID id,HttpServletRequest r,@RequestBody byte[] b){return ok(s.save(a,id,input(b,r,true)));}
 @DeleteMapping("/{id}") public ResponseEntity<?> remove(Authentication a,@PathVariable UUID id,HttpServletRequest r,@RequestBody byte[] b){return ok(s.change(a,id,version(b,r),true));}
 @PutMapping("/{id}/default") public ResponseEntity<?> primary(Authentication a,@PathVariable UUID id,HttpServletRequest r,@RequestBody byte[] b){return ok(s.change(a,id,version(b,r),false));}
}
