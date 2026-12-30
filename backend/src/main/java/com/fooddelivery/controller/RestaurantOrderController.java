package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.order.OrderReasonRequest;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.OrderLifecycleService;
import com.fooddelivery.service.restaurant.RestaurantOrderQueryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/restaurants/me/orders")
@PreAuthorize("hasRole('RESTAURANT') and @restaurantApprovalGuard.isApproved(principal)")
public class RestaurantOrderController {
    private final RestaurantOrderQueryService queryService;
    private final OrderLifecycleService lifecycleService;

    public RestaurantOrderController(RestaurantOrderQueryService queryService, OrderLifecycleService lifecycleService) {
        this.queryService = queryService;
        this.lifecycleService = lifecycleService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Restaurant orders retrieved successfully",
                queryService.listMine(page, size, principal)));
    }

    @PostMapping("/{orderId}/confirm")
    public ResponseEntity<ApiResponse<Void>> confirm(@PathVariable Long orderId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        lifecycleService.confirmOrder(orderId, principal);
        return ResponseEntity.ok(ApiResponse.ok("Order confirmed"));
    }

    @PostMapping("/{orderId}/reject")
    public ResponseEntity<ApiResponse<Void>> reject(@PathVariable Long orderId,
            @Valid @RequestBody OrderReasonRequest request, @AuthenticationPrincipal AuthenticatedUser principal) {
        lifecycleService.rejectOrder(orderId, request.reason(), principal);
        return ResponseEntity.ok(ApiResponse.ok("Order rejected"));
    }

    @PostMapping("/{orderId}/preparing")
    public ResponseEntity<ApiResponse<Void>> preparing(@PathVariable Long orderId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        lifecycleService.startPreparation(orderId, principal);
        return ResponseEntity.ok(ApiResponse.ok("Preparation started"));
    }

    @PostMapping("/{orderId}/ready")
    public ResponseEntity<ApiResponse<Void>> ready(@PathVariable Long orderId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        lifecycleService.markReadyForPickup(orderId, principal);
        return ResponseEntity.ok(ApiResponse.ok("Order is ready for pickup"));
    }
}
