package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "delivery_assignments")
public class DeliveryAssignment extends AuditableEntity {
    private static final ZoneId LEGACY_LIFECYCLE_ZONE = ZoneId.of("Asia/Kolkata");
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "partner_id", nullable = false)
    private DeliveryPartner partner;

    @Column(name = "status", nullable = false, length = 24)
    private String status = "ASSIGNED";

    @Column(name = "attempt_no", nullable = false)
    private Integer attemptNo = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "assignment_source", length = 16)
    private DeliveryAssignmentSource assignmentSource;

    @Column(name = "assigned_at", nullable = false)
    private LocalDateTime assignedAt;

    @Column(name = "accepted_at")
    private LocalDateTime acceptedAt;

    @Column(name = "picked_up_at")
    private LocalDateTime pickedUpAt;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    @Column(name = "declined_at")
    private LocalDateTime declinedAt;

    @Column(name = "response_deadline_at")
    private LocalDateTime responseDeadlineAt;

    @Column(name = "timed_out_at")
    private LocalDateTime timedOutAt;

    @Column(name = "decline_reason", length = 255)
    private String declineReason;

    @Column(name = "route_distance_m")
    private Integer routeDistanceMeters;

    @Column(name = "route_eta_min")
    private Integer routeEtaMinutes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "route_path", columnDefinition = "JSON")
    private Map<String, Object> routePath;

    protected DeliveryAssignment() { }

    public static DeliveryAssignment create(Order order, DeliveryPartner partner) {
        return create(order, partner, LocalDateTime.now());
    }

    public static DeliveryAssignment create(Order order, DeliveryPartner partner, LocalDateTime assignedAt) {
        Objects.requireNonNull(order, "order is required");
        Objects.requireNonNull(partner, "partner is required");
        requireTimestamp(assignedAt, null, "assignedAt");
        if (!OrderStatus.READY_FOR_PICKUP.name().equals(order.getStatus())) {
            throw new IllegalStateException("Only READY_FOR_PICKUP orders can be assigned");
        }
        DeliveryAssignment assignment = new DeliveryAssignment();
        assignment.order = order;
        assignment.partner = partner;
        assignment.assignedAt = assignedAt;
        return assignment;
    }

    /** Creates a new attempt for the manager-offer or open-pool flow. */
    public static DeliveryAssignment createAttempt(Order order, DeliveryPartner partner, int attemptNo,
            DeliveryAssignmentSource source, LocalDateTime assignedAt, LocalDateTime responseDeadlineAt) {
        Objects.requireNonNull(order, "order is required");
        Objects.requireNonNull(partner, "partner is required");
        Objects.requireNonNull(source, "assignment source is required");
        if (attemptNo < 1) {
            throw new IllegalArgumentException("attemptNo must be positive");
        }
        requireTimestamp(assignedAt, null, "assignedAt");
        String orderStatus = order.getStatus();
        if (!OrderStatus.READY_FOR_PICKUP.name().equals(orderStatus)
                && !OrderStatus.ASSIGNED.name().equals(orderStatus)) {
            throw new IllegalStateException("Order is not eligible for a delivery assignment attempt");
        }
        if (OrderStatus.READY_FOR_PICKUP.name().equals(orderStatus)
                && (attemptNo != 1 || source != DeliveryAssignmentSource.MANAGER)) {
            throw new IllegalStateException("The initial assignment attempt must be a manager offer");
        }
        if (source == DeliveryAssignmentSource.MANAGER) {
            requireTimestamp(responseDeadlineAt, assignedAt, "responseDeadlineAt");
            if (responseDeadlineAt.equals(assignedAt)) {
                throw new IllegalArgumentException("responseDeadlineAt must be after assignedAt");
            }
        } else if (responseDeadlineAt != null) {
            throw new IllegalArgumentException("Open-pool attempts cannot have a response deadline");
        }

        DeliveryAssignment assignment = new DeliveryAssignment();
        assignment.order = order;
        assignment.partner = partner;
        assignment.assignedAt = assignedAt;
        assignment.attemptNo = attemptNo;
        assignment.assignmentSource = source;
        assignment.responseDeadlineAt = responseDeadlineAt;
        return assignment;
    }

    public void accept(LocalDateTime occurredAt) {
        requireStatus(DeliveryAssignmentStatus.ASSIGNED);
        requireTimestamp(occurredAt, assignedAt, "acceptedAt");
        if (responseDeadlineAt != null && !occurredAt.isBefore(responseDeadlineAt)) {
            throw new IllegalStateException("Assignment response deadline has passed");
        }
        acceptedAt = occurredAt;
        status = DeliveryAssignmentStatus.ACCEPTED.name();
    }

    /** Cancels an unpicked offer while retaining its assignment history row. */
    public void cancel() {
        if (!DeliveryAssignmentStatus.ASSIGNED.name().equals(status)
                && !DeliveryAssignmentStatus.ACCEPTED.name().equals(status)) {
            throw new IllegalStateException("Only an assigned or accepted assignment can be cancelled");
        }
        status = DeliveryAssignmentStatus.CANCELLED.name();
    }

    public void decline(LocalDateTime occurredAt) {
        decline(occurredAt, null);
    }

    public void decline(LocalDateTime occurredAt, String reason) {
        requireStatus(DeliveryAssignmentStatus.ASSIGNED);
        if (reason != null && (reason.isBlank() || reason.length() > 255)) {
            throw new IllegalArgumentException("Decline reason must be nonblank and at most 255 characters");
        }
        requireTimestamp(occurredAt, assignedAt, "declinedAt");
        declinedAt = occurredAt;
        declineReason = reason;
        status = DeliveryAssignmentStatus.DECLINED.name();
    }

    /** Expires a private manager offer after its response deadline, retaining the attempt history. */
    public void timeOut(LocalDateTime occurredAt) {
        requireStatus(DeliveryAssignmentStatus.ASSIGNED);
        if (assignmentSource != DeliveryAssignmentSource.MANAGER) {
            throw new IllegalStateException("Only private manager offers can time out");
        }
        requireTimestamp(occurredAt, assignedAt, "timedOutAt");
        if (responseDeadlineAt == null || occurredAt.isBefore(responseDeadlineAt)) {
            throw new IllegalStateException("Assignment response deadline has not passed");
        }
        timedOutAt = occurredAt;
        status = DeliveryAssignmentStatus.TIMED_OUT.name();
    }

    public void markPickedUp(LocalDateTime occurredAt) {
        requireStatus(DeliveryAssignmentStatus.ACCEPTED);
        requireTimestamp(occurredAt, acceptedAt, "pickedUpAt");
        pickedUpAt = occurredAt;
        status = DeliveryAssignmentStatus.PICKED_UP.name();
    }

    public void complete(LocalDateTime occurredAt) {
        requireStatus(DeliveryAssignmentStatus.PICKED_UP);
        requireTimestamp(occurredAt, pickedUpAt, "deliveredAt");
        deliveredAt = occurredAt;
        status = DeliveryAssignmentStatus.COMPLETED.name();
    }

    /** Closes an in-progress delivery attempt while retaining its assignment history row. */
    public void failDelivery(LocalDateTime occurredAt) {
        requireStatus(DeliveryAssignmentStatus.PICKED_UP);
        requireTimestamp(occurredAt, pickedUpAt, "failedAt");
        status = DeliveryAssignmentStatus.DELIVERY_FAILED.name();
    }

    /**
     * Records a UTC DATETIME(6) failure timestamp while comparing it to the existing
     * pickup timestamp, which prior lifecycle code wrote as Asia/Kolkata wall time.
     */
    public void failDeliveryAtUtc(LocalDateTime occurredAtUtc) {
        requireStatus(DeliveryAssignmentStatus.PICKED_UP);
        if (occurredAtUtc == null || pickedUpAt == null) {
            throw new IllegalArgumentException("Failure and pickup timestamps are required");
        }
        Instant pickupInstant = pickedUpAt.atZone(LEGACY_LIFECYCLE_ZONE).toInstant();
        Instant failureInstant = occurredAtUtc.toInstant(java.time.ZoneOffset.UTC);
        if (failureInstant.isBefore(pickupInstant)) {
            throw new IllegalArgumentException("failedAt cannot be earlier than pickedUpAt");
        }
        status = DeliveryAssignmentStatus.DELIVERY_FAILED.name();
    }

    private void requireStatus(DeliveryAssignmentStatus expected) {
        if (!expected.name().equals(status)) {
            throw new IllegalStateException("Delivery assignment must be " + expected);
        }
    }

    private static void requireTimestamp(LocalDateTime timestamp, LocalDateTime notBefore, String field) {
        if (timestamp == null) {
            throw new IllegalArgumentException(field + " is required");
        }
        if (notBefore != null && timestamp.isBefore(notBefore)) {
            throw new IllegalArgumentException(field + " cannot be earlier than the prior assignment event");
        }
    }

    public Order getOrder() { return order; }
    public DeliveryPartner getPartner() { return partner; }
    public String getStatus() { return status; }
    public Integer getAttemptNo() { return attemptNo; }
    public DeliveryAssignmentSource getAssignmentSource() { return assignmentSource; }
    public LocalDateTime getAssignedAt() { return assignedAt; }
    public LocalDateTime getAcceptedAt() { return acceptedAt; }
    public LocalDateTime getPickedUpAt() { return pickedUpAt; }
    public LocalDateTime getDeliveredAt() { return deliveredAt; }
    public LocalDateTime getDeclinedAt() { return declinedAt; }
    public LocalDateTime getResponseDeadlineAt() { return responseDeadlineAt; }
    public LocalDateTime getTimedOutAt() { return timedOutAt; }
    public String getDeclineReason() { return declineReason; }
    public Integer getRouteDistanceMeters() { return routeDistanceMeters; }
    public Integer getRouteEtaMinutes() { return routeEtaMinutes; }
    public Map<String, Object> getRoutePath() { return routePath; }
}
