package com.fooddelivery.dto.delivery;

import com.fooddelivery.entity.DeliveryContactMethod;
import com.fooddelivery.entity.DeliveryContactOutcome;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DeliveryContactAttemptRequest(
        @NotNull DeliveryContactMethod method,
        @NotNull DeliveryContactOutcome outcome,
        @Size(max = 1000) String note) { }
