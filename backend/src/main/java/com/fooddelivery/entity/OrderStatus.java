package com.fooddelivery.entity;

/** Values persisted in the existing orders.status VARCHAR(24) column. */
public enum OrderStatus {
    PLACED,
    CONFIRMED,
    PREPARING,
    READY_FOR_PICKUP,
    ASSIGNED,
    PICKED_UP,
    OUT_FOR_DELIVERY,
    DELIVERED,
    REJECTED,
    CANCELLED,
    DELIVERY_FAILED;

    public boolean isTerminal() {
        return this == DELIVERED || this == REJECTED || this == CANCELLED || this == DELIVERY_FAILED;
    }
}
