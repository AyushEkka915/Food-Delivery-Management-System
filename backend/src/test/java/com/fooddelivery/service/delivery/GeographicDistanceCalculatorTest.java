package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class GeographicDistanceCalculatorTest {
    private static final double TOLERANCE_KM = 1.0e-6;
    private final GeographicDistanceCalculator calculator = new GeographicDistanceCalculator();

    @Test
    void identicalCoordinatesHaveZeroDistance() {
        assertEquals(0.0, calculator.distanceKm(12.9716, 77.5946, 12.9716, 77.5946), 0.0);
    }

    @Test
    void oneDegreeAlongEquatorMatchesMeanEarthRadiusArc() {
        // One degree is pi/180 radians; expected value uses the same documented mean Earth radius.
        double expected = GeographicDistanceCalculator.MEAN_EARTH_RADIUS_KM * Math.PI / 180.0;
        assertEquals(expected, calculator.distanceKm(0.0, 0.0, 0.0, 1.0), TOLERANCE_KM);
    }

    @Test
    void antipodalEquatorialPointsMatchHalfCircumference() {
        double expected = Math.PI * GeographicDistanceCalculator.MEAN_EARTH_RADIUS_KM;
        assertEquals(expected, calculator.distanceKm(0.0, 0.0, 0.0, 180.0), TOLERANCE_KM);
    }

    @Test
    void distanceIsSymmetric() {
        double forward = calculator.distanceKm(40.7128, -74.0060, 34.0522, -118.2437);
        double reverse = calculator.distanceKm(34.0522, -118.2437, 40.7128, -74.0060);
        assertEquals(forward, reverse, 1.0e-9);
        // Haversine reference for these coordinates with the IUGG mean Earth radius above.
        assertEquals(3935.7516909, forward, 0.001);
    }

    @Test
    void dateLineCrossingUsesShortArc() {
        double distance = calculator.distanceKm(0.0, 179.9, 0.0, -179.9);
        assertEquals(GeographicDistanceCalculator.MEAN_EARTH_RADIUS_KM
                * Math.toRadians(0.2), distance, TOLERANCE_KM);
        assertTrue(distance < 23.0);
    }

    @Test
    void nearPoleAndPolarCoordinatesRemainFiniteAndValid() {
        double nearPole = calculator.distanceKm(89.999, 0.0, 89.999, 90.0);
        double pole = calculator.distanceKm(90.0, -180.0, 90.0, 180.0);
        assertTrue(Double.isFinite(nearPole));
        assertTrue(nearPole >= 0.0 && nearPole < 0.2);
        assertEquals(0.0, pole, TOLERANCE_KM);
    }

    @Test
    void acceptsAllCoordinateBoundaries() {
        assertEquals(0.0, calculator.distanceKm(-90.0, -180.0, -90.0, 180.0), TOLERANCE_KM);
        assertEquals(0.0, calculator.distanceKm(90.0, 180.0, 90.0, -180.0), TOLERANCE_KM);
    }

    @Test
    void preservesVerySmallNonZeroDistances() {
        double distance = calculator.distanceKm(0.0, 0.0, 0.0, 1.0e-8);
        assertTrue(distance > 0.0);
        assertEquals(GeographicDistanceCalculator.MEAN_EARTH_RADIUS_KM * Math.toRadians(1.0e-8),
                distance, 1.0e-12);
    }

    @ParameterizedTest
    @CsvSource({
        "-90.000001, 0.0, latitude",
        "90.000001, 0.0, latitude",
        "0.0, -180.000001, longitude",
        "0.0, 180.000001, longitude"
    })
    void rejectsCoordinatesOutsideGeographicBounds(double latitude, double longitude, String description) {
        assertThrows(IllegalArgumentException.class,
                () -> calculator.distanceKm(latitude, longitude, 0.0, 0.0), description);
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void rejectsNonFiniteLatitudeAndLongitude(double invalid) {
        assertThrows(IllegalArgumentException.class, () -> calculator.distanceKm(invalid, 0.0, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> calculator.distanceKm(0.0, invalid, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> calculator.distanceKm(0.0, 0.0, invalid, 0.0));
        assertThrows(IllegalArgumentException.class, () -> calculator.distanceKm(0.0, 0.0, 0.0, invalid));
    }

    @Test
    void radiusEligibilityIsInclusiveAndUsesUnroundedDistance() {
        double distance = calculator.distanceKm(0.0, 0.0, 0.0, 0.01);
        assertTrue(calculator.isWithinRadiusKm(distance - 1.0e-9, distance));
        assertTrue(calculator.isWithinRadiusKm(distance, distance));
        assertFalse(calculator.isWithinRadiusKm(distance, distance - 1.0e-9));
        assertFalse(calculator.isWithinRadiusKm(distance + 1.0e-9, distance));
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -1.0, 0.99, 15.0001})
    void rejectsInvalidRadius(double radius) {
        assertThrows(IllegalArgumentException.class, () -> calculator.isWithinRadiusKm(1.0, radius));
    }

    @Test
    void rejectsInvalidDistanceForRadiusComparison() {
        assertThrows(IllegalArgumentException.class, () -> calculator.isWithinRadiusKm(-0.01, 3.0));
        assertThrows(IllegalArgumentException.class, () -> calculator.isWithinRadiusKm(Double.NaN, 3.0));
        assertThrows(IllegalArgumentException.class, () -> calculator.isWithinRadiusKm(Double.POSITIVE_INFINITY, 3.0));
    }

    @Test
    void acceptsRadiusLimits() {
        assertTrue(calculator.isWithinRadiusKm(1.0, 1.0));
        assertTrue(calculator.isWithinRadiusKm(15.0, 15.0));
    }
}
