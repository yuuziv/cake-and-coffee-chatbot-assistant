package vn.doancnpm.operations.api;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
/** Fail startup on accidental production/public exposure; no provider/operational activation. */
@Configuration
@ConditionalOnProperty(name="operations.demo-http.enabled",havingValue="true")
public class OperationsDemoBoundary {
    public OperationsDemoBoundary(Environment environment){
        Set<String> profiles=Set.of(environment.getActiveProfiles());
        if(!profiles.contains("operations-demo") || !(profiles.contains("local")||profiles.contains("test"))
                || profiles.contains("prod") || profiles.contains("production")
                || !Set.of("127.0.0.1","::1").contains(environment.getProperty("server.address","")))
            throw new IllegalStateException("Operations transport requires explicit isolated loopback demo profiles");
    }
}
