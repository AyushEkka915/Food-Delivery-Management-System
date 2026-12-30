package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.LatestManagerAttemptLockTarget;
import com.fooddelivery.repository.DeliveryAssignmentRepository.PoolReleaseCandidate;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DeliveryPoolReleaseWorkerTest {
    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private DeliveryOrderPoolRepository poolRepository;
    @Mock private PoolReleaseCandidate candidate;
    @Mock private LatestManagerAttemptLockTarget latest;
    @Mock private DeliveryPartner partner;
    @Mock private DeliveryAssignment attempt;
    @Mock private Order order;
    @Mock private Restaurant restaurant;
    @Mock private Location location;
    private DeliveryPoolReleaseWorker worker;

    @BeforeEach
    void setUp() {
        DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
        properties.setOpenPoolRadiusKm(new BigDecimal("4.25"));
        properties.setOpenPoolLifetimeMinutes(30);
        worker = new DeliveryPoolReleaseWorker(orderRepository, partnerRepository, assignmentRepository,
                poolRepository, properties, Clock.fixed(Instant.parse("2026-11-02T10:02:03Z"), ZoneId.of("UTC")));
        Mockito.lenient().when(candidate.getAssignmentId()).thenReturn(11L);
        Mockito.lenient().when(candidate.getOrderId()).thenReturn(22L);
        Mockito.lenient().when(orderRepository.findByIdForUpdate(22L)).thenReturn(Optional.of(order));
        Mockito.lenient().when(order.getId()).thenReturn(22L);
        Mockito.lenient().when(order.getStatus()).thenReturn("ASSIGNED");
        Mockito.lenient().when(assignmentRepository.findLatestManagerAttemptLockTargetByOrderId(22L,
                DeliveryAssignmentSource.MANAGER)).thenReturn(Optional.of(latest));
        Mockito.lenient().when(latest.getAssignmentId()).thenReturn(11L);
        Mockito.lenient().when(latest.getPartnerId()).thenReturn(33L);
        Mockito.lenient().when(assignmentRepository.findActiveLockTargetByOrderId(22L)).thenReturn(Optional.empty());
        Mockito.lenient().when(partnerRepository.findByIdForUpdate(33L)).thenReturn(Optional.of(partner));
        Mockito.lenient().when(assignmentRepository.findByIdAndOrderIdAndPartnerIdForUpdate(11L, 22L, 33L))
                .thenReturn(Optional.of(attempt));
        Mockito.lenient().when(attempt.getAssignmentSource()).thenReturn(DeliveryAssignmentSource.MANAGER);
        Mockito.lenient().when(attempt.getStatus()).thenReturn(DeliveryAssignmentStatus.DECLINED.name());
        Mockito.lenient().when(poolRepository.findOpenByOrderIdForUpdate(22L)).thenReturn(Optional.empty());
        Mockito.lenient().when(order.getRestaurant()).thenReturn(restaurant);
        Mockito.lenient().when(restaurant.getLocation()).thenReturn(location);
        Mockito.lenient().when(location.getLatitude()).thenReturn(new BigDecimal("12.971600"));
        Mockito.lenient().when(location.getLongitude()).thenReturn(new BigDecimal("77.594600"));
        Mockito.lenient().when(poolRepository.findMaximumReleaseNoByOrderId(22L)).thenReturn(null);
    }

    @Test
    void declinedManagerAttemptCreatesPoolSnapshotWithConfiguredRadiusAndThirtyMinuteExpiry() {
        var result = worker.releaseIfStillEligible(candidate);

        assertTrue(result.released());
        assertEquals(1, result.releaseNo());
        ArgumentCaptor<DeliveryOrderPool> saved = ArgumentCaptor.forClass(DeliveryOrderPool.class);
        verify(poolRepository).saveAndFlush(saved.capture());
        DeliveryOrderPool pool = saved.getValue();
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
        assertEquals(LocalDateTime.of(2026, 11, 2, 15, 32, 3), pool.getReleasedAt());
        assertEquals(pool.getReleasedAt().plusMinutes(30), pool.getExpiresAt());
        assertEquals(new BigDecimal("4.25"), pool.getRadiusKm());
        assertEquals(new BigDecimal("12.971600"), pool.getRestaurantLatitude());
        assertEquals(new BigDecimal("77.594600"), pool.getRestaurantLongitude());
        assertEquals("ASSIGNED", order.getStatus());
        verify(orderRepository).findByIdForUpdate(22L);
        verify(poolRepository).findOpenByOrderIdForUpdate(22L);
    }

    @Test
    void timedOutManagerAttemptIsEligibleWithoutChangingOrder() {
        when(attempt.getStatus()).thenReturn(DeliveryAssignmentStatus.TIMED_OUT.name());

        assertTrue(worker.releaseIfStillEligible(candidate).released());
        verify(poolRepository).saveAndFlush(any(DeliveryOrderPool.class));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void activeAssignmentPreventsPoolRelease() {
        var active = org.mockito.Mockito.mock(
                com.fooddelivery.repository.DeliveryAssignmentRepository.ActiveAssignmentLockTarget.class);
        when(assignmentRepository.findActiveLockTargetByOrderId(22L))
                .thenReturn(Optional.of(active), Optional.of(active));
        when(active.getAssignmentId()).thenReturn(12L);
        when(active.getPartnerId()).thenReturn(44L);
        when(partnerRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(partner));
        when(assignmentRepository.findByIdAndOrderIdAndPartnerIdForUpdate(12L, 22L, 44L))
                .thenReturn(Optional.of(org.mockito.Mockito.mock(DeliveryAssignment.class)));

        InOrder locks = inOrder(orderRepository, partnerRepository, assignmentRepository);
        var result = worker.releaseIfStillEligible(candidate);

        assertFalse(result.released());
        assertEquals(DeliveryPoolReleaseWorker.SkipReason.ACTIVE_ASSIGNMENT_EXISTS, result.skipReason());
        verify(poolRepository, never()).saveAndFlush(any());
        locks.verify(orderRepository).findByIdForUpdate(22L);
        locks.verify(partnerRepository).findByIdForUpdate(33L);
        locks.verify(partnerRepository).findByIdForUpdate(44L);
        locks.verify(assignmentRepository).findByIdAndOrderIdAndPartnerIdForUpdate(11L, 22L, 33L);
        locks.verify(assignmentRepository).findByIdAndOrderIdAndPartnerIdForUpdate(12L, 22L, 44L);
    }

    @Test
    void existingOpenEntryPreventsDuplicateRelease() {
        when(poolRepository.findOpenByOrderIdForUpdate(22L))
                .thenReturn(Optional.of(org.mockito.Mockito.mock(DeliveryOrderPool.class)));

        var result = worker.releaseIfStillEligible(candidate);

        assertEquals(DeliveryPoolReleaseWorker.SkipReason.OPEN_POOL_ENTRY_EXISTS, result.skipReason());
        verify(poolRepository, never()).saveAndFlush(any());
    }

    @Test
    void incompatibleOrNonLatestAttemptsAreNotReleased() {
        when(attempt.getStatus()).thenReturn(DeliveryAssignmentStatus.ACCEPTED.name());
        var result = worker.releaseIfStillEligible(candidate);
        assertEquals(DeliveryPoolReleaseWorker.SkipReason.LATEST_ATTEMPT_NOT_RELEASEABLE, result.skipReason());
        verify(poolRepository, never()).saveAndFlush(any());
    }

    @Test
    void missingOrInvalidCoordinatesAreReportedWithoutCreatingPoolRow() {
        when(location.getLatitude()).thenReturn(null);
        assertEquals(DeliveryPoolReleaseWorker.SkipReason.MISSING_RESTAURANT_COORDINATES,
                worker.releaseIfStillEligible(candidate).skipReason());
        when(location.getLatitude()).thenReturn(new BigDecimal("91.000000"));
        assertEquals(DeliveryPoolReleaseWorker.SkipReason.INVALID_RESTAURANT_COORDINATES,
                worker.releaseIfStillEligible(candidate).skipReason());
        verify(poolRepository, never()).saveAndFlush(any());
    }

    @Test
    void locksOrderThenSortedPartnersThenSortedAssignmentsBeforePoolCheck() {
        InOrder ordered = inOrder(orderRepository, partnerRepository, assignmentRepository, poolRepository);

        worker.releaseIfStillEligible(candidate);

        ordered.verify(orderRepository).findByIdForUpdate(22L);
        ordered.verify(partnerRepository).findByIdForUpdate(33L);
        ordered.verify(assignmentRepository).findByIdAndOrderIdAndPartnerIdForUpdate(11L, 22L, 33L);
        ordered.verify(poolRepository).findOpenByOrderIdForUpdate(22L);
    }
}
