package com.fooddelivery.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Objects;

@Entity
@Table(name = "recovery_cases", uniqueConstraints = {
        @UniqueConstraint(name = "uk_recovery_cases_original_order", columnNames = "original_order_id"),
        @UniqueConstraint(name = "uk_recovery_cases_failure", columnNames = "delivery_failure_id")
})
public class RecoveryCase {
    public static final String AWAITING_CUSTOMER_REQUEST = "AWAITING_CUSTOMER_REQUEST";
    public static final String REQUEST_SUBMITTED = "REQUEST_SUBMITTED";
    public static final String UNDER_ADMIN_REVIEW = "UNDER_ADMIN_REVIEW";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String REOPENED_FOR_ADMIN_REVIEW = "REOPENED_FOR_ADMIN_REVIEW";
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "original_order_id", nullable = false) private Order originalOrder;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "delivery_failure_id", nullable = false) private DeliveryFailure deliveryFailure;
    @Column(name = "status", nullable = false, length = 32) private String status;
    @Column(name = "request_deadline_at", nullable = false) private LocalDateTime requestDeadlineAt;
    @Column(name = "requested_at") private LocalDateTime requestedAt;
    @Column(name = "review_target_at") private LocalDateTime reviewTargetAt;
    @Column(name = "last_decision_at") private LocalDateTime lastDecisionAt;
    @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt;
    @Column(name = "updated_at", nullable = false) private LocalDateTime updatedAt;
    protected RecoveryCase() { }
    public static RecoveryCase create(Order order, DeliveryFailure failure, LocalDateTime deadline, LocalDateTime at) {
        Objects.requireNonNull(order); Objects.requireNonNull(failure); Objects.requireNonNull(deadline); Objects.requireNonNull(at);
        if (!Objects.equals(order.getId(), failure.getOrder().getId())) throw new IllegalArgumentException("Failure/order mismatch");
        RecoveryCase value = new RecoveryCase(); value.originalOrder = order; value.deliveryFailure = failure;
        value.status = AWAITING_CUSTOMER_REQUEST; value.requestDeadlineAt = deadline; value.createdAt = at; value.updatedAt = at; return value;
    }
    public void submitCustomerRequest(LocalDateTime requestAt, LocalDateTime reviewTargetAt) {
        requireStatus(AWAITING_CUSTOMER_REQUEST);
        Objects.requireNonNull(requestAt); Objects.requireNonNull(reviewTargetAt);
        if (!requestAt.isBefore(requestDeadlineAt)) throw new IllegalStateException("Recovery request deadline has passed");
        if (!reviewTargetAt.equals(requestAt.plusMinutes(30))) throw new IllegalArgumentException("Review target must be 30 minutes after request");
        requestedAt=requestAt; this.reviewTargetAt=reviewTargetAt; status=REQUEST_SUBMITTED; updatedAt=requestAt;
    }
    public void startAdminReview(LocalDateTime at) {
        requireStatus(REQUEST_SUBMITTED); status=UNDER_ADMIN_REVIEW; updatedAt=Objects.requireNonNull(at);
    }
    public void decide(boolean approve, String reason, LocalDateTime at) {
        if (!REQUEST_SUBMITTED.equals(status) && !UNDER_ADMIN_REVIEW.equals(status)
                && !REOPENED_FOR_ADMIN_REVIEW.equals(status)) throw new IllegalStateException("Case cannot be decided in its current state");
        if (reason != null && reason.length()>2000) throw new IllegalArgumentException("Decision reason too long");
        if (!approve && (reason==null || reason.isBlank())) throw new IllegalArgumentException("Rejection reason is required");
        status=approve?APPROVED:REJECTED; lastDecisionAt=Objects.requireNonNull(at); updatedAt=at;
    }
    public void reopen(String reason, LocalDateTime at) {
        if (!APPROVED.equals(status) && !REJECTED.equals(status)) throw new IllegalStateException("Only approved or rejected cases can be reopened");
        if (reason==null || reason.isBlank() || reason.length()>2000) throw new IllegalArgumentException("Reopening reason is required");
        status=REOPENED_FOR_ADMIN_REVIEW; lastDecisionAt=Objects.requireNonNull(at); updatedAt=at;
    }
    private void requireStatus(String expected) { if (!expected.equals(status)) throw new IllegalStateException("Recovery case must be " + expected); }
    public Long getId() { return id; } public Order getOriginalOrder() { return originalOrder; }
    public DeliveryFailure getDeliveryFailure() { return deliveryFailure; } public String getStatus() { return status; }
    public LocalDateTime getRequestDeadlineAt() { return requestDeadlineAt; } public LocalDateTime getRequestedAt() { return requestedAt; }
    public LocalDateTime getReviewTargetAt() { return reviewTargetAt; } public LocalDateTime getLastDecisionAt() { return lastDecisionAt; }
    public LocalDateTime getCreatedAt() { return createdAt; } public LocalDateTime getUpdatedAt() { return updatedAt; }
}
