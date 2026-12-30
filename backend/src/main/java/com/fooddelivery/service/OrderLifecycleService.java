package com.fooddelivery.service;

import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.OrderTransitionPolicy;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.OrderItemRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.OrderStatusHistoryRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Transactional business operations for customer, restaurant, and administrator order transitions. */
@Service
public class OrderLifecycleService {
    private static final String CUSTOMER = "CUSTOMER";
    private static final String RESTAURANT = "RESTAURANT";
    private static final String ADMIN = "ADMIN";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final FoodItemRepository foodItemRepository;
    private final PaymentRepository paymentRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final DeliveryAssignmentRepository deliveryAssignmentRepository;
    private final DeliveryPartnerRepository deliveryPartnerRepository;
    private final DeliveryOrderPoolRepository deliveryOrderPoolRepository;
    private final Clock clock;

    public OrderLifecycleService(UserRepository userRepository,
                                 OrderRepository orderRepository,
                                 OrderItemRepository orderItemRepository,
                                 FoodItemRepository foodItemRepository,
                                 PaymentRepository paymentRepository,
                                 OrderStatusHistoryRepository historyRepository,
                                 DeliveryAssignmentRepository deliveryAssignmentRepository,
                                 DeliveryPartnerRepository deliveryPartnerRepository,
                                 DeliveryOrderPoolRepository deliveryOrderPoolRepository,
                                 Clock clock) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository is required");
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository is required");
        this.orderItemRepository = Objects.requireNonNull(orderItemRepository, "orderItemRepository is required");
        this.foodItemRepository = Objects.requireNonNull(foodItemRepository, "foodItemRepository is required");
        this.paymentRepository = Objects.requireNonNull(paymentRepository, "paymentRepository is required");
        this.historyRepository = Objects.requireNonNull(historyRepository, "historyRepository is required");
        this.deliveryAssignmentRepository = Objects.requireNonNull(
                deliveryAssignmentRepository, "deliveryAssignmentRepository is required");
        this.deliveryPartnerRepository = Objects.requireNonNull(
                deliveryPartnerRepository, "deliveryPartnerRepository is required");
        this.deliveryOrderPoolRepository = Objects.requireNonNull(
                deliveryOrderPoolRepository, "deliveryOrderPoolRepository is required");
        this.clock = Objects.requireNonNull(clock, "clock is required");
    }

    @Transactional
    public void cancelOrder(Long orderId, String reason, AuthenticatedUser principal) {
        validateOrderId(orderId);
        String note = requireReason(reason);
        User actor = lockActor(principal, CUSTOMER);
        Order order = orderRepository.findByIdAndCustomerIdForUpdate(orderId, actor.getId())
                .orElseThrow(OrderLifecycleService::orderNotFound);
        cancel(order, actor, CUSTOMER, note);
    }

    @Transactional
    public void confirmOrder(Long orderId, AuthenticatedUser principal) {
        transitionAsRestaurant(orderId, principal, (order, actor) -> {
            requireFulfillablePayment(order);
            validateNormalTransition(order, OrderStatus.CONFIRMED);
            transitionAndRecord(order, actor, RESTAURANT, null, order::confirm);
        });
    }

    @Transactional
    public void rejectOrder(Long orderId, String reason, AuthenticatedUser principal) {
        validateOrderId(orderId);
        String note = requireReason(reason);
        User actor = lockActor(principal, RESTAURANT);
        Order order = findRestaurantOrder(orderId, actor.getId());
        validateNormalTransition(order, OrderStatus.REJECTED);
        RestorationPlan restoration = prepareInventoryRestoration(order);
        Payment payment = lockAndValidateOrderPayment(order);
        transitionAndRecord(order, actor, RESTAURANT, note, at -> order.reject(note, at));
        restoration.restore();
        voidPendingPayment(payment);
    }

    @Transactional
    public void cancelRestaurantOrder(Long orderId, String reason, AuthenticatedUser principal) {
        validateOrderId(orderId);
        String note = requireReason(reason);
        User actor = lockActor(principal, RESTAURANT);
        Order order = findRestaurantOrder(orderId, actor.getId());
        cancel(order, actor, RESTAURANT, note);
    }

    @Transactional
    public void startPreparation(Long orderId, AuthenticatedUser principal) {
        transitionAsRestaurant(orderId, principal, (order, actor) -> {
            requireFulfillablePayment(order);
            validateNormalTransition(order, OrderStatus.PREPARING);
            transitionAndRecord(order, actor, RESTAURANT, null, order::startPreparation);
        });
    }

    @Transactional
    public void markReadyForPickup(Long orderId, AuthenticatedUser principal) {
        transitionAsRestaurant(orderId, principal, (order, actor) -> {
            requireFulfillablePayment(order);
            validateNormalTransition(order, OrderStatus.READY_FOR_PICKUP);
            transitionAndRecord(order, actor, RESTAURANT, null, order::markReadyForPickup);
        });
    }

    @Transactional
    public void cancelOrderAsAdmin(Long orderId, String reason, AuthenticatedUser principal) {
        validateOrderId(orderId);
        String note = requireReason(reason);
        User actor = lockActor(principal, ADMIN);
        Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow(OrderLifecycleService::orderNotFound);
        if (OrderStatus.CANCELLED.name().equals(order.getStatus())) {
            throw alreadyCancelled();
        }
        validateAdministratorCancellation(order);
        closeActiveDeliveryAssignment(orderId);
        closeOpenDeliveryPoolEntry(orderId);

        boolean restoreInventory = isBeforePreparation(order);
        RestorationPlan restoration = restoreInventory ? prepareInventoryRestoration(order) : RestorationPlan.empty();
        Payment payment = lockAndValidateOrderPayment(order);
        transitionAndRecord(order, actor, ADMIN, note, at -> order.cancelByAdministrator(note, at));
        restoration.restore();
        voidPendingPayment(payment);
    }

    /**
     * Order is already locked. Discover partner without locking the assignment, then lock partner
     * and finally re-read the assignment under a scoped write lock.
     */
    private void closeActiveDeliveryAssignment(Long orderId) {
        DeliveryAssignmentRepository.ActiveAssignmentLockTarget target = deliveryAssignmentRepository
                .findActiveLockTargetByOrderId(orderId).orElse(null);
        if (target == null) {
            return;
        }

        DeliveryPartner partner = deliveryPartnerRepository.findByIdForUpdate(target.getPartnerId())
                .orElseThrow(OrderLifecycleService::assignmentInconsistent);
        DeliveryAssignment assignment = deliveryAssignmentRepository
                .findActiveByIdAndOrderIdAndPartnerIdForUpdate(
                        target.getAssignmentId(), orderId, partner.getId())
                .orElseThrow(OrderLifecycleService::assignmentInconsistent);

        if (DeliveryAssignmentStatus.PICKED_UP.name().equals(assignment.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "ACTIVE_DELIVERY_AFTER_PICKUP",
                    "Administrator cancellation after pickup requires delivery recovery handling");
        }
        if (!DeliveryAssignmentStatus.ASSIGNED.name().equals(assignment.getStatus())
                && !DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment.getStatus())) {
            throw assignmentInconsistent();
        }
        assignment.cancel();
    }

    /** The order is already locked; preserve the pool generation while making it unclaimable. */
    private void closeOpenDeliveryPoolEntry(Long orderId) {
        DeliveryOrderPool openPool = deliveryOrderPoolRepository.findOpenByOrderIdForUpdate(orderId).orElse(null);
        if (openPool != null) {
            LocalDateTime closedAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
            openPool.close(closedAt);
        }
    }

    private void transitionAsRestaurant(Long orderId, AuthenticatedUser principal, RestaurantTransition operation) {
        validateOrderId(orderId);
        User actor = lockActor(principal, RESTAURANT);
        Order order = findRestaurantOrder(orderId, actor.getId());
        operation.apply(order, actor);
    }

    private void cancel(Order order, User actor, String actorRole, String reason) {
        if (OrderStatus.CANCELLED.name().equals(order.getStatus())) {
            throw alreadyCancelled();
        }
        validateNormalTransition(order, OrderStatus.CANCELLED);

        boolean restoreInventory = isBeforePreparation(order);
        RestorationPlan restoration = restoreInventory ? prepareInventoryRestoration(order) : RestorationPlan.empty();
        Payment payment = lockAndValidateOrderPayment(order);
        transitionAndRecord(order, actor, actorRole, reason, at -> order.cancel(reason, at));
        restoration.restore();
        voidPendingPayment(payment);
    }

    private User lockActor(AuthenticatedUser principal, String requiredRole) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        User actor = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED", "Authentication is required"));
        if (actor.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active account is required");
        }
        boolean hasRole = actor.getRoles().stream().anyMatch(role -> requiredRole.equals(role.getName()));
        if (!hasRole) {
            throw new ApiException(HttpStatus.FORBIDDEN, requiredRole + "_ROLE_REQUIRED",
                    "The authenticated account does not have the required role");
        }
        return actor;
    }

    private Order findRestaurantOrder(Long orderId, Long ownerId) {
        return orderRepository.findByIdAndRestaurantOwnerIdForUpdate(orderId, ownerId)
                .orElseThrow(OrderLifecycleService::orderNotFound);
    }

    private void validateNormalTransition(Order order, OrderStatus next) {
        OrderStatus current = currentStatus(order);
        try {
            OrderTransitionPolicy.requireAllowed(current, next);
        } catch (IllegalStateException exception) {
            throw invalidTransition();
        }
    }

    private void validateAdministratorCancellation(Order order) {
        try {
            OrderTransitionPolicy.requireAdministratorCancellationAllowed(currentStatus(order));
        } catch (IllegalStateException exception) {
            throw invalidTransition();
        }
    }

    private static OrderStatus currentStatus(Order order) {
        try {
            return OrderStatus.valueOf(order.getStatus());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalidTransition();
        }
    }

    private void transitionAndRecord(Order order, User actor, String actorRole, String note,
                                     OrderTransition transition) {
        String previousStatus = order.getStatus();
        LocalDateTime eventAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        try {
            transition.apply(eventAt);
        } catch (IllegalStateException exception) {
            throw invalidTransition();
        }
        OrderStatusHistory history = OrderStatusHistory.create(
                order, previousStatus, order.getStatus(), actor, actorRole, note, eventAt);
        historyRepository.saveAndFlush(history);
    }

    private RestorationPlan prepareInventoryRestoration(Order order) {
        List<OrderItem> orderItems = orderItemRepository.findAllByOrderIdOrderByIdAsc(order.getId());
        if (orderItems.isEmpty()) {
            throw inventoryInconsistent("Order has no item snapshots");
        }

        Map<Long, Integer> requestedQuantities = new TreeMap<>();
        for (OrderItem orderItem : orderItems) {
            Integer quantity = orderItem.getQuantity();
            if (quantity == null || quantity <= 0) {
                throw inventoryInconsistent("Order contains an invalid quantity snapshot");
            }
            FoodItem foodItem = orderItem.getFoodItem();
            if (foodItem == null) {
                continue;
            }
            Long foodItemId = foodItem.getId();
            if (foodItemId == null) {
                throw inventoryInconsistent("Order contains an invalid food item reference");
            }
            try {
                requestedQuantities.merge(foodItemId, quantity, Math::addExact);
            } catch (ArithmeticException exception) {
                throw inventoryInconsistent("Restored quantity exceeds the supported range");
            }
        }
        if (requestedQuantities.isEmpty()) {
            return RestorationPlan.empty();
        }

        Long restaurantId = order.getRestaurant() == null ? null : order.getRestaurant().getId();
        if (restaurantId == null) {
            throw inventoryInconsistent("Order restaurant is missing");
        }
        List<FoodItem> lockedItems = foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                requestedQuantities.keySet(), restaurantId);
        Map<Long, FoodItem> byId = new LinkedHashMap<>();
        for (FoodItem item : lockedItems) {
            if (item.getId() == null || byId.putIfAbsent(item.getId(), item) != null) {
                throw inventoryInconsistent("Inventory lock query returned invalid rows");
            }
        }
        if (!byId.keySet().equals(requestedQuantities.keySet())) {
            throw inventoryInconsistent("One or more referenced inventory rows are missing");
        }

        List<StockRestoration> restorations = new ArrayList<>(requestedQuantities.size());
        requestedQuantities.forEach((id, quantity) -> restorations.add(new StockRestoration(byId.get(id), quantity)));
        return new RestorationPlan(List.copyOf(restorations));
    }

    private Payment lockAndValidateOrderPayment(Order order) {
        List<Payment> payments = "COD".equals(order.getPaymentMethod())
                ? paymentRepository.findCodPaymentsByOrderIdForUpdateOrderByIdAsc(order.getId())
                : paymentRepository.findPaymentsByOrderIdForUpdateOrderByIdAsc(order.getId());
        if (payments.size() != 1) {
            throw paymentInconsistent("Expected exactly one supported payment for the order");
        }
        Payment payment = payments.getFirst();
        if (payment.isCodPayment() && "COD".equals(order.getPaymentMethod())) {
            if (!"PENDING".equals(payment.getStatus()) && !"VOID".equals(payment.getStatus())) {
                throw paymentInconsistent("COD payment cannot be voided in its current state");
            }
        } else if (!"DEMO".equals(order.getPaymentMethod()) || !payment.isSimulatedDemoPayment()) {
            throw paymentInconsistent("Payment identity or status is not supported for this order");
        }
        return payment;
    }

    private void requireFulfillablePayment(Order order) {
        Payment payment = lockAndValidateOrderPayment(order);
        if ("COD".equals(order.getPaymentMethod()) && payment.isCodPayment()
                && "PENDING".equals(payment.getStatus())) return;
        if (payment.isSimulatedDemoPayment()) return;
        throw paymentInconsistent("The order does not have an eligible payment state for fulfillment");
    }

    private static void voidPendingPayment(Payment payment) {
        if (payment.isCodPayment() && "PENDING".equals(payment.getStatus())) {
            try {
                payment.voidUnpaidCodPayment();
            } catch (IllegalStateException exception) {
                throw paymentInconsistent("COD payment state changed unexpectedly");
            }
        }
    }

    private static boolean isBeforePreparation(Order order) {
        return OrderStatus.PLACED.name().equals(order.getStatus())
                || OrderStatus.CONFIRMED.name().equals(order.getStatus());
    }

    private static String requireReason(String reason) {
        try {
            return OrderTransitionPolicy.requireReason(reason);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ORDER_REASON",
                    "A nonblank reason of at most 255 characters is required");
        }
    }

    private static void validateOrderId(Long orderId) {
        if (orderId == null || orderId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ORDER_ID", "Order ID must be a positive integer");
        }
    }

    private static ApiException orderNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order was not found");
    }

    private static ApiException alreadyCancelled() {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_ALREADY_CANCELLED", "Order is already cancelled");
    }

    private static ApiException invalidTransition() {
        return new ApiException(HttpStatus.CONFLICT, "INVALID_ORDER_TRANSITION",
                "The requested order transition is not allowed");
    }

    private static ApiException paymentInconsistent(String message) {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_PAYMENT_INCONSISTENT", message);
    }

    private static ApiException inventoryInconsistent(String message) {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_INVENTORY_INCONSISTENT", message);
    }

    private static ApiException assignmentInconsistent() {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_ASSIGNMENT_INCONSISTENT",
                "The active delivery assignment could not be reconciled with the order");
    }

    @FunctionalInterface
    private interface RestaurantTransition {
        void apply(Order order, User actor);
    }

    @FunctionalInterface
    private interface OrderTransition {
        void apply(LocalDateTime occurredAt);
    }

    private record StockRestoration(FoodItem item, int quantity) { }

    private record RestorationPlan(List<StockRestoration> restorations) {
        static RestorationPlan empty() { return new RestorationPlan(List.of()); }

        void restore() {
            for (StockRestoration restoration : restorations) {
                try {
                    restoration.item().restoreStock(restoration.quantity());
                } catch (IllegalArgumentException | IllegalStateException exception) {
                    throw inventoryInconsistent("Inventory restoration failed");
                }
            }
        }
    }
}
