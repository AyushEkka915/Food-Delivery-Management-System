package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.enums.RestaurantStatus;
import jakarta.persistence.Column;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class OrderStatusHistoryTest {
    private static final LocalDateTime EVENT_AT = LocalDateTime.of(2026, 10, 31, 11, 12, 13, 456_000_000);

    @Test
    void createsInitialPlacedEventAndPreservesTimestampThroughPrePersistCallback() {
        User customer = customer();
        Order order = order(customer);

        OrderStatusHistory history = OrderStatusHistory.create(
                order, null, "PLACED", customer, "CUSTOMER", null, EVENT_AT);
        history.onCreate();

        assertEquals(order, history.getOrder());
        assertNull(history.getFromStatus());
        assertEquals("PLACED", history.getToStatus());
        assertEquals(7L, history.getChangedBy().getId());
        assertEquals("CUSTOMER", history.getActorRole());
        assertNull(history.getNote());
        assertEquals(EVENT_AT, history.getCreatedAt());
    }

    @Test
    void createsNormalTransitionEventWithOptionalNote() {
        User customer = customer();
        Order order = order(customer);
        order.confirm(EVENT_AT);

        OrderStatusHistory history = OrderStatusHistory.create(
                order, "PLACED", "CONFIRMED", customer, "RESTAURANT", "Accepted", EVENT_AT);

        assertEquals("PLACED", history.getFromStatus());
        assertEquals("CONFIRMED", history.getToStatus());
        assertEquals("RESTAURANT", history.getActorRole());
        assertEquals("Accepted", history.getNote());
        assertEquals(EVENT_AT, history.getCreatedAt());
    }

    @Test
    void rejectsMissingPreviousStatusExceptForInitialPlaced() {
        User customer = customer();
        Order order = order(customer);
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, null, "CONFIRMED", customer, "CUSTOMER", null, EVENT_AT));
    }

    @Test
    void rejectsInvalidStatusesAndUnapprovedStatusPairs() {
        User customer = customer();
        Order order = order(customer);
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, null, "NOT_A_STATUS", customer, "CUSTOMER", null, EVENT_AT));
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, "PLACED", "DELIVERED", customer, "CUSTOMER", null, EVENT_AT));
    }

    @Test
    void rejectsBlankAndUnsupportedActorRolesAndOverlongRole() {
        User customer = customer();
        Order order = order(customer);
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, null, "PLACED", customer, " ", null, EVENT_AT));
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, null, "PLACED", customer, "X".repeat(33), null, EVENT_AT));
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, null, "PLACED", customer, "RESTAURANT_MANAGER", null, EVENT_AT));
    }

    @Test
    void rejectsOverlongNoteAndMissingTimestampOrActor() {
        User customer = customer();
        Order order = order(customer);
        assertThrows(IllegalArgumentException.class, () -> OrderStatusHistory.create(
                order, null, "PLACED", customer, "CUSTOMER", "n".repeat(256), EVENT_AT));
        assertThrows(NullPointerException.class, () -> OrderStatusHistory.create(
                order, null, "PLACED", customer, "CUSTOMER", null, null));
        assertThrows(NullPointerException.class, () -> OrderStatusHistory.create(
                order, null, "PLACED", null, "CUSTOMER", null, EVENT_AT));
    }

    @Test
    void legacyNullActorRoleRemainsReadableAndColumnRemainsNullable() throws Exception {
        User customer = customer();
        OrderStatusHistory history = OrderStatusHistory.create(
                order(customer), null, "PLACED", customer, "CUSTOMER", null, EVENT_AT);
        ReflectionTestUtils.setField(history, "actorRole", null);

        Field actorRoleField = OrderStatusHistory.class.getDeclaredField("actorRole");
        assertTrue(actorRoleField.getAnnotation(Column.class).nullable());
        assertNull(history.getActorRole());
    }

    @Test
    void createdOnlyCallbackStillSuppliesDefaultTimestampWhenNoneWasProvided() {
        CreatedOnlyProbe probe = new CreatedOnlyProbe();

        probe.persistLikeCallback();

        assertTrue(probe.getCreatedAt() != null);
    }

    private static User customer() {
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("CUSTOMER");
        User user = User.registerCustomer("Test Customer", "history@example.com", "9000000999", "hash", role);
        ReflectionTestUtils.setField(user, "id", 7L);
        return user;
    }

    private static Order order(User customer) {
        Restaurant restaurant = mock(Restaurant.class);
        when(restaurant.getStatus()).thenReturn(RestaurantStatus.APPROVED);
        return Order.create("HIST-000000000000000001", customer, restaurant, null,
                Map.of("line1", "One Road"), null, new BigDecimal("10.00"), new BigDecimal("10.00"), "COD");
    }

    private static final class CreatedOnlyProbe extends CreatedOnlyEntity {
        void persistLikeCallback() { onCreate(); }
    }
}
