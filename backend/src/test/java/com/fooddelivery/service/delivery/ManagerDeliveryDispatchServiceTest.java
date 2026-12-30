package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.ManagerDeliveryOfferResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Restaurant;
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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
class ManagerDeliveryDispatchServiceTest {
    private static final long ORDER_ID = 700L;
    private static final long MANAGER_ID = 701L;
    private static final long PARTNER_ID = 702L;
    private static final Instant NOW = Instant.parse("2026-06-10T10:00:00Z");
    private static final LocalDateTime EVENT_AT = LocalDateTime.of(2026, 6, 10, 15, 30);

    @Mock private UserRepository userRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private DeliveryOrderPoolRepository poolRepository;
    @Mock private OrderStatusHistoryRepository historyRepository;

    private ManagerDeliveryDispatchService service;
    private User manager;
    private AuthenticatedUser principal;
    private Order order;
    private DeliveryPartner partner;

    @BeforeEach
    void setUp() {
        DeliveryAssignmentProperties assignmentProperties = new DeliveryAssignmentProperties();
        DeliveryPartnerProperties partnerProperties = new DeliveryPartnerProperties();
        service = new ManagerDeliveryDispatchService(userRepository, orderRepository, partnerRepository,
                assignmentRepository, poolRepository, historyRepository, assignmentProperties, partnerProperties,
                Clock.fixed(NOW, ZoneId.of("UTC")));

        Role restaurantRole = org.mockito.Mockito.mock(Role.class);
        when(restaurantRole.getName()).thenReturn("RESTAURANT");
        manager = org.mockito.Mockito.mock(User.class);
        lenient().when(manager.getId()).thenReturn(MANAGER_ID);
        lenient().when(manager.getEmail()).thenReturn("owner@example.test");
        lenient().when(manager.getPasswordHashForAuthentication()).thenReturn("test-hash");
        lenient().when(manager.getRoles()).thenReturn(Set.of(restaurantRole));
        lenient().when(manager.getStatus()).thenReturn(UserStatus.ACTIVE);
        principal = AuthenticatedUser.from(manager);

        order = readyOrder();
        Restaurant restaurant = org.mockito.Mockito.mock(Restaurant.class);
        // The service receives a manager-scoped order from the repository; the entity's restaurant is not client supplied.
        ReflectionTestUtils.setField(order, "restaurant", restaurant);
        partner = eligiblePartner();
        lenient().when(userRepository.findByIdForUpdate(MANAGER_ID)).thenReturn(Optional.of(manager));
        lenient().when(orderRepository.findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID))
                .thenReturn(Optional.of(order));
        lenient().when(partnerRepository.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        lenient().when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.empty());
        lenient().when(assignmentRepository.findActiveByPartnerIdForUpdate(PARTNER_ID)).thenReturn(List.of());
        lenient().when(assignmentRepository.findAllByOrder_IdOrderByAttemptNoAscIdAsc(ORDER_ID)).thenReturn(List.of());
        lenient().when(assignmentRepository.saveAndFlush(any(DeliveryAssignment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(poolRepository.findOpenByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.empty());
        lenient().when(historyRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createsManagerOfferAndRecordsInitialOrderTransitionAndDeadline() {
        ManagerDeliveryOfferResponse response = service.createManagerOffer(ORDER_ID, PARTNER_ID, principal);

        ArgumentCaptor<DeliveryAssignment> assignmentCaptor = ArgumentCaptor.forClass(DeliveryAssignment.class);
        verify(assignmentRepository).saveAndFlush(assignmentCaptor.capture());
        DeliveryAssignment assignment = assignmentCaptor.getValue();
        assertEquals("ASSIGNED", assignment.getStatus());
        assertEquals(1, assignment.getAttemptNo());
        assertEquals(DeliveryAssignmentSource.MANAGER, assignment.getAssignmentSource());
        assertEquals(EVENT_AT, assignment.getAssignedAt());
        assertEquals(EVENT_AT.plusSeconds(120), assignment.getResponseDeadlineAt());
        assertEquals("ASSIGNED", order.getStatus());
        assertEquals(ORDER_ID, response.orderId());
        assertEquals(PARTNER_ID, response.deliveryPartnerId());
        assertEquals(1, response.attemptNo());

        InOrder lockOrder = org.mockito.Mockito.inOrder(userRepository, orderRepository, partnerRepository,
                assignmentRepository);
        lockOrder.verify(userRepository).findByIdForUpdate(MANAGER_ID);
        lockOrder.verify(orderRepository).findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID);
        lockOrder.verify(partnerRepository).findByIdForUpdate(PARTNER_ID);
        lockOrder.verify(assignmentRepository).findActiveByOrderIdForUpdate(ORDER_ID);
        lockOrder.verify(assignmentRepository).findActiveByPartnerIdForUpdate(PARTNER_ID);
        verify(poolRepository).findOpenByOrderIdForUpdate(ORDER_ID);

        ArgumentCaptor<com.fooddelivery.entity.OrderStatusHistory> historyCaptor =
                ArgumentCaptor.forClass(com.fooddelivery.entity.OrderStatusHistory.class);
        verify(historyRepository).saveAndFlush(historyCaptor.capture());
        assertEquals("READY_FOR_PICKUP", historyCaptor.getValue().getFromStatus());
        assertEquals("ASSIGNED", historyCaptor.getValue().getToStatus());
        assertEquals(MANAGER_ID, historyCaptor.getValue().getChangedBy().getId());
        assertEquals("RESTAURANT", historyCaptor.getValue().getActorRole());
        assertEquals(EVENT_AT, historyCaptor.getValue().getCreatedAt());
    }

    @Test
    void usesConfiguredDeadlineAndNextNonactiveAttemptNumber() {
        DeliveryAssignmentProperties configured = new DeliveryAssignmentProperties();
        configured.setResponseTimeoutSeconds(45);
        service = new ManagerDeliveryDispatchService(userRepository, orderRepository, partnerRepository,
                assignmentRepository, poolRepository, historyRepository, configured, new DeliveryPartnerProperties(),
                Clock.fixed(NOW, ZoneId.of("UTC")));
        order.assignDelivery(EVENT_AT);
        DeliveryAssignment previous = DeliveryAssignment.createAttempt(order, partner, 3,
                DeliveryAssignmentSource.MANAGER, EVENT_AT.minusMinutes(5), EVENT_AT.minusMinutes(3));
        ReflectionTestUtils.setField(previous, "status", "DECLINED");
        when(assignmentRepository.findAllByOrder_IdOrderByAttemptNoAscIdAsc(ORDER_ID))
                .thenReturn(List.of(previous));

        ManagerDeliveryOfferResponse response = service.createManagerOffer(ORDER_ID, PARTNER_ID, principal);

        ArgumentCaptor<DeliveryAssignment> captor = ArgumentCaptor.forClass(DeliveryAssignment.class);
        verify(assignmentRepository).saveAndFlush(captor.capture());
        assertEquals(4, response.attemptNo());
        assertEquals(EVENT_AT.plusSeconds(45), captor.getValue().getResponseDeadlineAt());
        assertEquals("ASSIGNED", order.getStatus());
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void closesOpenPoolGenerationBeforeCreatingManagerOffer() {
        order.assignDelivery(EVENT_AT.minusMinutes(1));
        DeliveryAssignment previous = DeliveryAssignment.createAttempt(order, partner, 1,
                DeliveryAssignmentSource.MANAGER, EVENT_AT.minusMinutes(5), EVENT_AT.minusMinutes(3));
        ReflectionTestUtils.setField(previous, "status", "DECLINED");
        when(assignmentRepository.findAllByOrder_IdOrderByAttemptNoAscIdAsc(ORDER_ID))
                .thenReturn(List.of(previous));
        DeliveryOrderPool openPool = DeliveryOrderPool.release(order, 2, EVENT_AT.minusMinutes(2),
                EVENT_AT.plusMinutes(28), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        when(poolRepository.findOpenByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.of(openPool));

        ManagerDeliveryOfferResponse response = service.createManagerOffer(ORDER_ID, PARTNER_ID, principal);

        assertEquals(DeliveryOrderPoolStatus.CLOSED, openPool.getStatus());
        assertEquals(EVENT_AT, openPool.getClosedAt());
        assertEquals(2, openPool.getReleaseNo());
        assertEquals("ASSIGNED", order.getStatus());
        assertEquals(2, response.attemptNo());
        verify(assignmentRepository).saveAndFlush(any(DeliveryAssignment.class));
    }

    @Test
    void existingClosedPoolGenerationIsNotChangedByManagerDispatch() {
        DeliveryOrderPool closedPool = DeliveryOrderPool.release(order, 1, EVENT_AT.minusMinutes(3),
                EVENT_AT.plusMinutes(27), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        closedPool.close(EVENT_AT.minusMinutes(1));
        when(poolRepository.findOpenByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.empty());

        service.createManagerOffer(ORDER_ID, PARTNER_ID, principal);

        assertEquals(DeliveryOrderPoolStatus.CLOSED, closedPool.getStatus());
        assertEquals(EVENT_AT.minusMinutes(1), closedPool.getClosedAt());
    }

    @Test
    void failedOpenPoolClosurePreventsPrivateOfferPersistence() {
        order.assignDelivery(EVENT_AT.minusMinutes(1));
        DeliveryOrderPool futureOpenPool = DeliveryOrderPool.release(order, 1, EVENT_AT.plusMinutes(1),
                EVENT_AT.plusMinutes(31), new BigDecimal("3.00"), new BigDecimal("12.971600"),
                new BigDecimal("77.594600"));
        when(poolRepository.findOpenByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.of(futureOpenPool));

        assertThrows(IllegalArgumentException.class,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));

        assertEquals(DeliveryOrderPoolStatus.OPEN, futureOpenPool.getStatus());
        verify(assignmentRepository, never()).saveAndFlush(any(DeliveryAssignment.class));
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void foreignRestaurantOrderIsGenericNotFound() {
        when(orderRepository.findByIdAndRestaurantOwnerIdForUpdate(ORDER_ID, MANAGER_ID))
                .thenReturn(Optional.empty());

        assertError("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(partnerRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void staleDatabaseRoleAndInactiveManagerAreRejectedBeforeOrderLookup() {
        Role customerRole = org.mockito.Mockito.mock(Role.class);
        when(customerRole.getName()).thenReturn("CUSTOMER");
        User wrongRole = org.mockito.Mockito.mock(User.class);
        when(wrongRole.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(wrongRole.getRoles()).thenReturn(Set.of(customerRole));
        when(userRepository.findByIdForUpdate(MANAGER_ID)).thenReturn(Optional.of(wrongRole));
        assertError("RESTAURANT_ROLE_REQUIRED", HttpStatus.FORBIDDEN,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(orderRepository, never()).findByIdAndRestaurantOwnerIdForUpdate(any(), any());

        when(userRepository.findByIdForUpdate(MANAGER_ID)).thenReturn(Optional.of(manager));
        when(manager.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertError("ACCOUNT_INACTIVE", HttpStatus.FORBIDDEN,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(orderRepository, never()).findByIdAndRestaurantOwnerIdForUpdate(any(), any());
    }

    @Test
    void nonReadyOrderIsRejected() {
        ReflectionTestUtils.setField(order, "status", "PLACED");

        assertError("ORDER_NOT_READY_FOR_PICKUP", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(partnerRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void missingPartnerIsNotFound() {
        when(partnerRepository.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.empty());

        assertError("DELIVERY_PARTNER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(assignmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void pendingOrUnavailablePartnerIsRejected() {
        ReflectionTestUtils.setField(partner, "status", "PENDING");
        assertError("DELIVERY_PARTNER_NOT_APPROVED", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));

        ReflectionTestUtils.setField(partner, "status", "APPROVED");
        ReflectionTestUtils.setField(partner, "available", false);
        assertError("DELIVERY_PARTNER_UNAVAILABLE", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(assignmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void missingStaleAndFutureLocationAreRejected() {
        ReflectionTestUtils.setField(partner, "currentLocation", null);
        assertError("DELIVERY_PARTNER_LOCATION_STALE", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));

        ReflectionTestUtils.setField(partner, "currentLocation", org.mockito.Mockito.mock(Location.class));
        ReflectionTestUtils.setField(partner, "locationUpdatedAt", EVENT_AT.minusSeconds(301));
        assertError("DELIVERY_PARTNER_LOCATION_STALE", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));

        ReflectionTestUtils.setField(partner, "locationUpdatedAt", EVENT_AT.plusSeconds(1));
        assertError("DELIVERY_PARTNER_LOCATION_STALE", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(assignmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void activeOrderAndBusyPartnerCannotReceiveAnotherOffer() {
        when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID))
                .thenReturn(Optional.of(org.mockito.Mockito.mock(DeliveryAssignment.class)));
        assertError("ORDER_ALREADY_ASSIGNED", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));

        when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.empty());
        when(assignmentRepository.findActiveByPartnerIdForUpdate(PARTNER_ID))
                .thenReturn(List.of(org.mockito.Mockito.mock(DeliveryAssignment.class)));
        assertError("DELIVERY_PARTNER_BUSY", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(assignmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void repeatedRequestDoesNotCreateSecondActiveAttempt() {
        when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID))
                .thenReturn(Optional.empty(), Optional.of(org.mockito.Mockito.mock(DeliveryAssignment.class)));

        service.createManagerOffer(ORDER_ID, PARTNER_ID, principal);
        assertError("ORDER_ALREADY_ASSIGNED", HttpStatus.CONFLICT,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));

        verify(assignmentRepository).saveAndFlush(any());
        verify(historyRepository).saveAndFlush(any());
    }

    @Test
    void assignmentPersistenceFailurePropagatesInsideTransactionalBoundary() throws Exception {
        assertTrue(ManagerDeliveryDispatchService.class.getMethod("createManagerOffer", Long.class, Long.class,
                AuthenticatedUser.class).isAnnotationPresent(Transactional.class));
        when(assignmentRepository.saveAndFlush(any(DeliveryAssignment.class)))
                .thenThrow(new IllegalStateException("assignment persistence failure"));
        assertThrows(IllegalStateException.class,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
        verify(historyRepository, never()).saveAndFlush(any());
    }

    @Test
    void historyPersistenceFailurePropagatesInsideTransactionalBoundary() {
        when(historyRepository.saveAndFlush(any())).thenThrow(new IllegalStateException("history persistence failure"));
        assertThrows(IllegalStateException.class,
                () -> service.createManagerOffer(ORDER_ID, PARTNER_ID, principal));
    }

    private void assertError(String code, HttpStatus status, Runnable action) {
        ApiException exception = assertThrows(ApiException.class, action::run);
        assertEquals(code, exception.getCode());
        assertEquals(status, exception.getStatus());
    }

    private static Order readyOrder() {
        User customer = org.mockito.Mockito.mock(User.class);
        Restaurant restaurant = org.mockito.Mockito.mock(Restaurant.class);
        Order value = Order.create("TEST-ORDER-700", customer, restaurant, null,
                Map.of("line1", "fixture"), null, BigDecimal.ZERO, BigDecimal.ZERO, "COD");
        value.confirm(EVENT_AT.minusMinutes(3));
        value.startPreparation(EVENT_AT.minusMinutes(2));
        value.markReadyForPickup(EVENT_AT.minusMinutes(1));
        ReflectionTestUtils.setField(value, "id", ORDER_ID);
        return value;
    }

    private static DeliveryPartner eligiblePartner() {
        DeliveryPartner value = DeliveryPartner.create(org.mockito.Mockito.mock(User.class), "BIKE", "TEST-VEHICLE");
        ReflectionTestUtils.setField(value, "id", PARTNER_ID);
        ReflectionTestUtils.setField(value, "status", "APPROVED");
        ReflectionTestUtils.setField(value, "available", true);
        ReflectionTestUtils.setField(value, "currentLocation", org.mockito.Mockito.mock(Location.class));
        ReflectionTestUtils.setField(value, "locationUpdatedAt", EVENT_AT.minusSeconds(300));
        return value;
    }
}
