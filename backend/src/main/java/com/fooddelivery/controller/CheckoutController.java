package com.fooddelivery.controller;

import com.fooddelivery.dto.CheckoutRequest;
import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.CheckoutService;
import com.fooddelivery.service.CheckoutService.CheckoutResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@PreAuthorize("hasRole('CUSTOMER')")
public class CheckoutController {
    private final CheckoutService checkoutService;

    public CheckoutController(CheckoutService checkoutService) {
        this.checkoutService = checkoutService;
    }

    @PostMapping("/checkout")
    public ResponseEntity<ApiResponse<OrderResponse>> checkout(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CheckoutRequest request,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "A nonblank Idempotency-Key header is required");
        }

        CheckoutResult result = checkoutService.checkout(
                authenticatedUser.getUserId(), request.addressId(), idempotencyKey);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        String message = result.replayed() ? "Demo checkout replayed; no real money was collected"
                : "Demo order placed; no real money was collected";
        return ResponseEntity.status(status).body(ApiResponse.ok(message, result.order()));
    }
}
