package com.fooddelivery.entity;

import com.fooddelivery.entity.enums.DeliveryPartnerStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Objects;

@Entity
@Table(name = "delivery_partners", uniqueConstraints =
        @UniqueConstraint(name = "uk_delivery_partners_user", columnNames = "user_id"))
public class DeliveryPartner extends AuditableEntity {
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "vehicle_type", nullable = false, length = 32)
    private String vehicleType;

    @Column(name = "vehicle_number", nullable = false, length = 24)
    private String vehicleNumber;

    @Column(name = "status", nullable = false, length = 16)
    private String status = "PENDING";

    @Column(name = "is_available", nullable = false)
    private boolean available;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "current_location_id")
    private Location currentLocation;

    @Column(name = "location_updated_at")
    private LocalDateTime locationUpdatedAt;

    @Column(name = "avg_rating", nullable = false, precision = 3, scale = 2)
    private BigDecimal averageRating = BigDecimal.ZERO.setScale(2);

    @Column(name = "completed_deliveries", nullable = false)
    private Integer completedDeliveries = 0;

    protected DeliveryPartner() { }

    public static DeliveryPartner create(User user, String vehicleType, String vehicleNumber) {
        DeliveryPartner partner = new DeliveryPartner();
        partner.user = Objects.requireNonNull(user, "user is required");
        partner.vehicleType = Objects.requireNonNull(vehicleType, "vehicleType is required");
        partner.vehicleNumber = Objects.requireNonNull(vehicleNumber, "vehicleNumber is required");
        return partner;
    }

    public boolean canTransitionStatusTo(DeliveryPartnerStatus nextStatus) {
        return "PENDING".equals(status)
                && (nextStatus == DeliveryPartnerStatus.APPROVED || nextStatus == DeliveryPartnerStatus.REJECTED);
    }

    public void transitionStatusTo(DeliveryPartnerStatus nextStatus) {
        Objects.requireNonNull(nextStatus, "nextStatus");
        if (!canTransitionStatusTo(nextStatus)) {
            throw new IllegalStateException("Delivery-partner status transition is not allowed");
        }
        status = nextStatus.name();
        if (nextStatus == DeliveryPartnerStatus.REJECTED) available = false;
    }

    public void updateCurrentLocation(Location location, LocalDateTime updatedAt) {
        this.currentLocation = Objects.requireNonNull(location, "location is required");
        this.locationUpdatedAt = Objects.requireNonNull(updatedAt, "updatedAt is required");
    }

    public void setAvailable(boolean available) {
        if (available && !"APPROVED".equals(status)) {
            throw new IllegalStateException("Only an approved delivery partner can become available");
        }
        this.available = available;
    }

    public User getUser() { return user; }
    public String getVehicleType() { return vehicleType; }
    public String getVehicleNumber() { return vehicleNumber; }
    public String getStatus() { return status; }
    public boolean isAvailable() { return available; }
    public Location getCurrentLocation() { return currentLocation; }
    public LocalDateTime getLocationUpdatedAt() { return locationUpdatedAt; }
    public BigDecimal getAverageRating() { return averageRating; }
    public Integer getCompletedDeliveries() { return completedDeliveries; }
}
