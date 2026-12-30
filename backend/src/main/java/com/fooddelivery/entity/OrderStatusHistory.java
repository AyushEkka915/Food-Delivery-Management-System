package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.Objects;

@Entity
@Table(name = "order_status_history")
public class OrderStatusHistory extends CreatedOnlyEntity {
    private static final Set<String> VALID_ACTOR_ROLES = Set.of("CUSTOMER", "RESTAURANT", "DELIVERY_PARTNER", "ADMIN");

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "from_status", length = 24)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 24)
    private String toStatus;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by_user")
    private User changedBy;

    @Column(name = "actor_role", nullable = true, length = 32)
    private String actorRole;

    @Column(name = "note", length = 255)
    private String note;

    protected OrderStatusHistory() { }

    public static OrderStatusHistory create(Order order, String fromStatus, String toStatus, User changedBy,
            String actorRole, String note, LocalDateTime eventAt) {
        Objects.requireNonNull(order, "order is required");
        Objects.requireNonNull(changedBy, "changedBy is required");
        Objects.requireNonNull(eventAt, "eventAt is required");

        OrderStatus nextStatus = parseStatus(toStatus, "toStatus");
        OrderStatus previousStatus = fromStatus == null ? null : parseStatus(fromStatus, "fromStatus");
        if (previousStatus == null) {
            if (nextStatus != OrderStatus.PLACED) {
                throw new IllegalArgumentException("Only the initial PLACED event may omit fromStatus");
            }
        } else if (previousStatus == nextStatus) {
            throw new IllegalArgumentException("Order history must record a status change");
        }

        String normalizedRole = requireActorRole(actorRole);
        if (previousStatus == null && !"CUSTOMER".equals(normalizedRole)) {
            throw new IllegalArgumentException("The initial PLACED event must be created by a CUSTOMER");
        }
        if (previousStatus != null) {
            try {
                OrderTransitionPolicy.requireAllowed(previousStatus, nextStatus);
            } catch (IllegalStateException exception) {
                if (nextStatus != OrderStatus.CANCELLED || !"ADMIN".equals(normalizedRole)) {
                    throw new IllegalArgumentException("The status pair is not an approved transition", exception);
                }
                OrderTransitionPolicy.requireAdministratorCancellationAllowed(previousStatus);
            }
        }
        if (!nextStatus.name().equals(order.getStatus())) {
            throw new IllegalArgumentException("toStatus must match the order's current status");
        }
        if (note != null && note.length() > 255) {
            throw new IllegalArgumentException("note must not exceed 255 characters");
        }

        OrderStatusHistory history = new OrderStatusHistory();
        history.order = order;
        history.fromStatus = fromStatus;
        history.toStatus = nextStatus.name();
        history.changedBy = changedBy;
        history.actorRole = normalizedRole;
        history.note = note;
        history.setCreatedAtForCreation(eventAt);
        return history;
    }

    private static OrderStatus parseStatus(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        try {
            return OrderStatus.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(field + " is not a valid order status", exception);
        }
    }

    private static String requireActorRole(String role) {
        if (role == null || role.isBlank()) {
            throw new IllegalArgumentException("actorRole is required");
        }
        String normalized = role.trim();
        if (normalized.length() > 32 || !VALID_ACTOR_ROLES.contains(normalized)) {
            throw new IllegalArgumentException("actorRole must be a supported database role of at most 32 characters");
        }
        return normalized;
    }

    public Long getId() { return super.getId(); }
    public Order getOrder() { return order; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public User getChangedBy() { return changedBy; }
    public String getActorRole() { return actorRole; }
    public String getNote() { return note; }
}
