package vn.doancnpm.delivery.authority.application;

import java.time.Duration;

/** No production retention/verification defaults. Policy ownership/version must be supplied explicitly. */
public interface AuthorityPolicies {
    record Policy(String reference, Duration maximumEvidenceValidity, boolean redactionAllowed, boolean legalHold) {
        public Policy {
            if (reference==null || !reference.matches("[A-Za-z0-9_.:-]{1,120}") || maximumEvidenceValidity==null
                || maximumEvidenceValidity.isNegative() || maximumEvidenceValidity.isZero())
                throw new IllegalArgumentException("Invalid authority policy");
        }
    }
    Policy require(String reference);
}
