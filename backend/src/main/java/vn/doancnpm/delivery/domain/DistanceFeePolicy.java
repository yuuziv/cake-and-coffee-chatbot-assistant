package vn.doancnpm.delivery.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.OptionalLong;

/** Pure whole-VND arithmetic over unrounded metres, independent of any distance model. */
public record DistanceFeePolicy(BigDecimal freeRadiusMetres, BigDecimal maximumRadiusMetres,
                                BigDecimal stepMetres, long feePerStartedStepVnd) {
    public DistanceFeePolicy {
        Objects.requireNonNull(freeRadiusMetres, "Free radius is required");
        Objects.requireNonNull(maximumRadiusMetres, "Maximum radius is required");
        Objects.requireNonNull(stepMetres, "Distance step is required");
        if (freeRadiusMetres.signum() < 0 || maximumRadiusMetres.compareTo(freeRadiusMetres) < 0
            || stepMetres.signum() <= 0 || feePerStartedStepVnd < 0) {
            throw new IllegalArgumentException("Invalid distance fee parameters");
        }
    }

    /** Existing DEC-05 fee policy; this factory neither activates nor publishes it. */
    public static DistanceFeePolicy approvedDec05() {
        return new DistanceFeePolicy(new BigDecimal("2000"), new BigDecimal("5000"),
            new BigDecimal("1000"), 5000L);
    }

    /**
     * Empty means outside the fee policy radius, not a zero fee. Present means
     * radius/fee calculation only, not an eligible delivery quote or availability.
     * Invalid input and arithmetic overflow throw; never default them to free.
     */
    public OptionalLong feeVnd(BigDecimal unroundedDistanceMetres) {
        Objects.requireNonNull(unroundedDistanceMetres, "Distance is required");
        if (unroundedDistanceMetres.signum() < 0) {
            throw new IllegalArgumentException("Distance must be nonnegative");
        }
        if (unroundedDistanceMetres.compareTo(maximumRadiusMetres) > 0) {
            return OptionalLong.empty();
        }
        if (unroundedDistanceMetres.compareTo(freeRadiusMetres) <= 0) {
            return OptionalLong.of(0L);
        }
        long startedSteps = unroundedDistanceMetres.subtract(freeRadiusMetres)
            .divide(stepMetres, 0, RoundingMode.CEILING).longValueExact();
        return OptionalLong.of(Math.multiplyExact(startedSteps, feePerStartedStepVnd));
    }

    /**
     * Pure interval assessment for a caller-supplied uncertainty envelope. No
     * dependency on Haversine or assumptions about pin accuracy. A band crossing
     * any fee/radius boundary is indeterminate, never silently free/within-range.
     */
    public Assessment assessInterval(BigDecimal lowerMetres, BigDecimal upperMetres) {
        Objects.requireNonNull(lowerMetres, "Lower distance bound is required");
        Objects.requireNonNull(upperMetres, "Upper distance bound is required");
        if (lowerMetres.signum() < 0 || lowerMetres.compareTo(upperMetres) > 0) {
            throw new IllegalArgumentException("Invalid distance interval");
        }
        OptionalLong lowerFee = feeVnd(lowerMetres);
        OptionalLong upperFee = feeVnd(upperMetres);
        if (lowerFee.isEmpty()) {
            return new Assessment(Outcome.OUT_OF_RANGE, OptionalLong.empty());
        }
        if (lowerFee.equals(upperFee)) {
            return new Assessment(Outcome.DETERMINED_FEE, lowerFee);
        }
        return new Assessment(Outcome.INDETERMINATE, OptionalLong.empty());
    }

    public enum Outcome { DETERMINED_FEE, OUT_OF_RANGE, INDETERMINATE }

    /** A calculated fee never asserts shipping eligibility, pin trust or availability. */
    public record Assessment(Outcome outcome, OptionalLong feeVnd) {
        public Assessment {
            Objects.requireNonNull(outcome);
            Objects.requireNonNull(feeVnd);
            if ((outcome == Outcome.DETERMINED_FEE) != feeVnd.isPresent()
                || (feeVnd.isPresent() && feeVnd.getAsLong() < 0)) {
                throw new IllegalArgumentException("Invalid fee assessment");
            }
        }
    }
}
