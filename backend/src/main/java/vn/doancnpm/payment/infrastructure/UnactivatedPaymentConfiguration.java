package vn.doancnpm.payment.infrastructure;

import org.springframework.context.annotation.*;

import vn.doancnpm.payment.application.PaymentPolicy;
import vn.doancnpm.payment.domain.PaymentProblem;

@Configuration
public class UnactivatedPaymentConfiguration {
    @Bean
    PaymentPolicy unconfiguredPayment() {
        return new PaymentPolicy() {
            public Settings require() {
                throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);
            }

            public String mac(String domain, String canonical) {
                throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);
            }

            public boolean verify(java.util.UUID key, byte[] bytes, String signature) {
                return false;
            }
        };
    }
}
