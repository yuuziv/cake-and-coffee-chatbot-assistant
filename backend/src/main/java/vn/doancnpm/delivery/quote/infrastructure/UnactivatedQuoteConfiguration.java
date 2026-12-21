package vn.doancnpm.delivery.quote.infrastructure;

import org.springframework.context.annotation.*;
import vn.doancnpm.delivery.quote.application.QuoteEngineeringPolicy;
import vn.doancnpm.delivery.quote.domain.QuoteProblem;

@Configuration
public class UnactivatedQuoteConfiguration {
    @Bean QuoteEngineeringPolicy unavailableQuotePolicy() { return ()->{ throw QuoteProblem.unavailable(); }; }
}
