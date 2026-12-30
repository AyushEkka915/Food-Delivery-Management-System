package com.fooddelivery.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Objects;

@Entity
@Table(name = "delivery_contact_attempts")
public class DeliveryContactAttempt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "delivery_failure_id", nullable = false) private DeliveryFailure deliveryFailure;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "actor_user_id") private User actor;
    @Column(name = "actor_role", nullable = false, length = 32) private String actorRole;
    @Column(name = "attempted_at", nullable = false, updatable = false) private LocalDateTime attemptedAt;
    @Enumerated(EnumType.STRING) @Column(name = "contact_method", nullable = false, length = 24) private DeliveryContactMethod method;
    @Enumerated(EnumType.STRING) @Column(name = "outcome", nullable = false, length = 32) private DeliveryContactOutcome outcome;
    @Column(name = "note", length = 1000) private String note;
    @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt;
    protected DeliveryContactAttempt() { }
    public static DeliveryContactAttempt create(DeliveryFailure failure, User actor, String role,
            LocalDateTime at, DeliveryContactMethod method, DeliveryContactOutcome outcome, String note) {
        Objects.requireNonNull(failure); Objects.requireNonNull(role); Objects.requireNonNull(at);
        Objects.requireNonNull(method); Objects.requireNonNull(outcome);
        if (note != null && note.length() > 1000) throw new IllegalArgumentException("Contact note too long");
        DeliveryContactAttempt value = new DeliveryContactAttempt(); value.deliveryFailure = failure;
        value.actor = actor; value.actorRole = role; value.attemptedAt = at; value.method = method;
        value.outcome = outcome; value.note = note; value.createdAt = at; return value;
    }
    public Long getId() { return id; } public DeliveryFailure getDeliveryFailure() { return deliveryFailure; }
    public User getActor() { return actor; } public String getActorRole() { return actorRole; }
    public LocalDateTime getAttemptedAt() { return attemptedAt; } public DeliveryContactMethod getMethod() { return method; }
    public DeliveryContactOutcome getOutcome() { return outcome; } public String getNote() { return note; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
