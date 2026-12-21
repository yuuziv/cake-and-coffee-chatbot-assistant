package vn.doancnpm.mvp;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.payment.vnpay.VnpayCodec;

@RestController
public class VnpaySandboxController {
    private final VnpaySandboxService payments;

    public VnpaySandboxController(VnpaySandboxService payments) {
        this.payments = payments;
    }

    @GetMapping("/api/v1/customer/checkout/vnpay")
    ResponseEntity<?> availability() {
        return reply(Map.of("available",payments.available()));
    }

    @PostMapping("/api/v1/customer/checkout/vnpay/{orderId}")
    ResponseEntity<?> issue(Authentication auth, @PathVariable UUID orderId, HttpServletRequest request) {
        return reply(payments.issue(auth,orderId,request.getRemoteAddr()));
    }

    @GetMapping("/api/v1/backoffice/pos/vnpay")
    ResponseEntity<?> posAvailability(Authentication auth) {
        return reply(Map.of("available",payments.posAvailable(auth)));
    }

    @PostMapping("/api/v1/backoffice/pos/vnpay/{orderId}")
    ResponseEntity<?> issuePos(Authentication auth, @PathVariable UUID orderId, HttpServletRequest request) {
        return reply(payments.issuePos(auth,orderId,request.getRemoteAddr()));
    }

    @PostMapping("/api/v1/customer/checkout/vnpay/{orderId}/qr")
    ResponseEntity<?> customerQr(Authentication auth, @PathVariable UUID orderId, HttpServletRequest request) {
        return reply(payments.issueQr(auth,orderId,request.getRemoteAddr(),false));
    }

    @PostMapping("/api/v1/backoffice/pos/vnpay/{orderId}/qr")
    ResponseEntity<?> posQr(Authentication auth, @PathVariable UUID orderId, HttpServletRequest request) {
        return reply(payments.issueQr(auth,orderId,request.getRemoteAddr(),true));
    }

    @GetMapping("/api/v1/payment/vnpay/ipn")
    ResponseEntity<?> ipn(@RequestParam MultiValueMap<String,String> parameters) {
        String code;
        try {
            code=payments.ipn(parameters);
        } catch (VnpayCodec.InvalidEvidence invalid) {
            code="97";
        }
        return reply(Map.of("RspCode",code,"Message",switch (code) {
            case "00" -> "Confirm Success";
            case "01" -> "Order not found";
            case "02" -> "Order already confirmed";
            case "04" -> "Invalid amount";
            default -> "Invalid signature";
        }));
    }

    @GetMapping("/api/v1/backoffice/vnpay")
    ResponseEntity<?> report(Authentication auth) {
        return reply(Map.of("transactions",payments.ownerEvidence(auth)));
    }

    @PostMapping("/api/v1/backoffice/vnpay/{orderId}/reconcile")
    ResponseEntity<?> reconcile(Authentication auth, @PathVariable UUID orderId, HttpServletRequest request) {
        return reply(payments.reconcile(auth,orderId,request.getLocalAddr()));
    }

    private static ResponseEntity<?> reply(Object payload) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(payload);
    }
}
