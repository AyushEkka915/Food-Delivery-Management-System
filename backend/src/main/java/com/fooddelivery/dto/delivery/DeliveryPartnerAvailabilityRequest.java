package com.fooddelivery.dto.delivery;

import jakarta.validation.constraints.NotNull;

public record DeliveryPartnerAvailabilityRequest(@NotNull Boolean available) { }
