package com.fooddelivery.dto.order;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record OrderReasonRequest(@NotBlank @Size(max = 255) String reason) { }
