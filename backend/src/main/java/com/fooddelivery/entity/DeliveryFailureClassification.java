package com.fooddelivery.entity;

/** Neutral operational descriptions; these values do not assign responsibility. */
public enum DeliveryFailureClassification {
    RECIPIENT_NOT_REACHED,
    LOCATION_ACCESS_ISSUE,
    PACKAGE_CONDITION_ISSUE,
    ORDER_CONTENT_ISSUE,
    DELIVERY_INTERRUPTED,
    SAFETY_OR_EMERGENCY,
    OTHER
}
