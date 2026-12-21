package vn.doancnpm.operations.api;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.checkout.application.CheckoutCore;
import vn.doancnpm.checkout.domain.CheckoutModel;
import static vn.doancnpm.operations.api.DeliveryAdmissionController.*;
import static vn.doancnpm.operations.api.OrderOperationsController.*;
import static vn.doancnpm.operations.api.WorkOperationsController.uuid;
@RestController
@ConditionalOnProperty(name="operations.demo-http.enabled",havingValue="true")
@RequestMapping("/api/v1/demo/fulfillment/cakes")
public class ScheduledCakeController {
    public record Preview(CheckoutModel.Preview preview,boolean simulation){}
    public record Issued(CheckoutModel.Issued issuance,boolean simulation){}
    final CheckoutCore checkout;
    public ScheduledCakeController(CheckoutCore checkout){this.checkout=checkout;}
    @PostMapping("/preview") public ResponseEntity<Preview> preview(Authentication auth,@RequestBody JsonNode body){fields(body,"cartId","cartVersion","from","until","windowFrom","windowUntil");return response(new Preview(checkout.prepareScheduled(auth,request(body)),true));}
    @PostMapping("/orders") public ResponseEntity<Issued> admit(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){fields(body,"cartId","cartVersion","from","until","windowFrom","windowUntil","planVersion","expectedTotalVnd","consentDigest");return response(new Issued(checkout.admitScheduled(auth,key,new CheckoutModel.Admission(request(body),uuid(body,"planVersion"),body.get("expectedTotalVnd").asString(),body.get("consentDigest").asString())),true));}
}
