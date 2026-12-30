package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderLifecycleDomainTest {
    private static final LocalDateTime BASE_TIME = LocalDateTime.parse("2026-10-01T09:00:00");

    @Test
    void transitionPolicyAcceptsOnlyTheApprovedStatePairs() {
        Map<OrderStatus, Set<OrderStatus>> allowed = Map.ofEntries(
                Map.entry(OrderStatus.PLACED,
                        Set.of(OrderStatus.CONFIRMED, OrderStatus.REJECTED, OrderStatus.CANCELLED)),
                Map.entry(OrderStatus.CONFIRMED, Set.of(OrderStatus.PREPARING, OrderStatus.CANCELLED)),
                Map.entry(OrderStatus.PREPARING, Set.of(OrderStatus.READY_FOR_PICKUP)),
                Map.entry(OrderStatus.READY_FOR_PICKUP, Set.of(OrderStatus.ASSIGNED)),
                Map.entry(OrderStatus.ASSIGNED, Set.of(OrderStatus.PICKED_UP, OrderStatus.DELIVERY_FAILED)),
                Map.entry(OrderStatus.PICKED_UP, Set.of(OrderStatus.OUT_FOR_DELIVERY, OrderStatus.DELIVERY_FAILED)),
                Map.entry(OrderStatus.OUT_FOR_DELIVERY,
                        Set.of(OrderStatus.DELIVERED, OrderStatus.DELIVERY_FAILED)));

        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                if (allowed.getOrDefault(from, Set.of()).contains(to)) {
                    assertDoesNotThrow(() -> OrderTransitionPolicy.requireAllowed(from, to),
                            () -> from + " -> " + to + " should be allowed");
                } else {
                    assertThrows(IllegalStateException.class,
                            () -> OrderTransitionPolicy.requireAllowed(from, to),
                            () -> from + " -> " + to + " should be rejected");
                }
            }
        }
    }

    @Test
    void progressesThroughEveryApprovedNormalTransitionAndSetsAvailableTimestamps() {
        Order order = order();
        LocalDateTime confirmedAt = BASE_TIME.plusMinutes(1);
        LocalDateTime preparingAt = BASE_TIME.plusMinutes(2);
        LocalDateTime readyAt = BASE_TIME.plusMinutes(3);
        LocalDateTime assignedAt = BASE_TIME.plusMinutes(4);
        LocalDateTime pickedUpAt = BASE_TIME.plusMinutes(5);
        LocalDateTime outForDeliveryAt = BASE_TIME.plusMinutes(6);
        LocalDateTime deliveredAt = BASE_TIME.plusMinutes(7);

        order.confirm(confirmedAt);
        order.startPreparation(preparingAt);
        order.markReadyForPickup(readyAt);
        order.assignDelivery(assignedAt);
        order.markPickedUp(pickedUpAt);
        order.markOutForDelivery(outForDeliveryAt);
        order.markDelivered(deliveredAt);

        assertEquals(OrderStatus.DELIVERED.name(), order.getStatus());
        assertEquals(confirmedAt, order.getConfirmedAt());
        assertEquals(preparingAt, order.getPreparedAt());
        assertEquals(readyAt, order.getReadyAt());
        assertEquals(deliveredAt, order.getDeliveredAt());
        assertNull(order.getCancelledAt());
    }

    @Test
    void rejectsOutOfOrderProgressionWithoutChangingCurrentStatus() {
        Order order = order();

        assertThrows(IllegalStateException.class, () -> order.startPreparation(BASE_TIME));
        assertEquals(OrderStatus.PLACED.name(), order.getStatus());
        assertNull(order.getPreparedAt());
    }

    @Test
    void rejectionRequiresReasonAndIsTerminal() {
        Order order = order();
        assertThrows(IllegalArgumentException.class, () -> order.reject("  ", BASE_TIME));
        assertEquals(OrderStatus.PLACED.name(), order.getStatus());

        order.reject("Restaurant cannot fulfill this order", BASE_TIME);

        assertEquals(OrderStatus.REJECTED.name(), order.getStatus());
        assertNull(order.getCancelledAt());
        assertThrows(IllegalStateException.class, () -> order.confirm(BASE_TIME.plusMinutes(1)));
    }

    @Test
    void customerOrRestaurantCancellationIsAllowedOnlyBeforePreparation() {
        Order placed = order();
        placed.cancel("Customer changed plans", BASE_TIME);
        assertEquals(OrderStatus.CANCELLED.name(), placed.getStatus());
        assertEquals("Customer changed plans", placed.getCancelReason());
        assertEquals(BASE_TIME, placed.getCancelledAt());

        Order confirmed = order();
        confirmed.confirm(BASE_TIME);
        confirmed.cancel("Restaurant cannot fulfill before cooking", BASE_TIME.plusMinutes(1));
        assertEquals(OrderStatus.CANCELLED.name(), confirmed.getStatus());

        Order preparing = order();
        preparing.confirm(BASE_TIME);
        preparing.startPreparation(BASE_TIME.plusMinutes(1));
        assertThrows(IllegalStateException.class,
                () -> preparing.cancel("Too late", BASE_TIME.plusMinutes(2)));
        assertEquals(OrderStatus.PREPARING.name(), preparing.getStatus());
        assertNull(preparing.getCancelledAt());
    }

    @Test
    void repeatedCancellationDoesNotChangeTimestampOrReason() {
        Order order = order();
        order.cancel("Initial reason", BASE_TIME);

        assertThrows(IllegalStateException.class,
                () -> order.cancel("Retry reason", BASE_TIME.plusMinutes(5)));

        assertEquals(BASE_TIME, order.getCancelledAt());
        assertEquals("Initial reason", order.getCancelReason());
    }

    @Test
    void administratorCanCancelActiveLaterStageButNotTerminalOrder() {
        Order order = order();
        order.confirm(BASE_TIME);
        order.startPreparation(BASE_TIME.plusMinutes(1));
        order.cancelByAdministrator("Exceptional service recovery", BASE_TIME.plusMinutes(2));

        assertEquals(OrderStatus.CANCELLED.name(), order.getStatus());
        assertEquals(BASE_TIME.plusMinutes(2), order.getCancelledAt());
        assertThrows(IllegalStateException.class,
                () -> order.cancelByAdministrator("Retry", BASE_TIME.plusMinutes(3)));
    }

    @Test
    void deliveryFailureRequiresReasonAndIsTerminalWithoutChangingDeliveryTimestamp() {
        Order order = order();
        order.confirm(BASE_TIME);
        order.startPreparation(BASE_TIME.plusMinutes(1));
        order.markReadyForPickup(BASE_TIME.plusMinutes(2));
        order.assignDelivery(BASE_TIME.plusMinutes(3));
        order.markPickedUp(BASE_TIME.plusMinutes(4));

        assertThrows(IllegalArgumentException.class,
                () -> order.failDelivery(" ", BASE_TIME.plusMinutes(5)));
        order.failDelivery("Customer unavailable", BASE_TIME.plusMinutes(5));

        assertEquals(OrderStatus.DELIVERY_FAILED.name(), order.getStatus());
        assertNull(order.getDeliveredAt());
        assertThrows(IllegalStateException.class,
                () -> order.markOutForDelivery(BASE_TIME.plusMinutes(6)));
    }

    @Test
    void allTerminalStatusesRejectFurtherTransitions() {
        Order delivered = order();
        delivered.confirm(BASE_TIME);
        delivered.startPreparation(BASE_TIME);
        delivered.markReadyForPickup(BASE_TIME);
        delivered.assignDelivery(BASE_TIME);
        delivered.markPickedUp(BASE_TIME);
        delivered.markOutForDelivery(BASE_TIME);
        delivered.markDelivered(BASE_TIME);
        assertThrows(IllegalStateException.class, () -> delivered.cancelByAdministrator("reason", BASE_TIME));

        Order rejected = order();
        rejected.reject("reason", BASE_TIME);
        assertThrows(IllegalStateException.class, () -> rejected.cancelByAdministrator("reason", BASE_TIME));

        Order cancelled = order();
        cancelled.cancel("reason", BASE_TIME);
        assertThrows(IllegalStateException.class, () -> cancelled.confirm(BASE_TIME));

        Order failed = order();
        failed.confirm(BASE_TIME);
        failed.startPreparation(BASE_TIME);
        failed.markReadyForPickup(BASE_TIME);
        failed.assignDelivery(BASE_TIME);
        failed.failDelivery("reason", BASE_TIME);
        assertThrows(IllegalStateException.class, () -> failed.cancelByAdministrator("reason", BASE_TIME));
    }

    @Test
    void transitionRequiresExplicitTimestampAndReasonFitsDatabaseColumn() {
        Order order = order();
        assertThrows(NullPointerException.class, () -> order.confirm(null));
        assertThrows(IllegalArgumentException.class, () -> order.cancel("x".repeat(256), BASE_TIME));
        assertEquals(OrderStatus.PLACED.name(), order.getStatus());
    }

    @Test
    void codPaymentCanBePaidAndRepeatedPaymentIsHarmless() {
        Payment payment = payment("COD", "COD");

        payment.markCodPaid();
        payment.markCodPaid();

        assertEquals("PAID", payment.getStatus());
    }

    @Test
    void codPaymentCanBeVoidedAndRepeatedVoidIsHarmless() {
        Payment payment = payment("COD", "COD");

        payment.voidUnpaidCodPayment();
        payment.voidUnpaidCodPayment();

        assertEquals("VOID", payment.getStatus());
    }

    @Test
    void paidAndVoidedPaymentsCannotTransitionToTheOppositeState() {
        Payment paid = payment("COD", "COD");
        paid.markCodPaid();
        assertThrows(IllegalStateException.class, paid::voidUnpaidCodPayment);
        assertEquals("PAID", paid.getStatus());

        Payment voided = payment("COD", "COD");
        voided.voidUnpaidCodPayment();
        assertThrows(IllegalStateException.class, voided::markCodPaid);
        assertEquals("VOID", voided.getStatus());
    }

    @Test
    void paymentLifecycleMethodsRejectNonCodPayments() {
        Payment online = payment("ONLINE", "ONLINE");

        assertThrows(IllegalStateException.class, online::markCodPaid);
        assertThrows(IllegalStateException.class, online::voidUnpaidCodPayment);
        assertEquals("PENDING", online.getStatus());
    }

    private static Payment payment(String provider, String method) {
        return Payment.create(order(), provider, "test-payment-key", BigDecimal.ONE, method);
    }

    private static Order order() {
        Map<String, Object> address = Map.of(
                "label", "Home", "line1", "1 Test Street", "city", "Delhi", "pincode", "110001");
        return Order.create("ORDER-LIFECYCLE-TEST", new User(), new Restaurant(), null,
                address, null, BigDecimal.ONE, BigDecimal.ONE, "COD");
    }
}
