package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

/** Minimal confirmation that an assigned order has left for delivery. */
public record DeliveryStartResponse(
        Long assignmentId,
        Long orderId,
        String assignmentStatus,
        String orderStatus,
        LocalDateTime startedAt) { }
