package com.fooddelivery.service.delivery;

import com.fooddelivery.dto.delivery.DeliveryPickupResponse;
import com.fooddelivery.dto.delivery.DeliveryCompletionResponse;
import com.fooddelivery.dto.delivery.DeliveryFailureResponse;
import com.fooddelivery.dto.delivery.DeliveryFailureRequest;
import com.fooddelivery.dto.delivery.DeliveryStartResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryFailureClassification;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.OrderTransitionPolicy;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.OrderStatusHistoryRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.recovery.DeliveryFailurePersistenceService;
import com.fooddelivery.service.recovery.RecoveryTimestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Transactional delivery-partner order lifecycle actions. */
@Service
public class DeliveryPartnerLifecycleService {
    private static final String PARTNER_ROLE = "DELIVERY_PARTNER";
    private static final String APPROVED = "APPROVED";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final UserRepository userRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final OrderRepository orderRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final PaymentRepository paymentRepository;
    private final Clock clock;
    private final DeliveryFailurePersistenceService failurePersistenceService;

    @Autowired
    public DeliveryPartnerLifecycleService(UserRepository userRepository,
            DeliveryPartnerRepository partnerRepository, OrderRepository orderRepository,
            DeliveryAssignmentRepository assignmentRepository, OrderStatusHistoryRepository historyRepository,
            PaymentRepository paymentRepository, Clock clock,
            DeliveryFailurePersistenceService failurePersistenceService) {
        this.userRepository = Objects.requireNonNull(userRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.historyRepository = Objects.requireNonNull(historyRepository);
        this.paymentRepository = Objects.requireNonNull(paymentRepository);
        this.clock = Objects.requireNonNull(clock);
        this.failurePersistenceService = Objects.requireNonNull(failurePersistenceService);
    }

    /** Retains source compatibility for existing isolated callers; Spring uses the fully wired constructor. */
    public DeliveryPartnerLifecycleService(UserRepository userRepository,
            DeliveryPartnerRepository partnerRepository, OrderRepository orderRepository,
            DeliveryAssignmentRepository assignmentRepository, OrderStatusHistoryRepository historyRepository,
            PaymentRepository paymentRepository, Clock clock) {
        this.userRepository = Objects.requireNonNull(userRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.historyRepository = Objects.requireNonNull(historyRepository);
        this.paymentRepository = Objects.requireNonNull(paymentRepository);
        this.clock = Objects.requireNonNull(clock);
        this.failurePersistenceService = null;
    }

    @Transactional
    public DeliveryPickupResponse confirmPickup(Long assignmentId, AuthenticatedUser principal) {
        long userId = principalUserId(principal);
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::unauthenticated);
        validateActivePartnerUser(user);
        requirePositive(assignmentId);

        // This scoped nonlocking lookup discovers the order only; ownership is rechecked under lock below.
        Long orderId = assignmentRepository.findOrderIdByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);

        DeliveryPartner partner = partnerRepository.findByUserIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (partner.getUser() == null || !Objects.equals(partner.getUser().getId(), userId)) {
            throw assignmentNotFound();
        }
        if (!APPROVED.equals(partner.getStatus())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_APPROVED",
                    "An approved delivery-partner profile is required");
        }

