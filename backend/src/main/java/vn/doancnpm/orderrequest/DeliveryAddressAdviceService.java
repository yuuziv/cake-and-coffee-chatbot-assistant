package vn.doancnpm.orderrequest;

import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.assistant.OllamaAssistant;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.identity.security.LoginRateLimiter;

@Service
class DeliveryAddressAdviceService {
    private static final JsonMapper JSON=JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final Set<String> FIELDS=Set.of("CITY","WARD","DETAIL");
    record Reply(String completeness,List<String> missingFields,String suggestedReply) {}
    private final ManualDeliveryInquiryService inquiries;
    private final OllamaAssistant ollama;
    private final IdentityWriteFence identity;
    private final LoginRateLimiter limiter;
    DeliveryAddressAdviceService(ManualDeliveryInquiryService inquiries,OllamaAssistant ollama,IdentityWriteFence identity,
                                 LoginRateLimiter limiter){
        this.inquiries=inquiries;this.ollama=ollama;this.identity=identity;this.limiter=limiter;
    }
    Reply advise(Authentication auth,UUID id,String version){
        var witness=inquiries.advice(auth,id,version);
        String actor=identity.actor(auth).toString();
        if(!limiter.acquire("delivery-address-advice",actor,actor))
            throw new OrderRequestProblem(429,"DELIVERY_ADVICE_RATE_LIMITED");
        Reply reply;
        try{
            reply=parse(ollama.addressAdvice(JSON.writeValueAsString(witness.geography())));
        }catch(RuntimeException invalid){throw new OrderRequestProblem(503,"DELIVERY_ADVICE_UNAVAILABLE");}
        if(!witness.equals(inquiries.advice(auth,id,version)))throw new OrderRequestProblem(409,"DELIVERY_INQUIRY_STALE");
        return reply;
    }
    static Reply parse(String raw){
        if(raw==null||raw.length()>2048)throw new IllegalArgumentException("Invalid advice");
        var n=JSON.readTree(raw);
        CustomerJson.keys(n,Set.of("completeness","missingFields","suggestedReply"),Set.of());
        String completeness=CustomerJson.text(n,"completeness");
        if(!Set.of("COMPLETE","NEEDS_REVIEW","INCOMPLETE").contains(completeness)||!n.get("missingFields").isArray()
                ||n.get("missingFields").size()>3)throw new IllegalArgumentException("Invalid advice");
        var fields=new LinkedHashSet<String>();
        for(var field:n.get("missingFields"))
            if(!field.isTextual()||!FIELDS.contains(field.asText())||!fields.add(field.asText()))
                throw new IllegalArgumentException("Invalid advice");
        StoreDeliverySettings.text(CustomerJson.text(n,"suggestedReply"),3,240);
        // Use bounded, vetted wording. Model text can contain injected instructions even with a valid schema.
        var labels=fields.stream().map(f->switch(f){
            case "CITY"->"tỉnh/thành phố";case "WARD"->"phường/xã";default->"địa chỉ chi tiết";
        }).toList();
        String reply=labels.isEmpty()?"Bạn kiểm tra lại địa chỉ và bổ sung mốc dễ nhận biết nếu cần nhé.":
                "Bạn bổ sung "+String.join(", ",labels)+" để quán kiểm tra vị trí nhé.";
        return new Reply(completeness,List.copyOf(fields),reply);
    }
}
