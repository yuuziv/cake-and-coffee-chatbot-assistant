package vn.doancnpm.payment.refund;

import org.springframework.context.annotation.*;
import vn.doancnpm.payment.domain.PaymentProblem;

@Configuration
public class UnactivatedSimulationRefundConfiguration {
    @Bean public SimulationRefundPolicy unconfiguredSimulationRefundPolicy() {
        return new SimulationRefundPolicy() {
            public Settings require() { throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE); }
            public String mac(String domain,String value) { throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE); }
        };
    }
}
