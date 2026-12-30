package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.ActiveAssignmentLockTarget;
import com.fooddelivery.repository.DeliveryAssignmentRepository.LatestManagerAttemptLockTarget;
import com.fooddelivery.repository.DeliveryAssignmentRepository.PoolReleaseCandidate;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Revalidates and releases one eligible order in its own transaction. */
@Service
public class DeliveryPoolReleaseWorker {
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal MIN_LATITUDE = new BigDecimal("-90");
    private static final BigDecimal MAX_LATITUDE = new BigDecimal("90");
    private static final BigDecimal MIN_LONGITUDE = new BigDecimal("-180");
    private static final BigDecimal MAX_LONGITUDE = new BigDecimal("180");

    private final OrderRepository orderRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final DeliveryOrderPoolRepository poolRepository;
    private final DeliveryAssignmentProperties properties;
    private final Clock clock;

    public DeliveryPoolReleaseWorker(OrderRepository orderRepository,
            DeliveryPartnerRepository partnerRepository, DeliveryAssignmentRepository assignmentRepository,
            DeliveryOrderPoolRepository poolRepository, DeliveryAssignmentProperties properties, Clock clock) {
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.poolRepository = Objects.requireNonNull(poolRepository);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ReleaseResult releaseIfStillEligible(PoolReleaseCandidate candidate) {
        Order order = orderRepository.findByIdForUpdate(candidate.getOrderId()).orElse(null);
        if (order == null || !"ASSIGNED".equals(order.getStatus())) {
            return ReleaseResult.skipped(SkipReason.ORDER_NOT_ASSIGNED);
        }

        LatestManagerAttemptLockTarget latestBefore = assignmentRepository
                .findLatestManagerAttemptLockTargetByOrderId(order.getId(), DeliveryAssignmentSource.MANAGER)
                .orElse(null);
        ActiveAssignmentLockTarget activeBefore = assignmentRepository
                .findActiveLockTargetByOrderId(order.getId()).orElse(null);
        if (latestBefore == null || !Objects.equals(latestBefore.getAssignmentId(), candidate.getAssignmentId())) {
            return ReleaseResult.skipped(SkipReason.NOT_LATEST_MANAGER_ATTEMPT);
        }

        TreeMap<Long, Long> assignmentPartners = new TreeMap<>();
        assignmentPartners.put(latestBefore.getAssignmentId(), latestBefore.getPartnerId());
        if (activeBefore != null) {
            Long prior = assignmentPartners.putIfAbsent(activeBefore.getAssignmentId(), activeBefore.getPartnerId());
            if (prior != null && !prior.equals(activeBefore.getPartnerId())) {
                return ReleaseResult.skipped(SkipReason.ASSIGNMENT_TARGET_CHANGED);
            }
        }

        // Shared scheduler lock order: order, partner rows in ascending ID, assignment rows in ascending ID.
        TreeSet<Long> partnerIds = new TreeSet<>(assignmentPartners.values());
        for (Long partnerId : partnerIds) {
            if (partnerRepository.findByIdForUpdate(partnerId).isEmpty()) {
                return ReleaseResult.skipped(SkipReason.PARTNER_MISSING);
            }
        }

        TreeMap<Long, DeliveryAssignment> lockedAssignments = new TreeMap<>();
        for (Map.Entry<Long, Long> target : assignmentPartners.entrySet()) {
            DeliveryAssignment assignment = assignmentRepository.findByIdAndOrderIdAndPartnerIdForUpdate(
                    target.getKey(), order.getId(), target.getValue()).orElse(null);
            if (assignment == null) {
                return ReleaseResult.skipped(SkipReason.ASSIGNMENT_TARGET_CHANGED);
            }
            lockedAssignments.put(target.getKey(), assignment);
        }

        LatestManagerAttemptLockTarget latestAfter = assignmentRepository
                .findLatestManagerAttemptLockTargetByOrderId(order.getId(), DeliveryAssignmentSource.MANAGER)
                .orElse(null);
        ActiveAssignmentLockTarget activeAfter = assignmentRepository
                .findActiveLockTargetByOrderId(order.getId()).orElse(null);
        if (!sameTarget(latestBefore, latestAfter)) {
            return ReleaseResult.skipped(SkipReason.ASSIGNMENT_TARGET_CHANGED);
        }
        if (activeAfter != null) {
            return ReleaseResult.skipped(SkipReason.ACTIVE_ASSIGNMENT_EXISTS);
        }

        DeliveryAssignment latest = lockedAssignments.get(latestBefore.getAssignmentId());
        if (latest.getAssignmentSource() != DeliveryAssignmentSource.MANAGER
                || !(DeliveryAssignmentStatus.DECLINED.name().equals(latest.getStatus())
                || DeliveryAssignmentStatus.TIMED_OUT.name().equals(latest.getStatus()))) {
            return ReleaseResult.skipped(SkipReason.LATEST_ATTEMPT_NOT_RELEASEABLE);
        }
        if (poolRepository.findOpenByOrderIdForUpdate(order.getId()).isPresent()) {
            return ReleaseResult.skipped(SkipReason.OPEN_POOL_ENTRY_EXISTS);
        }

        Location location = order.getRestaurant().getLocation();
        if (location == null || location.getLatitude() == null || location.getLongitude() == null) {
            return ReleaseResult.skipped(SkipReason.MISSING_RESTAURANT_COORDINATES);
        }
        BigDecimal latitude = normalizeCoordinate(location.getLatitude(), MIN_LATITUDE, MAX_LATITUDE);
        BigDecimal longitude = normalizeCoordinate(location.getLongitude(), MIN_LONGITUDE, MAX_LONGITUDE);
        if (latitude == null || longitude == null) {
            return ReleaseResult.skipped(SkipReason.INVALID_RESTAURANT_COORDINATES);
        }

        Integer previousReleaseNo = poolRepository.findMaximumReleaseNoByOrderId(order.getId());
        int releaseNo;
        try {
            releaseNo = Math.addExact(previousReleaseNo == null ? 0 : previousReleaseNo, 1);
        } catch (ArithmeticException exception) {
            throw new IllegalStateException("Delivery pool release number is exhausted", exception);
        }
        LocalDateTime releasedAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        LocalDateTime expiresAt = releasedAt.plusMinutes(properties.getOpenPoolLifetimeMinutes());
        DeliveryOrderPool poolEntry = DeliveryOrderPool.release(order, releaseNo, releasedAt, expiresAt,
                properties.getOpenPoolRadiusKm(), latitude, longitude);
        poolRepository.saveAndFlush(poolEntry);
        return ReleaseResult.released(releaseNo);
    }

    private static BigDecimal normalizeCoordinate(BigDecimal value, BigDecimal minimum, BigDecimal maximum) {
        try {
            BigDecimal normalized = value.setScale(6, RoundingMode.UNNECESSARY);
            return normalized.precision() <= 9 && normalized.compareTo(minimum) >= 0
                    && normalized.compareTo(maximum) <= 0 ? normalized : null;
        } catch (ArithmeticException exception) {
            return null;
        }
    }

    private static boolean sameTarget(LatestManagerAttemptLockTarget left, LatestManagerAttemptLockTarget right) {
        return left != null && right != null && Objects.equals(left.getAssignmentId(), right.getAssignmentId())
                && Objects.equals(left.getPartnerId(), right.getPartnerId());
    }

    public enum SkipReason {
        ORDER_NOT_ASSIGNED,
        NOT_LATEST_MANAGER_ATTEMPT,
        ASSIGNMENT_TARGET_CHANGED,
        PARTNER_MISSING,
        ACTIVE_ASSIGNMENT_EXISTS,
        LATEST_ATTEMPT_NOT_RELEASEABLE,
        OPEN_POOL_ENTRY_EXISTS,
        MISSING_RESTAURANT_COORDINATES,
        INVALID_RESTAURANT_COORDINATES
    }

    public record ReleaseResult(boolean released, Integer releaseNo, SkipReason skipReason) {
        static ReleaseResult released(int releaseNo) { return new ReleaseResult(true, releaseNo, null); }
        static ReleaseResult skipped(SkipReason reason) { return new ReleaseResult(false, null, reason); }
    }
}
