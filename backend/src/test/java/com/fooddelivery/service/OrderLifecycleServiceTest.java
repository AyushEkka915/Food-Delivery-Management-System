package com.fooddelivery.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.FoodCategory;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.OrderItemRepository;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(MockitoExtension.class)
class OrderLifecycleServiceTest {
    private static final Long ORDER_ID = 501L;
    private static final Long CUSTOMER_ID = 101L;
    private static final Long MANAGER_ID = 102L;
    private static final Long ADMIN_ID = 103L;
    private static final Long RESTAURANT_ID = 201L;
    private static final Long FOOD_ITEM_ID = 301L;
    private static final Instant EVENT_INSTANT = Instant.parse("2026-06-10T10:00:00Z");
    private static final LocalDateTime EVENT_TIME = LocalDateTime.of(2026, 6, 10, 15, 30);

    @Mock private UserRepository userRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private FoodItemRepository foodItemRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderStatusHistoryRepository historyRepository;
    @Mock private DeliveryAssignmentRepository deliveryAssignmentRepository;
    @Mock private DeliveryPartnerRepository deliveryPartnerRepository;
    @Mock private DeliveryOrderPoolRepository deliveryOrderPoolRepository;

    private OrderLifecycleService service;
    private User customer;
    private User manager;
    private User administrator;
    private AuthenticatedUser principal;
    private Restaurant restaurant;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new OrderLifecycleService(userRepository, orderRepository, orderItemRepository,
                foodItemRepository, paymentRepository, historyRepository,
                deliveryAssignmentRepository, deliveryPartnerRepository,
                deliveryOrderPoolRepository,
                Clock.fixed(EVENT_INSTANT, ZoneId.of("UTC")));
        customer = user(CUSTOMER_ID, "CUSTOMER");
        manager = user(MANAGER_ID, "RESTAURANT");
        administrator = user(ADMIN_ID, "ADMIN");
        principal = AuthenticatedUser.from(customer);
        restaurant = restaurant(manager);
        order = order(customer, restaurant);
    }

    @Test
    void inactiveCustomerCannotReachOrderLookup() {
        ReflectionTestUtils.setField(customer, "status", UserStatus.SUSPENDED);
        actor(customer);

        assertApiError("ACCOUNT_INACTIVE", HttpStatus.FORBIDDEN,
                () -> service.cancelOrder(ORDER_ID, "reason", principal));

        verify(orderRepository, never()).findByIdAndCustomerIdForUpdate(any(), any());
    }

    @Test
    void databaseRoleIsCheckedInsteadOfTrustingPrincipalRole() {
        User databaseUser = user(CUSTOMER_ID, "RESTAURANT");
        AuthenticatedUser staleCustomerPrincipal = AuthenticatedUser.from(customer);
        actor(databaseUser);

        assertApiError("CUSTOMER_ROLE_REQUIRED", HttpStatus.FORBIDDEN,
                () -> service.cancelOrder(ORDER_ID, "reason", staleCustomerPrincipal));

        verify(orderRepository, never()).findByIdAndCustomerIdForUpdate(any(), any());
    }

    @Test
    void foreignCustomerOrderReturnsGenericNotFound() {
        actor(customer);
        when(orderRepository.findByIdAndCustomerIdForUpdate(ORDER_ID, CUSTOMER_ID)).thenReturn(Optional.empty());

        assertApiError("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> service.cancelOrder(ORDER_ID, "reason", principal));
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void inactiveRestaurantManagerIsRejected() {
        ReflectionTestUtils.setField(manager, "status", UserStatus.SUSPENDED);
        actor(manager);

        assertApiError("ACCOUNT_INACTIVE", HttpStatus.FORBIDDEN,
                () -> service.confirmOrder(ORDER_ID, AuthenticatedUser.from(manager)));

        verify(orderRepository, never()).findByIdAndRestaurantOwnerIdForUpdate(any(), any());
    }

    @Test
    void restaurantOwnershipFailureReturnsGenericNotFound() {
        actor(manager);
        when(orderRepository.findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID))
                .thenReturn(Optional.empty());

        assertApiError("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> service.confirmOrder(ORDER_ID, AuthenticatedUser.from(manager)));
    }

    @Test
    void administratorRoleIsRecheckedFromDatabase() {
        User databaseUser = user(ADMIN_ID, "CUSTOMER");
        actor(databaseUser);

        assertApiError("ADMIN_ROLE_REQUIRED", HttpStatus.FORBIDDEN,
                () -> service.cancelOrderAsAdmin(ORDER_ID, "reason", AuthenticatedUser.from(administrator)));

        verify(orderRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void restaurantCanConfirmPlacedOrderAndHistoryUsesSingleClockTimestamp() {
        actor(manager);
        restaurantOrder();
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        service.confirmOrder(ORDER_ID, AuthenticatedUser.from(manager));

        assertEquals("CONFIRMED", order.getStatus());
        assertEquals(EVENT_TIME, order.getConfirmedAt());
        assertHistory("PLACED", "CONFIRMED", MANAGER_ID, "RESTAURANT", null);
        verify(paymentRepository).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID);
        verify(foodItemRepository, never()).findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), any());
    }

    @Test
    void restaurantRejectionRestoresAggregatedSnapshotQuantitiesVoidsPendingPaymentAndRecordsOneEvent() {
        actor(manager);
        restaurantOrder();
        FoodItem item = foodItem(FOOD_ITEM_ID, 4);
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(
                orderItem(order, item, 2), orderItem(order, item, 3)));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(item));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.rejectOrder(ORDER_ID, "Restaurant cannot fulfill", AuthenticatedUser.from(manager));

        assertEquals("REJECTED", order.getStatus());
        assertEquals(9, item.getStockQuantity());
        assertEquals("VOID", payment.getStatus());
        assertHistory("PLACED", "REJECTED", MANAGER_ID, "RESTAURANT", "Restaurant cannot fulfill");
    }

    @Test
    void deletedFoodItemReferenceIsIgnoredDuringEligibleRestoration() {
        actor(customer);
        customerOrder();
        OrderItem deletedItemSnapshot = orderItem(order, null, 2);
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(deletedItemSnapshot));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrder(ORDER_ID, "Changed plans", principal);

        assertEquals("CANCELLED", order.getStatus());
        assertEquals("VOID", payment.getStatus());
        verify(foodItemRepository, never()).findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), any());
        assertHistory("PLACED", "CANCELLED", CUSTOMER_ID, "CUSTOMER", "Changed plans");
    }

    @Test
    void missingReferencedInventoryRowFailsWithoutChangingOrderOrWritingHistory() {
        actor(customer);
        customerOrder();
        FoodItem item = foodItem(FOOD_ITEM_ID, 4);
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(orderItem(order, item, 1)));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of());

        assertApiError("ORDER_INVENTORY_INCONSISTENT", HttpStatus.CONFLICT,
                () -> service.cancelOrder(ORDER_ID, "Changed plans", principal));

        assertEquals("PLACED", order.getStatus());
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void customerCancellationOfConfirmedOrderRestoresInventoryAndVoidsPayment() {
        actor(customer);
        customerOrder();
        order.confirm(EVENT_TIME.minusMinutes(2));
        FoodItem item = foodItem(FOOD_ITEM_ID, 3);
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(orderItem(order, item, 2)));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(item));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrder(ORDER_ID, "Customer requested cancellation", principal);

        assertEquals("CANCELLED", order.getStatus());
        assertEquals(5, item.getStockQuantity());
        assertEquals("VOID", payment.getStatus());
        assertHistory("CONFIRMED", "CANCELLED", CUSTOMER_ID, "CUSTOMER", "Customer requested cancellation");
    }

    @Test
    void restaurantCancellationUsesOwnerScopedLookupAndRestoresBeforePreparation() {
        actor(manager);
        restaurantOrder();
        FoodItem item = foodItem(FOOD_ITEM_ID, 2);
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(orderItem(order, item, 4)));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(item));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelRestaurantOrder(ORDER_ID, "Restaurant cannot fulfill", AuthenticatedUser.from(manager));

        assertEquals("CANCELLED", order.getStatus());
        assertEquals(6, item.getStockQuantity());
        verify(orderRepository).findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID);
        assertHistory("PLACED", "CANCELLED", MANAGER_ID, "RESTAURANT", "Restaurant cannot fulfill");
    }

    @Test
    void preparationAndReadyTransitionsValidatePaymentWithoutLockingInventory() {
        actor(manager);
        restaurantOrder();
        order.confirm(EVENT_TIME.minusMinutes(2));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(payment));

        service.startPreparation(ORDER_ID, AuthenticatedUser.from(manager));

        assertEquals("PREPARING", order.getStatus());
        assertEquals(EVENT_TIME, order.getPreparedAt());
        assertHistory("CONFIRMED", "PREPARING", MANAGER_ID, "RESTAURANT", null);
        verify(paymentRepository, org.mockito.Mockito.times(1))
                .findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID);
        verify(orderItemRepository, never()).findAllByOrderIdOrderByIdAsc(any());

        when(orderRepository.findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID))
                .thenReturn(Optional.of(order));
        service.markReadyForPickup(ORDER_ID, AuthenticatedUser.from(manager));
        assertEquals("READY_FOR_PICKUP", order.getStatus());
        assertEquals(EVENT_TIME, order.getReadyAt());
        verify(paymentRepository, org.mockito.Mockito.times(2))
                .findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID);
        verify(historyRepository, org.mockito.Mockito.times(2)).saveAndFlush(any());
    }

    @Test
    void adminMayCancelLaterNonterminalOrderWithoutRestoringInventory() {
        actor(administrator);
        order.confirm(EVENT_TIME.minusMinutes(3));
        order.startPreparation(EVENT_TIME.minusMinutes(2));
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(deliveryAssignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.empty());
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator));

        assertEquals("CANCELLED", order.getStatus());
        assertEquals("VOID", payment.getStatus());
        verify(orderItemRepository, never()).findAllByOrderIdOrderByIdAsc(any());
        assertHistory("PREPARING", "CANCELLED", ADMIN_ID, "ADMIN", "Exceptional cancellation");
        verify(deliveryOrderPoolRepository).findOpenByOrderIdForUpdate(ORDER_ID);
    }

    @Test
    void adminCancellationClosesOpenPoolGenerationInTheSameWorkflow() {
        order.confirm(EVENT_TIME.minusMinutes(5));
        order.startPreparation(EVENT_TIME.minusMinutes(4));
        order.markReadyForPickup(EVENT_TIME.minusMinutes(3));
        order.assignDelivery(EVENT_TIME.minusMinutes(2));
        actor(administrator);
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(deliveryAssignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.empty());
        DeliveryOrderPool openPool = DeliveryOrderPool.release(order, 3, EVENT_TIME.minusMinutes(1),
                EVENT_TIME.plusMinutes(29), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        when(deliveryOrderPoolRepository.findOpenByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.of(openPool));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator));

        assertEquals("CANCELLED", order.getStatus());
        assertEquals(DeliveryOrderPoolStatus.CLOSED, openPool.getStatus());
        assertEquals(EVENT_TIME, openPool.getClosedAt());
        assertEquals(3, openPool.getReleaseNo());
        assertEquals("VOID", payment.getStatus());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void adminCancellationDoesNotChangeClosedOrClaimedPoolHistory() {
        actor(administrator);
        order.confirm(EVENT_TIME.minusMinutes(3));
        order.startPreparation(EVENT_TIME.minusMinutes(2));
        order.markReadyForPickup(EVENT_TIME.minusMinutes(1));
        order.assignDelivery(EVENT_TIME.minusSeconds(30));
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(deliveryAssignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.empty());
        when(deliveryOrderPoolRepository.findOpenByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.empty());
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));
        DeliveryOrderPool closedPool = DeliveryOrderPool.release(order, 1, EVENT_TIME.minusMinutes(4),
                EVENT_TIME.plusMinutes(26), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        closedPool.close(EVENT_TIME.minusMinutes(3));
        DeliveryPartner poolPartner = DeliveryPartner.create(user(904L, "DELIVERY_PARTNER"), "BIKE", "POOL-904");
        DeliveryAssignment claimedAssignment = DeliveryAssignment.createAttempt(order, poolPartner, 1,
                DeliveryAssignmentSource.OPEN_POOL, EVENT_TIME.minusMinutes(2), null);
        ReflectionTestUtils.setField(claimedAssignment, "id", 904L);
        claimedAssignment.accept(EVENT_TIME.minusMinutes(1));
        DeliveryOrderPool claimedPool = DeliveryOrderPool.release(order, 2, EVENT_TIME.minusMinutes(4),
                EVENT_TIME.plusMinutes(26), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        claimedPool.claim(claimedAssignment, EVENT_TIME);

        service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator));

        assertEquals(DeliveryOrderPoolStatus.CLOSED, closedPool.getStatus());
        assertEquals(EVENT_TIME.minusMinutes(3), closedPool.getClosedAt());
        assertEquals(DeliveryOrderPoolStatus.CLAIMED, claimedPool.getStatus());
        assertEquals(EVENT_TIME, claimedPool.getClaimedAt());
        assertEquals(claimedAssignment, claimedPool.getClaimedAssignment());
        verify(deliveryOrderPoolRepository).findOpenByOrderIdForUpdate(ORDER_ID);
    }

    @Test
    void poolClosureFailurePropagatesBeforeOrderPaymentOrHistoryTransition() {
        actor(administrator);
        order.confirm(EVENT_TIME.minusMinutes(5));
        order.startPreparation(EVENT_TIME.minusMinutes(4));
        order.markReadyForPickup(EVENT_TIME.minusMinutes(3));
        order.assignDelivery(EVENT_TIME.minusMinutes(2));
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(deliveryAssignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.empty());
        DeliveryOrderPool invalidFuturePool = DeliveryOrderPool.release(order, 1, EVENT_TIME.plusMinutes(1),
                EVENT_TIME.plusMinutes(31), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        when(deliveryOrderPoolRepository.findOpenByOrderIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(invalidFuturePool));

        assertThrows(IllegalArgumentException.class, () -> service.cancelOrderAsAdmin(
                ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator)));

        assertEquals("ASSIGNED", order.getStatus());
        assertEquals(DeliveryOrderPoolStatus.OPEN, invalidFuturePool.getStatus());
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void adminCancellationClosesAssignedAttemptAndRecordsOnlyOrderHistory() {
        DeliveryAssignment assignment = adminAssignment(DeliveryAssignmentStatus.ASSIGNED);
        stubActiveAssignmentLock(assignment);
        actor(administrator);
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator));

        assertEquals("CANCELLED", assignment.getStatus());
        assertEquals(1, assignment.getAttemptNo());
        assertEquals(DeliveryAssignmentSource.MANAGER, assignment.getAssignmentSource());
        assertEquals("CANCELLED", order.getStatus());
        assertEquals("VOID", payment.getStatus());
        verify(deliveryAssignmentRepository).findActiveLockTargetByOrderId(ORDER_ID);
        verify(deliveryPartnerRepository).findByIdForUpdate(assignment.getPartner().getId());
        verify(deliveryAssignmentRepository).findActiveByIdAndOrderIdAndPartnerIdForUpdate(
                901L, ORDER_ID, assignment.getPartner().getId());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
        assertHistory("ASSIGNED", "CANCELLED", ADMIN_ID, "ADMIN", "Exceptional cancellation");
    }

    @Test
    void adminCancellationClosesAcceptedAttempt() {
        DeliveryAssignment assignment = adminAssignment(DeliveryAssignmentStatus.ACCEPTED);
        stubActiveAssignmentLock(assignment);
        actor(administrator);
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator));

        assertEquals("CANCELLED", assignment.getStatus());
        assertNotNull(assignment.getAcceptedAt());
        assertEquals("CANCELLED", order.getStatus());
        assertEquals("VOID", payment.getStatus());
        verify(historyRepository, org.mockito.Mockito.times(1)).saveAndFlush(any(OrderStatusHistory.class));
        assertHistory("ASSIGNED", "CANCELLED", ADMIN_ID, "ADMIN", "Exceptional cancellation");
    }

    @Test
    void adminCancellationDoesNotBypassPickedUpAssignmentRestriction() {
        DeliveryAssignment assignment = adminAssignment(DeliveryAssignmentStatus.PICKED_UP);
        order.markPickedUp(EVENT_TIME.minusSeconds(1));
        stubActiveAssignmentLock(assignment);
        actor(administrator);
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));

        assertApiError("ACTIVE_DELIVERY_AFTER_PICKUP", HttpStatus.CONFLICT,
                () -> service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator)));

        assertEquals("PICKED_UP", assignment.getStatus());
        assertEquals("PICKED_UP", order.getStatus());
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void assignmentCancellationFailurePropagatesBeforeOrderPaymentOrHistoryChanges() {
        DeliveryAssignment assignment = org.mockito.Mockito.spy(adminAssignment(DeliveryAssignmentStatus.ASSIGNED));
        stubActiveAssignmentLock(assignment);
        org.mockito.Mockito.doThrow(new IllegalStateException("assignment cancellation failed"))
                .when(assignment).cancel();
        actor(administrator);
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));

        assertThrows(IllegalStateException.class,
                () -> service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator)));

        assertEquals("ASSIGNED", order.getStatus());
        assertEquals("ASSIGNED", assignment.getStatus());
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void adminCancellationLocksPartnerBeforeAssignment() {
        DeliveryAssignment assignment = adminAssignment(DeliveryAssignmentStatus.ASSIGNED);
        stubActiveAssignmentLock(assignment);
        actor(administrator);
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrderAsAdmin(ORDER_ID, "Exceptional cancellation", AuthenticatedUser.from(administrator));

        InOrder lockOrder = inOrder(userRepository, orderRepository, deliveryAssignmentRepository,
                deliveryPartnerRepository, deliveryOrderPoolRepository);
        lockOrder.verify(userRepository).findByIdForUpdate(ADMIN_ID);
        lockOrder.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        lockOrder.verify(deliveryAssignmentRepository).findActiveLockTargetByOrderId(ORDER_ID);
        lockOrder.verify(deliveryPartnerRepository).findByIdForUpdate(assignment.getPartner().getId());
        lockOrder.verify(deliveryAssignmentRepository).findActiveByIdAndOrderIdAndPartnerIdForUpdate(
                901L, ORDER_ID, assignment.getPartner().getId());
        lockOrder.verify(deliveryOrderPoolRepository).findOpenByOrderIdForUpdate(ORDER_ID);
    }

    @Test
    void alreadyPaidCodIsNeverReversed() {
        actor(customer);
        customerOrder();
        Payment payment = payment(order);
        payment.markCodPaid();
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(orderItem(order, null, 1)));
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        assertApiError("ORDER_PAYMENT_INCONSISTENT", HttpStatus.CONFLICT,
                () -> service.cancelOrder(ORDER_ID, "Cancel", principal));

        assertEquals("PLACED", order.getStatus());
        assertEquals("PAID", payment.getStatus());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void missingOrDuplicateCodPaymentIsAnIntegrityConflict() {
        actor(customer);
        customerOrder();
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(orderItem(order, null, 1)));
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of());

        assertApiError("ORDER_PAYMENT_INCONSISTENT", HttpStatus.CONFLICT,
                () -> service.cancelOrder(ORDER_ID, "Cancel", principal));
        verify(historyRepository, never()).saveAndFlush(any());

        Payment first = payment(order);
        Payment second = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(first, second));
        assertApiError("ORDER_PAYMENT_INCONSISTENT", HttpStatus.CONFLICT,
                () -> service.cancelOrder(ORDER_ID, "Cancel", principal));
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void alreadyVoidedPaymentDoesNotPreventCancellationOrCreateExtraPaymentChanges() {
        actor(customer);
        customerOrder();
        Payment payment = payment(order);
        payment.voidUnpaidCodPayment();
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(orderItem(order, null, 1)));
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrder(ORDER_ID, "Cancel", principal);

        assertEquals("CANCELLED", order.getStatus());
        assertEquals("VOID", payment.getStatus());
        assertHistory("PLACED", "CANCELLED", CUSTOMER_ID, "CUSTOMER", "Cancel");
    }

    @Test
    void duplicateCancellationReturnsConflictWithoutRestorationPaymentOrHistory() {
        actor(customer);
        customerOrder();
        order.cancel("First cancellation", EVENT_TIME.minusMinutes(1));

        assertApiError("ORDER_ALREADY_CANCELLED", HttpStatus.CONFLICT,
                () -> service.cancelOrder(ORDER_ID, "Retry", principal));

        verify(orderItemRepository, never()).findAllByOrderIdOrderByIdAsc(any());
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectedOrderIsNotReportedAsAlreadyCancelled() {
        actor(customer);
        customerOrder();
        order.reject("Restaurant rejected", EVENT_TIME.minusMinutes(1));
        customerOrder();

        assertApiError("INVALID_ORDER_TRANSITION", HttpStatus.CONFLICT,
                () -> service.cancelOrder(ORDER_ID, "Cancel", principal));
        verify(paymentRepository, never()).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(any());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void mandatoryReasonIsValidatedBeforeLocks() {
        assertApiError("INVALID_ORDER_REASON", HttpStatus.BAD_REQUEST,
                () -> service.cancelOrder(ORDER_ID, " ", principal));
        verify(userRepository, never()).findByIdForUpdate(any());

        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void cancelledOrderReasonIsNormalizedInEntityAndHistory() {
        actor(customer);
        customerOrder();
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(orderItem(order, null, 1)));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrder(ORDER_ID, "  requested  ", principal);

        assertEquals("requested", order.getCancelReason());
        assertHistory("PLACED", "CANCELLED", CUSTOMER_ID, "CUSTOMER", "requested");
    }

    @Test
    void historyPersistenceFailurePropagatesAndTransactionBoundaryIsPresent() throws Exception {
        actor(customer);
        customerOrder();
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of(orderItem(order, null, 1)));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));
        when(historyRepository.saveAndFlush(any(OrderStatusHistory.class)))
                .thenThrow(new IllegalStateException("history persistence failed"));

        assertThrows(IllegalStateException.class, () -> service.cancelOrder(ORDER_ID, "Cancel", principal));

        assertNotNull(OrderLifecycleService.class.getMethod(
                "cancelOrder", Long.class, String.class, AuthenticatedUser.class).getAnnotation(Transactional.class));
        assertEquals("PENDING", payment.getStatus());
        verify(historyRepository).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void cancellationAcquiresLocksAndWritesHistoryInExpectedOrder() {
        actor(customer);
        customerOrder();
        FoodItem item = foodItem(FOOD_ITEM_ID, 1);
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(ORDER_ID))
                .thenReturn(List.of(orderItem(order, item, 1)));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(item));
        Payment payment = payment(order);
        when(paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID)).thenReturn(List.of(payment));

        service.cancelOrder(ORDER_ID, "Cancel", principal);

        InOrder locks = inOrder(userRepository, orderRepository, orderItemRepository,
                foodItemRepository, paymentRepository, historyRepository);
        locks.verify(userRepository).findByIdForUpdate(CUSTOMER_ID);
        locks.verify(orderRepository).findByIdAndCustomerIdForUpdate(ORDER_ID, CUSTOMER_ID);
        locks.verify(orderItemRepository).findAllByOrderIdOrderByIdAsc(ORDER_ID);
        locks.verify(foodItemRepository).findAllByIdInAndRestaurant_IdForUpdate(
                anyCollection(), eq(RESTAURANT_ID));
        locks.verify(paymentRepository).findCodPaymentsByOrderIdForUpdateOrderByIdAsc(ORDER_ID);
        locks.verify(historyRepository).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    void lifecycleServiceDoesNotExposeDeliveryActions() {
        Set<String> publicNames = new HashSet<>();
        for (var method : OrderLifecycleService.class.getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isPublic(method.getModifiers())) {
                publicNames.add(method.getName());
            }
        }
        assertFalse(publicNames.contains("acceptAssignment"));
        assertFalse(publicNames.contains("markPickedUp"));
        assertFalse(publicNames.contains("completeDelivery"));
        assertFalse(publicNames.contains("failDelivery"));
    }

    private void actor(User user) {
        when(userRepository.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
    }

    private void customerOrder() {
        when(orderRepository.findByIdAndCustomerIdForUpdate(ORDER_ID, CUSTOMER_ID)).thenReturn(Optional.of(order));
    }

    private void restaurantOrder() {
        when(orderRepository.findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID))
                .thenReturn(Optional.of(order));
    }

    private DeliveryAssignment adminAssignment(DeliveryAssignmentStatus status) {
        order.confirm(EVENT_TIME.minusMinutes(5));
        order.startPreparation(EVENT_TIME.minusMinutes(4));
        order.markReadyForPickup(EVENT_TIME.minusMinutes(3));
        order.assignDelivery(EVENT_TIME.minusMinutes(2));
        User partnerUser = user(901L, "DELIVERY_PARTNER");
        DeliveryPartner partner = DeliveryPartner.create(partnerUser, "BIKE", "TEST-901");
        ReflectionTestUtils.setField(partner, "id", 902L);
        DeliveryAssignment assignment = DeliveryAssignment.createAttempt(order, partner, 1,
                DeliveryAssignmentSource.MANAGER, EVENT_TIME.minusMinutes(1), EVENT_TIME.plusMinutes(2));
        ReflectionTestUtils.setField(assignment, "id", 901L);
        if (status == DeliveryAssignmentStatus.ACCEPTED || status == DeliveryAssignmentStatus.PICKED_UP) {
            assignment.accept(EVENT_TIME.minusSeconds(30));
        }
        if (status == DeliveryAssignmentStatus.PICKED_UP) {
            assignment.markPickedUp(EVENT_TIME.minusSeconds(10));
        }
        return assignment;
    }

    private void stubActiveAssignmentLock(DeliveryAssignment assignment) {
        Long partnerId = assignment.getPartner().getId();
        DeliveryPartner partner = assignment.getPartner();
        DeliveryAssignmentRepository.ActiveAssignmentLockTarget target =
                org.mockito.Mockito.mock(DeliveryAssignmentRepository.ActiveAssignmentLockTarget.class);
        when(target.getAssignmentId()).thenReturn(901L);
        when(target.getPartnerId()).thenReturn(partnerId);
        when(deliveryAssignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.of(target));
        when(deliveryPartnerRepository.findByIdForUpdate(partnerId)).thenReturn(Optional.of(partner));
        when(deliveryAssignmentRepository.findActiveByIdAndOrderIdAndPartnerIdForUpdate(
                901L, ORDER_ID, partnerId)).thenReturn(Optional.of(assignment));
    }

    private void assertHistory(String previous, String next, Long actorId, String actorRole, String note) {
        ArgumentCaptor<OrderStatusHistory> captor = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(captor.capture());
        OrderStatusHistory history = captor.getValue();
        assertEquals(previous, history.getFromStatus());
        assertEquals(next, history.getToStatus());
        assertEquals(actorId, history.getChangedBy().getId());
        assertEquals(actorRole, history.getActorRole());
        assertEquals(note, history.getNote());
        assertEquals(EVENT_TIME, history.getCreatedAt());
    }

    private static User user(Long id, String roleName) {
        Role customerRole = role("CUSTOMER");
        User user = User.registerCustomer("Test " + roleName, roleName.toLowerCase() + id + "@example.com",
                String.format("9%09d", id), "test-hash", customerRole);
        ReflectionTestUtils.setField(user, "id", id);
        Role assignedRole = "CUSTOMER".equals(roleName) ? customerRole : role(roleName);
        ReflectionTestUtils.setField(user, "roles", new HashSet<>(Set.of(assignedRole)));
        return user;
    }

    private static Role role(String name) {
        Role role = org.mockito.Mockito.mock(Role.class);
        org.mockito.Mockito.lenient().when(role.getName()).thenReturn(name);
        return role;
    }

    private static Restaurant restaurant(User owner) {
        Restaurant value = Restaurant.createProfile(owner, null, "Test Restaurant", null, "9000000201",
                "1 Test Road", "Kolkata", "Indian", null, null);
        ReflectionTestUtils.setField(value, "id", RESTAURANT_ID);
        return value;
    }

    private static Order order(User owner, Restaurant restaurant) {
        Order value = Order.create("LIFE" + UUID.randomUUID().toString().replace("-", "").substring(0, 20),
                owner, restaurant, (Address) null, Map.of("line1", "1 Test Road"), null,
                new BigDecimal("15.00"), new BigDecimal("15.00"), "COD");
        ReflectionTestUtils.setField(value, "id", ORDER_ID);
        return value;
    }

    private static FoodItem foodItem(Long id, int stock) {
        FoodItem item = FoodItem.create(orderRestaurant(), org.mockito.Mockito.mock(FoodCategory.class),
                "Lifecycle item", null, new BigDecimal("5.00"), false, stock, 10, null);
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private static Restaurant orderRestaurant() {
        User owner = user(MANAGER_ID, "RESTAURANT");
        return restaurant(owner);
    }

    private static OrderItem orderItem(Order parent, FoodItem item, int quantity) {
        return OrderItem.create(parent, item, "Snapshot item", new BigDecimal("5.00"), quantity,
                new BigDecimal("5.00").multiply(BigDecimal.valueOf(quantity)), null);
    }

    private static Payment payment(Order parent) {
        return Payment.create(parent, "COD", "cod:" + UUID.randomUUID(), new BigDecimal("15.00"), "COD");
    }

    private static void assertApiError(String code, HttpStatus status, org.junit.jupiter.api.function.Executable action) {
        ApiException exception = assertThrows(ApiException.class, action);
        assertEquals(code, exception.getCode());
        assertEquals(status, exception.getStatus());
    }
}
