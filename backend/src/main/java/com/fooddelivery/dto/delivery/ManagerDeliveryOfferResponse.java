package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

public record ManagerDeliveryOfferResponse(
        Long assignmentId,
        Long orderId,
        Long deliveryPartnerId,
        String status,
        Integer attemptNo,
        LocalDateTime responseDeadlineAt,
        LocalDateTime createdAt) { }
