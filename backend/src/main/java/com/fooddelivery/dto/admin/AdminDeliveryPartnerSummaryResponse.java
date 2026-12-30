package com.fooddelivery.dto.admin;

public record AdminDeliveryPartnerSummaryResponse(
        Long id,
        Long userId,
        String name,
        String email,
        String phone,
        String vehicleType,
        String vehicleNumber,
        String status,
        boolean available) { }
