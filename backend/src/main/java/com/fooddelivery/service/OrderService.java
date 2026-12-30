package com.fooddelivery.service;

import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.mapper.OrderResponseMapper;
import com.fooddelivery.repository.OrderItemRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private static final String CUSTOMER_AUTHORITY = "ROLE_CUSTOMER";
    private static final int MAX_PAGE_SIZE = 50;
    private static final String COD_PROVIDER = "COD";
    private static final String COD_METHOD = "COD";

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        PaymentRepository paymentRepository,
                        UserRepository userRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.paymentRepository = paymentRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> listMyOrders(int page, int size, AuthenticatedUser principal) {
        validatePagination(page, size);
        Long customerId = requireActiveCustomer(principal);
        Sort sort = Sort.by(Sort.Order.desc("placedAt"), Sort.Order.desc("id"));
        Page<Order> orders = orderRepository.findAllByCustomer_Id(customerId, PageRequest.of(page, size, sort));
        if (orders.isEmpty()) {
            return new PageResponse<>(List.of(), orders.getNumber(), orders.getSize(), orders.getTotalElements(),
                    orders.getTotalPages(), orders.isFirst(), orders.isLast(), orders.hasNext(),
                    orders.hasPrevious());
        }

        List<Long> orderIds = orders.getContent().stream().map(Order::getId).toList();
        List<OrderItem> items = orderItemRepository.findAllByOrderIdsOrderByOrderIdAscIdAsc(orderIds);
        List<Payment> payments = paymentRepository.findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(orderIds);
        Map<Long, List<OrderItem>> itemsByOrderId = items.stream()
                .collect(Collectors.groupingBy(item -> item.getOrder().getId()));
        Map<Long, List<Payment>> paymentsByOrderId = payments.stream()
                .collect(Collectors.groupingBy(payment -> payment.getOrder().getId()));

        Page<OrderResponse> responses = orders.map(order -> OrderResponseMapper.toResponse(
                order,
                itemsByOrderId.getOrDefault(order.getId(), List.of()),
                requiredOrderPayment(order, paymentsByOrderId.getOrDefault(order.getId(), List.of()))));
        return PageResponse.from(responses);
    }

    @Transactional(readOnly = true)
    public OrderResponse getMyOrder(Long orderId, AuthenticatedUser principal) {
        if (orderId == null || orderId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ORDER_ID", "Order ID must be positive");
        }
        Long customerId = requireActiveCustomer(principal);
        Order order = orderRepository.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(OrderService::orderNotFound);
        List<OrderItem> items = orderItemRepository.findAllByOrderIdOrderByIdAsc(orderId);
        List<Payment> payments = paymentRepository.findAllByOrder_IdOrderByCreatedAtAscIdAsc(orderId);
        return OrderResponseMapper.toResponse(order, items, requiredOrderPayment(order, payments));
    }

    private Long requireActiveCustomer(AuthenticatedUser principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
                    "Authentication is required");
        }
        boolean customerRole = principal.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(CUSTOMER_AUTHORITY::equals);
        if (!customerRole) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_ROLE_REQUIRED",
                    "Only customers can access their orders");
        }
        User customer = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND",
                        "Customer account was not found"));
        if (customer.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE",
                    "An active customer account is required");
        }
        return customer.getId();
    }

    private static Payment requiredOrderPayment(Order order, Collection<Payment> payments) {
        List<Payment> matching = payments.stream()
                .filter(payment -> COD_PROVIDER.equals(order.getPaymentMethod()) && payment.isCodPayment()
                        || "DEMO".equals(order.getPaymentMethod()) && payment.isSimulatedDemoPayment())
                .toList();
        if (matching.size() != 1) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ORDER_PAYMENT_INCONSISTENT",
                    "The order payment could not be loaded");
        }
        return matching.getFirst();
    }

    private static void validatePagination(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page must be nonnegative and size must be between 1 and 50");
        }
    }

    private static ApiException orderNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order was not found");
    }
}
