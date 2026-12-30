package com.fooddelivery.dto.delivery;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** The manager chooses only the delivery partner; all assignment state is server-controlled. */
public record ManagerDeliveryOfferRequest(
        @NotNull(message = "Delivery partner ID is required")
        @Positive(message = "Delivery partner ID must be positive")
        Long deliveryPartnerId) { }
