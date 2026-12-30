package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.delivery.DeliveryPickupResponse;
import com.fooddelivery.dto.delivery.DeliveryCompletionResponse;
import com.fooddelivery.dto.delivery.DeliveryFailureRequest;
import com.fooddelivery.dto.delivery.DeliveryFailureResponse;
import com.fooddelivery.dto.delivery.DeliveryStartResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.DeliveryPartnerLifecycleService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/delivery-partners/me/assignments")
@PreAuthorize("hasRole('DELIVERY_PARTNER')")
public class DeliveryPartnerLifecycleController {
    private final DeliveryPartnerLifecycleService lifecycleService;

    public DeliveryPartnerLifecycleController(DeliveryPartnerLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @PostMapping("/{assignmentId}/pickup")
    public ResponseEntity<ApiResponse<DeliveryPickupResponse>> confirmPickup(
            @PathVariable String assignmentId, @AuthenticationPrincipal AuthenticatedUser principal) {
        DeliveryPickupResponse response = lifecycleService.confirmPickup(parseId(assignmentId), principal);
        return ResponseEntity.ok(ApiResponse.ok("Order pickup confirmed", response));
    }

    @PostMapping("/{assignmentId}/start-delivery")
    public ResponseEntity<ApiResponse<DeliveryStartResponse>> startDelivery(
            @PathVariable String assignmentId, @AuthenticationPrincipal AuthenticatedUser principal) {
        DeliveryStartResponse response = lifecycleService.startDelivery(parseId(assignmentId), principal);
        return ResponseEntity.ok(ApiResponse.ok("Delivery started", response));
    }

    @PostMapping("/{assignmentId}/complete")
    public ResponseEntity<ApiResponse<DeliveryCompletionResponse>> completeDelivery(
            @PathVariable String assignmentId, @AuthenticationPrincipal AuthenticatedUser principal) {
        DeliveryCompletionResponse response = lifecycleService.completeDelivery(parseId(assignmentId), principal);
        return ResponseEntity.ok(ApiResponse.ok("Delivery completed", response));
    }

    @PostMapping("/{assignmentId}/fail")
    public ResponseEntity<ApiResponse<DeliveryFailureResponse>> reportDeliveryFailure(
            @PathVariable String assignmentId,
            @Valid @RequestBody DeliveryFailureRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        DeliveryFailureResponse response = lifecycleService.reportDeliveryFailure(parseId(assignmentId), request, principal);
        return ResponseEntity.ok(ApiResponse.ok("Delivery failure reported", response));
    }

    private static Long parseId(String value) {
        try {
            long id = Long.parseLong(value.trim());
            if (id <= 0) {
                throw new NumberFormatException("ID must be positive");
            }
            return id;
        } catch (NumberFormatException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ASSIGNMENT_ID",
                    "Assignment ID must be a positive integer");
        }
    }
}
