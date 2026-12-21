package vn.doancnpm.checkout.infrastructure;
import static vn.doancnpm.checkout.domain.CheckoutProblem.Code.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.domain.*;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.identity.security.IdentityPrincipal;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
/** Closed, synthetic delivery extension. Null quote preserves the original pickup protocol exactly. */
public final class DemoDeliveryAdmission {
    private DemoDeliveryAdmission() {}
    private static final JsonMapper JSON=JsonMapper.builder().build();
    public static Map<String,Object> quote(CheckoutStore store,Authentication auth,CheckoutModel.Request request,CheckoutPolicy.Settings s,UUID quote,boolean lock){
        try{new SchemaCompatibility().requireDeliveryAdmission(store.jdbc());}catch(IllegalStateException e){throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);}
        UUID actor=((IdentityPrincipal)auth.getPrincipal()).id();
        var rows=store.jdbc().queryForList("SELECT q.* FROM delivery_demo_quotes q JOIN delivery_demo_scopes scope ON scope.scope_id=q.scope_id JOIN users u ON u.id=q.owner_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND u.security_epoch=q.issued_epoch WHERE q.id=? AND q.scope_id=? AND q.owner_id=? AND q.cart_id=? AND q.cart_version=? AND q.created_at<=clock_timestamp() AND q.expires_at>clock_timestamp() AND scope.revoked_at IS NULL AND scope.created_at<=clock_timestamp() AND scope.valid_until>clock_timestamp()"+(lock?" FOR SHARE OF scope":""),quote,s.scope(),actor,request.cartId(),request.cartVersion());
        if(rows.size()!=1)throw new CheckoutProblem(CONSENT_REQUIRED);return rows.getFirst();
    }
    public static CheckoutSnapshot.Frame capture(CheckoutStore store,CheckoutPolicy policy,Authentication auth,CheckoutModel.Request request,CheckoutPolicy.Settings s,UUID quote,boolean lock,CheckoutSnapshot.Frame base){
        if(quote==null)return base;var q=quote(store,auth,request,s,quote,lock);long total;
        try{total=Math.addExact(base.total(),((Number)q.get("fee_vnd")).longValue());}catch(ArithmeticException e){throw CheckoutProblem.invalid();}
        String consent=policy.mac("c1:delivery-consent:v1",store.json(List.of(base.consent(),quote,q.get("snapshot").toString(),Long.toString(total))));
        return new CheckoutSnapshot.Frame(base.at(),base.bundle(),base.input(),base.lines(),total,base.changed(),consent,base.parents(),base.witnesses());
    }
    public static JsonNode snapshot(Map<String,Object> quote){return JSON.readTree(quote.get("snapshot").toString());}
}
