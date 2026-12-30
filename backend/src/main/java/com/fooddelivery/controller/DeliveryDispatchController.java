package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.delivery.ManagerDeliveryOfferRequest;
import com.fooddelivery.dto.delivery.ManagerDeliveryOfferResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.ManagerDeliveryDispatchService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DeliveryDispatchController {
    private final ManagerDeliveryDispatchService dispatchService;

    public DeliveryDispatchController(ManagerDeliveryDispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @PostMapping("/api/v1/restaurants/me/orders/{orderId}/delivery-offers")
    @PreAuthorize("hasRole('RESTAURANT') and @restaurantApprovalGuard.isApproved(principal)")
    public ResponseEntity<ApiResponse<ManagerDeliveryOfferResponse>> createManagerOffer(
            @PathVariable String orderId,
            @Valid @RequestBody ManagerDeliveryOfferRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        long parsedOrderId;
        try {
            parsedOrderId = Long.parseLong(orderId.trim());
            if (parsedOrderId <= 0) {
                throw new NumberFormatException("order ID must be positive");
            }
        } catch (NumberFormatException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ORDER_ID", "Order ID must be a positive integer");
        }
        ManagerDeliveryOfferResponse response = dispatchService.createManagerOffer(
                parsedOrderId, request.deliveryPartnerId(), principal);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Delivery partner offer created", response));
    }
}
