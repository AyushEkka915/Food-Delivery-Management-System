package com.fooddelivery.controller;

import com.fooddelivery.dto.admin.AdminRestaurantAccountCreateRequest;
import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.restaurant.RestaurantCreateRequest;
import com.fooddelivery.dto.restaurant.RestaurantSelfRegistrationRequest;
import com.fooddelivery.dto.restaurant.RestaurantSelfRegistrationResponse;
import com.fooddelivery.service.admin.AdminAccountProvisioningService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/register")
public class RestaurantSelfRegistrationController {
    private final AdminAccountProvisioningService provisioningService;

    public RestaurantSelfRegistrationController(AdminAccountProvisioningService provisioningService) {
        this.provisioningService = provisioningService;
    }

    @PostMapping("/restaurant")
    public ResponseEntity<ApiResponse<RestaurantSelfRegistrationResponse>> register(
            @Valid @RequestBody RestaurantSelfRegistrationRequest request) {
        var created = provisioningService.createRestaurantAccount(new AdminRestaurantAccountCreateRequest(
                request.ownerName(), request.email(), request.ownerPhone(), request.password(),
                new RestaurantCreateRequest(request.restaurantName(), null, request.restaurantPhone(),
                        request.addressLine(), request.city(), null, request.cuisine(), null, null)));
        var response = new RestaurantSelfRegistrationResponse(created.profileId(), request.restaurantName(),
                created.profileStatus(), "Your free application has been submitted and is awaiting Admin approval.");
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(
                "Restaurant application submitted. It is awaiting Admin approval.", response));
    }
}
