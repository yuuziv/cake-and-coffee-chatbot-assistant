package vn.doancnpm.identity.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.*;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.infrastructure.mail.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@Configuration
@EnableConfigurationProperties(GmailSmtpSettings.class)
public class UnconfiguredIdentityMailGateway {
    @Bean @ConditionalOnMissingBean(IdentityMailGateway.class)
    IdentityMailGateway identityMailGateway(GmailSmtpSettings settings, java.time.Clock clock,
                                            org.springframework.core.env.Environment environment) {
        boolean isolated = java.util.Arrays.stream(environment.getActiveProfiles())
            .anyMatch(profile -> profile.equals("test") || profile.equals("c2e1-disposable"))
            || "ISOLATED_SYNTHETIC_ONLY".equals(environment.getProperty("c2e1.boundary"));
        if (settings.enabled() && !isolated) return new GmailSmtpGateway(settings, clock);
        return new IdentityMailGateway() {
            @Override public boolean available() { return false; }
            @Override public void send(String recipient, vn.doancnpm.identity.domain.TokenPurpose purpose, String token) {
                throw new IdentityProblem(IdentityProblem.Code.DELIVERY_UNAVAILABLE);
            }
        };
    }
}
