package com.fooddelivery.service.delivery;

import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeliveryPartnerOfferService {
    private static final String PARTNER_ROLE = "DELIVERY_PARTNER";
    private static final String APPROVED = "APPROVED";
    private static final int MAX_PAGE_SIZE = 50;
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final UserRepository userRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final OrderRepository orderRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final Clock clock;

    public DeliveryPartnerOfferService(UserRepository userRepository, DeliveryPartnerRepository partnerRepository,
            OrderRepository orderRepository, DeliveryAssignmentRepository assignmentRepository, Clock clock) {
        this.userRepository = Objects.requireNonNull(userRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public PageResponse<DeliveryPartnerOfferResponse> listMyOffers(int page, int size, AuthenticatedUser principal) {
        validatePagination(page, size);
        User user = loadActivePartnerUser(principal);
        if (partnerRepository.findByUser_Id(user.getId()).isEmpty()) {
            throw offerNotFound();
        }
        LocalDateTime now = now();
        Page<DeliveryPartnerOfferResponse> offers = assignmentRepository.findPendingOffersByPartnerUserId(
                user.getId(), now, PageRequest.of(page, size));
        return PageResponse.from(offers);
    }

    @Transactional
    public DeliveryPartnerOfferResponse accept(Long assignmentId, AuthenticatedUser principal) {
        User user = lockActivePartnerUser(principal);
        LockedOffer locked = lockOffer(assignmentId, user.getId());
        DeliveryAssignment assignment = locked.assignment();
        requireAssigned(assignment);
        requireOrderDispatchable(locked.order());
        LocalDateTime now = now();
        requireNotExpired(assignment, now);

        DeliveryPartner partner = locked.partner();
        if (!APPROVED.equals(partner.getStatus())) {
            throw conflict("DELIVERY_PARTNER_NOT_APPROVED", "The delivery partner is not approved");
        }
        if (!partner.isAvailable()) {
            throw conflict("DELIVERY_PARTNER_UNAVAILABLE", "The delivery partner is not available");
        }
        DeliveryAssignment activeForOrder = assignmentRepository
                .findActiveByOrderIdForUpdate(locked.order().getId()).orElse(null);
        if (activeForOrder == null || !assignment.getId().equals(activeForOrder.getId())) {
            throw conflict("ORDER_ASSIGNMENT_CHANGED", "The order assignment is no longer active");
        }
        List<DeliveryAssignment> activeAssignments =
                assignmentRepository.findActiveByPartnerIdForUpdate(partner.getId());
        if (activeAssignments.stream().anyMatch(active -> !assignment.getId().equals(active.getId()))) {
            throw conflict("DELIVERY_PARTNER_BUSY", "The delivery partner already has another active assignment");
        }

        assignment.accept(now);
        assignmentRepository.flush();
        return response(assignment);
    }

    @Transactional
    public DeliveryPartnerOfferResponse decline(Long assignmentId, String reason, AuthenticatedUser principal) {
        User user = lockActivePartnerUser(principal);
        LockedOffer locked = lockOffer(assignmentId, user.getId());
        DeliveryAssignment assignment = locked.assignment();
        requireAssigned(assignment);
        requireOrderDispatchable(locked.order());
        Instant capturedInstant = clock.instant();
        LocalDateTime eventAt = LocalDateTime.ofInstant(capturedInstant, MARKET_ZONE);
        requireNotExpired(assignment, eventAt);
        if (reason != null && reason.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECLINE_REASON",
                    "Decline reason must be omitted or contain nonblank text");
        }
        if (reason != null && reason.length() > 255) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECLINE_REASON",
                    "Decline reason must be at most 255 characters");
        }
        assignment.decline(eventAt, reason == null ? null : reason.trim());
        assignmentRepository.flush();
        return response(assignment);
    }

    private LockedOffer lockOffer(Long assignmentId, Long userId) {
        requirePositive(assignmentId, "INVALID_ASSIGNMENT_ID", "Assignment ID must be positive");
        // This scoped, nonlocking lookup only discovers the order ID. Ownership is rechecked under lock below.
        Long orderId = assignmentRepository.findOrderIdByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliveryPartnerOfferService::offerNotFound);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(DeliveryPartnerOfferService::offerNotFound);
        DeliveryPartner partner = partnerRepository.findByUserIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerOfferService::offerNotFound);
        DeliveryAssignment assignment = assignmentRepository.findByIdAndPartnerUserIdForUpdate(assignmentId, userId)
                .orElseThrow(DeliveryPartnerOfferService::offerNotFound);
        if (!orderId.equals(assignment.getOrder().getId())) {
            throw offerNotFound();
        }
        return new LockedOffer(order, partner, assignment);
    }

    private User loadActivePartnerUser(AuthenticatedUser principal) {
        Long userId = principalUserId(principal);
        User user = userRepository.findByIdWithRoles(userId).orElseThrow(DeliveryPartnerOfferService::unauthenticated);
        validatePartnerUser(user);
        return user;
    }

    private User lockActivePartnerUser(AuthenticatedUser principal) {
        Long userId = principalUserId(principal);
        User user = userRepository.findByIdForUpdate(userId).orElseThrow(DeliveryPartnerOfferService::unauthenticated);
        validatePartnerUser(user);
        return user;
    }

    private static void validatePartnerUser(User user) {
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active account is required");
        }
        if (user.getRoles().stream().map(Role::getName).noneMatch(PARTNER_ROLE::equals)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_ROLE_REQUIRED",
                    "The authenticated account does not have the required role");
        }
    }

    private static Long principalUserId(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw unauthenticated();
        }
        return principal.getUserId();
    }

    private static void requireAssigned(DeliveryAssignment assignment) {
        if (!DeliveryAssignmentStatus.ASSIGNED.name().equals(assignment.getStatus())) {
            throw conflict("DELIVERY_OFFER_NOT_ACTIONABLE", "The delivery offer is no longer actionable");
        }
    }

    private static void requireNotExpired(DeliveryAssignment assignment, LocalDateTime now) {
        LocalDateTime deadline = assignment.getResponseDeadlineAt();
        if (deadline == null || !now.isBefore(deadline)) {
            throw conflict("DELIVERY_OFFER_EXPIRED", "The delivery offer has expired");
        }
    }

    private static void requireOrderDispatchable(Order order) {
        if (!OrderStatus.ASSIGNED.name().equals(order.getStatus())) {
            throw conflict("ORDER_NOT_DISPATCHABLE", "The order is no longer awaiting delivery-partner acceptance");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
    }

    private static DeliveryPartnerOfferResponse response(DeliveryAssignment assignment) {
        return new DeliveryPartnerOfferResponse(assignment.getId(), assignment.getOrder().getId(),
                assignment.getStatus(), assignment.getAttemptNo(), assignment.getAssignedAt(),
                assignment.getResponseDeadlineAt(), assignment.getAcceptedAt(), assignment.getDeclinedAt());
    }

    private static void validatePagination(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page must be nonnegative and size must be between 1 and 50");
        }
    }

    private static void requirePositive(Long value, String code, String message) {
        if (value == null || value <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, code, message);
        }
    }

    private static ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
    }

    private static ApiException offerNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_OFFER_NOT_FOUND", "Delivery offer was not found");
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    private record LockedOffer(Order order, DeliveryPartner partner, DeliveryAssignment assignment) { }
}
