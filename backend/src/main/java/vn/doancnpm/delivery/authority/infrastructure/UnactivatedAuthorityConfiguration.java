package vn.doancnpm.delivery.authority.infrastructure;

import org.springframework.context.annotation.*;
import vn.doancnpm.delivery.authority.application.*;
import vn.doancnpm.delivery.authority.domain.AuthorityProblem;

/** Intentionally no property/profile switch, production keys/policy or bootstrap procedure. */
@Configuration
public class UnactivatedAuthorityConfiguration {
    @Bean AuthorityProtection unconfiguredAuthorityProtection() {
        return new AuthorityProtection() {
            private AuthorityProblem unavailable() {return new AuthorityProblem(AuthorityProblem.Code.CONFIGURATION_UNAVAILABLE);}
            public byte[] seal(String context,String plaintext) {throw unavailable();}
            public String open(String context,byte[] ciphertext) {throw unavailable();}
            public String mac(String domain,String canonical) {throw unavailable();}
        };
    }
    @Bean AuthorityPolicies unconfiguredAuthorityPolicies() {
        return reference -> {throw new AuthorityProblem(AuthorityProblem.Code.CONFIGURATION_UNAVAILABLE);};
    }
}
