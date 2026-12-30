package com.fooddelivery.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Objects;

@Entity
@Table(name = "delivery_failures", uniqueConstraints = {
        @UniqueConstraint(name = "uk_delivery_failures_order", columnNames = "order_id"),
        @UniqueConstraint(name = "uk_delivery_failures_assignment", columnNames = "assignment_id"),
        @UniqueConstraint(name = "uk_delivery_failures_id_order", columnNames = {"id", "order_id"})
})
public class DeliveryFailure {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "order_id", nullable = false) private Order order;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "assignment_id", nullable = false) private DeliveryAssignment assignment;
    @Column(name = "failure_reason", nullable = false, length = 255) private String reason;
    @Enumerated(EnumType.STRING) @Column(name = "failure_classification", nullable = false, length = 32) private DeliveryFailureClassification classification;
    @Column(name = "operational_note", length = 2000) private String operationalNote;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "reported_by_user_id") private User reportedBy;
    @Column(name = "actor_role", nullable = false, length = 32) private String actorRole;
    @Column(name = "failed_at", nullable = false, updatable = false) private LocalDateTime failedAt;
    @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt;

    protected DeliveryFailure() { }
    public static DeliveryFailure create(Order order, DeliveryAssignment assignment, String reason,
            DeliveryFailureClassification classification, String operationalNote, User actor,
            String actorRole, LocalDateTime at) {
        Objects.requireNonNull(order); Objects.requireNonNull(assignment); Objects.requireNonNull(classification);
        Objects.requireNonNull(actorRole); Objects.requireNonNull(at);
        if (reason == null || reason.isBlank() || reason.length() > 255) throw new IllegalArgumentException("Invalid failure reason");
        if (operationalNote != null && operationalNote.length() > 2000) throw new IllegalArgumentException("Operational note too long");
        if (assignment.getOrder() == null || !Objects.equals(order.getId(), assignment.getOrder().getId())) throw new IllegalArgumentException("Assignment/order mismatch");
        DeliveryFailure value = new DeliveryFailure(); value.order = order; value.assignment = assignment;
        value.reason = reason.trim(); value.classification = classification; value.operationalNote = operationalNote;
        value.reportedBy = actor; value.actorRole = actorRole; value.failedAt = at; value.createdAt = at; return value;
    }
    public Long getId() { return id; } public Order getOrder() { return order; }
    public DeliveryAssignment getAssignment() { return assignment; } public String getReason() { return reason; }
    public DeliveryFailureClassification getClassification() { return classification; }
    public String getOperationalNote() { return operationalNote; } public User getReportedBy() { return reportedBy; }
    public String getActorRole() { return actorRole; } public LocalDateTime getFailedAt() { return failedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
