package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.recovery.RecoveryCaseResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.recovery.RecoveryCaseQueryService;
import com.fooddelivery.service.recovery.RecoveryCaseLifecycleService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers/me/orders")
@PreAuthorize("hasRole('CUSTOMER')")
public class CustomerRecoveryCaseController {
    private final RecoveryCaseQueryService service;
    private final RecoveryCaseLifecycleService lifecycleService;
    public CustomerRecoveryCaseController(RecoveryCaseQueryService service, RecoveryCaseLifecycleService lifecycleService) {
        this.service = service; this.lifecycleService=lifecycleService;
    }
    @PostMapping("/{orderId}/recovery-case/request")
    public ResponseEntity<ApiResponse<RecoveryCaseResponse>> submitRequest(@PathVariable Long orderId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        if (orderId == null || orderId <= 0) throw new ApiException(HttpStatus.BAD_REQUEST,
                "INVALID_ORDER_ID", "Order ID must be a positive integer");
        return ResponseEntity.ok(ApiResponse.ok("Recovery request submitted",
                lifecycleService.submitCustomerRequest(orderId,principal)));
    }
    @GetMapping("/{orderId}/recovery-case")
    public ResponseEntity<ApiResponse<RecoveryCaseResponse>> getCase(@PathVariable Long orderId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        if (orderId == null || orderId <= 0) throw new ApiException(HttpStatus.BAD_REQUEST,
                "INVALID_ORDER_ID", "Order ID must be a positive integer");
        return ResponseEntity.ok(ApiResponse.ok("Recovery case retrieved", service.getCustomerCase(orderId, principal)));
    }
}
