package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.delivery.DeclineDeliveryOfferRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.DeliveryPartnerOfferService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/delivery-partners/me/offers")
@PreAuthorize("hasRole('DELIVERY_PARTNER')")
public class DeliveryPartnerOfferController {
    private final DeliveryPartnerOfferService offerService;

    public DeliveryPartnerOfferController(DeliveryPartnerOfferService offerService) {
        this.offerService = offerService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<DeliveryPartnerOfferResponse>>> listMyOffers(
            @RequestParam(defaultValue = "0") String page,
            @RequestParam(defaultValue = "20") String size,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Delivery offers retrieved successfully",
                offerService.listMyOffers(parseNumber(page), parseNumber(size), principal)));
    }

    @PostMapping("/{assignmentId}/accept")
    public ResponseEntity<ApiResponse<DeliveryPartnerOfferResponse>> accept(
            @PathVariable String assignmentId, @AuthenticationPrincipal AuthenticatedUser principal) {
        DeliveryPartnerOfferResponse response = offerService.accept(parseId(assignmentId), principal);
        return ResponseEntity.ok(ApiResponse.ok("Delivery offer accepted", response));
    }

    @PostMapping("/{assignmentId}/decline")
    public ResponseEntity<ApiResponse<DeliveryPartnerOfferResponse>> decline(
            @PathVariable String assignmentId,
            @Valid @RequestBody(required = false) DeclineDeliveryOfferRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        String reason = request == null ? null : request.reason();
        DeliveryPartnerOfferResponse response = offerService.decline(parseId(assignmentId), reason, principal);
        return ResponseEntity.ok(ApiResponse.ok("Delivery offer declined", response));
    }

    private static int parseNumber(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page and size must be whole numbers");
        }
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
