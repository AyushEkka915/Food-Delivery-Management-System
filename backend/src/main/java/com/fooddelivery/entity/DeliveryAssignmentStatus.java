package com.fooddelivery.entity;

/** Domain states stored as strings in delivery_assignments.status. */
public enum DeliveryAssignmentStatus {
    ASSIGNED,
    ACCEPTED,
    DECLINED,
    TIMED_OUT,
    PICKED_UP,
    COMPLETED,
    CANCELLED,
    DELIVERY_FAILED;

    public boolean isActive() {
        return this == ASSIGNED || this == ACCEPTED || this == PICKED_UP;
    }
}
