package vn.doancnpm.inventory.application;

import java.time.Instant;
import java.util.*;

public final class InventoryViews {
    private InventoryViews() {}
    public record Effect(String contractVersion,UUID effectId,String kind,UUID resourceId,String resultVersion,Instant completedAt) {}
    public record Observation(Instant observedAt,String usability) {}
    public record Envelope(Effect effect,Observation observation) {}
    public record Lot(UUID lotId,UUID unitId,String onHand,String held,String committed,String available,String status,String qcVersion,Instant expiresAt) {}
    public record Availability(String contractVersion,Instant asOf,List<Lot> lots,List<Object> resources,boolean resourcesReserved) {
        public Availability {lots=List.copyOf(lots);resources=List.copyOf(resources);}
    }
}
