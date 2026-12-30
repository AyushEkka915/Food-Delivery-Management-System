package com.fooddelivery.dto.delivery;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Privacy-safe information a partner may see before claiming an open-pool order. */
public record OpenPoolOrderResponse(
        Long poolEntryId,
        BigDecimal distanceKm,
        BigDecimal radiusKm,
        LocalDateTime releasedAt,
        LocalDateTime expiresAt) { }
