package com.fooddelivery.dto.delivery;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record DeliveryPartnerPresenceResponse(
        String profileStatus,
        boolean available,
        boolean locationSet,
        BigDecimal latitude,
        BigDecimal longitude,
        LocalDateTime locationUpdatedAt,
        boolean locationFresh) { }
