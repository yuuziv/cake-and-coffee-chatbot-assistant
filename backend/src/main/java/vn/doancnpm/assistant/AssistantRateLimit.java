package vn.doancnpm.assistant;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Component;

/** Fixed-minute per actor and source bounds; bounded memory, no message storage. */
@Component
public class AssistantRateLimit {
    private record Bucket(long minute, int count) {}
    private final Map<String, Bucket> buckets = new HashMap<>();
    private final Clock clock;
    public AssistantRateLimit() { this(Clock.systemUTC()); }
    AssistantRateLimit(Clock clock) { this.clock = clock; }
    synchronized boolean acquire(String actor, String source) {
        long minute = Math.floorDiv(clock.instant().getEpochSecond(), 60);
        buckets.values().removeIf(b -> b.minute() != minute);
        int required = (buckets.containsKey(actor) ? 0 : 1) + (buckets.containsKey(source) ? 0 : 1);
        if (buckets.size() + required > 2048 || count(actor) >= 5 || count(source) >= 12) return false;
        buckets.put(actor, new Bucket(minute, count(actor) + 1));
        buckets.put(source, new Bucket(minute, count(source) + 1));
        return true;
    }
    public boolean acquireContent(String actor, String source) {
        return acquire("content:actor:"+actor,"content:source:"+source);
    }
    public boolean acquireInternal(String actor,String source) {
        return acquire("internal:actor:"+actor,"internal:source:"+source);
    }
    private int count(String key) { var b = buckets.get(key); return b == null ? 0 : b.count(); }
}
