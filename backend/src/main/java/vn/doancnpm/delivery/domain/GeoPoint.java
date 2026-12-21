package vn.doancnpm.delivery.domain;

/** Geographic degrees, latitude first. Validation is not proof of pin integrity. */
public record GeoPoint(double latitudeDegrees, double longitudeDegrees) {
    public GeoPoint {
        if (!Double.isFinite(latitudeDegrees) || latitudeDegrees < -90 || latitudeDegrees > 90) {
            throw new IllegalArgumentException("Latitude must be finite and within [-90,90]");
        }
        if (!Double.isFinite(longitudeDegrees) || longitudeDegrees < -180 || longitudeDegrees > 180) {
            throw new IllegalArgumentException("Longitude must be finite and within [-180,180]");
        }
    }

    @Override
    public String toString() {
        return "GeoPoint[coordinates=redacted]";
    }
}
