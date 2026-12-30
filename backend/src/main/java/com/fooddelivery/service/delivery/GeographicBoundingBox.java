package com.fooddelivery.service.delivery;

import java.math.BigDecimal;
import java.util.List;

/** Conservative latitude/longitude rectangle covering the maximum 15 km pool radius. */
public record GeographicBoundingBox(
        BigDecimal minimumLatitude,
        BigDecimal maximumLatitude,
        List<LongitudeRange> longitudeRanges) {
    private static final double MAX_POOL_RADIUS_KM = 15.0;
    private static final double BOUNDARY_MARGIN_DEGREES = 1.0e-9;
    private static final double HALF_CIRCLE_DEGREES = 180.0;

    public GeographicBoundingBox {
        if (minimumLatitude == null || maximumLatitude == null || longitudeRanges == null
                || longitudeRanges.isEmpty() || longitudeRanges.size() > 2) {
            throw new IllegalArgumentException("A valid geographic bounding box is required");
        }
        if (minimumLatitude.compareTo(BigDecimal.valueOf(-90)) < 0
                || maximumLatitude.compareTo(BigDecimal.valueOf(90)) > 0
                || minimumLatitude.compareTo(maximumLatitude) > 0) {
            throw new IllegalArgumentException("Latitude bounds must be ordered within [-90, 90]");
        }
        longitudeRanges = List.copyOf(longitudeRanges);
    }

    /** Creates a deliberately conservative search envelope; exact eligibility must use Haversine distance. */
    public static GeographicBoundingBox aroundPartner(double latitude, double longitude) {
        validate(latitude, longitude);
        double angularRadius = MAX_POOL_RADIUS_KM / GeographicDistanceCalculator.MEAN_EARTH_RADIUS_KM;
        double latitudeDelta = Math.toDegrees(angularRadius) + BOUNDARY_MARGIN_DEGREES;
        double minimumLatitude = Math.max(-90.0, latitude - latitudeDelta);
        double maximumLatitude = Math.min(90.0, latitude + latitudeDelta);

        // A cap reaching either pole can contain points at every longitude.
        if (latitude - Math.toDegrees(angularRadius) <= -90.0
                || latitude + Math.toDegrees(angularRadius) >= 90.0) {
            return box(minimumLatitude, maximumLatitude, List.of(range(-180.0, 180.0)));
        }

        double latitudeRadians = Math.toRadians(latitude);
        double ratio = Math.sin(angularRadius) / Math.cos(latitudeRadians);
        double longitudeDelta = Math.toDegrees(Math.asin(Math.max(0.0, Math.min(1.0, ratio))))
                + BOUNDARY_MARGIN_DEGREES;
        if (longitudeDelta >= HALF_CIRCLE_DEGREES) {
            return box(minimumLatitude, maximumLatitude, List.of(range(-180.0, 180.0)));
        }

        double rawMinimumLongitude = longitude - longitudeDelta;
        double rawMaximumLongitude = longitude + longitudeDelta;
        if (rawMinimumLongitude < -180.0) {
            return box(minimumLatitude, maximumLatitude, List.of(
                    range(-180.0, rawMaximumLongitude),
                    range(rawMinimumLongitude + 360.0, 180.0)));
        }
        if (rawMaximumLongitude > 180.0) {
            return box(minimumLatitude, maximumLatitude, List.of(
                    range(-180.0, rawMaximumLongitude - 360.0),
                    range(rawMinimumLongitude, 180.0)));
        }
        return box(minimumLatitude, maximumLatitude,
                List.of(range(rawMinimumLongitude, rawMaximumLongitude)));
    }

    private static GeographicBoundingBox box(double minimumLatitude, double maximumLatitude,
            List<LongitudeRange> longitudeRanges) {
        return new GeographicBoundingBox(BigDecimal.valueOf(minimumLatitude),
                BigDecimal.valueOf(maximumLatitude), longitudeRanges);
    }

    private static LongitudeRange range(double minimum, double maximum) {
        return new LongitudeRange(BigDecimal.valueOf(minimum), BigDecimal.valueOf(maximum));
    }

    private static void validate(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0) {
            throw new IllegalArgumentException("latitude must be finite and within [-90, 90]");
        }
        if (!Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw new IllegalArgumentException("longitude must be finite and within [-180, 180]");
        }
    }

    public record LongitudeRange(BigDecimal minimum, BigDecimal maximum) {
        public LongitudeRange {
            if (minimum == null || maximum == null || minimum.compareTo(maximum) > 0
                    || minimum.compareTo(BigDecimal.valueOf(-180)) < 0
                    || maximum.compareTo(BigDecimal.valueOf(180)) > 0) {
                throw new IllegalArgumentException("Longitude range is invalid");
            }
        }
    }
}
