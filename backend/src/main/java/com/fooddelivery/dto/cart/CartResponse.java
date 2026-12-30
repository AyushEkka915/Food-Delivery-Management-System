package com.fooddelivery.dto.cart;

import java.math.BigDecimal;
import java.util.List;

public record CartResponse(
        RestaurantInfo restaurant,
        List<CartItemResponse> items,
        int totalItemCount,
        BigDecimal subtotal) {

    public CartResponse {
        items = List.copyOf(items);
    }

    public record RestaurantInfo(Long id, String name) { }
}
