package com.fooddelivery.controller;

import com.fooddelivery.dto.admin.AdminDeliveryPartnerStatusRequest;
import com.fooddelivery.dto.admin.AdminDeliveryPartnerSummaryResponse;
import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.admin.AdminDeliveryPartnerService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/delivery-partners")
@PreAuthorize("hasRole('ADMIN')")
public class AdminDeliveryPartnerController {
    private final AdminDeliveryPartnerService service;

    public AdminDeliveryPartnerController(AdminDeliveryPartnerService service) { this.service = service; }

    @GetMapping("/pending")
    public ResponseEntity<ApiResponse<PageResponse<AdminDeliveryPartnerSummaryResponse>>> getPendingPartners(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.ok("Pending delivery partners retrieved",
                service.getPendingPartners(page, size)));
    }

    @PatchMapping("/{partnerId}/status")
    public ResponseEntity<ApiResponse<AdminDeliveryPartnerSummaryResponse>> updateStatus(
            @PathVariable Long partnerId, @Valid @RequestBody AdminDeliveryPartnerStatusRequest request,
            @AuthenticationPrincipal AuthenticatedUser administrator) {
        return ResponseEntity.ok(ApiResponse.ok("Delivery-partner status updated",
                service.updateStatus(partnerId, request.status(), administrator)));
    }
}
