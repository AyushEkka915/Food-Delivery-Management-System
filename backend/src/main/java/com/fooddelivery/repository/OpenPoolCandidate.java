package com.fooddelivery.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Internal, privacy-safe projection required for exact distance filtering and keyset advancement. */
public record OpenPoolCandidate(
        Long poolId,
        Long orderId,
        LocalDateTime releasedAt,
        LocalDateTime expiresAt,
        BigDecimal radiusKm,
        BigDecimal restaurantLatitude,
        BigDecimal restaurantLongitude) {
    public OpenPoolCandidate {
        if (poolId == null || poolId <= 0 || orderId == null || orderId <= 0 || releasedAt == null
                || expiresAt == null || radiusKm == null || restaurantLatitude == null
                || restaurantLongitude == null) {
            throw new IllegalArgumentException("Candidate projection fields must be present and valid");
        }
    }
}
