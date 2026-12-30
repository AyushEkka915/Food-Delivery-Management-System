package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.tracking.CustomerDeliveryTrackingResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.CustomerDeliveryTrackingService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@PreAuthorize("hasRole('CUSTOMER')")
public class CustomerDeliveryTrackingController {
    private final CustomerDeliveryTrackingService trackingService;

    public CustomerDeliveryTrackingController(CustomerDeliveryTrackingService trackingService) {
        this.trackingService = trackingService;
    }

    @GetMapping("/{orderId}/delivery-tracking")
    public ResponseEntity<ApiResponse<CustomerDeliveryTrackingResponse>> getTracking(
            @PathVariable long orderId, @AuthenticationPrincipal AuthenticatedUser principal) {
        if (orderId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ORDER_ID", "Order ID must be a positive integer");
        }
        return ResponseEntity.ok(ApiResponse.ok("Delivery tracking retrieved",
                trackingService.getTracking(orderId, principal)));
    }
}
