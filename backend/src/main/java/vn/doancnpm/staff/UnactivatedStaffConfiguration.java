package vn.doancnpm.staff;

import org.springframework.context.annotation.*;
import vn.doancnpm.resources.domain.ResourceProblem;

@Configuration
public class UnactivatedStaffConfiguration {
    @Bean public StaffPolicy unconfiguredStaffPolicy() {
        return () -> { throw new ResourceProblem(ResourceProblem.Code.CONFIGURATION_UNAVAILABLE); };
    }
}
