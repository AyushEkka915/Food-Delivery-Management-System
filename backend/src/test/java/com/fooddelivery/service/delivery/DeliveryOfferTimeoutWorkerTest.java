package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Order;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.ExpiredManagerOfferTarget;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DeliveryOfferTimeoutWorkerTest {
    private static final Instant NOW = Instant.parse("2026-11-02T10:02:00Z");
    private static final LocalDateTime EVENT_AT = LocalDateTime.of(2026, 11, 2, 15, 32);
    private static final Long ORDER_ID = 41L;
    private static final Long PARTNER_ID = 42L;
    private static final Long ASSIGNMENT_ID = 43L;

    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;

    @Test
    void expiredAssignedManagerOfferTransitionsAndUsesOneClockInstantAfterLocks() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT.minusSeconds(1),
                new CountingClock(NOW));

        assertTrue(fixture.worker().timeOutIfStillEligible(fixture.target()));

        assertEquals("TIMED_OUT", fixture.assignment().getStatus());
        assertFalse(DeliveryAssignmentStatus.valueOf(fixture.assignment().getStatus()).isActive());
        assertEquals(EVENT_AT, fixture.assignment().getTimedOutAt());
        assertEquals(1, ((CountingClock) fixture.clock()).readCount());
        verify(assignmentRepository).flush();
        verifyLockOrder(fixture);
    }

    @Test
    void deadlineEqualityIsExpired() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT,
                Clock.fixed(NOW, ZoneId.of("UTC")));

        assertTrue(fixture.worker().timeOutIfStillEligible(fixture.target()));
        assertEquals("TIMED_OUT", fixture.assignment().getStatus());
        assertEquals(EVENT_AT, fixture.assignment().getTimedOutAt());
    }

    @Test
    void futureDeadlineIsNotTimedOut() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT.plusSeconds(1),
                Clock.fixed(NOW, ZoneId.of("UTC")));

        assertFalse(fixture.worker().timeOutIfStillEligible(fixture.target()));
        assertEquals("ASSIGNED", fixture.assignment().getStatus());
        verify(assignmentRepository, never()).flush();
    }

    @Test
    void acceptedAndPickedUpAssignmentsAreUntouched() {
        for (String status : new String[] {"ACCEPTED", "PICKED_UP"}) {
            Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, status, EVENT_AT.minusSeconds(1),
                    Clock.fixed(NOW, ZoneId.of("UTC")));
            assertFalse(fixture.worker().timeOutIfStillEligible(fixture.target()));
            assertEquals(status, fixture.assignment().getStatus());
            verify(assignmentRepository, never()).flush();
        }
    }

    @Test
    void openPoolAttemptIsNotTimedOut() {
        Fixture fixture = fixture(DeliveryAssignmentSource.OPEN_POOL, "ASSIGNED", null,
                Clock.fixed(NOW, ZoneId.of("UTC")));

        assertFalse(fixture.worker().timeOutIfStillEligible(fixture.target()));
        assertEquals("ASSIGNED", fixture.assignment().getStatus());
        verify(assignmentRepository, never()).flush();
    }

    @Test
    void duplicateProcessingTimesOutOnlyOnce() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT.minusSeconds(1),
                Clock.fixed(NOW, ZoneId.of("UTC")));

        assertTrue(fixture.worker().timeOutIfStillEligible(fixture.target()));
        assertFalse(fixture.worker().timeOutIfStillEligible(fixture.target()));

        assertEquals("TIMED_OUT", fixture.assignment().getStatus());
        verify(assignmentRepository).flush();
    }

    @Test
    void acceptanceThatCommitsBeforeTimeoutRecheckWins() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT.plusSeconds(60),
                Clock.fixed(NOW, ZoneId.of("UTC")));
        fixture.assignment().accept(EVENT_AT.minusSeconds(1));

        assertFalse(fixture.worker().timeOutIfStillEligible(fixture.target()));
        assertEquals("ACCEPTED", fixture.assignment().getStatus());
        verify(assignmentRepository, never()).flush();
    }

    @Test
    void timeoutThatWinsPreventsLaterAcceptance() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT.minusSeconds(1),
                Clock.fixed(NOW, ZoneId.of("UTC")));

        assertTrue(fixture.worker().timeOutIfStillEligible(fixture.target()));
        assertThrows(IllegalStateException.class, () -> fixture.assignment().accept(EVENT_AT.plusSeconds(1)));
        assertEquals("TIMED_OUT", fixture.assignment().getStatus());
    }

    @Test
    void failedDomainTransitionPropagatesWithoutFlush() {
        Fixture fixture = fixture(DeliveryAssignmentSource.MANAGER, "ASSIGNED", EVENT_AT.minusSeconds(1),
                Clock.fixed(NOW, ZoneId.of("UTC")));
        DeliveryAssignment spy = org.mockito.Mockito.spy(fixture.assignment());
        org.mockito.Mockito.doThrow(new IllegalStateException("transition failure")).when(spy).timeOut(EVENT_AT);
        when(assignmentRepository.findByIdAndOrderIdAndPartnerIdForUpdate(
                ASSIGNMENT_ID, ORDER_ID, PARTNER_ID)).thenReturn(Optional.of(spy));

        assertThrows(IllegalStateException.class, () -> fixture.worker().timeOutIfStillEligible(fixture.target()));
        verify(assignmentRepository, never()).flush();
    }

    private Fixture fixture(DeliveryAssignmentSource source, String status, LocalDateTime deadline, Clock clock) {
        Order order = org.mockito.Mockito.mock(Order.class);
        when(order.getStatus()).thenReturn("ASSIGNED");
        DeliveryPartner partner = org.mockito.Mockito.mock(DeliveryPartner.class);
        when(partner.getId()).thenReturn(PARTNER_ID);
        DeliveryAssignment assignment = DeliveryAssignment.createAttempt(order, partner, 1, source,
                EVENT_AT.minusMinutes(2), deadline);
        ReflectionTestUtils.setField(assignment, "id", ASSIGNMENT_ID);
        if ("ACCEPTED".equals(status)) {
            assignment.accept(EVENT_AT.minusSeconds(30));
        } else if ("PICKED_UP".equals(status)) {
            assignment.accept(EVENT_AT.minusSeconds(30));
            assignment.markPickedUp(EVENT_AT.minusSeconds(20));
        }

        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(partnerRepository.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(assignmentRepository.findByIdAndOrderIdAndPartnerIdForUpdate(
                ASSIGNMENT_ID, ORDER_ID, PARTNER_ID)).thenReturn(Optional.of(assignment));
        ExpiredManagerOfferTarget target = org.mockito.Mockito.mock(ExpiredManagerOfferTarget.class);
        when(target.getAssignmentId()).thenReturn(ASSIGNMENT_ID);
        when(target.getOrderId()).thenReturn(ORDER_ID);
        when(target.getPartnerId()).thenReturn(PARTNER_ID);
        DeliveryOfferTimeoutWorker worker = new DeliveryOfferTimeoutWorker(
                orderRepository, partnerRepository, assignmentRepository, clock);
        return new Fixture(worker, assignment, target, clock);
    }

    private void verifyLockOrder(Fixture fixture) {
        InOrder locks = inOrder(orderRepository, partnerRepository, assignmentRepository);
        locks.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        locks.verify(partnerRepository).findByIdForUpdate(PARTNER_ID);
        locks.verify(assignmentRepository).findByIdAndOrderIdAndPartnerIdForUpdate(
                ASSIGNMENT_ID, ORDER_ID, PARTNER_ID);
    }

    private record Fixture(DeliveryOfferTimeoutWorker worker, DeliveryAssignment assignment,
            ExpiredManagerOfferTarget target, Clock clock) { }

    private static final class CountingClock extends Clock {
        private final Instant instant;
        private final AtomicInteger reads = new AtomicInteger();

        private CountingClock(Instant instant) {
            this.instant = instant;
        }

        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { reads.incrementAndGet(); return instant; }
        private int readCount() { return reads.get(); }
    }
}
