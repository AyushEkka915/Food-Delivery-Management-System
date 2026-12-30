package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DeliveryOrderPoolTest {
    private static final LocalDateTime RELEASED_AT = LocalDateTime.of(2026, 11, 1, 12, 0);
    private static final BigDecimal LATITUDE = new BigDecimal("20.296100");
    private static final BigDecimal LONGITUDE = new BigDecimal("85.824500");

    @Test
    void releaseCreatesOpenSnapshotWithValidatedValues() {
        DeliveryOrderPool pool = release(new BigDecimal("3"));

        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
        assertEquals(1, pool.getReleaseNo());
        assertEquals(new BigDecimal("3.00"), pool.getRadiusKm());
        assertEquals(LATITUDE, pool.getRestaurantLatitude());
        assertEquals(LONGITUDE, pool.getRestaurantLongitude());
        assertNull(pool.getClaimedAt());
        assertNull(pool.getClaimedAssignment());
        assertNull(pool.getClosedAt());
    }

    @Test
    void rejectsInvalidReleaseNumberRadiusScaleOrBoundsCoordinatesAndExpiry() {
        assertThrows(IllegalArgumentException.class, () -> DeliveryOrderPool.release(order(), 0, RELEASED_AT,
                RELEASED_AT.plusMinutes(30), new BigDecimal("3.00"), LATITUDE, LONGITUDE));
        assertThrows(IllegalArgumentException.class, () -> release(new BigDecimal("0.99")));
        assertThrows(IllegalArgumentException.class, () -> release(new BigDecimal("15.01")));
        assertThrows(IllegalArgumentException.class, () -> release(new BigDecimal("3.001")));
        assertThrows(IllegalArgumentException.class, () -> DeliveryOrderPool.release(order(), 1, RELEASED_AT,
                RELEASED_AT.plusMinutes(30), new BigDecimal("3.00"), new BigDecimal("90.000001"), LONGITUDE));
        assertThrows(IllegalArgumentException.class, () -> DeliveryOrderPool.release(order(), 1, RELEASED_AT,
                RELEASED_AT.plusMinutes(30), new BigDecimal("3.00"), LATITUDE, new BigDecimal("180.000001")));
        assertThrows(IllegalArgumentException.class, () -> DeliveryOrderPool.release(order(), 1, RELEASED_AT,
                RELEASED_AT, new BigDecimal("3.00"), LATITUDE, LONGITUDE));
    }

    @Test
    void claimRequiresPersistedAssignmentForSameOrderAndWithinReleaseWindow() {
        Order order = order();
        DeliveryOrderPool pool = DeliveryOrderPool.release(order, 1, RELEASED_AT,
                RELEASED_AT.plusMinutes(30), new BigDecimal("3.00"), LATITUDE, LONGITUDE);
        DeliveryAssignment assignment = mock(DeliveryAssignment.class);
        when(assignment.getId()).thenReturn(7L);
        when(assignment.getOrder()).thenReturn(order);
        when(assignment.getAssignmentSource()).thenReturn(DeliveryAssignmentSource.OPEN_POOL);
        when(assignment.getStatus()).thenReturn("ACCEPTED");

        pool.claim(assignment, RELEASED_AT.plusMinutes(2));

        assertEquals(DeliveryOrderPoolStatus.CLAIMED, pool.getStatus());
        assertEquals(assignment, pool.getClaimedAssignment());
        assertEquals(RELEASED_AT.plusMinutes(2), pool.getClaimedAt());
        assertThrows(IllegalStateException.class, () -> pool.claim(assignment, RELEASED_AT.plusMinutes(3)));
    }

    @Test
    void expiryAndCloseAreTerminalAndPreserveReleaseRecord() {
        DeliveryOrderPool expired = release(new BigDecimal("1.00"));
        expired.expire(expired.getExpiresAt());
        assertEquals(DeliveryOrderPoolStatus.EXPIRED, expired.getStatus());
        assertEquals(expired.getExpiresAt(), expired.getClosedAt());
        assertThrows(IllegalStateException.class, () -> expired.close(expired.getExpiresAt()));

        DeliveryOrderPool closed = release(new BigDecimal("15.00"));
        closed.close(RELEASED_AT.plusMinutes(1));
        assertEquals(DeliveryOrderPoolStatus.CLOSED, closed.getStatus());
        assertThrows(IllegalStateException.class, () -> closed.expire(closed.getExpiresAt()));
    }

    @Test
    void rejectsClaimForAnotherOrder() {
        DeliveryOrderPool pool = release(new BigDecimal("3.00"));
        DeliveryAssignment assignment = mock(DeliveryAssignment.class);
        when(assignment.getId()).thenReturn(8L);
        when(assignment.getOrder()).thenReturn(mock(Order.class));
        assertThrows(IllegalArgumentException.class, () -> pool.claim(assignment, RELEASED_AT.plusMinutes(1)));
    }

    @Test
    void claimedPoolReleaseRemainsClaimedWhenItsAssignmentIsCancelled() throws Exception {
        Order order = order();
        order.confirm(RELEASED_AT.minusMinutes(4));
        order.startPreparation(RELEASED_AT.minusMinutes(3));
        order.markReadyForPickup(RELEASED_AT.minusMinutes(2));
        order.assignDelivery(RELEASED_AT.minusMinutes(1));
        DeliveryOrderPool pool = DeliveryOrderPool.release(order, 1, RELEASED_AT,
                RELEASED_AT.plusMinutes(30), new BigDecimal("3.00"), LATITUDE, LONGITUDE);
        DeliveryAssignment assignment = DeliveryAssignment.createAttempt(order, partner(), 2,
                DeliveryAssignmentSource.OPEN_POOL, RELEASED_AT.plusMinutes(1), null);
        Field id = AuditableEntity.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(assignment, 7L);
        assignment.accept(RELEASED_AT.plusMinutes(2));
        pool.claim(assignment, RELEASED_AT.plusMinutes(2));

        pool.getClaimedAssignment().cancel();

        assertEquals("CANCELLED", assignment.getStatus());
        assertEquals(DeliveryOrderPoolStatus.CLAIMED, pool.getStatus());
        assertEquals(assignment, pool.getClaimedAssignment());
        assertEquals(RELEASED_AT.plusMinutes(2), pool.getClaimedAt());
        assertThrows(IllegalStateException.class, () -> pool.close(RELEASED_AT.plusMinutes(3)));
    }

    @Test
    void exposesOnlyApprovedPoolStatuses() {
        assertEquals(java.util.Set.of("OPEN", "CLAIMED", "EXPIRED", "CLOSED"),
                java.util.Arrays.stream(DeliveryOrderPoolStatus.values()).map(Enum::name)
                        .collect(java.util.stream.Collectors.toSet()));
    }

    private static DeliveryOrderPool release(BigDecimal radius) {
        return DeliveryOrderPool.release(order(), 1, RELEASED_AT, RELEASED_AT.plusMinutes(30), radius,
                LATITUDE, LONGITUDE);
    }

    private static Order order() {
        return Order.create("POOL-ORDER-000000000001", mock(User.class), mock(Restaurant.class), null,
                Map.of("line1", "Test Road"), null, new BigDecimal("10.00"), new BigDecimal("10.00"), "COD");
    }

    private static DeliveryPartner partner() {
        return DeliveryPartner.create(mock(User.class), "BICYCLE", "WB00AA0000");
    }
}
