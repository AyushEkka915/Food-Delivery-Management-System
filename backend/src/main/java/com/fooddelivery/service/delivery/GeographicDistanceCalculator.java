package com.fooddelivery.service.delivery;

import org.springframework.stereotype.Component;

/** Pure geographic calculations using decimal-degree coordinates and kilometres. */
@Component
public final class GeographicDistanceCalculator {
    /** IUGG mean Earth radius, expressed in kilometres. */
    public static final double MEAN_EARTH_RADIUS_KM = 6371.0088;
    private static final double MIN_RADIUS_KM = 1.0;
    private static final double MAX_RADIUS_KM = 15.0;

    /**
     * Calculates the great-circle distance with the Haversine formula.
     * Longitude differences across the international date line are handled by the periodic sine term.
     *
     * @return distance in kilometres, always non-negative
     * @throws IllegalArgumentException if any coordinate is non-finite or outside geographic bounds
     */
    public double distanceKm(double latitude1, double longitude1, double latitude2, double longitude2) {
        validateCoordinates(latitude1, longitude1, "first point");
        validateCoordinates(latitude2, longitude2, "second point");

        double lat1 = Math.toRadians(latitude1);
        double lat2 = Math.toRadians(latitude2);
        double deltaLatitude = lat2 - lat1;
        double deltaLongitude = Math.toRadians(longitude2 - longitude1);

        double sinHalfLatitude = Math.sin(deltaLatitude / 2.0);
        double sinHalfLongitude = Math.sin(deltaLongitude / 2.0);
        double haversine = sinHalfLatitude * sinHalfLatitude
                + Math.cos(lat1) * Math.cos(lat2) * sinHalfLongitude * sinHalfLongitude;

        // Roundoff near antipodal points can move the theoretically bounded value slightly outside [0, 1].
        double clampedHaversine = Math.max(0.0, Math.min(1.0, haversine));
        double centralAngle = 2.0 * Math.atan2(
                Math.sqrt(clampedHaversine), Math.sqrt(1.0 - clampedHaversine));
        return MEAN_EARTH_RADIUS_KM * centralAngle;
    }

    /** Inclusive eligibility check; neither distance nor radius is rounded before comparison. */
    public boolean isWithinRadiusKm(double distanceKm, double radiusKm) {
        if (!Double.isFinite(distanceKm) || distanceKm < 0.0) {
            throw new IllegalArgumentException("distanceKm must be finite and non-negative");
        }
        if (!Double.isFinite(radiusKm) || radiusKm < MIN_RADIUS_KM || radiusKm > MAX_RADIUS_KM) {
            throw new IllegalArgumentException("radiusKm must be finite and between 1 and 15 km");
        }
        return distanceKm <= radiusKm;
    }

    private static void validateCoordinates(double latitude, double longitude, String point) {
        if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0) {
            throw new IllegalArgumentException(point + " latitude must be finite and within [-90, 90]");
        }
        if (!Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw new IllegalArgumentException(point + " longitude must be finite and within [-180, 180]");
        }
    }
}
