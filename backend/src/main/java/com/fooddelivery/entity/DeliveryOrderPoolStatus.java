package com.fooddelivery.entity;

/** Lifecycle of one immutable open-pool release record. */
public enum DeliveryOrderPoolStatus {
    OPEN,
    CLAIMED,
    EXPIRED,
    CLOSED
}
