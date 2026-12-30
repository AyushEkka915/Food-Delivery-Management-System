package com.fooddelivery.dto.cart;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record AddCartItemRequest(
        @NotNull @Positive Long foodItemId,
        @NotNull @Min(1) @Max(20) Integer quantity) { }
