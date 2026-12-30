package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class GeographicBoundingBoxTest {
    private static final double MAX_RADIUS_KM = 15.0;

    @Test
    void equatorialBoxCoversMaximumRadiusAndUsesOneLongitudeRange() {
        GeographicBoundingBox box = GeographicBoundingBox.aroundPartner(0.0, 0.0);

        assertTrue(box.minimumLatitude().doubleValue() < 0.0);
        assertTrue(box.maximumLatitude().doubleValue() > 0.0);
        assertEquals(1, box.longitudeRanges().size());
        assertContains(box, destination(0.0, 0.0, 15.0, 90.0));
    }

    @Test
    void dateLineCrossingProducesTwoDisjointRangesCoveringBothSides() {
        GeographicBoundingBox box = GeographicBoundingBox.aroundPartner(0.0, 179.95);

        assertEquals(2, box.longitudeRanges().size());
        assertTrue(box.longitudeRanges().get(0).minimum().compareTo(BigDecimal.valueOf(-180)) == 0);
        assertTrue(box.longitudeRanges().get(1).maximum().compareTo(BigDecimal.valueOf(180)) == 0);
        assertContains(box, destination(0.0, 179.95, 15.0, 90.0));
        assertContains(box, destination(0.0, 179.95, 15.0, 270.0));
    }

    @Test
    void polarCapUsesAllLongitudesAndClampsLatitude() {
        GeographicBoundingBox box = GeographicBoundingBox.aroundPartner(89.9, 45.0);

        assertEquals(1, box.longitudeRanges().size());
        assertEquals(0, BigDecimal.valueOf(-180).compareTo(box.longitudeRanges().getFirst().minimum()));
        assertEquals(0, BigDecimal.valueOf(180).compareTo(box.longitudeRanges().getFirst().maximum()));
        assertEquals(0, BigDecimal.valueOf(90).compareTo(box.maximumLatitude()));
        assertContains(box, destination(89.9, 45.0, 15.0, 0.0));
    }

    @Test
    void nearPoleWithoutReachingItUsesExpandedLongitudeBounds() {
        GeographicBoundingBox box = GeographicBoundingBox.aroundPartner(89.7, 45.0);

        assertEquals(1, box.longitudeRanges().size());
        assertTrue(box.longitudeRanges().getFirst().maximum()
                .subtract(box.longitudeRanges().getFirst().minimum()).doubleValue() > 20.0);
        assertContains(box, destination(89.7, 45.0, 15.0, 90.0));
    }

    @Test
    void maximumRadiusBoundaryIsCoveredAtMultipleBearings() {
        for (double latitude : new double[] {-80.0, -45.0, 0.0, 45.0, 80.0}) {
            for (double bearing = 0.0; bearing < 360.0; bearing += 15.0) {
                double longitude = latitude == 45.0 ? 179.95 : 72.0;
                GeographicBoundingBox box = GeographicBoundingBox.aroundPartner(latitude, longitude);
                assertContains(box, destination(latitude, longitude, MAX_RADIUS_KM, bearing));
            }
        }
    }

    @Test
    void rejectsNonFiniteAndOutOfRangePartnerCoordinates() {
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> GeographicBoundingBox.aroundPartner(invalid, 0.0));
            assertThrows(IllegalArgumentException.class, () -> GeographicBoundingBox.aroundPartner(0.0, invalid));
        }
        assertThrows(IllegalArgumentException.class, () -> GeographicBoundingBox.aroundPartner(-90.000001, 0.0));
        assertThrows(IllegalArgumentException.class, () -> GeographicBoundingBox.aroundPartner(0.0, 180.000001));
    }

    private static double[] destination(double latitude, double longitude, double distanceKm, double bearingDegrees) {
        double angular = distanceKm / GeographicDistanceCalculator.MEAN_EARTH_RADIUS_KM;
        double lat1 = Math.toRadians(latitude);
        double lon1 = Math.toRadians(longitude);
        double bearing = Math.toRadians(bearingDegrees);
        double lat2 = Math.asin(Math.sin(lat1) * Math.cos(angular)
                + Math.cos(lat1) * Math.sin(angular) * Math.cos(bearing));
        double lon2 = lon1 + Math.atan2(Math.sin(bearing) * Math.sin(angular) * Math.cos(lat1),
                Math.cos(angular) - Math.sin(lat1) * Math.sin(lat2));
        double normalizedLongitude = Math.toDegrees(lon2);
        normalizedLongitude = ((normalizedLongitude + 540.0) % 360.0) - 180.0;
        return new double[] {Math.toDegrees(lat2), normalizedLongitude};
    }

    private static void assertContains(GeographicBoundingBox box, double[] point) {
        assertTrue(point[0] >= box.minimumLatitude().doubleValue() - 1.0e-12
                        && point[0] <= box.maximumLatitude().doubleValue() + 1.0e-12,
                "latitude " + point[0] + " outside " + box);
        boolean longitudeContained = box.longitudeRanges().stream().anyMatch(range ->
                point[1] >= range.minimum().doubleValue() - 1.0e-12
                        && point[1] <= range.maximum().doubleValue() + 1.0e-12);
        assertTrue(longitudeContained, "longitude " + point[1] + " outside " + box.longitudeRanges());
    }
}
