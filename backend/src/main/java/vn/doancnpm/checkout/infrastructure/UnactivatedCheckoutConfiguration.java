package vn.doancnpm.checkout.infrastructure;

import org.springframework.context.annotation.*;

import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.domain.CheckoutProblem;

@Configuration
public class UnactivatedCheckoutConfiguration {
    @Bean
    CheckoutPolicy unconfiguredCheckout() {
        return new CheckoutPolicy() {
            public Settings require() {
                throw new CheckoutProblem(CheckoutProblem.Code.CONFIGURATION_UNAVAILABLE);
            }

            public String mac(String domain, String canonical) {
                throw new CheckoutProblem(CheckoutProblem.Code.CONFIGURATION_UNAVAILABLE);
            }
        };
    }
}
