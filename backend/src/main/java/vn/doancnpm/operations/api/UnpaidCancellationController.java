package vn.doancnpm.operations.api;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.checkout.application.CheckoutCore;
import static vn.doancnpm.checkout.domain.CheckoutProblem.invalid;

/** Independently default-off own unpaid command; never enrolls C2 or a public production host. */
@RestController
@ConditionalOnProperty(name="checkout.cancellation.demo-http.enabled",havingValue="true")
public class UnpaidCancellationController {
    private static final tools.jackson.databind.json.JsonMapper JSON=tools.jackson.databind.json.JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static class UnsupportedMedia extends RuntimeException {}
    @ExceptionHandler(UnsupportedMedia.class) ResponseEntity<OperationsErrorHandler.Error> unsupported(){
        return ResponseEntity.status(415).cacheControl(CacheControl.noStore()).body(new OperationsErrorHandler.Error("OP_UNSUPPORTED_MEDIA_TYPE"));
    }
    public record Response(UUID orderId,String stateAtCancel,String version,java.time.Instant cancelledAt,UUID effectId,boolean simulation) {}
    private final CheckoutCore checkout;
    public UnpaidCancellationController(CheckoutCore checkout,Environment environment){this.checkout=checkout;new OperationsDemoBoundary(environment);}
    @PostMapping("/api/v1/demo/checkout/orders/{order}/cancel-unpaid")
    public ResponseEntity<Response> cancel(Authentication actor,@PathVariable UUID order,
            @RequestHeader("Idempotency-Key") String key,@RequestBody byte[] raw,HttpServletRequest request){
        MediaType media;
        try{media=MediaType.parseMediaType(request.getContentType());}catch(IllegalArgumentException e){throw new UnsupportedMedia();}
        if(!"application".equalsIgnoreCase(media.getType())||!"json".equalsIgnoreCase(media.getSubtype())
                ||media.getCharset()!=null&&!StandardCharsets.UTF_8.equals(media.getCharset()))throw new UnsupportedMedia();
        JsonNode body;
        try{String decoded=StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(raw)).toString();body=JSON.readTree(decoded);}
        catch(RuntimeException|java.nio.charset.CharacterCodingException e){throw invalid();}
        if(!request.getParameterMap().isEmpty()||body==null||!body.isObject()||body.size()!=1||!body.has("expectedOrderVersion")
                ||!body.get("expectedOrderVersion").isString())throw invalid();
        String value=body.get("expectedOrderVersion").asString();
        if(!value.matches("0|[1-9][0-9]{0,18}"))throw invalid();
        long expected;try{expected=Long.parseLong(value);}catch(NumberFormatException e){throw invalid();}
        var result=checkout.cancelOwn(actor,key,order,expected);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Response(result.orderId(),result.stateAtCancel(),result.version(),result.cancelledAt(),result.effectId(),true));
    }
}
