package com.fooddelivery.dto.cart;

import java.math.BigDecimal;

public record CartItemResponse(
        Long foodItemId,
        String name,
        BigDecimal unitPrice,
        int quantity,
        BigDecimal itemSubtotal,
        boolean available,
        String unavailableReason) { }
