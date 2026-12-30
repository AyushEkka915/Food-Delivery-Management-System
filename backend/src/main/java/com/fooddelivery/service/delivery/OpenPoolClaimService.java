package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.OpenPoolClaimResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Atomically converts an open-pool release into one accepted delivery assignment. */
@Service
public class OpenPoolClaimService {
    private static final String PARTNER_ROLE = "DELIVERY_PARTNER";
    private static final String APPROVED = "APPROVED";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final DeliveryOrderPoolRepository poolRepository;
    private final GeographicDistanceCalculator distanceCalculator;
    private final DeliveryPartnerProperties partnerProperties;
    private final Clock clock;

    public OpenPoolClaimService(UserRepository userRepository, OrderRepository orderRepository,
            DeliveryPartnerRepository partnerRepository, DeliveryAssignmentRepository assignmentRepository,
            DeliveryOrderPoolRepository poolRepository, GeographicDistanceCalculator distanceCalculator,
            DeliveryPartnerProperties partnerProperties, Clock clock) {
        this.userRepository = Objects.requireNonNull(userRepository);
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.poolRepository = Objects.requireNonNull(poolRepository);
        this.distanceCalculator = Objects.requireNonNull(distanceCalculator);
        this.partnerProperties = Objects.requireNonNull(partnerProperties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public OpenPoolClaimResponse claim(Long poolEntryId, AuthenticatedUser principal) {
        long userId = principalUserId(principal);
        User user = userRepository.findByIdForUpdate(userId).orElseThrow(OpenPoolClaimService::unauthenticated);
        validateActivePartnerUser(user);

        requirePositive(poolEntryId);
        Long orderId = poolRepository.findOrderIdById(poolEntryId).orElseThrow(OpenPoolClaimService::poolNotFound);
        Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow(OpenPoolClaimService::poolNotFound);
        requireOrderAssigned(order);

        Long selectedPartnerId = partnerRepository.findPartnerIdByUserId(userId)
                .orElseThrow(OpenPoolClaimService::partnerNotEligible);
        if (selectedPartnerId == null || selectedPartnerId <= 0) {
            throw partnerNotEligible();
        }
        Long activeOrderPartnerId = assignmentRepository.findActiveLockTargetByOrderId(orderId)
                .map(DeliveryAssignmentRepository.ActiveAssignmentLockTarget::getPartnerId).orElse(null);

        // All participating partner rows are locked in ascending ID order before assignment rows.
        TreeSet<Long> partnerIds = new TreeSet<>();
        partnerIds.add(selectedPartnerId);
        if (activeOrderPartnerId != null) {
            partnerIds.add(activeOrderPartnerId);
        }
        List<DeliveryPartner> lockedPartners = new ArrayList<>(partnerIds.size());
        for (Long partnerId : partnerIds) {
            lockedPartners.add(partnerRepository.findByIdForUpdate(partnerId)
                    .orElseThrow(OpenPoolClaimService::partnerNotEligible));
        }
        DeliveryPartner partner = lockedPartners.stream()
                .filter(value -> value.getId().equals(selectedPartnerId))
                .findFirst().orElseThrow(OpenPoolClaimService::partnerNotEligible);
        if (partner.getUser() == null || !Objects.equals(partner.getUser().getId(), userId)) {
            throw partnerNotEligible();
        }

        List<DeliveryAssignment> activeAssignments = assignmentRepository
                .findActiveByPartnerIdsForUpdate(partnerIds);
        boolean orderHasActiveAssignment = assignmentRepository.findActiveByOrderIdForUpdate(orderId).isPresent();
        boolean partnerHasOtherActiveAssignment = activeAssignments.stream()
                .anyMatch(assignment -> partner.getId().equals(assignment.getPartner().getId()));

        // Lock the pool row last, then re-read every mutable pool/order condition under lock.
        DeliveryOrderPool pool = poolRepository.findByIdForUpdate(poolEntryId)
                .orElseThrow(OpenPoolClaimService::poolNotFound);
        if (pool.getOrder() == null || !orderId.equals(pool.getOrder().getId())
                || !orderId.equals(order.getId())) {
            throw poolNotFound();
        }
        Instant decisionInstant = clock.instant();
        LocalDateTime now = LocalDateTime.ofInstant(decisionInstant, MARKET_ZONE);
        requirePoolClaimable(pool, now);
        requireOrderAssigned(order);

        if (!APPROVED.equals(partner.getStatus())) {
            throw conflict("DELIVERY_PARTNER_NOT_APPROVED", "The delivery partner is not approved");
        }
        if (!partner.isAvailable()) {
            throw conflict("DELIVERY_PARTNER_UNAVAILABLE", "The delivery partner is not available");
        }
        validateLocationAndDistance(partner, pool, now);
        if (orderHasActiveAssignment) {
            throw conflict("OPEN_POOL_ORDER_ALREADY_ASSIGNED", "The order already has an active assignment");
        }
        if (partnerHasOtherActiveAssignment) {
            throw conflict("DELIVERY_PARTNER_BUSY", "The delivery partner already has an active assignment");
        }

        List<DeliveryAssignment> history = assignmentRepository.findAllByOrder_IdOrderByAttemptNoAscIdAsc(orderId);
        int nextAttempt = history.stream().map(DeliveryAssignment::getAttemptNo)
                .filter(Objects::nonNull).mapToInt(Integer::intValue).max().orElse(0) + 1;
        if (nextAttempt <= 0) {
            throw conflict("DELIVERY_ATTEMPT_LIMIT_REACHED", "No further delivery assignment attempt is available");
        }

        DeliveryAssignment assignment = DeliveryAssignment.createAttempt(order, partner, nextAttempt,
                DeliveryAssignmentSource.OPEN_POOL, now, null);
        assignment.accept(now);
        try {
            assignmentRepository.saveAndFlush(assignment);
            pool.claim(assignment, now);
            poolRepository.saveAndFlush(pool);
        } catch (DataIntegrityViolationException exception) {
            // Propagate a runtime domain error so Spring rolls back the complete claim transaction.
            throw conflict("OPEN_POOL_CLAIM_CONFLICT", "The pool order or delivery partner was claimed concurrently");
        }

        return new OpenPoolClaimResponse(poolEntryId, orderId, assignment.getId(), assignment.getAttemptNo(),
                assignment.getStatus(), assignment.getAcceptedAt());
    }

    private void validateLocationAndDistance(DeliveryPartner partner, DeliveryOrderPool pool, LocalDateTime now) {
        Location location = partner.getCurrentLocation();
        LocalDateTime updatedAt = partner.getLocationUpdatedAt();
        if (location == null || location.getLatitude() == null || location.getLongitude() == null || updatedAt == null
                || updatedAt.isAfter(now)
                || updatedAt.isBefore(now.minusSeconds(partnerProperties.getLocationMaxAgeSeconds()))) {
            throw partnerNotEligible();
        }
        try {
            double distance = distanceCalculator.distanceKm(location.getLatitude().doubleValue(),
                    location.getLongitude().doubleValue(), pool.getRestaurantLatitude().doubleValue(),
                    pool.getRestaurantLongitude().doubleValue());
            if (!distanceCalculator.isWithinRadiusKm(distance, pool.getRadiusKm().doubleValue())) {
                throw conflict("DELIVERY_PARTNER_OUTSIDE_POOL_RADIUS", "The delivery partner is outside this order's claim radius");
            }
        } catch (IllegalArgumentException exception) {
            throw partnerNotEligible();
        }
    }

    private static void validateActivePartnerUser(User user) {
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active account is required");
        }
        if (user.getRoles().stream().map(Role::getName).noneMatch(PARTNER_ROLE::equals)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_ROLE_REQUIRED",
                    "The authenticated account does not have the required role");
        }
    }

