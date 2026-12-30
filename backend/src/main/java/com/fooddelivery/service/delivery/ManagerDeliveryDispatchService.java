package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.ManagerDeliveryOfferResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.OrderStatusHistoryRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates manager-selected private offers while holding the relevant database row locks. */
@Service
public class ManagerDeliveryDispatchService {
    private static final String RESTAURANT_ROLE = "RESTAURANT";
    private static final String APPROVED = "APPROVED";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final DeliveryOrderPoolRepository poolRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final DeliveryAssignmentProperties assignmentProperties;
    private final DeliveryPartnerProperties partnerProperties;
    private final Clock clock;

    public ManagerDeliveryDispatchService(UserRepository userRepository, OrderRepository orderRepository,
            DeliveryPartnerRepository partnerRepository, DeliveryAssignmentRepository assignmentRepository,
            DeliveryOrderPoolRepository poolRepository, OrderStatusHistoryRepository historyRepository,
            DeliveryAssignmentProperties assignmentProperties,
            DeliveryPartnerProperties partnerProperties, Clock clock) {
        this.userRepository = Objects.requireNonNull(userRepository);
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.poolRepository = Objects.requireNonNull(poolRepository);
        this.historyRepository = Objects.requireNonNull(historyRepository);
        this.assignmentProperties = Objects.requireNonNull(assignmentProperties);
        this.partnerProperties = Objects.requireNonNull(partnerProperties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public ManagerDeliveryOfferResponse createManagerOffer(
            Long orderId, Long deliveryPartnerId, AuthenticatedUser principal) {
        requirePositive(orderId, "INVALID_ORDER_ID", "Order ID must be a positive integer");
        requirePositive(deliveryPartnerId, "INVALID_DELIVERY_PARTNER_ID",
                "Delivery partner ID must be a positive integer");

        User manager = lockAndValidateManager(principal);
        Order order = orderRepository.findByIdAndRestaurantOwnerIdForUpdate(orderId, manager.getId())
                .orElseThrow(ManagerDeliveryDispatchService::orderNotFound);
        String orderStatus = order.getStatus();
        if (!OrderStatus.READY_FOR_PICKUP.name().equals(orderStatus)
                && !OrderStatus.ASSIGNED.name().equals(orderStatus)) {
            throw conflict("ORDER_NOT_READY_FOR_PICKUP", "Order is not eligible for a delivery offer");
        }

        // Lock order before partner (the same order is used by future dispatch mutations).
        DeliveryPartner partner = partnerRepository.findByIdForUpdate(deliveryPartnerId)
                .orElseThrow(ManagerDeliveryDispatchService::partnerNotFound);
        validatePartner(partner);

        if (assignmentRepository.findActiveByOrderIdForUpdate(orderId).isPresent()) {
            throw conflict("ORDER_ALREADY_ASSIGNED", "The order already has an active delivery assignment");
        }
        List<DeliveryAssignment> partnerAssignments =
                assignmentRepository.findActiveByPartnerIdForUpdate(partner.getId());
        if (!partnerAssignments.isEmpty()) {
            throw conflict("DELIVERY_PARTNER_BUSY", "The delivery partner already has an active assignment");
        }

        List<DeliveryAssignment> attempts = assignmentRepository
                .findAllByOrder_IdOrderByAttemptNoAscIdAsc(orderId);
        int attemptNo = nextAttemptNumber(attempts);
        if (OrderStatus.READY_FOR_PICKUP.name().equals(orderStatus) && attemptNo != 1) {
            throw conflict("ORDER_ASSIGNMENT_HISTORY_INCONSISTENT",
                    "A ready order already has delivery assignment history");
        }

        LocalDateTime eventAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        LocalDateTime deadline = eventAt.plusSeconds(assignmentProperties.getResponseTimeoutSeconds());
        DeliveryAssignment assignment = DeliveryAssignment.createAttempt(order, partner, attemptNo,
                DeliveryAssignmentSource.MANAGER, eventAt, deadline);

        // The order is locked first, and this pool row is locked after assignment checks.
        // Closing it and creating the private offer are committed or rolled back together.
        DeliveryOrderPool openPool = poolRepository.findOpenByOrderIdForUpdate(orderId).orElse(null);
        if (openPool != null) {
            openPool.close(eventAt);
        }

        if (OrderStatus.READY_FOR_PICKUP.name().equals(orderStatus)) {
            order.assignDelivery(eventAt);
        }
        DeliveryAssignment saved = assignmentRepository.saveAndFlush(assignment);

        if (OrderStatus.READY_FOR_PICKUP.name().equals(orderStatus)) {
            historyRepository.saveAndFlush(OrderStatusHistory.create(order, OrderStatus.READY_FOR_PICKUP.name(),
                    OrderStatus.ASSIGNED.name(), manager, RESTAURANT_ROLE, null, eventAt));
        }

        return new ManagerDeliveryOfferResponse(saved.getId(), order.getId(), partner.getId(), saved.getStatus(),
                saved.getAttemptNo(), saved.getResponseDeadlineAt(), saved.getCreatedAt());
    }

    private User lockAndValidateManager(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        User manager = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED", "Authentication is required"));
        if (manager.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active account is required");
        }
        boolean hasManagerRole = manager.getRoles().stream().map(Role::getName)
                .anyMatch(RESTAURANT_ROLE::equals);
        if (!hasManagerRole) {
            throw new ApiException(HttpStatus.FORBIDDEN, "RESTAURANT_ROLE_REQUIRED",
                    "The authenticated account does not have the required role");
        }
        return manager;
    }

    private void validatePartner(DeliveryPartner partner) {
        if (!APPROVED.equals(partner.getStatus())) {
            throw conflict("DELIVERY_PARTNER_NOT_APPROVED", "The delivery partner is not approved");
        }
        if (!partner.isAvailable()) {
            throw conflict("DELIVERY_PARTNER_UNAVAILABLE", "The delivery partner is not online and available");
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        LocalDateTime updatedAt = partner.getLocationUpdatedAt();
        LocalDateTime freshnessCutoff = now.minusSeconds(partnerProperties.getLocationMaxAgeSeconds());
        if (partner.getCurrentLocation() == null || updatedAt == null
                || updatedAt.isBefore(freshnessCutoff) || updatedAt.isAfter(now)) {
            throw conflict("DELIVERY_PARTNER_LOCATION_STALE", "The delivery partner location is missing or stale");
        }
    }

    private static int nextAttemptNumber(List<DeliveryAssignment> attempts) {
        int highest = 0;
        for (DeliveryAssignment attempt : attempts) {
            Integer attemptNo = attempt.getAttemptNo();
            if (attemptNo == null || attemptNo <= 0) {
                throw conflict("ORDER_ASSIGNMENT_HISTORY_INCONSISTENT",
                        "The order has an invalid delivery attempt number");
            }
            highest = Math.max(highest, attemptNo);
        }
        try {
            return Math.addExact(highest, 1);
        } catch (ArithmeticException overflow) {
            throw conflict("DELIVERY_ATTEMPT_LIMIT_REACHED", "No further delivery attempts are available");
        }
    }

    private static void requirePositive(Long value, String code, String message) {
        if (value == null || value <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, code, message);
        }
    }

    private static ApiException orderNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order was not found");
    }

    private static ApiException partnerNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_PARTNER_NOT_FOUND", "Delivery partner was not found");
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
