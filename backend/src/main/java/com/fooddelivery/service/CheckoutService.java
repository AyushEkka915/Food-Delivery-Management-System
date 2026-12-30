package com.fooddelivery.service;

import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.CartItem;
import com.fooddelivery.entity.CheckoutIdempotency;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.mapper.OrderResponseMapper;
import com.fooddelivery.repository.AddressRepository;
import com.fooddelivery.repository.CartRepository;
import com.fooddelivery.repository.CheckoutIdempotencyRepository;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.OrderItemRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.OrderStatusHistoryRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.service.restaurant.RestaurantOpeningHoursPolicy;
import com.fooddelivery.service.payment.PaymentService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Performs the demo checkout atomically; the legacy constructor remains for isolated COD callers. */
@Service
public class CheckoutService {
    private static final String CUSTOMER_AUTHORITY = "ROLE_CUSTOMER";
    private static final String PAYMENT_METHOD = "COD";
    private static final String DEMO_PAYMENT_METHOD = "DEMO";
    private static final BigDecimal ZERO_MONEY = new BigDecimal("0.00");
    private static final int MAX_CART_QUANTITY = 20;

    private final UserRepository userRepository;
    private final CheckoutIdempotencyRepository checkoutIdempotencyRepository;
    private final CartRepository cartRepository;
    private final RestaurantRepository restaurantRepository;
    private final AddressRepository addressRepository;
    private final FoodItemRepository foodItemRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;
    private final RestaurantOpeningHoursPolicy openingHoursPolicy;
    private final PaymentService paymentService;

    @Autowired
    public CheckoutService(UserRepository userRepository,
                           CheckoutIdempotencyRepository checkoutIdempotencyRepository,
                           CartRepository cartRepository,
                           RestaurantRepository restaurantRepository,
                           AddressRepository addressRepository,
                           FoodItemRepository foodItemRepository,
                           OrderRepository orderRepository,
                           OrderStatusHistoryRepository orderStatusHistoryRepository,
                           OrderItemRepository orderItemRepository,
                           PaymentRepository paymentRepository,
                           RestaurantOpeningHoursPolicy openingHoursPolicy,
                           PaymentService paymentService) {
        this.userRepository = userRepository;
        this.checkoutIdempotencyRepository = checkoutIdempotencyRepository;
        this.cartRepository = cartRepository;
        this.restaurantRepository = restaurantRepository;
        this.addressRepository = addressRepository;
        this.foodItemRepository = foodItemRepository;
        this.orderRepository = orderRepository;
        this.orderStatusHistoryRepository = orderStatusHistoryRepository;
        this.orderItemRepository = orderItemRepository;
        this.paymentRepository = paymentRepository;
        this.openingHoursPolicy = openingHoursPolicy;
        this.paymentService = paymentService;
    }

    /** Retained for isolated legacy callers; Spring always uses the gateway-aware constructor. */
    public CheckoutService(UserRepository userRepository,
                           CheckoutIdempotencyRepository checkoutIdempotencyRepository,
                           CartRepository cartRepository,
                           RestaurantRepository restaurantRepository,
                           AddressRepository addressRepository,
                           FoodItemRepository foodItemRepository,
                           OrderRepository orderRepository,
                           OrderStatusHistoryRepository orderStatusHistoryRepository,
                           OrderItemRepository orderItemRepository,
                           PaymentRepository paymentRepository,
                           RestaurantOpeningHoursPolicy openingHoursPolicy) {
        this(userRepository, checkoutIdempotencyRepository, cartRepository, restaurantRepository, addressRepository,
                foodItemRepository, orderRepository, orderStatusHistoryRepository, orderItemRepository,
                paymentRepository, openingHoursPolicy, null);
    }

