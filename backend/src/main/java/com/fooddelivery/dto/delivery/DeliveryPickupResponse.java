package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

/** Minimal confirmation of a delivery-partner pickup. */
public record DeliveryPickupResponse(
        Long assignmentId,
        Long orderId,
        String assignmentStatus,
        String orderStatus,
        LocalDateTime pickedUpAt) { }
