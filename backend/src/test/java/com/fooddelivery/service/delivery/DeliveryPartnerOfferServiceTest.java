package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DeliveryPartnerOfferServiceTest {
    private static final long USER_ID = 800L;
    private static final long PARTNER_ID = 801L;
    private static final long ORDER_ID = 802L;
    private static final long ASSIGNMENT_ID = 803L;
    private static final Instant NOW = Instant.parse("2026-11-02T10:00:00Z");
    private static final LocalDateTime EVENT_AT = LocalDateTime.of(2026, 11, 2, 15, 30);

    @Mock private UserRepository userRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    private DeliveryPartnerOfferService service;
    private User user;
    private DeliveryPartner partner;
    private Order order;
    private DeliveryAssignment assignment;
    private AuthenticatedUser principal;

    @BeforeEach
    void setUp() {
        service = new DeliveryPartnerOfferService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, Clock.fixed(NOW, ZoneId.of("UTC")));
        Role role = org.mockito.Mockito.mock(Role.class);
        lenient().when(role.getName()).thenReturn("DELIVERY_PARTNER");
        user = org.mockito.Mockito.mock(User.class);
        lenient().when(user.getId()).thenReturn(USER_ID);
        lenient().when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        lenient().when(user.getRoles()).thenReturn(Set.of(role));
        principal = org.mockito.Mockito.mock(AuthenticatedUser.class);
        lenient().when(principal.getUserId()).thenReturn(USER_ID);

        partner = DeliveryPartner.create(user, "BIKE", "TEST-800");
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        ReflectionTestUtils.setField(partner, "status", "APPROVED");
        ReflectionTestUtils.setField(partner, "available", true);
        ReflectionTestUtils.setField(partner, "currentLocation", org.mockito.Mockito.mock(Location.class));

        order = Order.create("OFFER-800", org.mockito.Mockito.mock(User.class),
                org.mockito.Mockito.mock(Restaurant.class), null, Map.of("line1", "snapshot"), null,
                BigDecimal.ZERO, BigDecimal.ZERO, "COD");
        order.confirm(EVENT_AT.minusMinutes(3));
        order.startPreparation(EVENT_AT.minusMinutes(2));
        order.markReadyForPickup(EVENT_AT.minusMinutes(1));
        order.assignDelivery(EVENT_AT);
        ReflectionTestUtils.setField(order, "id", ORDER_ID);
        assignment = DeliveryAssignment.createAttempt(order, partner, 1, DeliveryAssignmentSource.MANAGER,
                EVENT_AT.minusSeconds(60), EVENT_AT.plusSeconds(60));
        ReflectionTestUtils.setField(assignment, "id", ASSIGNMENT_ID);

        lenient().when(userRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        lenient().when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(ORDER_ID));
        lenient().when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        lenient().when(partnerRepository.findByUserIdForUpdate(USER_ID)).thenReturn(Optional.of(partner));
        lenient().when(assignmentRepository.findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.of(assignment));
        lenient().when(assignmentRepository.findActiveByPartnerIdForUpdate(PARTNER_ID)).thenReturn(List.of(assignment));
        lenient().when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.of(assignment));
    }

    @Test
    void acceptsOwnOfferBeforeDeadlineAndLeavesOrderAssigned() {
        DeliveryPartnerOfferResponse result = service.accept(ASSIGNMENT_ID, principal);
        assertEquals("ACCEPTED", result.status());
        assertEquals(EVENT_AT, result.acceptedAt());
        assertEquals("ASSIGNED", order.getStatus());
        verify(userRepository).findByIdForUpdate(USER_ID);
        verify(orderRepository).findByIdForUpdate(ORDER_ID);
        verify(partnerRepository).findByUserIdForUpdate(USER_ID);
        verify(assignmentRepository).findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID);
        verify(assignmentRepository).flush();
        org.mockito.InOrder locks = inOrder(userRepository, orderRepository, partnerRepository, assignmentRepository);
        locks.verify(userRepository).findByIdForUpdate(USER_ID);
        locks.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        locks.verify(partnerRepository).findByUserIdForUpdate(USER_ID);
        locks.verify(assignmentRepository).findByIdAndPartnerUserIdForUpdate(ASSIGNMENT_ID, USER_ID);
    }

    @Test
    void acceptsAtFreshnessJustBeforeDeadlineAndRejectsAtDeadline() {
        ReflectionTestUtils.setField(assignment, "responseDeadlineAt", EVENT_AT);
        service = new DeliveryPartnerOfferService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, Clock.fixed(NOW.minusSeconds(1), ZoneId.of("UTC")));
        service.accept(ASSIGNMENT_ID, principal);
        assertEquals("ACCEPTED", assignment.getStatus());

        resetAssignment();
        ReflectionTestUtils.setField(assignment, "responseDeadlineAt", EVENT_AT);
        Clock fixedAtDeadline = Clock.fixed(NOW, ZoneId.of("UTC"));
        service = new DeliveryPartnerOfferService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, fixedAtDeadline);
        assertError("DELIVERY_OFFER_EXPIRED", () -> service.accept(ASSIGNMENT_ID, principal));
    }

    @Test
    void expiredOfferIsRejectedWithoutChangingAssignment() {
        ReflectionTestUtils.setField(assignment, "responseDeadlineAt", EVENT_AT.minusNanos(1));
        assertError("DELIVERY_OFFER_EXPIRED", () -> service.accept(ASSIGNMENT_ID, principal));
        assertError("DELIVERY_OFFER_EXPIRED", () -> service.decline(ASSIGNMENT_ID, "too late", principal));
        assertEquals("ASSIGNED", assignment.getStatus());
        verify(assignmentRepository, never()).flush();
    }

    @Test
    void wrongPartnerCannotAcceptOrDecline() {
        when(assignmentRepository.findOrderIdByIdAndPartnerUserId(ASSIGNMENT_ID, USER_ID))
                .thenReturn(Optional.empty());
        assertError("DELIVERY_OFFER_NOT_FOUND", () -> service.accept(ASSIGNMENT_ID, principal));
        assertError("DELIVERY_OFFER_NOT_FOUND", () -> service.decline(ASSIGNMENT_ID, null, principal));
        verify(orderRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void declinedOfferCannotBeAcceptedOrDeclinedAgain() {
        assignment.decline(EVENT_AT, "not available");
        assertError("DELIVERY_OFFER_NOT_ACTIONABLE", () -> service.accept(ASSIGNMENT_ID, principal));
        assertError("DELIVERY_OFFER_NOT_ACTIONABLE", () -> service.decline(ASSIGNMENT_ID, null, principal));
    }

    @Test
    void acceptedOfferCannotBeAcceptedOrDeclinedAgain() {
        assignment.accept(EVENT_AT.minusSeconds(1));
        assertError("DELIVERY_OFFER_NOT_ACTIONABLE", () -> service.accept(ASSIGNMENT_ID, principal));
        assertError("DELIVERY_OFFER_NOT_ACTIONABLE", () -> service.decline(ASSIGNMENT_ID, null, principal));
    }

    @Test
    void declineStoresOptionalReasonAndReleasesActiveEligibility() {
        DeliveryPartnerOfferResponse result = service.decline(ASSIGNMENT_ID, " traffic ", principal);
        assertEquals("DECLINED", result.status());
        assertEquals("traffic", assignment.getDeclineReason());
        assertEquals(EVENT_AT, assignment.getDeclinedAt());
        assertEquals("ASSIGNED", order.getStatus());
        assertEquals(false, DeliveryAssignmentStatus.valueOf(assignment.getStatus()).isActive());
        verify(assignmentRepository).flush();
    }

    @Test
    void declineJustBeforeDeadlineUsesOneCapturedInstantForValidationAndTimestamp() {
        ReflectionTestUtils.setField(assignment, "responseDeadlineAt", EVENT_AT);
        Instant captured = NOW.minusSeconds(1);
        CountingClock countingClock = new CountingClock(captured);
        service = new DeliveryPartnerOfferService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, countingClock);

        service.decline(ASSIGNMENT_ID, "traffic", principal);

        assertEquals(1, countingClock.readCount());
        assertEquals(LocalDateTime.ofInstant(captured, ZoneId.of("Asia/Kolkata")), assignment.getDeclinedAt());
        assertEquals("DECLINED", assignment.getStatus());
    }

    @Test
    void declineExactlyAtDeadlineIsExpiredWithoutMutatingAssignment() {
        ReflectionTestUtils.setField(assignment, "responseDeadlineAt", EVENT_AT);
        CountingClock countingClock = new CountingClock(NOW);
        service = new DeliveryPartnerOfferService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, countingClock);

        assertError("DELIVERY_OFFER_EXPIRED", () -> service.decline(ASSIGNMENT_ID, null, principal));

        assertEquals(1, countingClock.readCount());
        assertEquals("ASSIGNED", assignment.getStatus());
        assertEquals(null, assignment.getDeclinedAt());
    }

    @Test
    void declineJustAfterDeadlineIsExpiredWithoutMutatingAssignment() {
        ReflectionTestUtils.setField(assignment, "responseDeadlineAt", EVENT_AT);
        CountingClock countingClock = new CountingClock(NOW.plusSeconds(1));
        service = new DeliveryPartnerOfferService(userRepository, partnerRepository, orderRepository,
                assignmentRepository, countingClock);

        assertError("DELIVERY_OFFER_EXPIRED", () -> service.decline(ASSIGNMENT_ID, null, principal));

        assertEquals(1, countingClock.readCount());
        assertEquals("ASSIGNED", assignment.getStatus());
        assertEquals(null, assignment.getDeclinedAt());
    }

    @Test
    void declineCanOmitReasonButRejectsBlankReason() {
        assertEquals("DECLINED", service.decline(ASSIGNMENT_ID, null, principal).status());
        resetAssignment();
        assertError("INVALID_DECLINE_REASON", () -> service.decline(ASSIGNMENT_ID, "  ", principal));
    }

    @Test
    void anotherActiveAssignmentAndIneligiblePartnerAreRejected() {
        DeliveryAssignment other = org.mockito.Mockito.mock(DeliveryAssignment.class);
        when(other.getId()).thenReturn(999L);
        when(assignmentRepository.findActiveByPartnerIdForUpdate(PARTNER_ID)).thenReturn(List.of(assignment, other));
        assertError("DELIVERY_PARTNER_BUSY", () -> service.accept(ASSIGNMENT_ID, principal));

        ReflectionTestUtils.setField(partner, "status", "SUSPENDED");
        assertError("DELIVERY_PARTNER_NOT_APPROVED", () -> service.accept(ASSIGNMENT_ID, principal));
    }

    @Test
    void wrongOrderStateAndPersistenceFailureAreRejected() {
        ReflectionTestUtils.setField(order, "status", "CANCELLED");
        assertError("ORDER_NOT_DISPATCHABLE", () -> service.accept(ASSIGNMENT_ID, principal));
        ReflectionTestUtils.setField(order, "status", "ASSIGNED");
        org.mockito.Mockito.doThrow(new IllegalStateException("persistence failure"))
                .when(assignmentRepository).flush();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> service.accept(ASSIGNMENT_ID, principal));
    }

    @Test
    void offerListIsPartnerScopedAndPaginationIsBounded() {
        when(userRepository.findByIdWithRoles(USER_ID)).thenReturn(Optional.of(user));
        when(partnerRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(partner));
        when(assignmentRepository.findPendingOffersByPartnerUserId(any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of()));
        assertEquals(0, service.listMyOffers(0, 20, principal).totalElements());
        verify(assignmentRepository).findPendingOffersByPartnerUserId(org.mockito.ArgumentMatchers.eq(USER_ID),
                org.mockito.ArgumentMatchers.eq(EVENT_AT), any());
        assertError("INVALID_PAGINATION", () -> service.listMyOffers(0, 51, principal));
    }

    @Test
    void inactiveAccountAndWrongDatabaseRoleAreRejected() {
        when(userRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertError("ACCOUNT_INACTIVE", () -> service.accept(ASSIGNMENT_ID, principal));

        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customerRole = org.mockito.Mockito.mock(Role.class);
        when(customerRole.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customerRole));
        assertError("DELIVERY_PARTNER_ROLE_REQUIRED", () -> service.accept(ASSIGNMENT_ID, principal));
    }

    private void resetAssignment() {
        ReflectionTestUtils.setField(assignment, "status", "ASSIGNED");
        ReflectionTestUtils.setField(assignment, "acceptedAt", null);
        ReflectionTestUtils.setField(assignment, "declinedAt", null);
        ReflectionTestUtils.setField(assignment, "declineReason", null);
    }

    private void assertError(String code, Runnable action) {
        ApiException error = assertThrows(ApiException.class, action::run);
        assertEquals(code, error.getCode());
    }

    private static final class CountingClock extends Clock {
        private final Instant instant;
        private final AtomicInteger reads = new AtomicInteger();

        private CountingClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            reads.incrementAndGet();
            return instant;
        }

        private int readCount() {
            return reads.get();
        }
    }
}
