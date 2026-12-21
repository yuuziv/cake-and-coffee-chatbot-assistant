package vn.doancnpm.delivery.quote.application;

import java.util.UUID;

/** Server-owned finite Q-E inputs, supplied only by disposable test fixtures. No runtime enable flag. */
public interface QuoteEngineeringPolicy {
    record Parameters(UUID fixedScope, int newEffectsPerMinute, int retainedIntents) {
        public Parameters {
            if(fixedScope==null||newEffectsPerMinute!=10||retainedIntents!=1000) throw new IllegalArgumentException("Unsupported Q-E contract");
        }
    }
    Parameters require();
}
