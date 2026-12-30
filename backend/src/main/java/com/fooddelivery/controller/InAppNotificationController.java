package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.notification.InAppNotificationResponse;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.recovery.InAppNotificationService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications/me")
public class InAppNotificationController {
    private final InAppNotificationService service;
    public InAppNotificationController(InAppNotificationService service) { this.service=service; }
    @GetMapping
    public ResponseEntity<ApiResponse<List<InAppNotificationResponse>>> list(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Notifications retrieved", service.list(principal)));
    }
    @PatchMapping("/{notificationId}/read")
    public ResponseEntity<ApiResponse<InAppNotificationResponse>> markRead(@PathVariable Long notificationId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Notification marked as read", service.markRead(notificationId, principal)));
    }
}
