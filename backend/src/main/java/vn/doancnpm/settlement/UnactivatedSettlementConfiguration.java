package vn.doancnpm.settlement;

import org.springframework.context.annotation.*;

import vn.doancnpm.payment.domain.PaymentProblem;

@Configuration
public class UnactivatedSettlementConfiguration {
    @Bean
    SettlementPolicy unconfiguredSettlement() {
        return new SettlementPolicy() {
            public Settings require() {
                throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);
            }

            public String mac(String domain, String value) {
                throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);
            }
        };
    }
}
