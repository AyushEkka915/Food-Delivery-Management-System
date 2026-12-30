package com.fooddelivery.service.restaurant;

import com.fooddelivery.entity.Restaurant;
import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Evaluates restaurant opening times in the single-market Asia/Kolkata timezone. */
@Component
public final class RestaurantOpeningHoursPolicy {
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final Clock clock;

    public RestaurantOpeningHoursPolicy(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock is required");
    }

    /** Checks only the schedule; restaurant approval is a separate business rule. */
    public boolean isOpen(Restaurant restaurant) {
        if (restaurant == null) return false;

        LocalTime opening = restaurant.getOpeningTime();
        LocalTime closing = restaurant.getClosingTime();
        if (opening == null || closing == null || opening.equals(closing)) return false;

        LocalTime currentTime = clock.instant().atZone(MARKET_ZONE).toLocalTime();
        if (opening.isBefore(closing)) {
            return !currentTime.isBefore(opening) && currentTime.isBefore(closing);
        }
        return !currentTime.isBefore(opening) || currentTime.isBefore(closing);
    }
}
