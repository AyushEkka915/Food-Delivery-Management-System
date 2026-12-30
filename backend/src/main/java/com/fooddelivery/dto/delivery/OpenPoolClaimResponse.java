package com.fooddelivery.dto.delivery;

import java.time.LocalDateTime;

/** Confirmation of a successful pool claim without customer-private delivery details. */
public record OpenPoolClaimResponse(
        Long poolEntryId,
        Long orderId,
        Long assignmentId,
        Integer attemptNo,
        String assignmentStatus,
        LocalDateTime acceptedAt) { }