    /**
     * The replay flag lets a future controller return 200 for a replay and 201 for a new order,
     * without putting transport concerns into this service.
     */
    @Transactional
    public CheckoutResult checkout(Long authenticatedCustomerId, Long addressId, String idempotencyKey) {
        validateRequest(authenticatedCustomerId, addressId, idempotencyKey);
        boolean demoCheckout = paymentService != null;
        String paymentMethod = demoCheckout ? DEMO_PAYMENT_METHOD : PAYMENT_METHOD;
        String fingerprint = fingerprint(addressId, paymentMethod);

        // Global lock order begins with the customer. Cart mutations use this same lock.
        User customer = userRepository.findByIdForUpdate(authenticatedCustomerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND",
                        "Customer account was not found"));
        validateCustomer(customer);

        var prior = checkoutIdempotencyRepository
                .findByCustomerIdAndIdempotencyKey(authenticatedCustomerId, idempotencyKey);
        if (prior.isPresent()) {
            CheckoutIdempotency record = prior.get();
            if (!record.getRequestFingerprint().equals(fingerprint)) {
                throw conflict("IDEMPOTENCY_KEY_REUSED", "This idempotency key was used for a different checkout request");
            }
            return new CheckoutResult(loadOriginalResponse(record.getOrder().getId()), true);
        }

        List<CartItem> cartItems = cartRepository.findAllByUserIdForUpdateOrderByIdAsc(authenticatedCustomerId);
        if (cartItems.isEmpty()) {
            throw conflict("CART_EMPTY", "The cart is empty");
        }

        Long restaurantId = validateCartAndGetRestaurantId(cartItems, authenticatedCustomerId,
                cartRepository.findDistinctRestaurantIdsByUserId(authenticatedCustomerId));
        Restaurant restaurant = restaurantRepository.findByIdForUpdate(restaurantId)
                .orElseThrow(() -> conflict("RESTAURANT_NOT_ORDERABLE", "The restaurant is not available for checkout"));
        if (restaurant.getStatus() != RestaurantStatus.APPROVED) {
            throw conflict("RESTAURANT_NOT_ORDERABLE", "The restaurant is not approved for ordering");
        }
        if (!openingHoursPolicy.isOpen(restaurant)) {
            throw conflict("RESTAURANT_CLOSED", "The restaurant is currently outside its opening hours");
        }

