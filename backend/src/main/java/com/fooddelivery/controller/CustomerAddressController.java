package com.fooddelivery.controller;

import com.fooddelivery.dto.address.CustomerAddressCreateRequest;
import com.fooddelivery.dto.address.CustomerAddressCoordinatesRequest;
import com.fooddelivery.dto.address.CustomerAddressResponse;
import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.CustomerAddressService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers/me/addresses")
@PreAuthorize("hasRole('CUSTOMER')")
public class CustomerAddressController {
    private final CustomerAddressService service;

    public CustomerAddressController(CustomerAddressService service) { this.service = service; }

    @GetMapping
    public ResponseEntity<ApiResponse<List<CustomerAddressResponse>>> list(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Addresses retrieved successfully", service.listMine(principal)));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<CustomerAddressResponse>> create(
            @Valid @RequestBody CustomerAddressCreateRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Address created successfully", service.create(principal, request)));
    }

    @PutMapping("/{addressId}/coordinates")
    public ResponseEntity<ApiResponse<CustomerAddressResponse>> updateCoordinates(
            @PathVariable long addressId,
            @Valid @RequestBody CustomerAddressCoordinatesRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Address coordinates updated",
                service.updateCoordinates(addressId, request, principal)));
    }
}
