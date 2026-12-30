package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.delivery.DeliveryPartnerAvailabilityRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerLocationRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerPresenceResponse;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.DeliveryPartnerPresenceService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/delivery-partners/me/presence")
@PreAuthorize("hasRole('DELIVERY_PARTNER')")
public class DeliveryPartnerPresenceController {
    private final DeliveryPartnerPresenceService service;

    public DeliveryPartnerPresenceController(DeliveryPartnerPresenceService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<DeliveryPartnerPresenceResponse>> get(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Delivery-partner presence retrieved", service.get(principal)));
    }

    @PutMapping("/location")
    public ResponseEntity<ApiResponse<DeliveryPartnerPresenceResponse>> updateLocation(
            @Valid @RequestBody DeliveryPartnerLocationRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Delivery-partner location updated",
                service.updateLocation(request, principal)));
    }

    @PatchMapping("/availability")
    public ResponseEntity<ApiResponse<DeliveryPartnerPresenceResponse>> updateAvailability(
            @Valid @RequestBody DeliveryPartnerAvailabilityRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Delivery-partner availability updated",
                service.updateAvailability(request, principal)));
    }
}
