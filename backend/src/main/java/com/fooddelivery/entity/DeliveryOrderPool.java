package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Objects;

@Entity
@Table(name = "delivery_order_pool", uniqueConstraints =
        @UniqueConstraint(name = "uk_delivery_order_pool_order_release", columnNames = {"order_id", "release_no"}))
public class DeliveryOrderPool extends AuditableEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "release_no", nullable = false)
    private Integer releaseNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private DeliveryOrderPoolStatus status;

    @Column(name = "released_at", nullable = false)
    private LocalDateTime releasedAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "radius_km", nullable = false, precision = 4, scale = 2)
    private BigDecimal radiusKm;

    @Column(name = "restaurant_latitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal restaurantLatitude;

    @Column(name = "restaurant_longitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal restaurantLongitude;

    @Column(name = "claimed_at")
    private LocalDateTime claimedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "claimed_assignment_id", referencedColumnName = "id", nullable = true)
    private DeliveryAssignment claimedAssignment;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    protected DeliveryOrderPool() { }

    public static DeliveryOrderPool release(Order order, int releaseNo, LocalDateTime releasedAt,
            LocalDateTime expiresAt, BigDecimal radiusKm, BigDecimal restaurantLatitude,
            BigDecimal restaurantLongitude) {
        Objects.requireNonNull(order, "order is required");
        if (releaseNo <= 0) {
            throw new IllegalArgumentException("releaseNo must be positive");
        }
        requireTimestamp(releasedAt, "releasedAt");
        requireTimestamp(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(releasedAt)) {
            throw new IllegalArgumentException("expiresAt must be after releasedAt");
        }
        DeliveryOrderPool pool = new DeliveryOrderPool();
        pool.order = order;
        pool.releaseNo = releaseNo;
        pool.status = DeliveryOrderPoolStatus.OPEN;
        pool.releasedAt = releasedAt;
        pool.expiresAt = expiresAt;
        pool.radiusKm = validateRadius(radiusKm);
        pool.restaurantLatitude = validateCoordinate(restaurantLatitude, new BigDecimal("-90"),
                new BigDecimal("90"), "restaurantLatitude");
        pool.restaurantLongitude = validateCoordinate(restaurantLongitude, new BigDecimal("-180"),
                new BigDecimal("180"), "restaurantLongitude");
        return pool;
    }

    public void claim(DeliveryAssignment assignment, LocalDateTime claimedAt) {
        Objects.requireNonNull(assignment, "assignment is required");
        requireTimestamp(claimedAt, "claimedAt");
        if (status != DeliveryOrderPoolStatus.OPEN) {
            throw new IllegalStateException("Only an open pool release can be claimed");
        }
        if (claimedAt.isBefore(releasedAt) || !claimedAt.isBefore(expiresAt)) {
            throw new IllegalArgumentException("claimedAt must be within the pool release window");
        }
        if (assignment.getId() == null || !sameOrder(order, assignment.getOrder())) {
            throw new IllegalArgumentException("Claim assignment must be persisted and belong to this order");
        }
        if (assignment.getAssignmentSource() != DeliveryAssignmentSource.OPEN_POOL
                || !DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment.getStatus())) {
            throw new IllegalArgumentException("Pool claim must reference an accepted open-pool assignment");
        }
        status = DeliveryOrderPoolStatus.CLAIMED;
        this.claimedAssignment = assignment;
        this.claimedAt = claimedAt;
    }

    public void expire(LocalDateTime occurredAt) {
        requireTimestamp(occurredAt, "occurredAt");
        if (status != DeliveryOrderPoolStatus.OPEN || occurredAt.isBefore(expiresAt)) {
            throw new IllegalStateException("Only an expired open pool release can be expired");
        }
        status = DeliveryOrderPoolStatus.EXPIRED;
        closedAt = occurredAt;
    }

    public void close(LocalDateTime occurredAt) {
        requireTimestamp(occurredAt, "occurredAt");
        if (status != DeliveryOrderPoolStatus.OPEN) {
            throw new IllegalStateException("Only an open pool release can be closed");
        }
        if (occurredAt.isBefore(releasedAt)) {
            throw new IllegalArgumentException("closedAt cannot be before releasedAt");
        }
        status = DeliveryOrderPoolStatus.CLOSED;
        closedAt = occurredAt;
    }

    private static BigDecimal validateRadius(BigDecimal value) {
        Objects.requireNonNull(value, "radiusKm is required");
        final BigDecimal normalized;
        try {
            normalized = value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("radiusKm supports at most two decimal places", exception);
        }
        if (normalized.compareTo(BigDecimal.ONE) < 0 || normalized.compareTo(new BigDecimal("15.00")) > 0) {
            throw new IllegalArgumentException("radiusKm must be between 1.00 and 15.00 km");
        }
        return normalized;
    }

    private static BigDecimal validateCoordinate(BigDecimal value, BigDecimal minimum, BigDecimal maximum,
            String field) {
        Objects.requireNonNull(value, field + " is required");
        final BigDecimal normalized;
        try {
            normalized = value.setScale(6, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(field + " supports at most six decimal places", exception);
        }
        if (normalized.precision() > 9 || normalized.compareTo(minimum) < 0 || normalized.compareTo(maximum) > 0) {
            throw new IllegalArgumentException(field + " is outside DECIMAL(9,6) coordinate bounds");
        }
        return normalized;
    }

    private static boolean sameOrder(Order left, Order right) {
        return left == right || (left != null && right != null && left.getId() != null
                && left.getId().equals(right.getId()));
    }

    private static void requireTimestamp(LocalDateTime value, String field) {
        Objects.requireNonNull(value, field + " is required");
    }

    public Order getOrder() { return order; }
    public Integer getReleaseNo() { return releaseNo; }
    public DeliveryOrderPoolStatus getStatus() { return status; }
    public LocalDateTime getReleasedAt() { return releasedAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public BigDecimal getRadiusKm() { return radiusKm; }
    public BigDecimal getRestaurantLatitude() { return restaurantLatitude; }
    public BigDecimal getRestaurantLongitude() { return restaurantLongitude; }
    public LocalDateTime getClaimedAt() { return claimedAt; }
    public DeliveryAssignment getClaimedAssignment() { return claimedAssignment; }
    public LocalDateTime getClosedAt() { return closedAt; }
}