    private static void requirePoolClaimable(DeliveryOrderPool pool, LocalDateTime now) {
        if (pool.getStatus() == DeliveryOrderPoolStatus.CLAIMED) {
            throw conflict("OPEN_POOL_ENTRY_ALREADY_CLAIMED", "The open-pool order has already been claimed");
        }
        if (pool.getStatus() == DeliveryOrderPoolStatus.EXPIRED
                || (pool.getStatus() == DeliveryOrderPoolStatus.OPEN && !now.isBefore(pool.getExpiresAt()))) {
            throw conflict("OPEN_POOL_ENTRY_EXPIRED", "The open-pool order has expired");
        }
        if (pool.getStatus() != DeliveryOrderPoolStatus.OPEN) {
            throw conflict("OPEN_POOL_ENTRY_NOT_AVAILABLE", "The open-pool order is no longer available");
        }
    }

    private static void requireOrderAssigned(Order order) {
        if (!"ASSIGNED".equals(order.getStatus())) {
            throw conflict("ORDER_NOT_DISPATCHABLE", "The order is no longer eligible for open-pool claiming");
        }
    }

    private static long principalUserId(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw unauthenticated();
        }
        return principal.getUserId();
    }

    private static void requirePositive(Long poolEntryId) {
        if (poolEntryId == null || poolEntryId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POOL_ENTRY_ID",
                    "Pool entry ID must be a positive integer");
        }
    }

    private static ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
    }

    private static ApiException poolNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "OPEN_POOL_ENTRY_NOT_FOUND", "Open-pool order was not found");
    }

    private static ApiException partnerNotEligible() {
        return new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_ELIGIBLE",
                "The delivery partner is not eligible to claim open-pool orders");
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