        DeliveryAssignment assignment = assignmentRepository.findByIdAndPartnerUserIdForUpdate(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (!orderId.equals(order.getId()) || assignment.getOrder() == null
                || !orderId.equals(assignment.getOrder().getId())
                || assignment.getPartner() == null
                || !Objects.equals(assignment.getPartner().getId(), partner.getId())) {
            throw assignmentNotFound();
        }
        if (assignment.getAssignmentSource() != DeliveryAssignmentSource.MANAGER
                && assignment.getAssignmentSource() != DeliveryAssignmentSource.OPEN_POOL) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", "The delivery assignment cannot be picked up");
        }
        if (!DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment.getStatus())) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", "The delivery assignment is not accepted");
        }
        if (!OrderStatus.ASSIGNED.name().equals(order.getStatus())) {
            throw conflict("ORDER_NOT_READY_FOR_PICKUP", "The order is not awaiting pickup");
        }

        LocalDateTime eventAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        String previousStatus = order.getStatus();
        assignment.markPickedUp(eventAt);
        order.markPickedUp(eventAt);
        assignmentRepository.flush();
        OrderStatusHistory history = OrderStatusHistory.create(order, previousStatus, order.getStatus(), user,
                PARTNER_ROLE, null, eventAt);
        historyRepository.saveAndFlush(history);

        return new DeliveryPickupResponse(assignment.getId(), order.getId(), assignment.getStatus(),
                order.getStatus(), assignment.getPickedUpAt());
    }

    @Transactional
    public DeliveryStartResponse startDelivery(Long assignmentId, AuthenticatedUser principal) {
        long userId = principalUserId(principal);
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::unauthenticated);
        validateActivePartnerUser(user);
        requirePositive(assignmentId);

        // This scoped nonlocking lookup discovers the order only; ownership is rechecked under lock below.
        Long orderId = assignmentRepository.findOrderIdByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);

        DeliveryPartner partner = partnerRepository.findByUserIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (partner.getUser() == null || !Objects.equals(partner.getUser().getId(), userId)) {
            throw assignmentNotFound();
        }
        if (!APPROVED.equals(partner.getStatus())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_APPROVED",
                    "An approved delivery-partner profile is required");
        }

        DeliveryAssignment assignment = assignmentRepository.findByIdAndPartnerUserIdForUpdate(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (!orderId.equals(order.getId()) || assignment.getOrder() == null
                || !orderId.equals(assignment.getOrder().getId())
                || assignment.getPartner() == null
                || !Objects.equals(assignment.getPartner().getId(), partner.getId())) {
            throw assignmentNotFound();
        }
        if (assignment.getAssignmentSource() != DeliveryAssignmentSource.MANAGER
                && assignment.getAssignmentSource() != DeliveryAssignmentSource.OPEN_POOL) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                    "The delivery assignment cannot start delivery");
        }
        DeliveryAssignmentStatus assignmentStatus;
        try {
            assignmentStatus = DeliveryAssignmentStatus.valueOf(assignment.getStatus());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                    "The delivery assignment is not picked up");
        }
        if (assignmentStatus != DeliveryAssignmentStatus.PICKED_UP || !assignmentStatus.isActive()) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                    "The delivery assignment is not picked up");
        }
        if (!OrderStatus.PICKED_UP.name().equals(order.getStatus())) {
            throw conflict("ORDER_NOT_READY_FOR_DELIVERY", "The order is not ready to start delivery");
        }

        LocalDateTime eventAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        String previousStatus = order.getStatus();
        // The assignment model has no OUT_FOR_DELIVERY state; PICKED_UP remains its active state.
        order.markOutForDelivery(eventAt);
        assignmentRepository.flush();
        OrderStatusHistory history = OrderStatusHistory.create(order, previousStatus, order.getStatus(), user,
                PARTNER_ROLE, null, eventAt);
        historyRepository.saveAndFlush(history);

        return new DeliveryStartResponse(assignment.getId(), order.getId(), assignment.getStatus(),
                order.getStatus(), eventAt);
    }

    @Transactional
    public DeliveryCompletionResponse completeDelivery(Long assignmentId, AuthenticatedUser principal) {
        long userId = principalUserId(principal);
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::unauthenticated);
        validateActivePartnerUser(user);
        requirePositive(assignmentId);

        // This scoped nonlocking lookup discovers the order only; ownership is rechecked under lock below.
        Long orderId = assignmentRepository.findOrderIdByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);

        DeliveryPartner partner = partnerRepository.findByUserIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (partner.getUser() == null || !Objects.equals(partner.getUser().getId(), userId)) {
            throw assignmentNotFound();
        }
        if (!APPROVED.equals(partner.getStatus())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_APPROVED",
                    "An approved delivery-partner profile is required");
        }

        DeliveryAssignment assignment = assignmentRepository.findByIdAndPartnerUserIdForUpdate(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (!orderId.equals(order.getId()) || assignment.getOrder() == null
                || !orderId.equals(assignment.getOrder().getId())
                || assignment.getPartner() == null
                || !Objects.equals(assignment.getPartner().getId(), partner.getId())) {
            throw assignmentNotFound();
        }
        if (assignment.getAssignmentSource() != DeliveryAssignmentSource.MANAGER
                && assignment.getAssignmentSource() != DeliveryAssignmentSource.OPEN_POOL) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", "The delivery assignment cannot be completed");
        }
        DeliveryAssignmentStatus assignmentStatus;
        try {
            assignmentStatus = DeliveryAssignmentStatus.valueOf(assignment.getStatus());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", "The delivery assignment is not picked up");
        }
        if (assignmentStatus != DeliveryAssignmentStatus.PICKED_UP || !assignmentStatus.isActive()) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", "The delivery assignment is not picked up");
        }
        if (!OrderStatus.OUT_FOR_DELIVERY.name().equals(order.getStatus())) {
            throw conflict("ORDER_NOT_OUT_FOR_DELIVERY", "The order is not out for delivery");
        }

        Payment payment = lockAndValidateOrderPayment(order);
        if (payment.isCodPayment()) {
            try {
                payment.markCodPaid();
            } catch (IllegalStateException exception) {
                throw paymentInconsistent("COD payment cannot be settled in its current state");
            }
        }

        LocalDateTime eventAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        String previousStatus = order.getStatus();
        assignment.complete(eventAt);
        order.markDelivered(eventAt);
        paymentRepository.flush();
        OrderStatusHistory history = OrderStatusHistory.create(order, previousStatus, order.getStatus(), user,
                PARTNER_ROLE, null, eventAt);
        historyRepository.saveAndFlush(history);

        return new DeliveryCompletionResponse(assignment.getId(), order.getId(), assignment.getStatus(),
                order.getStatus(), payment.getStatus(), eventAt);
    }

    @Transactional
    public DeliveryFailureResponse reportDeliveryFailure(Long assignmentId, String reason,
            AuthenticatedUser principal) {
        return reportDeliveryFailure(assignmentId, new DeliveryFailureRequest(reason), principal);
    }

    @Transactional
    public DeliveryFailureResponse reportDeliveryFailure(Long assignmentId, DeliveryFailureRequest request,
            AuthenticatedUser principal) {
        long userId = principalUserId(principal);
        if (request == null || request.classification() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DELIVERY_FAILURE_CLASSIFICATION",
                    "A supported operational failure classification is required");
        }
        if (request.contactAttempts().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DELIVERY_CONTACT_ATTEMPT_REQUIRED",
                    "At least one delivery contact attempt must be recorded");
        }
        String failureReason = requireFailureReason(request.reason());
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::unauthenticated);
        validateActivePartnerUser(user);
        requirePositive(assignmentId);

        // Discover the order through an owner-scoped read; ownership is revalidated under the assignment lock.
        Long orderId = assignmentRepository.findOrderIdByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);

        DeliveryPartner partner = partnerRepository.findByUserIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (partner.getUser() == null || !Objects.equals(partner.getUser().getId(), userId)) {
            throw assignmentNotFound();
        }
        if (!APPROVED.equals(partner.getStatus())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_APPROVED",
                    "An approved delivery-partner profile is required");
        }

        DeliveryAssignment assignment = assignmentRepository.findByIdAndPartnerUserIdForUpdate(assignmentId, userId)
                .orElseThrow(DeliveryPartnerLifecycleService::assignmentNotFound);
        if (!orderId.equals(order.getId()) || assignment.getOrder() == null
                || !orderId.equals(assignment.getOrder().getId())
                || assignment.getPartner() == null
                || !Objects.equals(assignment.getPartner().getId(), partner.getId())) {
            throw assignmentNotFound();
        }
        if (assignment.getAssignmentSource() != DeliveryAssignmentSource.MANAGER
                && assignment.getAssignmentSource() != DeliveryAssignmentSource.OPEN_POOL) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                    "The delivery assignment cannot be reported as failed");
        }
        DeliveryAssignmentStatus assignmentStatus;
        try {
            assignmentStatus = DeliveryAssignmentStatus.valueOf(assignment.getStatus());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                    "The delivery assignment is not in progress");
        }
        if (assignmentStatus != DeliveryAssignmentStatus.PICKED_UP || !assignmentStatus.isActive()) {
            throw conflict("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                    "The delivery assignment is not in progress");
        }
        if (!OrderStatus.OUT_FOR_DELIVERY.name().equals(order.getStatus())) {
            throw conflict("ORDER_NOT_OUT_FOR_DELIVERY", "The order is not out for delivery");
        }

        Payment payment = lockAndValidateOrderPayment(order);
        LocalDateTime eventAt = RecoveryTimestamp.utc(clock.instant());
        String previousStatus = order.getStatus();
        try {
            assignment.failDeliveryAtUtc(eventAt);
            order.failDelivery(failureReason, eventAt);
        } catch (IllegalStateException exception) {
            throw conflict("DELIVERY_FAILURE_NOT_ALLOWED", "The delivery failure transition is not allowed");
        }
        if (payment.isCodPayment() && "PENDING".equals(payment.getStatus())) {
            try {
                payment.voidUnpaidCodPayment();
            } catch (IllegalStateException exception) {
                throw paymentInconsistent("Pending COD payment could not be voided");
            }
        }

        DeliveryFailurePersistenceService.RecordedFailure recorded = failurePersistenceService == null ? null
                : failurePersistenceService.record(order, assignment, user, PARTNER_ROLE, failureReason,
                        request.classification(), request.operationalNote(), request.contactAttempts(), eventAt);

        paymentRepository.flush();
        OrderStatusHistory history = OrderStatusHistory.create(order, previousStatus, order.getStatus(), user,
                PARTNER_ROLE, failureReason, eventAt);
        historyRepository.saveAndFlush(history);

        return new DeliveryFailureResponse(assignment.getId(), order.getId(), assignment.getStatus(),
                order.getStatus(), payment.getStatus(), eventAt,
                recorded == null ? null : recorded.failure().getId(),
                recorded == null ? null : recorded.recoveryCase().getId(),
                recorded == null ? null : recorded.recoveryCase().getRequestDeadlineAt());
    }

    private Payment lockAndValidateOrderPayment(Order order) {
        List<Payment> payments = "COD".equals(order.getPaymentMethod())
                ? paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(order.getId())
                : paymentRepository.findPaymentsByOrderIdForUpdateOrderByIdAsc(order.getId());
        if (payments.size() != 1) {
            throw paymentInconsistent("Expected exactly one payment for the order");
        }
        Payment payment = payments.getFirst();
        if (payment.getOrder() == null || !order.getId().equals(payment.getOrder().getId())) {
            throw paymentInconsistent("The payment does not match the order");
        }
        if ("COD".equals(order.getPaymentMethod())) {
            if (!payment.isCodPayment() || (!"PENDING".equals(payment.getStatus())
                    && !"PAID".equals(payment.getStatus()))) {
                throw paymentInconsistent("COD payment is not in a settleable state");
            }
        } else if (!"DEMO".equals(order.getPaymentMethod()) || !payment.isSimulatedDemoPayment()) {
            throw paymentInconsistent("The order does not have a successful simulated demo payment");
        }
        return payment;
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

    private static long principalUserId(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw unauthenticated();
        }
        return principal.getUserId();
    }

    private static void requirePositive(Long assignmentId) {
        if (assignmentId == null || assignmentId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ASSIGNMENT_ID",
                    "Assignment ID must be a positive integer");
        }
    }

    private static String requireFailureReason(String reason) {
        try {
            return OrderTransitionPolicy.requireReason(reason);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DELIVERY_FAILURE_REASON",
                    "A nonblank failure reason of at most 255 characters is required");
        }
    }

    private static ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
    }

    private static ApiException assignmentNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_ASSIGNMENT_NOT_FOUND",
                "Delivery assignment was not found");
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    private static ApiException paymentInconsistent(String message) {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_PAYMENT_INCONSISTENT", message);
    }
}
