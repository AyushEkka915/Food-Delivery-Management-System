package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import java.time.LocalDateTime;
import java.util.Objects;

@MappedSuperclass
public abstract class CreatedOnlyEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    /** Allows a domain event to supply its occurrence time without exposing a public setter. */
    protected final void setCreatedAtForCreation(LocalDateTime createdAt) {
        if (this.createdAt != null) {
            throw new IllegalStateException("createdAt has already been initialized");
        }
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt is required");
    }

    public Long getId() { return id; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
