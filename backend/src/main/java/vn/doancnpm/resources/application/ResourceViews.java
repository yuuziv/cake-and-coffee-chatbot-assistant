package vn.doancnpm.resources.application;

import java.time.Instant;
import java.util.*;

public final class ResourceViews {
    private ResourceViews(){}
    public record Effect(String contractVersion,UUID effectId,String kind,UUID resourceId,String resultVersion,Instant completedAt){}
    public record Observation(Instant observedAt,String usability,String currentVersion){}
    public record Envelope(Effect effect,Observation observation){}
    public record Segment(Instant start,Instant end,String units){}
    public record Qualification(UUID skillRef,String level,Instant validFrom,Instant validUntil){}
    public record Resource(UUID resourceId,String resourceVersion,List<UUID> calendarVersionIds,UUID qualificationVersionId,String status,
                           List<Segment> segments,List<Qualification> qualifications){
        public Resource{calendarVersionIds=List.copyOf(calendarVersionIds);segments=List.copyOf(segments);qualifications=List.copyOf(qualifications);}
    }
    public record Availability(String contractVersion,Instant asOf,List<Resource> resources,boolean resourcesReserved,String unitsMeaning){
        public Availability{resources=List.copyOf(resources);}
    }
}
