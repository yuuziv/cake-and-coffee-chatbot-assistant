package vn.doancnpm.resources.infrastructure;

import org.springframework.context.annotation.*;
import vn.doancnpm.resources.application.ResourcePolicy;
import vn.doancnpm.resources.domain.ResourceProblem;

@Configuration
public class UnactivatedResourceConfiguration {
    @Bean ResourcePolicy unconfiguredResourcePolicy(){return new ResourcePolicy(){
        public Settings require(){throw new ResourceProblem(ResourceProblem.Code.CONFIGURATION_UNAVAILABLE);}
        public String mac(String domain,String value){throw new ResourceProblem(ResourceProblem.Code.CONFIGURATION_UNAVAILABLE);}
    };}
}
