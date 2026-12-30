package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.delivery.DeliverySimulationResponse;
import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.delivery.DeliverySimulationService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@Profile("seedless-demo")
@PreAuthorize("hasRole('DELIVERY_PARTNER')")
@RequestMapping("/api/v1/delivery-partners/me")
public class DeliverySimulationController {
    private final DeliverySimulationService service;

    public DeliverySimulationController(DeliverySimulationService service) { this.service = service; }

    @GetMapping("/assignments/active")
    public ResponseEntity<ApiResponse<List<DeliveryPartnerOfferResponse>>> activeAssignments(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Accepted delivery assignments retrieved", service.activeAssignments(principal)));
    }

    @GetMapping("/assignments/{assignmentId}/simulation")
    public ResponseEntity<ApiResponse<DeliverySimulationResponse>> status(@PathVariable long assignmentId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Demonstration simulation status retrieved",
                service.getStatus(assignmentId, principal)));
    }

    @PostMapping("/assignments/{assignmentId}/simulation/start")
    public ResponseEntity<ApiResponse<DeliverySimulationResponse>> start(@PathVariable long assignmentId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Demonstration simulation started",
                service.start(assignmentId, principal)));
    }

    @PostMapping("/assignments/{assignmentId}/simulation/pause")
    public ResponseEntity<ApiResponse<DeliverySimulationResponse>> pause(@PathVariable long assignmentId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Demonstration simulation paused",
                service.pause(assignmentId, principal)));
    }

    @PostMapping("/assignments/{assignmentId}/simulation/resume")
    public ResponseEntity<ApiResponse<DeliverySimulationResponse>> resume(@PathVariable long assignmentId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Demonstration simulation resumed",
                service.resume(assignmentId, principal)));
    }

    @PostMapping("/assignments/{assignmentId}/simulation/stop")
    public ResponseEntity<ApiResponse<DeliverySimulationResponse>> stop(@PathVariable long assignmentId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok("Demonstration simulation stopped",
                service.stop(assignmentId, principal)));
    }
}
