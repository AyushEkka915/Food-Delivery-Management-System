package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

/** Deliberately excludes customer identity, contact details, and delivery address. */
public record DeliveryPartnerOfferResponse(
        Long assignmentId,
        Long orderId,
        String status,
        Integer attemptNo,
        LocalDateTime assignedAt,
        LocalDateTime responseDeadlineAt,
        LocalDateTime acceptedAt,
        LocalDateTime declinedAt) { }
