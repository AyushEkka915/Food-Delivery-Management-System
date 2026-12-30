package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.dto.delivery.DeliveryPickupResponse;
import com.fooddelivery.dto.delivery.DeliveryCompletionResponse;
import com.fooddelivery.dto.delivery.DeliveryContactAttemptRequest;
import com.fooddelivery.dto.delivery.DeliveryFailureRequest;
import com.fooddelivery.dto.delivery.DeliveryFailureResponse;
import com.fooddelivery.dto.delivery.DeliveryStartResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryContactMethod;
import com.fooddelivery.entity.DeliveryContactOutcome;
import com.fooddelivery.entity.DeliveryFailureClassification;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.Restaurant;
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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DeliveryPartnerLifecycleServiceTest {
    private static final long USER_ID = 501L;
    private static final long PARTNER_ID = 502L;
    private static final long ORDER_ID = 503L;
    private static final long ASSIGNMENT_ID = 504L;
    private static final LocalDateTime ACCEPTED_AT = LocalDateTime.of(2026, 11, 3, 15, 20);
    private static final LocalDateTime PICKED_UP_AT = LocalDateTime.of(2026, 11, 3, 15, 30);
    private static final LocalDateTime COMPLETED_AT = LocalDateTime.of(2026, 11, 3, 15, 40);
    private static final LocalDateTime FAILURE_TIME_UTC = LocalDateTime.of(2026, 11, 3, 10, 10);

    @Mock private UserRepository userRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private OrderStatusHistoryRepository historyRepository;
    @Mock private PaymentRepository paymentRepository;

    private DeliveryPartnerLifecycleService service;
    private User user;
    private DeliveryPartner partner;
    private Order order;
    private DeliveryAssignment assignment;
    private AuthenticatedUser principal;

    @BeforeEach
    void setUp() {
        Role role = org.mockito.Mockito.mock(Role.class);
        lenient().when(role.getName()).thenReturn("DELIVERY_PARTNER");
        user = org.mockito.Mockito.mock(User.class);
        lenient().when(user.getId()).thenReturn(USER_ID);
        lenient().when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        lenient().when(user.getRoles()).thenReturn(Set.of(role));
        principal = org.mockito.Mockito.mock(AuthenticatedUser.class);
        lenient().when(principal.getUserId()).thenReturn(USER_ID);

        partner = DeliveryPartner.create(user, "BIKE", "TEST-501");
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        ReflectionTestUtils.setField(partner, "status", "APPROVED");

        order = Order.create("PICKUP-503", org.mockito.Mockito.mock(User.class),
                org.mockito.Mockito.mock(Restaurant.class), null, Map.of("line1", "snapshot"), null,
                BigDecimal.ZERO, BigDecimal.ZERO, "COD");
        order.confirm(ACCEPTED_AT.minusMinutes(5));
        order.startPreparation(ACCEPTED_AT.minusMinutes(4));
        order.markReadyForPickup(ACCEPTED_AT.minusMinutes(3));
        order.assignDelivery(ACCEPTED_AT.minusMinutes(2));
        ReflectionTestUtils.setField(order, "id", ORDER_ID);

        assignment = acceptedAttempt(DeliveryAssignmentSource.MANAGER);
        service = new DeliveryPartnerLifecycleService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, historyRepository, paymentRepository,
                Clock.fixed(Instant.parse("2026-11-03T10:00:00Z"), ZoneId.of("UTC")));

        lenient().when(userRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        lenient().when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(ORDER_ID));
        lenient().when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        lenient().when(partnerRepository.findByUserIdForUpdate(USER_ID)).thenReturn(Optional.of(partner));
        lenient().when(assignmentRepository.findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(assignment));
    }

    @Test
    void pickupForManagerOfferTransitionsAssignmentAndOrderAndWritesOneHistoryEvent() {
        assertPickup(DeliveryAssignmentSource.MANAGER);
    }

    @Test
    void pickupForOpenPoolClaimTransitionsAssignmentAndOrder() {
        assignment = acceptedAttempt(DeliveryAssignmentSource.OPEN_POOL);
        when(assignmentRepository.findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(assignment));
        assertPickup(DeliveryAssignmentSource.OPEN_POOL);
    }

    @Test
    void missingOrForeignAssignmentUsesSameNotFoundError() {
        when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.empty());
        assertCode("DELIVERY_ASSIGNMENT_NOT_FOUND", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
        verify(orderRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void rejectsInactiveAccountAndWrongDatabaseRole() {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertCode("ACCOUNT_INACTIVE", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customer = org.mockito.Mockito.mock(Role.class);
        when(customer.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customer));
        assertCode("DELIVERY_PARTNER_ROLE_REQUIRED", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
    }

    @Test
    void rejectsUnapprovedPartner() {
        ReflectionTestUtils.setField(partner, "status", "PENDING");
        assertCode("DELIVERY_PARTNER_NOT_APPROVED", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
        verify(assignmentRepository, never()).findByIdAndPartnerUserIdForUpdate(any(), any());
    }

    @Test
    void rejectsAssignmentNotAcceptedAndRepeatedPickup() {
        ReflectionTestUtils.setField(assignment, "status", "ASSIGNED");
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
        ReflectionTestUtils.setField(assignment, "status", "PICKED_UP");
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
    }

    @Test
    void rejectsOrderNotAssignedAndInconsistentAssociation() {
        ReflectionTestUtils.setField(order, "status", "CANCELLED");
        assertCode("ORDER_NOT_READY_FOR_PICKUP", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
        ReflectionTestUtils.setField(order, "status", "ASSIGNED");
        ReflectionTestUtils.setField(assignment, "order", null);
        assertCode("DELIVERY_ASSIGNMENT_NOT_FOUND", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
    }

    @Test
    void rejectsUnsupportedAssignmentSource() {
        ReflectionTestUtils.setField(assignment, "assignmentSource", null);
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", () -> service.confirmPickup(ASSIGNMENT_ID, principal));
    }

    @Test
    void historyPersistenceFailurePropagates() {
        org.mockito.Mockito.doThrow(new IllegalStateException("history failure"))
                .when(historyRepository).saveAndFlush(any(OrderStatusHistory.class));
        assertThrows(IllegalStateException.class, () -> service.confirmPickup(ASSIGNMENT_ID, principal));
        verify(historyRepository).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void lockSuffixIsOrderThenPartnerThenScopedAssignment() {
        service.confirmPickup(ASSIGNMENT_ID, principal);
        org.mockito.InOrder locks = inOrder(userRepository, orderRepository, partnerRepository, assignmentRepository);
        locks.verify(userRepository).findByIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID);
        locks.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        locks.verify(partnerRepository).findByUserIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID);
    }

    @Test
    void startDeliveryForManagerAssignmentAdvancesOrderAndWritesOneHistoryEvent() {
        preparePickedUpState();

        DeliveryStartResponse response = service.startDelivery(ASSIGNMENT_ID, principal);

        assertEquals(ASSIGNMENT_ID, response.assignmentId());
        assertEquals(ORDER_ID, response.orderId());
        assertEquals("PICKED_UP", response.assignmentStatus());
        assertEquals("OUT_FOR_DELIVERY", response.orderStatus());
        assertEquals(PICKED_UP_AT, response.startedAt());
        assertEquals("PICKED_UP", assignment.getStatus());
        assertEquals(true, com.fooddelivery.entity.DeliveryAssignmentStatus.valueOf(assignment.getStatus()).isActive());
        assertEquals("OUT_FOR_DELIVERY", order.getStatus());
        assertEquals(DeliveryAssignmentSource.MANAGER, assignment.getAssignmentSource());

        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(history.capture());
        assertEquals("PICKED_UP", history.getValue().getFromStatus());
        assertEquals("OUT_FOR_DELIVERY", history.getValue().getToStatus());
        assertEquals(user, history.getValue().getChangedBy());
        assertEquals("DELIVERY_PARTNER", history.getValue().getActorRole());
        assertEquals(response.startedAt(), history.getValue().getCreatedAt());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
        verify(assignmentRepository).flush();
        verify(assignmentRepository, never()).save(any(DeliveryAssignment.class));
    }

    @Test
    void startDeliveryPreservesOpenPoolAssignmentStatusAndSource() {
        assignment = acceptedAttempt(DeliveryAssignmentSource.OPEN_POOL);
        order.markPickedUp(PICKED_UP_AT);
        assignment.markPickedUp(PICKED_UP_AT);
        when(assignmentRepository.findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(assignment));

        DeliveryStartResponse response = service.startDelivery(ASSIGNMENT_ID, principal);

        assertEquals("OUT_FOR_DELIVERY", response.orderStatus());
        assertEquals("PICKED_UP", response.assignmentStatus());
        assertEquals(DeliveryAssignmentSource.OPEN_POOL, assignment.getAssignmentSource());
        assertEquals(true, com.fooddelivery.entity.DeliveryAssignmentStatus.valueOf(assignment.getStatus()).isActive());
    }

    @Test
    void startDeliveryRejectsWrongAssignmentOrOrderStateAndRepeatedCalls() {
        preparePickedUpState();
        ReflectionTestUtils.setField(assignment, "status", "ACCEPTED");
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", () -> service.startDelivery(ASSIGNMENT_ID, principal));

        ReflectionTestUtils.setField(assignment, "status", "PICKED_UP");
        ReflectionTestUtils.setField(order, "status", "ASSIGNED");
        assertCode("ORDER_NOT_READY_FOR_DELIVERY", () -> service.startDelivery(ASSIGNMENT_ID, principal));

        ReflectionTestUtils.setField(order, "status", "PICKED_UP");
        service.startDelivery(ASSIGNMENT_ID, principal);
        assertCode("ORDER_NOT_READY_FOR_DELIVERY", () -> service.startDelivery(ASSIGNMENT_ID, principal));
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void startDeliveryRevalidatesActiveUserDatabaseRoleAndPartnerApproval() {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertCode("ACCOUNT_INACTIVE", () -> service.startDelivery(ASSIGNMENT_ID, principal));

        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customer = org.mockito.Mockito.mock(Role.class);
        when(customer.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customer));
        assertCode("DELIVERY_PARTNER_ROLE_REQUIRED", () -> service.startDelivery(ASSIGNMENT_ID, principal));

        Role partnerRole = org.mockito.Mockito.mock(Role.class);
        when(partnerRole.getName()).thenReturn("DELIVERY_PARTNER");
        when(user.getRoles()).thenReturn(Set.of(partnerRole));
        ReflectionTestUtils.setField(partner, "status", "PENDING");
        assertCode("DELIVERY_PARTNER_NOT_APPROVED", () -> service.startDelivery(ASSIGNMENT_ID, principal));
    }

    @Test
    void startDeliveryUsesThePickupLockOrderAndRejectsMissingOrForeignAssignment() {
        preparePickedUpState();
        service.startDelivery(ASSIGNMENT_ID, principal);
        org.mockito.InOrder locks = inOrder(userRepository, orderRepository, partnerRepository, assignmentRepository);
        locks.verify(userRepository).findByIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID);
        locks.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        locks.verify(partnerRepository).findByUserIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID);

        when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.empty());
        assertCode("DELIVERY_ASSIGNMENT_NOT_FOUND", () -> service.startDelivery(ASSIGNMENT_ID, principal));
    }

    @Test
    void startDeliveryHistoryFailurePropagates() {
        preparePickedUpState();
        org.mockito.Mockito.doThrow(new IllegalStateException("history failure"))
                .when(historyRepository).saveAndFlush(any(OrderStatusHistory.class));

        assertThrows(IllegalStateException.class, () -> service.startDelivery(ASSIGNMENT_ID, principal));
        assertEquals("OUT_FOR_DELIVERY", order.getStatus());
    }

    @Test
    void completeDeliverySettlesPendingCodAndPersistsOneConsistentCompletionEvent() {
        prepareOutForDeliveryState();
        Payment payment = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        DeliveryCompletionResponse response = service.completeDelivery(ASSIGNMENT_ID, principal);

        assertEquals(ASSIGNMENT_ID, response.assignmentId());
        assertEquals(ORDER_ID, response.orderId());
        assertEquals("COMPLETED", response.assignmentStatus());
        assertEquals("DELIVERED", response.orderStatus());
        assertEquals("PAID", response.paymentStatus());
        assertEquals(COMPLETED_AT, response.completedAt());
        assertEquals("COMPLETED", assignment.getStatus());
        assertEquals("DELIVERED", order.getStatus());
        assertEquals("PAID", payment.getStatus());
        assertEquals(COMPLETED_AT, assignment.getDeliveredAt());
        assertEquals(COMPLETED_AT, order.getDeliveredAt());

        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(history.capture());
        assertEquals("OUT_FOR_DELIVERY", history.getValue().getFromStatus());
        assertEquals("DELIVERED", history.getValue().getToStatus());
        assertEquals(user, history.getValue().getChangedBy());
        assertEquals("DELIVERY_PARTNER", history.getValue().getActorRole());
        assertEquals(response.completedAt(), history.getValue().getCreatedAt());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
        verify(paymentRepository).flush();
    }

    @Test
    void alreadyPaidCodIsAcceptedWithoutChangingPaymentAgain() {
        prepareOutForDeliveryState();
        Payment payment = pendingCodPayment();
        payment.markCodPaid();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        DeliveryCompletionResponse response = service.completeDelivery(ASSIGNMENT_ID, principal);

        assertEquals("PAID", payment.getStatus());
        assertEquals("PAID", response.paymentStatus());
        assertEquals("DELIVERED", order.getStatus());
        verify(paymentRepository).flush();
    }

    @Test
    void voidedPaymentAndUnexpectedPaymentStatesRejectCompletionBeforeMutation() {
        prepareOutForDeliveryState();
        Payment voided = pendingCodPayment();
        voided.voidUnpaidCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(voided));

        assertCode("ORDER_PAYMENT_INCONSISTENT", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        assertEquals("OUT_FOR_DELIVERY", order.getStatus());
        assertEquals("PICKED_UP", assignment.getStatus());
        assertEquals("VOID", voided.getStatus());
        verify(historyRepository, never()).saveAndFlush(any());

        Payment unexpected = pendingCodPayment();
        ReflectionTestUtils.setField(unexpected, "status", "FAILED");
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(unexpected));
        assertCode("ORDER_PAYMENT_INCONSISTENT", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        assertEquals("OUT_FOR_DELIVERY", order.getStatus());
        assertEquals("PICKED_UP", assignment.getStatus());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void missingDuplicateOrNonCodPaymentIsRejected() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of());
        assertCode("ORDER_PAYMENT_INCONSISTENT", () -> service.completeDelivery(ASSIGNMENT_ID, principal));

        Payment first = pendingCodPayment();
        Payment second = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(first, second));
        assertCode("ORDER_PAYMENT_INCONSISTENT", () -> service.completeDelivery(ASSIGNMENT_ID, principal));

        ReflectionTestUtils.setField(order, "paymentMethod", "CARD");
        assertCode("ORDER_PAYMENT_INCONSISTENT", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        assertEquals("OUT_FOR_DELIVERY", order.getStatus());
        assertEquals("PICKED_UP", assignment.getStatus());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void completionRejectsWrongStatesMismatchedAssociationAndRepeatedRequest() {
        prepareOutForDeliveryState();
        Payment payment = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        ReflectionTestUtils.setField(assignment, "status", "ACCEPTED");
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        ReflectionTestUtils.setField(assignment, "status", "PICKED_UP");
        ReflectionTestUtils.setField(order, "status", "PICKED_UP");
        assertCode("ORDER_NOT_OUT_FOR_DELIVERY", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        ReflectionTestUtils.setField(order, "status", "OUT_FOR_DELIVERY");
        ReflectionTestUtils.setField(assignment, "order", null);
        assertCode("DELIVERY_ASSIGNMENT_NOT_FOUND", () -> service.completeDelivery(ASSIGNMENT_ID, principal));

        ReflectionTestUtils.setField(assignment, "order", order);
        service.completeDelivery(ASSIGNMENT_ID, principal);
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void paymentFlushFailurePropagates() {
        prepareOutForDeliveryState();
        Payment payment = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));
        org.mockito.Mockito.doThrow(new IllegalStateException("payment flush failure"))
                .when(paymentRepository).flush();

        assertThrows(IllegalStateException.class, () -> service.completeDelivery(ASSIGNMENT_ID, principal));
        assertEquals("PAID", payment.getStatus());
    }

    @Test
    void historyFlushFailurePropagates() {
        prepareOutForDeliveryState();
        Payment payment = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));
        org.mockito.Mockito.doThrow(new IllegalStateException("history failure"))
                .when(historyRepository).saveAndFlush(any(OrderStatusHistory.class));
        assertThrows(IllegalStateException.class, () -> service.completeDelivery(ASSIGNMENT_ID, principal));
    }

    @Test
    void completionRevalidatesActiveUserDatabaseRoleAndPartnerApproval() {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertCode("ACCOUNT_INACTIVE", () -> service.completeDelivery(ASSIGNMENT_ID, principal));

        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customer = org.mockito.Mockito.mock(Role.class);
        when(customer.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customer));
        assertCode("DELIVERY_PARTNER_ROLE_REQUIRED", () -> service.completeDelivery(ASSIGNMENT_ID, principal));

        Role partnerRole = org.mockito.Mockito.mock(Role.class);
        when(partnerRole.getName()).thenReturn("DELIVERY_PARTNER");
        when(user.getRoles()).thenReturn(Set.of(partnerRole));
        ReflectionTestUtils.setField(partner, "status", "PENDING");
        assertCode("DELIVERY_PARTNER_NOT_APPROVED", () -> service.completeDelivery(ASSIGNMENT_ID, principal));
    }

    @Test
    void completionUsesOrderPartnerAssignmentThenPaymentLockOrder() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(pendingCodPayment()));

        service.completeDelivery(ASSIGNMENT_ID, principal);

        org.mockito.InOrder locks = inOrder(userRepository, orderRepository, partnerRepository,
                assignmentRepository, paymentRepository);
        locks.verify(userRepository).findByIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID);
        locks.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        locks.verify(partnerRepository).findByUserIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID);
        locks.verify(paymentRepository).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID);
    }

    @Test
    void failureWithPendingCodClosesAttemptVoidsPaymentAndPersistsOneReasonedHistoryEvent() {
        prepareOutForDeliveryState();
        Payment payment = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        DeliveryFailureResponse response = service.reportDeliveryFailure(ASSIGNMENT_ID,
                failureRequest("  Customer could not be reached  "), principal);

        assertEquals(ASSIGNMENT_ID, response.assignmentId());
        assertEquals(ORDER_ID, response.orderId());
        assertEquals("DELIVERY_FAILED", response.assignmentStatus());
        assertEquals("DELIVERY_FAILED", response.orderStatus());
        assertEquals("VOID", response.paymentStatus());
        assertEquals(FAILURE_TIME_UTC, response.failedAt());
        assertEquals("DELIVERY_FAILED", assignment.getStatus());
        assertEquals(false, DeliveryAssignmentStatus.valueOf(assignment.getStatus()).isActive());
        assertEquals(DeliveryAssignmentSource.MANAGER, assignment.getAssignmentSource());
        assertEquals(1, assignment.getAttemptNo());
        assertEquals("DELIVERY_FAILED", order.getStatus());
        assertEquals("VOID", payment.getStatus());

        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(history.capture());
        assertEquals("OUT_FOR_DELIVERY", history.getValue().getFromStatus());
        assertEquals("DELIVERY_FAILED", history.getValue().getToStatus());
        assertEquals(user, history.getValue().getChangedBy());
        assertEquals("DELIVERY_PARTNER", history.getValue().getActorRole());
        assertEquals("Customer could not be reached", history.getValue().getNote());
        assertEquals(response.failedAt(), history.getValue().getCreatedAt());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
        verify(paymentRepository).flush();
    }

    @Test
    void failureWithPaidCodPreservesPaymentAndOpenPoolSource() {
        assignment = acceptedAttempt(DeliveryAssignmentSource.OPEN_POOL);
        order.markPickedUp(PICKED_UP_AT);
        assignment.markPickedUp(PICKED_UP_AT);
        order.markOutForDelivery(PICKED_UP_AT);
        ReflectionTestUtils.setField(assignment, "id", ASSIGNMENT_ID);
        Payment payment = pendingCodPayment();
        payment.markCodPaid();
        when(assignmentRepository.findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(assignment));
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        DeliveryFailureResponse response = service.reportDeliveryFailure(ASSIGNMENT_ID,
                failureRequest("Vehicle breakdown"), principal);

        assertEquals("PAID", payment.getStatus());
        assertEquals("PAID", response.paymentStatus());
        assertEquals("DELIVERY_FAILED", order.getStatus());
        assertEquals("DELIVERY_FAILED", assignment.getStatus());
        assertEquals(DeliveryAssignmentSource.OPEN_POOL, assignment.getAssignmentSource());
        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(history.capture());
        assertEquals("Vehicle breakdown", history.getValue().getNote());
    }

    @Test
    void failureRejectsBlankWhitespaceAndOverlongReasons() {
        for (String reason : List.of("", "   ", "x".repeat(256))) {
            assertCode("INVALID_DELIVERY_FAILURE_REASON",
                    () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest(reason), principal));
        }
        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void failureRejectsMissingForeignOrMismatchedAssignmentAndInvalidStates() {
        prepareOutForDeliveryState();
        when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.empty());
        assertCode("DELIVERY_ASSIGNMENT_NOT_FOUND",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        verify(orderRepository, never()).findByIdForUpdate(any());

        when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(ORDER_ID));
        ReflectionTestUtils.setField(assignment, "status", "ACCEPTED");
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        ReflectionTestUtils.setField(assignment, "status", "PICKED_UP");
        ReflectionTestUtils.setField(order, "status", "DELIVERED");
        assertCode("ORDER_NOT_OUT_FOR_DELIVERY",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        ReflectionTestUtils.setField(order, "status", "OUT_FOR_DELIVERY");
        ReflectionTestUtils.setField(assignment, "order", null);
        assertCode("DELIVERY_ASSIGNMENT_NOT_FOUND",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void failureRejectsInactiveWrongRoleAndUnapprovedPartner() {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertCode("ACCOUNT_INACTIVE",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customer = org.mockito.Mockito.mock(Role.class);
        when(customer.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customer));
        assertCode("DELIVERY_PARTNER_ROLE_REQUIRED",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        Role partnerRole = org.mockito.Mockito.mock(Role.class);
        when(partnerRole.getName()).thenReturn("DELIVERY_PARTNER");
        when(user.getRoles()).thenReturn(Set.of(partnerRole));
        ReflectionTestUtils.setField(partner, "status", "PENDING");
        assertCode("DELIVERY_PARTNER_NOT_APPROVED",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
    }

    @Test
    void failureRejectsMissingDuplicateNonCodVoidedAndUnsupportedPayment() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of());
        assertCode("ORDER_PAYMENT_INCONSISTENT",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));

        Payment first = pendingCodPayment();
        Payment second = pendingCodPayment();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(first, second));
        assertCode("ORDER_PAYMENT_INCONSISTENT",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));

        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(first));
        ReflectionTestUtils.setField(order, "paymentMethod", "CARD");
        assertCode("ORDER_PAYMENT_INCONSISTENT",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        ReflectionTestUtils.setField(order, "paymentMethod", "COD");
        first.voidUnpaidCodPayment();
        assertCode("ORDER_PAYMENT_INCONSISTENT",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        ReflectionTestUtils.setField(first, "status", "FAILED");
        assertCode("ORDER_PAYMENT_INCONSISTENT",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        assertEquals("OUT_FOR_DELIVERY", order.getStatus());
        assertEquals("PICKED_UP", assignment.getStatus());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void failureRejectsRepeatedRequestWithoutDuplicateHistory() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(pendingCodPayment()));
        service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal);
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Again"), principal));
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void failureRejectsUnsupportedAssignmentSource() {
        prepareOutForDeliveryState();
        ReflectionTestUtils.setField(assignment, "assignmentSource", null);
        assertCode("DELIVERY_ASSIGNMENT_NOT_ACTIONABLE",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
    }

    @Test
    void failureRejectsEmptyContactAttempts() {
        DeliveryFailureRequest request = new DeliveryFailureRequest("Reason",
                DeliveryFailureClassification.OTHER, null, List.of());

        assertCode("DELIVERY_CONTACT_ATTEMPT_REQUIRED",
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, request, principal));
        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void failurePaymentFlushExceptionPropagates() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(pendingCodPayment()));
        org.mockito.Mockito.doThrow(new IllegalStateException("payment flush failure"))
                .when(paymentRepository).flush();
        assertThrows(IllegalStateException.class,
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
    }

    @Test
    void failureHistoryExceptionPropagates() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(pendingCodPayment()));
        org.mockito.Mockito.doThrow(new IllegalStateException("history failure"))
                .when(historyRepository).saveAndFlush(any(OrderStatusHistory.class));
        assertThrows(IllegalStateException.class,
                () -> service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal));
    }

    @Test
    void failureUsesEstablishedLockOrder() {
        prepareOutForDeliveryState();
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(pendingCodPayment()));
        service.reportDeliveryFailure(ASSIGNMENT_ID, failureRequest("Reason"), principal);

        org.mockito.InOrder locks = inOrder(userRepository, orderRepository, partnerRepository,
                assignmentRepository, paymentRepository);
        locks.verify(userRepository).findByIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID);
        locks.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        locks.verify(partnerRepository).findByUserIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID);
        locks.verify(paymentRepository).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID);
    }

    private void prepareOutForDeliveryState() {
        preparePickedUpState();
        order.markOutForDelivery(PICKED_UP_AT);
        service = new DeliveryPartnerLifecycleService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, historyRepository, paymentRepository,
                Clock.fixed(Instant.parse("2026-11-03T10:10:00Z"), ZoneId.of("UTC")));
    }

    private Payment pendingCodPayment() {
        return Payment.create(order, "COD", "cod:test-503", BigDecimal.ZERO, "COD");
    }

    private DeliveryFailureRequest failureRequest(String reason) {
        DeliveryContactAttemptRequest contact = new DeliveryContactAttemptRequest(
                DeliveryContactMethod.IN_APP_MESSAGE, DeliveryContactOutcome.MESSAGE_SENT,
                "Test contact attempt recorded");
        return new DeliveryFailureRequest(reason, DeliveryFailureClassification.OTHER, null, List.of(contact));
    }

    private void preparePickedUpState() {
        order.markPickedUp(PICKED_UP_AT);
        assignment.markPickedUp(PICKED_UP_AT);
    }

    private void assertPickup(DeliveryAssignmentSource source) {
        DeliveryPickupResponse response = service.confirmPickup(ASSIGNMENT_ID, principal);
        assertEquals(ASSIGNMENT_ID, response.assignmentId());
        assertEquals(ORDER_ID, response.orderId());
        assertEquals("PICKED_UP", response.assignmentStatus());
        assertEquals("PICKED_UP", response.orderStatus());
        assertEquals(PICKED_UP_AT, response.pickedUpAt());
        assertEquals("PICKED_UP", assignment.getStatus());
        assertEquals("PICKED_UP", order.getStatus());
        assertEquals(PICKED_UP_AT, assignment.getPickedUpAt());
        assertEquals(ACCEPTED_AT, assignment.getAcceptedAt());
        assertEquals(source, assignment.getAssignmentSource());
        assertEquals(true, com.fooddelivery.entity.DeliveryAssignmentStatus.valueOf(assignment.getStatus()).isActive());
        verify(assignmentRepository).flush();
        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(history.capture());
        assertEquals("ASSIGNED", history.getValue().getFromStatus());
        assertEquals("PICKED_UP", history.getValue().getToStatus());
        assertEquals(user, history.getValue().getChangedBy());
        assertEquals("DELIVERY_PARTNER", history.getValue().getActorRole());
        assertEquals(PICKED_UP_AT, history.getValue().getCreatedAt());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
        verify(assignmentRepository, never()).save(any(DeliveryAssignment.class));
    }

    private DeliveryAssignment acceptedAttempt(DeliveryAssignmentSource source) {
        LocalDateTime assignedAt = ACCEPTED_AT.minusMinutes(1);
        DeliveryAssignment result = DeliveryAssignment.createAttempt(order, partner, 1, source,
                assignedAt, source == DeliveryAssignmentSource.MANAGER ? ACCEPTED_AT.plusMinutes(5) : null);
        result.accept(ACCEPTED_AT);
        ReflectionTestUtils.setField(result, "id", ASSIGNMENT_ID);
        return result;
    }

    private void assertCode(String expected, Runnable action) {
        ApiException exception = assertThrows(ApiException.class, action::run);
        assertEquals(expected, exception.getCode());
    }
}
