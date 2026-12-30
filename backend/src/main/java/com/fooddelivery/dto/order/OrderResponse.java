package com.fooddelivery.dto.order;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record OrderResponse(
        Long id,
        String orderNumber,
        String status,
        DeliveryAddressSnapshot addressSnapshot,
        List<OrderItemResponse> items,
        BigDecimal subtotal,
        BigDecimal deliveryFee,
        BigDecimal tax,
        BigDecimal discount,
        BigDecimal total,
        String paymentMethod,
        String paymentStatus,
        LocalDateTime placedAt) {

    public OrderResponse {
        items = List.copyOf(items);
    }
}
