package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fooddelivery.service.restaurant.RestaurantOpeningHoursPolicy;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RestaurantOpeningHoursPolicyTest {
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TEST_DATE = LocalDate.of(2026, 1, 15);

    @Test
    void openingBoundaryIsInclusive() {
        assertTrue(policyAt(LocalTime.of(10, 0)).isOpen(restaurant("10:00", "22:00")));
    }

    @Test
    void closingBoundaryIsExclusive() {
        assertFalse(policyAt(LocalTime.of(22, 0)).isOpen(restaurant("10:00", "22:00")));
    }

    @Test
    void timeBetweenNormalOpeningAndClosingIsOpen() {
        assertTrue(policyAt(LocalTime.of(14, 30)).isOpen(restaurant("10:00", "22:00")));
    }

    @Test
    void timeBeforeNormalOpeningIsClosed() {
        assertFalse(policyAt(LocalTime.of(9, 59)).isOpen(restaurant("10:00", "22:00")));
    }

    @Test
    void overnightOpeningBoundaryIsInclusive() {
        assertTrue(policyAt(LocalTime.of(22, 0)).isOpen(restaurant("22:00", "06:00")));
    }

    @Test
    void overnightClosingBoundaryIsExclusive() {
        assertFalse(policyAt(LocalTime.of(6, 0)).isOpen(restaurant("22:00", "06:00")));
    }

    @Test
    void overnightMiddleOfNightIsOpen() {
        assertTrue(policyAt(LocalTime.of(2, 0)).isOpen(restaurant("22:00", "06:00")));
    }

    @Test
    void bothMissingTimesAreClosed() {
        assertFalse(policyAt(LocalTime.NOON).isOpen(restaurant(null, null)));
    }

    @Test
    void missingOpeningTimeIsClosed() {
        assertFalse(policyAt(LocalTime.NOON).isOpen(restaurant(null, "18:00")));
    }

    @Test
    void missingClosingTimeIsClosed() {
        assertFalse(policyAt(LocalTime.NOON).isOpen(restaurant("09:00", null)));
    }

    @Test
    void equalTimesAreClosedRatherThanTreatedAsAllDay() {
        assertFalse(policyAt(LocalTime.NOON).isOpen(restaurant("00:00", "00:00")));
    }

    @Test
    void convertsUtcInstantToAsiaKolkataBeforeCheckingHours() {
        Clock utcClock = Clock.fixed(Instant.parse("2026-01-15T03:30:00Z"), ZoneOffset.UTC);
        Restaurant restaurant = restaurant("09:00", "10:00");

        assertTrue(new RestaurantOpeningHoursPolicy(utcClock).isOpen(restaurant));
    }

    @Test
    void schedulePolicyDoesNotApplyRestaurantApproval() {
        Restaurant pendingRestaurant = restaurant("09:00", "18:00");

        assertTrue(policyAt(LocalTime.NOON).isOpen(pendingRestaurant));
    }

    private static RestaurantOpeningHoursPolicy policyAt(LocalTime marketTime) {
        Instant instant = TEST_DATE.atTime(marketTime).atZone(MARKET_ZONE).toInstant();
        return new RestaurantOpeningHoursPolicy(Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static Restaurant restaurant(String opening, String closing) {
        Restaurant restaurant = new Restaurant();
        restaurant.setOpeningTime(opening == null ? null : LocalTime.parse(opening));
        restaurant.setClosingTime(closing == null ? null : LocalTime.parse(closing));
        return restaurant;
    }
}
