package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

/** Minimal confirmation of a completed delivery and its COD payment state. */
public record DeliveryCompletionResponse(
        Long assignmentId,
        Long orderId,
        String assignmentStatus,
        String orderStatus,
        String paymentStatus,
        LocalDateTime completedAt) { }
