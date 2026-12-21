package vn.doancnpm.delivery.authority.domain;

import java.math.BigDecimal;
import net.sf.geographiclib.Geodesic;
import net.sf.geographiclib.GeodesicMask;

/** Pure WGS84 ellipsoid calculator; no pin trust, fee, bean wiring or eligibility. */
public final class KarneyDistance {
    public static final String MODEL_ID = "KARNEY_WGS84_GEOGRAPHICLIB_JAVA_2_1";
    public BigDecimal metres(ExactCoordinate from, ExactCoordinate to) {
        if(from==null||to==null) throw AuthorityProblem.invalid();
        double result = Geodesic.WGS84.Inverse(from.latitude().doubleValue(), from.longitude().doubleValue(),
            to.latitude().doubleValue(), to.longitude().doubleValue(), GeodesicMask.DISTANCE).s12;
        if (!Double.isFinite(result) || result < 0) throw AuthorityProblem.invalid();
        return BigDecimal.valueOf(result); // round-trip decimal, never display rounding
    }
    /**
     * Exact decimal-to-binary displacement only (not source quantization/pin error).
     * 112000m/degree exceeds WGS84 maximum meridional/parallel metres per degree.
     * Manhattan displacement is conservative even at poles/antimeridian.
     */
    public BigDecimal conversionBound(ExactCoordinate point) {
        if(point==null) throw AuthorityProblem.invalid();
        return point.latitude().subtract(new BigDecimal(point.latitude().doubleValue())).abs()
            .add(point.longitude().subtract(new BigDecimal(point.longitude().doubleValue())).abs())
            .multiply(new BigDecimal("112000"));
    }
}
