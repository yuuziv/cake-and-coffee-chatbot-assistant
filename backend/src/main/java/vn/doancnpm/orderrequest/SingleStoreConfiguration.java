package vn.doancnpm.orderrequest;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Ordinary operator-owned café configuration; confers no inventory or staff authority. */
@Configuration
public class SingleStoreConfiguration {
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="order-request.store-id")
    @ConditionalOnMissingBean(OrderRequestStoreAuthority.class)
    OrderRequestStoreAuthority configuredSingleStore(JdbcTemplate jdbc,
            @Value("${order-request.store-id:}") String configured) {
        return () -> {
            if (!configured.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))
                throw new IllegalStateException("Explicit single store required");
            UUID expected=UUID.fromString(configured);
            var stores=jdbc.query("SELECT store_id FROM order_request_single_store WHERE active FOR SHARE",
                (rs,n)->rs.getObject(1,UUID.class));
            if(stores.size()!=1 || !expected.equals(stores.getFirst()))
                throw new IllegalStateException("Configured store unavailable");
            // Request-only namespace. This is NOT checkout/inventory/resource scope authority.
            return new OrderRequestStoreAuthority.Store(expected,expected);
        };
    }
}
