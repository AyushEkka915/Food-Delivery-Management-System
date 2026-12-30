package com.fooddelivery.dto.restaurant;

import com.fooddelivery.entity.enums.RestaurantStatus;
import java.time.LocalDateTime;

/** Safe Admin-only directory projection; deliberately excludes account credentials and tokens. */
public record AdminRestaurantDirectoryResponse(
        Long id,
        String name,
        Long ownerUserId,
        String ownerName,
        String ownerEmail,
        String phone,
        String addressLine,
        String city,
        RestaurantStatus status,
        LocalDateTime registeredAt) { }
