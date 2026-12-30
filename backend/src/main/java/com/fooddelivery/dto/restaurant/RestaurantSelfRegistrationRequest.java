package com.fooddelivery.dto.restaurant;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Public self-registration input; intentionally contains no role or approval fields. */
public record RestaurantSelfRegistrationRequest(
        @NotBlank @Size(max = 120) String ownerName,
        @NotBlank @Email @Size(max = 190) String email,
        @NotBlank @Pattern(regexp = "^[+0-9()\\- ]{7,20}$") String ownerPhone,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotBlank @Size(max = 150) String restaurantName,
        @NotBlank @Pattern(regexp = "^[+0-9()\\- ]{7,20}$") String restaurantPhone,
        @NotBlank @Size(max = 190) String addressLine,
        @NotBlank @Size(max = 80) String city,
        @NotBlank @Size(max = 80) String cuisine) { }
