package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.Order;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository.ExpiredOpenPoolTarget;
import com.fooddelivery.repository.OrderRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.mockito.Mockito;

class DeliveryPoolExpirationWorkerTest {
    private static final LocalDateTime EXPIRES_AT = LocalDateTime.of(2026, 11, 2, 15, 30);
    private static final Instant DECISION_INSTANT = Instant.parse("2026-11-02T10:00:00Z");

    private final OrderRepository orderRepository = Mockito.mock(OrderRepository.class);
    private final DeliveryOrderPoolRepository poolRepository = Mockito.mock(DeliveryOrderPoolRepository.class);
    private final ExpiredOpenPoolTarget target = Mockito.mock(ExpiredOpenPoolTarget.class);
    private final Order order = Mockito.mock(Order.class);
    private DeliveryPoolExpirationWorker worker;
    private DeliveryOrderPool openPool;

    @BeforeEach
    void setUp() {
        worker = new DeliveryPoolExpirationWorker(orderRepository, poolRepository,
                Clock.fixed(DECISION_INSTANT, ZoneId.of("UTC")));
        when(target.getPoolId()).thenReturn(10L);
        when(target.getOrderId()).thenReturn(20L);
        when(orderRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(order));
        when(order.getId()).thenReturn(20L);
        openPool = openPool(EXPIRES_AT);
        when(poolRepository.findOpenByIdForUpdate(10L)).thenReturn(Optional.of(openPool));
    }

    @Test
    void expiresOpenEntryAtExactExpiryAndPreservesSnapshots() {
        var result = worker.expireIfStillEligible(target);

        assertEquals(DeliveryPoolExpirationWorker.ExpirationResult.EXPIRED, result);
        assertEquals(DeliveryOrderPoolStatus.EXPIRED, openPool.getStatus());
        assertEquals(EXPIRES_AT, openPool.getClosedAt());
        assertEquals(7, openPool.getReleaseNo());
        assertEquals(new BigDecimal("3.00"), openPool.getRadiusKm());
        assertEquals(new BigDecimal("12.971600"), openPool.getRestaurantLatitude());
        assertEquals(new BigDecimal("77.594600"), openPool.getRestaurantLongitude());
        verify(orderRepository).findByIdForUpdate(20L);
        verify(poolRepository).findOpenByIdForUpdate(10L);
        verify(poolRepository).flush();
    }

    @Test
    void skipsPoolThatIsNotExpiredAtLockedRecheck() {
        openPool = openPool(EXPIRES_AT.plusNanos(1));
        when(poolRepository.findOpenByIdForUpdate(10L)).thenReturn(Optional.of(openPool));

        assertEquals(DeliveryPoolExpirationWorker.ExpirationResult.NOT_EXPIRED,
                worker.expireIfStillEligible(target));
        assertEquals(DeliveryOrderPoolStatus.OPEN, openPool.getStatus());
        verify(poolRepository, never()).flush();
    }

    @Test
    void closedOrClaimedEntriesAreNotChanged() {
        DeliveryOrderPool closed = openPool(EXPIRES_AT.minusHours(1));
        closed.close(EXPIRES_AT.minusMinutes(30));
        when(poolRepository.findOpenByIdForUpdate(10L)).thenReturn(Optional.empty());
        assertEquals(DeliveryPoolExpirationWorker.ExpirationResult.POOL_CHANGED,
                worker.expireIfStillEligible(target));
        assertEquals(DeliveryOrderPoolStatus.CLOSED, closed.getStatus());

        DeliveryOrderPool claimed = openPool(EXPIRES_AT.plusHours(1));
        DeliveryAssignment assignment = Mockito.mock(DeliveryAssignment.class);
        when(assignment.getId()).thenReturn(30L);
        when(assignment.getOrder()).thenReturn(order);
        when(assignment.getAssignmentSource()).thenReturn(DeliveryAssignmentSource.OPEN_POOL);
        when(assignment.getStatus()).thenReturn("ACCEPTED");
        claimed.claim(assignment, EXPIRES_AT.minusMinutes(30));
        assertEquals(DeliveryOrderPoolStatus.CLAIMED, claimed.getStatus());
        assertEquals(EXPIRES_AT.minusMinutes(30), claimed.getClaimedAt());
        verify(poolRepository, never()).flush();
    }

    @Test
    void missingOrderDoesNotLockOrMutatePool() {
        when(orderRepository.findByIdForUpdate(20L)).thenReturn(Optional.empty());

        assertEquals(DeliveryPoolExpirationWorker.ExpirationResult.ORDER_MISSING,
                worker.expireIfStillEligible(target));
        verify(poolRepository, never()).findOpenByIdForUpdate(10L);
        assertEquals(DeliveryOrderPoolStatus.OPEN, openPool.getStatus());
    }

    @Test
    void expirationDoesNotChangeAnOrderThatIsNoLongerInDispatchState() {
        when(order.getStatus()).thenReturn("CANCELLED");

        assertEquals(DeliveryPoolExpirationWorker.ExpirationResult.EXPIRED,
                worker.expireIfStillEligible(target));

        assertEquals("CANCELLED", order.getStatus());
        assertEquals(DeliveryOrderPoolStatus.EXPIRED, openPool.getStatus());
        verify(orderRepository, never()).save(order);
    }

    @Test
    void poolStateChangedBeforeLockedReadIsSkipped() {
        when(poolRepository.findOpenByIdForUpdate(10L)).thenReturn(Optional.empty());

        assertEquals(DeliveryPoolExpirationWorker.ExpirationResult.POOL_CHANGED,
                worker.expireIfStillEligible(target));
    }

    @Test
    void domainTransitionFailurePropagatesWithoutFlush() {
        DeliveryPoolExpirationWorker failingWorker = new DeliveryPoolExpirationWorker(
                orderRepository, poolRepository, Clock.fixed(DECISION_INSTANT, ZoneId.of("UTC")));
        DeliveryOrderPool spy = Mockito.spy(openPool);
        Mockito.doThrow(new IllegalStateException("domain failure")).when(spy).expire(EXPIRES_AT);
        when(poolRepository.findOpenByIdForUpdate(10L)).thenReturn(Optional.of(spy));

        assertThrows(IllegalStateException.class, () -> failingWorker.expireIfStillEligible(target));
        verify(poolRepository, never()).flush();
    }

    @Test
    void workerMethodUsesRequiresNewTransaction() throws Exception {
        Transactional transactional = DeliveryPoolExpirationWorker.class
                .getMethod("expireIfStillEligible", ExpiredOpenPoolTarget.class)
                .getAnnotation(Transactional.class);
        assertEquals(Propagation.REQUIRES_NEW, transactional.propagation());
    }

    private DeliveryOrderPool openPool(LocalDateTime expiresAt) {
        DeliveryOrderPool pool = DeliveryOrderPool.release(order, 7, expiresAt.minusHours(2), expiresAt,
                new BigDecimal("3.00"), new BigDecimal("12.971600"), new BigDecimal("77.594600"));
        ReflectionTestUtils.setField(pool, "id", 10L);
        return pool;
    }
}
