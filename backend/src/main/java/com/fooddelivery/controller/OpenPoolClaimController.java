package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.delivery.OpenPoolClaimResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.OpenPoolClaimService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/delivery-partners/me/open-orders")
@PreAuthorize("hasRole('DELIVERY_PARTNER')")
public class OpenPoolClaimController {
    private final OpenPoolClaimService claimService;

    public OpenPoolClaimController(OpenPoolClaimService claimService) {
        this.claimService = claimService;
    }

    @PostMapping("/{poolEntryId}/claim")
    public ResponseEntity<ApiResponse<OpenPoolClaimResponse>> claim(
            @PathVariable String poolEntryId, @AuthenticationPrincipal AuthenticatedUser principal) {
        OpenPoolClaimResponse response = claimService.claim(parseId(poolEntryId), principal);
        return ResponseEntity.ok(ApiResponse.ok("Open-pool order claimed successfully", response));
    }

    private static Long parseId(String value) {
        try {
            long id = Long.parseLong(value.trim());
            if (id <= 0) {
                throw new NumberFormatException("ID must be positive");
            }
            return id;
        } catch (NumberFormatException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POOL_ENTRY_ID",
                    "Pool entry ID must be a positive integer");
        }
    }
}
