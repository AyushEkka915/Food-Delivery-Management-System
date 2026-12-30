package com.fooddelivery.dto.delivery;

import jakarta.validation.constraints.Size;

public record DeclineDeliveryOfferRequest(
        @Size(max = 255, message = "Decline reason must be at most 255 characters")
        String reason) { }
