package vn.doancnpm.capacity.infrastructure;

import java.util.Optional;
import org.springframework.context.annotation.*;
import vn.doancnpm.capacity.application.PlannerEvidenceSource;
import vn.doancnpm.capacity.domain.PlannerModel.Bundle;

@Configuration
public class UnactivatedPlannerConfiguration {
    @Bean PlannerEvidenceSource unconfiguredPlannerEvidence() {
        return new PlannerEvidenceSource() {
            public Optional<Scopes> scopes(){return Optional.empty();}
            public Optional<Bundle> load(Scopes scopes){return Optional.empty();}
        };
    }
}
