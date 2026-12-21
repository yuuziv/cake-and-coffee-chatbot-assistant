package vn.doancnpm.inventory.source;

import java.time.Instant;
import java.util.UUID;
import java.util.Set;
import org.springframework.stereotype.Component;
import vn.doancnpm.inventory.domain.InventoryProblem;

/** No enrollment issuer or delivery evidence provider is activated by schema installation. */
@Component
public final class UnconfiguredSourceIssuerTrust implements SourceIssuerTrust {
    private static InventoryProblem unavailable(){return new InventoryProblem(InventoryProblem.Code.CONFIGURATION_UNAVAILABLE);}
    public Member requireEnrollment(UUID scope,UUID subject,long epoch,String capability,UUID enrollment,Set<UUID> fencedSubjects,Instant at){throw unavailable();}
    public void requireDelivery(DeliveryClaim claim,Member recorder,Member verifier,Instant at){throw unavailable();}
}
