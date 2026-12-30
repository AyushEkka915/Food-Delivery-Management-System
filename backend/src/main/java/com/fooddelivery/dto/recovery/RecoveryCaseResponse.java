package com.fooddelivery.dto.recovery;

import java.time.LocalDateTime;

public record RecoveryCaseResponse(Long id, Long originalOrderId, String status,
        LocalDateTime requestDeadlineAt, LocalDateTime requestedAt, LocalDateTime reviewTargetAt,
        String failureReason, String failureClassification, LocalDateTime failedAt, boolean reviewOverdue) { }
