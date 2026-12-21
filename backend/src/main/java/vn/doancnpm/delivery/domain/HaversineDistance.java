package vn.doancnpm.delivery.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Experimental spherical great-circle model, not an approved operational model.
 * No Spring wiring, fee policy, pin assurance, storage, network or display rounding.
 *
 * The sphere approximates WGS84 geodesics (model error up to 0.6%); it is not an
 * ellipsoidal solver. Numerical validation against the same sphere has a 1mm
 * absolute test budget, separate from that model error and unknown pin accuracy.
 * See be02b-b1a-distance-validation.md for reference data and limitations.
 */
public final class HaversineDistance {
    public static final String MODEL_ID = "EXPERIMENTAL_HAVERSINE_MEAN_SPHERE_6371008_8M_V1";
    /** PROPOSED WGS84 mean-radius approximation, selected only for the B1a prototype. */
    public static final double EARTH_RADIUS_METRES = 6_371_008.8;
    public static final BigDecimal NUMERICAL_TEST_BUDGET_METRES = new BigDecimal("0.001");
    public static final BigDecimal SPHERE_VS_WGS84_RELATIVE_BUDGET = new BigDecimal("0.006");

    /**
     * Unrounded computed metres plus a proposed review envelope against WGS84.
     * Bounds include model/numerical budgets, NOT unknown location/pin error.
     * They are not operational assurance. BigDecimal.valueOf preserves the double's
     * round-trip decimal; it neither rounds to display units nor adds precision.
     */
    public Estimate estimate(GeoPoint from, GeoPoint to) {
        Objects.requireNonNull(from, "Origin is required");
        Objects.requireNonNull(to, "Destination is required");
        double deltaLongitude = StrictMath.IEEEremainder(
            canonicalLongitude(to.longitudeDegrees()) - canonicalLongitude(from.longitudeDegrees()), 360.0);
        double cosineProduct = cosineLatitude(from.latitudeDegrees()) * cosineLatitude(to.latitudeDegrees());
        double haversine = haversine(to.latitudeDegrees() - from.latitudeDegrees(), deltaLongitude, cosineProduct);
        double angle;
        if (haversine <= 0.5) {
            angle = angle(haversine);
        } else {
            // Calculate distance to the antipode directly, avoiding 1-h cancellation
            // near antipodal points. This is the same spherical Haversine identity.
            double antipodal = haversine(-to.latitudeDegrees() - from.latitudeDegrees(),
                180.0 - StrictMath.abs(deltaLongitude), cosineProduct);
            angle = StrictMath.PI - angle(antipodal);
        }
        BigDecimal metres = BigDecimal.valueOf(EARTH_RADIUS_METRES * angle);
        BigDecimal lower = metres.subtract(NUMERICAL_TEST_BUDGET_METRES).max(BigDecimal.ZERO)
            .divide(BigDecimal.ONE.add(SPHERE_VS_WGS84_RELATIVE_BUDGET), 9, RoundingMode.FLOOR);
        BigDecimal upper = metres.add(NUMERICAL_TEST_BUDGET_METRES)
            .divide(BigDecimal.ONE.subtract(SPHERE_VS_WGS84_RELATIVE_BUDGET), 9, RoundingMode.CEILING);
        return new Estimate(metres, lower, upper);
    }

    public record Estimate(BigDecimal metres, BigDecimal lowerBoundMetres, BigDecimal upperBoundMetres) {
        public Estimate {
            Objects.requireNonNull(metres);
            Objects.requireNonNull(lowerBoundMetres);
            Objects.requireNonNull(upperBoundMetres);
            if (lowerBoundMetres.signum() < 0 || lowerBoundMetres.compareTo(metres) > 0
                || upperBoundMetres.compareTo(metres) < 0) {
                throw new IllegalArgumentException("Invalid distance estimate bounds");
            }
        }
    }

    private static double canonicalLongitude(double degrees) {
        // +180 and -180 are the same meridian. Normalize before subtraction so
        // equivalent endpoints cannot differ just through rounding of +/-360.
        return degrees == 180.0 ? -180.0 : degrees;
    }

    private static double cosineLatitude(double degrees) {
        // All longitude values denote the same point at an exact pole.
        return StrictMath.abs(degrees) == 90.0 ? 0.0 : StrictMath.cos(StrictMath.toRadians(degrees));
    }

    private static double haversine(double deltaLatitude, double deltaLongitude, double cosineProduct) {
        double latitude = StrictMath.sin(StrictMath.toRadians(deltaLatitude) / 2.0);
        double longitude = StrictMath.sin(StrictMath.toRadians(deltaLongitude) / 2.0);
        return latitude * latitude + cosineProduct * longitude * longitude;
    }

    private static double angle(double haversine) {
        // Only bound floating-point roundoff of valid trig inputs, never distance
        // or fee thresholds. Invalid coordinates were rejected by GeoPoint.
        double bounded = StrictMath.max(0.0, StrictMath.min(1.0, haversine));
        return 2.0 * StrictMath.atan2(StrictMath.sqrt(bounded), StrictMath.sqrt(1.0 - bounded));
    }
}