        Address address = addressRepository.findByIdAndUser_Id(addressId, authenticatedCustomerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ADDRESS_NOT_FOUND",
                        "Delivery address was not found"));
        DeliveryAddressSnapshot addressSnapshot = DeliveryAddressSnapshot.fromAddress(address);

        Map<Long, Integer> quantitiesByFoodItemId = quantitiesByFoodItem(cartItems);
        List<FoodItem> lockedFoodItems = foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                quantitiesByFoodItemId.keySet(), restaurantId);
        Map<Long, FoodItem> foodItemsById = lockedFoodItems.stream()
                .collect(Collectors.toMap(FoodItem::getId, item -> item));
        if (!foodItemsById.keySet().equals(quantitiesByFoodItemId.keySet())) {
            throw conflict("FOOD_ITEM_UNAVAILABLE", "One or more cart items are no longer available");
        }

        List<CheckoutLine> lines = validateAndPriceLines(quantitiesByFoodItemId, foodItemsById, restaurantId);
        BigDecimal subtotal = lines.stream().map(CheckoutLine::lineTotal)
                .reduce(ZERO_MONEY, BigDecimal::add).setScale(2, RoundingMode.UNNECESSARY);
        try {
            validateMoney(subtotal, "order subtotal");
        } catch (IllegalArgumentException ex) {
            throw conflict("ORDER_TOTAL_OUT_OF_RANGE", "The order total exceeds the supported amount");
        }
        BigDecimal total = subtotal; // MVP: no tax, delivery fee, discount, or coupon.

        // The gateway is local and server-configured. A decline happens before inventory or
        // persistent checkout state changes, so the transaction leaves cart and stock untouched.
        if (demoCheckout) paymentService.authorizeDemoPayment(total);

        // Validate every line before changing any inventory.
        lines.forEach(line -> line.foodItem().deductStock(line.quantity()));

        Order order = Order.create(generateOrderNumber(), customer, restaurant, address,
                addressSnapshot.toJsonMap(), address.getLocation(), subtotal, total, paymentMethod);
        order = orderRepository.saveAndFlush(order);
        orderStatusHistoryRepository.saveAndFlush(OrderStatusHistory.create(order, null,
                OrderStatus.PLACED.name(), customer, "CUSTOMER", null, order.getPlacedAt()));

        List<OrderItem> orderItems = new ArrayList<>(lines.size());
        for (CheckoutLine line : lines) {
            orderItems.add(OrderItem.create(order, line.foodItem(), line.foodItem().getName(),
                    line.foodItem().getPrice(), line.quantity(), line.lineTotal(), null));
        }
        orderItems = orderItemRepository.saveAllAndFlush(orderItems);

        Payment payment = demoCheckout
                ? Payment.createSimulatedDemo(order, "demo:" + order.getOrderNumber(), total)
                : Payment.create(order, "COD", "cod:" + order.getOrderNumber(), total, PAYMENT_METHOD);
        payment = paymentRepository.saveAndFlush(payment);

        // The locked customer and cart rows remain locked until transaction completion.
        cartRepository.deleteAll(cartItems);

        CheckoutIdempotency idempotency = CheckoutIdempotency.create(
                customer, idempotencyKey, fingerprint, order);
        checkoutIdempotencyRepository.saveAndFlush(idempotency);

        return new CheckoutResult(OrderResponseMapper.toResponse(order, orderItems, payment), false);
    }

    private OrderResponse loadOriginalResponse(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> internalReplayFailure());
        List<OrderItem> items = orderItemRepository.findAllByOrderIdOrderByIdAsc(orderId);
        if (items.isEmpty()) {
            throw internalReplayFailure();
        }
        List<Payment> orderPayments = paymentRepository.findAllByOrder_IdOrderByCreatedAtAscIdAsc(orderId).stream()
                .filter(payment -> ("COD".equals(order.getPaymentMethod()) && payment.isCodPayment())
                        || (DEMO_PAYMENT_METHOD.equals(order.getPaymentMethod())
                                && payment.isSimulatedDemoPayment()))
                .toList();
        if (orderPayments.size() != 1) {
            throw internalReplayFailure();
        }
        return OrderResponseMapper.toResponse(order, items, orderPayments.getFirst());
    }

    private static Long validateCartAndGetRestaurantId(List<CartItem> cartItems, Long customerId,
            List<Long> distinctRestaurantIds) {
        if (distinctRestaurantIds.size() != 1 || distinctRestaurantIds.getFirst() == null) {
            throw conflict("CART_RESTAURANT_CONFLICT", "The cart must contain items from exactly one restaurant");
        }
        Long restaurantId = distinctRestaurantIds.getFirst();
        for (CartItem cartItem : cartItems) {
            if (cartItem.getUser() == null || !customerId.equals(cartItem.getUser().getId())) {
                throw conflict("CART_INVALID", "The cart contains an invalid item");
            }
            Integer quantity = cartItem.getQuantity();
            if (quantity == null || quantity < 1 || quantity > MAX_CART_QUANTITY) {
                throw conflict("CART_INVALID", "The cart contains an invalid quantity");
            }
            FoodItem foodItem = cartItem.getFoodItem();
            if (foodItem == null || foodItem.getId() == null) {
                throw conflict("FOOD_ITEM_UNAVAILABLE", "One or more cart items are no longer available");
            }
        }
        return restaurantId;
    }

    private static Map<Long, Integer> quantitiesByFoodItem(List<CartItem> cartItems) {
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (CartItem cartItem : cartItems) {
            Long foodItemId = cartItem.getFoodItem().getId();
            if (foodItemId == null || quantities.putIfAbsent(foodItemId, cartItem.getQuantity()) != null) {
                throw conflict("CART_INVALID", "The cart contains duplicate or invalid food items");
            }
        }
        // The repository query receives an ordered set and its SQL also orders the lock query by ID.
        Set<Long> orderedIds = new TreeSet<>(quantities.keySet());
        Map<Long, Integer> orderedQuantities = new LinkedHashMap<>();
        orderedIds.forEach(id -> orderedQuantities.put(id, quantities.get(id)));
        return orderedQuantities;
    }

    private static List<CheckoutLine> validateAndPriceLines(Map<Long, Integer> quantities,
            Map<Long, FoodItem> foodItemsById, Long restaurantId) {
        List<CheckoutLine> lines = new ArrayList<>(quantities.size());
        for (Map.Entry<Long, Integer> requested : quantities.entrySet()) {
            FoodItem item = foodItemsById.get(requested.getKey());
            if (item == null || item.getRestaurant() == null || !restaurantId.equals(item.getRestaurant().getId())) {
                throw conflict("FOOD_ITEM_UNAVAILABLE", "One or more cart items are no longer available");
            }
            if (!item.isAvailable()) {
                throw conflict("FOOD_ITEM_UNAVAILABLE", "A food item is no longer available");
            }
            if (item.getStockQuantity() == null || item.getStockQuantity() < requested.getValue()) {
                throw conflict("INSUFFICIENT_STOCK", "There is not enough stock for a food item in the cart");
            }
            BigDecimal price = item.getPrice();
            if (price == null || price.signum() < 0) {
                throw conflict("INVALID_MENU_PRICE", "A food item has an invalid price");
            }
            BigDecimal lineTotal;
            try {
                validateMoney(price, "menu price");
                lineTotal = price.multiply(BigDecimal.valueOf(requested.getValue()))
                        .setScale(2, RoundingMode.UNNECESSARY);
                validateMoney(lineTotal, "order item total");
            } catch (ArithmeticException | IllegalArgumentException ex) {
                throw conflict("INVALID_MENU_PRICE", "A food item price cannot be represented for checkout");
            }
            lines.add(new CheckoutLine(item, requested.getValue(), lineTotal));
        }
        return List.copyOf(lines);
    }

    private static void validateCustomer(User customer) {
        if (customer.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active customer account is required");
        }
        boolean hasCustomerRole = customer.getRoles().stream()
                .map(role -> role.getName())
                .filter(Objects::nonNull)
                .anyMatch(name -> "CUSTOMER".equalsIgnoreCase(name));
        if (!hasCustomerRole) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_ROLE_REQUIRED",
                    "Only customers can place orders");
        }
    }

    private static void validateRequest(Long customerId, Long addressId, String idempotencyKey) {
        if (customerId == null || customerId <= 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        if (addressId == null || addressId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ADDRESS_ID", "Address ID must be positive");
        }
        if (!isValidIdempotencyKey(idempotencyKey)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must contain 1-64 printable ASCII characters");
        }
    }

    private static boolean isValidIdempotencyKey(String key) {
        return key != null && !key.isBlank() && key.length() <= 64
                && key.chars().allMatch(character -> character >= 0x20 && character <= 0x7e);
    }

    private static String fingerprint(Long addressId, String paymentMethod) {
        String canonicalRequest = "DEMO".equals(paymentMethod)
                ? "v2|addressId=" + addressId + "|paymentMethod=DEMO"
                : "v1|addressId=" + addressId + "|paymentMethod=COD";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalRequest.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static void validateMoney(BigDecimal amount, String field) {
        BigDecimal normalized = amount.stripTrailingZeros();
        if (normalized.scale() > 2 || normalized.precision() - normalized.scale() > 8) {
            throw new IllegalArgumentException(field + " exceeds DECIMAL(10,2)");
        }
    }

    private static String generateOrderNumber() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    private static ApiException internalReplayFailure() {
        return new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "CHECKOUT_REPLAY_UNAVAILABLE",
                "The original order could not be loaded");
    }

    private record CheckoutLine(FoodItem foodItem, int quantity, BigDecimal lineTotal) { }

    public record CheckoutResult(OrderResponse order, boolean replayed) { }
}
