package com.fooddelivery.mapper;

import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.dto.order.OrderItemResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.Payment;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** Maps persisted order snapshots to API DTOs without consulting live menu values. */
public final class OrderResponseMapper {
    private OrderResponseMapper() { }

    public static OrderResponse toResponse(Order order, Collection<OrderItem> orderItems, Payment payment) {
        Objects.requireNonNull(order, "order is required");
        Objects.requireNonNull(orderItems, "orderItems are required");

        List<OrderItemResponse> itemResponses = orderItems.stream()
                .map(OrderResponseMapper::toItemResponse)
                .toList();
        DeliveryAddressSnapshot address = DeliveryAddressSnapshot.fromJsonMap(order.getAddressSnapshot());

        return new OrderResponse(order.getId(), order.getOrderNumber(), order.getStatus(), address, itemResponses,
                order.getSubtotal(), order.getDeliveryFee(), order.getTax(), order.getDiscount(), order.getTotal(),
                order.getPaymentMethod(), payment == null ? null : payment.getStatus(), order.getPlacedAt());
    }

    private static OrderItemResponse toItemResponse(OrderItem item) {
        Objects.requireNonNull(item, "order item is required");
        Long foodItemId = item.getFoodItem() == null ? null : item.getFoodItem().getId();
        return new OrderItemResponse(foodItemId, item.getItemNameSnapshot(), item.getUnitPriceSnapshot(),
                item.getQuantity(), item.getLineTotal(), item.getNotes());
    }
}
