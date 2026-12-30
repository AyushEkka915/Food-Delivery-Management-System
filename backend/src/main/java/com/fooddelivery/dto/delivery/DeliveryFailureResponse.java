package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

/** Minimal confirmation that a delivery attempt was reported as failed. */
public record DeliveryFailureResponse(
        Long assignmentId,
        Long orderId,
        String assignmentStatus,
        String orderStatus,
        String paymentStatus,
        LocalDateTime failedAt,
        Long failureId,
        Long recoveryCaseId,
        LocalDateTime requestDeadlineAt) {
    public DeliveryFailureResponse(Long assignmentId, Long orderId, String assignmentStatus,
            String orderStatus, String paymentStatus, LocalDateTime failedAt) {
        this(assignmentId, orderId, assignmentStatus, orderStatus, paymentStatus, failedAt, null, null, null);
    }
}
