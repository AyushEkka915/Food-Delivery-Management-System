package com.fooddelivery.dto.order;

import java.math.BigDecimal;

public record OrderItemResponse(
        Long foodItemId,
        String name,
        BigDecimal unitPrice,
        int quantity,
        BigDecimal lineTotal,
        String notes) { }
