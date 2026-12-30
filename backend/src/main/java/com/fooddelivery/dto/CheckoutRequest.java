package com.fooddelivery.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Client-supplied input for checkout; all order values are calculated by the server. */
public record CheckoutRequest(
        @NotNull(message = "Address ID is required")
        @Positive(message = "Address ID must be positive")
        Long addressId) { }
