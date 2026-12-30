package com.fooddelivery.dto.recovery;

import java.time.LocalDateTime;
import java.util.Map;

public record RecoveryCaseEventResponse(Long id, String eventType, Long actorUserId,
        String actorRole, String reason, Map<String,Object> metadata,
        LocalDateTime occurredAt, LocalDateTime createdAt) { }
