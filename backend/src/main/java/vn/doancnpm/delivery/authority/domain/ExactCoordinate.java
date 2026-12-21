package vn.doancnpm.delivery.authority.domain;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Strict decimal degrees; representation validation is never physical pin verification. */
public record ExactCoordinate(BigDecimal latitude, BigDecimal longitude) {
    private static final Pattern TOKEN = Pattern.compile("-?(?:0|[1-9][0-9]{0,2})(?:\\.[0-9]{1,8})?");
    public ExactCoordinate {
        valid(latitude, 90); valid(longitude, 180);
    }
    public static ExactCoordinate parse(String latitude, String longitude) {
        return new ExactCoordinate(decimal(latitude), decimal(longitude));
    }
    private static BigDecimal decimal(String text) {
        if (text == null || !TOKEN.matcher(text).matches()) throw AuthorityProblem.invalid();
        return new BigDecimal(text).stripTrailingZeros();
    }
    private static void valid(BigDecimal value, int max) {
        if (value == null || value.scale() > 8 || value.abs().compareTo(BigDecimal.valueOf(max)) > 0)
            throw AuthorityProblem.invalid();
    }
    public String latitudeToken() { return latitude.stripTrailingZeros().toPlainString(); }
    public String longitudeToken() { return longitude.stripTrailingZeros().toPlainString(); }
    @Override public String toString() { return "ExactCoordinate[redacted]"; }
}
