package vn.doancnpm.inventory.infrastructure;

import org.springframework.context.annotation.*;
import vn.doancnpm.inventory.application.InventoryPolicy;
import vn.doancnpm.inventory.domain.InventoryProblem;

@Configuration
public class UnactivatedInventoryConfiguration {
    @Bean InventoryPolicy unconfiguredInventoryPolicy() {
        return new InventoryPolicy() {
            public Settings require() {throw new InventoryProblem(InventoryProblem.Code.CONFIGURATION_UNAVAILABLE);}
            public String mac(String domain,String canonical) {throw new InventoryProblem(InventoryProblem.Code.CONFIGURATION_UNAVAILABLE);}
        };
    }
}
