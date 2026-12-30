package com.fooddelivery.dto.notification;

import java.time.LocalDateTime;

public record InAppNotificationResponse(Long id, String type, String title, String body,
        String status, LocalDateTime createdAt, LocalDateTime readAt) { }
