package vn.doancnpm.delivery.quote.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Safe owner view. Assessments structurally have neither quoteId nor fee. */
public final class QuoteResult {
    private QuoteResult() {}
    public enum Kind { QUOTE, ASSESSMENT }
    public sealed interface Effect permits Quote, Assessment {
        UUID id(); Kind kind(); boolean resourcesReserved();
    }
    public record Quote(UUID quoteId, UUID policyPublicationId, long policyVersion, UUID destinationId,
                        UUID destinationRevisionId, UUID reviewId, UUID consentId, String modelId,
                        BigDecimal distanceMetres, BigDecimal lowerMetres, BigDecimal upperMetres,
                        long deliveryFeeVnd, Instant quoteCreatedAt, Instant expiresAt) implements Effect {
        public UUID id() { return quoteId; }
        public Kind kind() { return Kind.QUOTE; }
        public boolean resourcesReserved() { return false; }
        @Override public String toString() { return "Quote[protected owner view]"; }
    }
    public enum Outcome { INDETERMINATE, OUT_OF_RANGE }
    public record Assessment(UUID assessmentId, Outcome outcome, Instant assessedAt) implements Effect {
        public UUID id() { return assessmentId; }
        public Kind kind() { return Kind.ASSESSMENT; }
        public boolean resourcesReserved() { return false; }
    }
    public enum Usability { CURRENT_AS_OF, EXPIRED, STALE, REVOKED, UNKNOWN, NOT_A_QUOTE }
    public record Observation(Instant observedAt, Usability usability, Set<Usability> reasons) {
        public Observation { reasons=Set.copyOf(reasons); }
    }
    public record Envelope(Effect effect, Observation observation) {}
}
