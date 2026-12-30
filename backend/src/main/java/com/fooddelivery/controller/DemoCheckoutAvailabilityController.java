package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes only whether the server enabled demo checkout; it accepts no payment outcome input. */
@RestController
@RequestMapping("/api/v1/payments")
@Profile("(demo & !prod) | (seedless-demo-checkout & seedless-migrations & prod & !admin-bootstrap)")
@ConditionalOnProperty(prefix = "app.payment.demo", name = "enabled", havingValue = "true")
@PreAuthorize("hasRole('CUSTOMER')")
public class DemoCheckoutAvailabilityController {
    @GetMapping("/demo-availability")
    public ApiResponse<Boolean> availability() {
        return ApiResponse.ok("Simulated demo checkout is enabled; no real money is collected", true);
    }
}
