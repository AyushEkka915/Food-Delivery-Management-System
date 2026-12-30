package com.fooddelivery.service.restaurant;

import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.mapper.OrderResponseMapper;
import com.fooddelivery.repository.OrderItemRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RestaurantOrderQueryService {
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;

    public RestaurantOrderQueryService(OrderRepository orderRepository, OrderItemRepository orderItemRepository,
            PaymentRepository paymentRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.paymentRepository = paymentRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> listMine(int page, int size, AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        if (page < 0 || size < 1 || size > 50) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page must be nonnegative and size must be between 1 and 50");
        }
        Page<Order> orders = orderRepository.findAllByRestaurant_Owner_Id(principal.getUserId(),
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("placedAt"), Sort.Order.desc("id"))));
        if (orders.isEmpty()) return PageResponse.from(orders.map(order -> (OrderResponse) null));

        List<Long> ids = orders.getContent().stream().map(Order::getId).toList();
        Map<Long, List<OrderItem>> items = orderItemRepository.findAllByOrderIdsOrderByOrderIdAscIdAsc(ids).stream()
                .collect(Collectors.groupingBy(item -> item.getOrder().getId()));
        Map<Long, List<Payment>> payments = paymentRepository.findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(ids).stream()
                .collect(Collectors.groupingBy(payment -> payment.getOrder().getId()));
        return PageResponse.from(orders.map(order -> {
            List<Payment> matching = payments.getOrDefault(order.getId(), List.of()).stream()
                    .filter(payment -> "COD".equals(order.getPaymentMethod()) && payment.isCodPayment()
                            || "DEMO".equals(order.getPaymentMethod()) && payment.isSimulatedDemoPayment())
                    .toList();
            if (matching.size() != 1) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ORDER_PAYMENT_INCONSISTENT",
                        "The order payment could not be loaded");
            }
            return OrderResponseMapper.toResponse(order, items.getOrDefault(order.getId(), List.of()),
                    matching.getFirst());
        }));
    }
}
