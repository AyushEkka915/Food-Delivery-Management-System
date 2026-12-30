package com.fooddelivery.controller;

import com.fooddelivery.dto.admin.AdminDeliveryPartnerAccountCreateRequest;
import com.fooddelivery.dto.admin.AdminProvisionedAccountResponse;
import com.fooddelivery.dto.admin.AdminRestaurantAccountCreateRequest;
import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.service.admin.AdminAccountProvisioningService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/accounts")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAccountController {
    private final AdminAccountProvisioningService provisioningService;

    public AdminAccountController(AdminAccountProvisioningService provisioningService) {
        this.provisioningService = provisioningService;
    }

    @PostMapping("/restaurants")
    public ResponseEntity<ApiResponse<AdminProvisionedAccountResponse>> createRestaurantAccount(
            @Valid @RequestBody AdminRestaurantAccountCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok("Restaurant account created",
                provisioningService.createRestaurantAccount(request)));
    }

    @PostMapping("/delivery-partners")
    public ResponseEntity<ApiResponse<AdminProvisionedAccountResponse>> createDeliveryPartnerAccount(
            @Valid @RequestBody AdminDeliveryPartnerAccountCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok("Delivery-partner account created",
                provisioningService.createDeliveryPartnerAccount(request)));
    }
}
