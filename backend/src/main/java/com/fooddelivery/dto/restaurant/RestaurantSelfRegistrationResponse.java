package com.fooddelivery.dto.restaurant;

public record RestaurantSelfRegistrationResponse(
        Long restaurantId,
        String restaurantName,
        String status,
        String message) { }
