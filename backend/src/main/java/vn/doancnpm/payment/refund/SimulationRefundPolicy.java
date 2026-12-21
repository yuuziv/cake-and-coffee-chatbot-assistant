package vn.doancnpm.payment.refund;

import java.util.UUID;

/** Approved temporary DEMO_REFUND_1 only; no bank/provider/transfer configuration exists here. */
public interface SimulationRefundPolicy {
    record Settings(UUID paymentScope, UUID resourceScope, UUID serviceId) {
        public Settings { if(paymentScope==null || resourceScope==null || serviceId==null) throw new IllegalArgumentException("Missing isolated simulation authority"); }
    }
    Settings require();
    String mac(String domain,String value);
}
