package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.delivery.OpenPoolDiscoveryResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.OpenPoolDiscoveryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/delivery-partners/me/open-orders")
@PreAuthorize("hasRole('DELIVERY_PARTNER')")
public class OpenPoolDiscoveryController {
    private final OpenPoolDiscoveryService discoveryService;

    public OpenPoolDiscoveryController(OpenPoolDiscoveryService discoveryService) {
        this.discoveryService = discoveryService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<OpenPoolDiscoveryResponse>> discover(
            @RequestParam(defaultValue = "0") String page,
            @RequestParam(defaultValue = "20") String size,
            @RequestParam(required = false) String continuationToken,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        OpenPoolDiscoveryResponse response = discoveryService.discover(
                parseNumber(page), parseNumber(size), continuationToken, principal);
        return ResponseEntity.ok(ApiResponse.ok("Open delivery orders retrieved successfully", response));
    }

    private static int parseNumber(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page and size must be whole numbers");
        }
    }
}
