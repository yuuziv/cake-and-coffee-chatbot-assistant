package vn.doancnpm.orderrequest;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/mvp/recipe-versions/{recipe}/option-boms/{option}")
public class OptionBomController {
 private final OptionBomService service;public OptionBomController(OptionBomService service){this.service=service;}
 @GetMapping public ResponseEntity<?> read(Authentication a,@PathVariable UUID recipe,@PathVariable UUID option){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.read(a,recipe,option));}
 @PutMapping public ResponseEntity<?> configure(Authentication a,@PathVariable UUID recipe,@PathVariable UUID option,HttpServletRequest r,@RequestBody byte[] bytes){var n=OrderRequestController.body(bytes,r);CustomerJson.keys(n,Set.of("expectedVersion","active","lines"),Set.of("reason"));if(!n.get("active").isBoolean()||!n.get("lines").isArray()||n.get("lines").size()>50)throw OrderRequestProblem.invalid();var lines=new ArrayList<OptionBomService.Line>();for(var l:n.get("lines")){CustomerJson.keys(l,Set.of("ingredientId","unitId","quantity"),Set.of());lines.add(new OptionBomService.Line(CustomerJson.uuid(l,"ingredientId"),CustomerJson.uuid(l,"unitId"),CustomerJson.text(l,"quantity")));}var input=new OptionBomService.Input(CustomerJson.text(n,"expectedVersion"),n.get("active").asBoolean(),lines,CustomerJson.optional(n,"reason"));return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.configure(a,recipe,option,input));}
}
