package com.fooddelivery.entity;

import java.util.Map;
import java.util.Set;

/** Pure order-state validation. Actor authorization belongs in the application service. */
public final class OrderTransitionPolicy {
    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = Map.ofEntries(
            Map.entry(OrderStatus.PLACED,
                    Set.of(OrderStatus.CONFIRMED, OrderStatus.REJECTED, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.CONFIRMED, Set.of(OrderStatus.PREPARING, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.PREPARING, Set.of(OrderStatus.READY_FOR_PICKUP)),
            Map.entry(OrderStatus.READY_FOR_PICKUP, Set.of(OrderStatus.ASSIGNED)),
            Map.entry(OrderStatus.ASSIGNED, Set.of(OrderStatus.PICKED_UP, OrderStatus.DELIVERY_FAILED)),
            Map.entry(OrderStatus.PICKED_UP, Set.of(OrderStatus.OUT_FOR_DELIVERY, OrderStatus.DELIVERY_FAILED)),
            Map.entry(OrderStatus.OUT_FOR_DELIVERY, Set.of(OrderStatus.DELIVERED, OrderStatus.DELIVERY_FAILED)),
            Map.entry(OrderStatus.DELIVERED, Set.of()),
            Map.entry(OrderStatus.REJECTED, Set.of()),
            Map.entry(OrderStatus.CANCELLED, Set.of()),
            Map.entry(OrderStatus.DELIVERY_FAILED, Set.of()));

    private OrderTransitionPolicy() { }

    public static void requireAllowed(OrderStatus from, OrderStatus to) {
        if (from == null || to == null || !ALLOWED.getOrDefault(from, Set.of()).contains(to)) {
            throw new IllegalStateException("Order cannot transition from " + from + " to " + to);
        }
    }

    /** Exceptional administrator cancellation may close any nonterminal order. */
    public static void requireAdministratorCancellationAllowed(OrderStatus from) {
        if (from == null || from.isTerminal()) {
            throw new IllegalStateException("A terminal or unknown order cannot be cancelled");
        }
    }

    public static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A nonblank reason is required");
        }
        String normalized = reason.trim();
        if (normalized.length() > 255) {
            throw new IllegalArgumentException("Reason must not exceed 255 characters");
        }
        return normalized;
    }
}
