package vn.doancnpm.operations.api;
import java.time.Instant;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.operations.SyntheticDeliveryAdmission;
import vn.doancnpm.checkout.domain.CheckoutModel;
import vn.doancnpm.capacity.domain.PlannerModel;
import static vn.doancnpm.operations.api.OrderOperationsController.*;
import static vn.doancnpm.operations.api.WorkOperationsController.*;
@RestController
@ConditionalOnProperty(name="operations.demo-http.enabled",havingValue="true")
public class DeliveryAdmissionController {
    private final SyntheticDeliveryAdmission delivery;
    public DeliveryAdmissionController(SyntheticDeliveryAdmission delivery){this.delivery=delivery;}
    static void fields(JsonNode b,String...fields){if(!b.isObject()||b.size()!=fields.length)throw invalid();for(String key:fields)if(!b.has(key)||!b.get(key).isString())throw invalid();}
    static long integer(JsonNode b,String field){String v=b.get(field).asString();if(!v.matches("0|[1-9][0-9]{0,18}"))throw invalid();try{return Long.parseLong(v);}catch(IllegalArgumentException e){throw invalid();}}
    static CheckoutModel.Request request(JsonNode b){try{return new CheckoutModel.Request(uuid(b,"cartId"),integer(b,"cartVersion"),Instant.parse(b.get("from").asString()),Instant.parse(b.get("until").asString()),new PlannerModel.Window(Instant.parse(b.get("windowFrom").asString()),Instant.parse(b.get("windowUntil").asString())));}catch(IllegalArgumentException|java.time.DateTimeException e){throw invalid();}}
    public record Preview(CheckoutModel.Preview preview,UUID quoteId,boolean simulation) {}
    public record Issued(CheckoutModel.Issued issuance,UUID quoteId,boolean simulation) {}
    @PostMapping("/api/v1/staff/operations/delivery/destinations") public ResponseEntity<SyntheticDeliveryAdmission.Destination> publish(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){fields(b,"ownerId","latitude","longitude","errorMetres");return response(delivery.publishDestination(auth,key,uuid(b,"ownerId"),b.get("latitude").asString(),b.get("longitude").asString(),b.get("errorMetres").asString()));}
    @GetMapping("/api/v1/demo/fulfillment/delivery/destinations/{destination}") public ResponseEntity<SyntheticDeliveryAdmission.DestinationView> own(Authentication auth,@PathVariable UUID destination){return response(delivery.ownDestination(auth,destination));}
    @PostMapping("/api/v1/demo/fulfillment/delivery/quotes") public ResponseEntity<SyntheticDeliveryAdmission.Quote> quote(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){fields(b,"destinationId","cartId","expectedVersion");return response(delivery.quote(auth,key,uuid(b,"destinationId"),uuid(b,"cartId"),versionField(b)));}
    @PostMapping("/api/v1/demo/fulfillment/delivery/preview") public ResponseEntity<Preview> preview(Authentication auth,@RequestBody JsonNode b){fields(b,"cartId","cartVersion","from","until","windowFrom","windowUntil","quoteId");UUID quote=uuid(b,"quoteId");return response(new Preview(delivery.preview(auth,request(b),quote),quote,true));}
    @PostMapping("/api/v1/demo/fulfillment/delivery/orders") public ResponseEntity<Issued> admit(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode b){fields(b,"cartId","cartVersion","from","until","windowFrom","windowUntil","quoteId","planVersion","expectedTotalVnd","consentDigest");UUID quote=uuid(b,"quoteId");return response(new Issued(delivery.admit(auth,key,new CheckoutModel.Admission(request(b),uuid(b,"planVersion"),b.get("expectedTotalVnd").asString(),b.get("consentDigest").asString()),quote),quote,true));}
}
