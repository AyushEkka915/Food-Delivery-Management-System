package com.fooddelivery.controller;

import com.fooddelivery.dto.common.ApiResponse;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.recovery.AdminRecoveryDecisionRequest;
import com.fooddelivery.dto.recovery.RecoveryCaseEventResponse;
import com.fooddelivery.dto.recovery.RecoveryCaseResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.recovery.RecoveryCaseLifecycleService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/recovery-cases")
@PreAuthorize("hasRole('ADMIN')")
public class AdminRecoveryCaseController {
    private final RecoveryCaseLifecycleService service;
    public AdminRecoveryCaseController(RecoveryCaseLifecycleService service){this.service=service;}

    @GetMapping public ResponseEntity<ApiResponse<PageResponse<RecoveryCaseResponse>>> list(
            @RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size,@AuthenticationPrincipal AuthenticatedUser admin){
        return ResponseEntity.ok(ApiResponse.ok("Recovery cases retrieved",service.listAdminCases(status,page,size,admin)));
    }
    @GetMapping("/{caseId}") public ResponseEntity<ApiResponse<RecoveryCaseResponse>> get(
            @PathVariable Long caseId,@AuthenticationPrincipal AuthenticatedUser admin){
        return ResponseEntity.ok(ApiResponse.ok("Recovery case retrieved",service.getAdminCase(caseId,admin)));
    }
    @GetMapping("/{caseId}/events") public ResponseEntity<ApiResponse<List<RecoveryCaseEventResponse>>> events(
            @PathVariable Long caseId,@AuthenticationPrincipal AuthenticatedUser admin){
        return ResponseEntity.ok(ApiResponse.ok("Recovery case events retrieved",service.getAdminEvents(caseId,admin)));
    }
    @PatchMapping("/{caseId}/start-review") public ResponseEntity<ApiResponse<RecoveryCaseResponse>> startReview(
            @PathVariable Long caseId,@AuthenticationPrincipal AuthenticatedUser admin){
        return ResponseEntity.ok(ApiResponse.ok("Recovery case review started",service.startReview(caseId,admin)));
    }
    @PatchMapping("/{caseId}/approve") public ResponseEntity<ApiResponse<RecoveryCaseResponse>> approve(
            @PathVariable Long caseId,@Valid @RequestBody AdminRecoveryDecisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser admin){
        if(request==null)throw invalidBody();
        return ResponseEntity.ok(ApiResponse.ok("Recovery case approved",service.approve(caseId,request.reason(),admin)));
    }
    @PatchMapping("/{caseId}/reject") public ResponseEntity<ApiResponse<RecoveryCaseResponse>> reject(
            @PathVariable Long caseId,@Valid @RequestBody AdminRecoveryDecisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser admin){
        if(request==null)throw invalidBody();
        return ResponseEntity.ok(ApiResponse.ok("Recovery case rejected",service.reject(caseId,request.reason(),admin)));
    }
    @PatchMapping("/{caseId}/reopen") public ResponseEntity<ApiResponse<RecoveryCaseResponse>> reopen(
            @PathVariable Long caseId,@Valid @RequestBody AdminRecoveryDecisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser admin){
        if(request==null)throw invalidBody();
        return ResponseEntity.ok(ApiResponse.ok("Recovery case reopened",service.reopen(caseId,request.reason(),admin)));
    }
    private static ApiException invalidBody(){return new ApiException(HttpStatus.BAD_REQUEST,"VALIDATION_FAILED","A decision request body is required");}
}
