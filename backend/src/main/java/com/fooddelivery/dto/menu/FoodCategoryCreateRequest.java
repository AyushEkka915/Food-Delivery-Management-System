package com.fooddelivery.dto.menu;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record FoodCategoryCreateRequest(
        @NotBlank @Size(max = 60) String name,
        @NotNull @Min(0) Integer displayOrder) { }
