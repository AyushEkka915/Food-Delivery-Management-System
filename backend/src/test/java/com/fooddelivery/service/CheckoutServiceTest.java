package com.fooddelivery.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.CartItem;
import com.fooddelivery.entity.CheckoutIdempotency;
import com.fooddelivery.entity.FoodCategory;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.OrderStatusHistory;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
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
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(MockitoExtension.class)
class CheckoutServiceTest {
    private static final Long CUSTOMER_ID = 11L;
    private static final Long ADDRESS_ID = 71L;
    private static final Long RESTAURANT_ID = 31L;
    private static final String IDEMPOTENCY_KEY = "checkout-key-1";
    private static final Instant MARKET_OPEN_INSTANT = Instant.parse("2026-06-10T12:00:00Z");

    @Mock private UserRepository userRepository;
    @Mock private CheckoutIdempotencyRepository checkoutIdempotencyRepository;
    @Mock private CartRepository cartRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private AddressRepository addressRepository;
    @Mock private FoodItemRepository foodItemRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private PaymentRepository paymentRepository;

    private CheckoutService checkoutService;
    private User customer;
    private Restaurant restaurant;
    private Address address;
    private FoodCategory category;

    @BeforeEach
    void setUp() {
        checkoutService = new CheckoutService(userRepository, checkoutIdempotencyRepository, cartRepository,
                restaurantRepository, addressRepository, foodItemRepository, orderRepository,
                orderStatusHistoryRepository, orderItemRepository, paymentRepository, new RestaurantOpeningHoursPolicy(
                        Clock.fixed(MARKET_OPEN_INSTANT, ZoneId.of("UTC"))));

        Role customerRole = role("CUSTOMER");
        customer = User.registerCustomer("Test Customer", "checkout@example.com", "9000000001",
                "not-a-real-password-hash", customerRole);
        setId(customer, CUSTOMER_ID);
        restaurant = restaurant(customer);
        address = address(customer);
        category = org.mockito.Mockito.mock(FoodCategory.class);
    }

    @Test
    void rejectsInvalidRequestValuesBeforeAnyRepositoryAccess() {
        List<InvalidRequest> invalidRequests = List.of(
                new InvalidRequest(null, ADDRESS_ID, IDEMPOTENCY_KEY, "AUTHENTICATION_REQUIRED"),
                new InvalidRequest(CUSTOMER_ID, null, IDEMPOTENCY_KEY, "INVALID_ADDRESS_ID"),
                new InvalidRequest(CUSTOMER_ID, ADDRESS_ID, null, "INVALID_IDEMPOTENCY_KEY"),
                new InvalidRequest(CUSTOMER_ID, ADDRESS_ID, "", "INVALID_IDEMPOTENCY_KEY"),
                new InvalidRequest(CUSTOMER_ID, ADDRESS_ID, "x".repeat(65), "INVALID_IDEMPOTENCY_KEY"),
                new InvalidRequest(CUSTOMER_ID, ADDRESS_ID, "bad\nkey", "INVALID_IDEMPOTENCY_KEY"),
                new InvalidRequest(CUSTOMER_ID, ADDRESS_ID, "café", "INVALID_IDEMPOTENCY_KEY"));

        for (InvalidRequest request : invalidRequests) {
            ApiException exception = assertThrows(ApiException.class,
                    () -> checkoutService.checkout(request.customerId(), request.addressId(), request.key()));
            assertEquals(request.errorCode(), exception.getCode());
        }
        verifyNoInteractions(userRepository, checkoutIdempotencyRepository, cartRepository, restaurantRepository,
                addressRepository, foodItemRepository, orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void missingCustomerStopsBeforeCartProcessing() {
        when(userRepository.findByIdForUpdate(CUSTOMER_ID)).thenReturn(Optional.empty());

        assertApiError("CUSTOMER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoInteractions(cartRepository, restaurantRepository, addressRepository, foodItemRepository,
                orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void inactiveCustomerIsRejectedBeforeCartProcessing() {
        ReflectionTestUtils.setField(customer, "status", UserStatus.SUSPENDED);
        when(userRepository.findByIdForUpdate(CUSTOMER_ID)).thenReturn(Optional.of(customer));

        assertApiError("ACCOUNT_INACTIVE", HttpStatus.FORBIDDEN,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoInteractions(cartRepository, restaurantRepository, addressRepository, foodItemRepository,
                orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void customerWithoutCustomerRoleIsRejectedBeforeCartProcessing() {
        ReflectionTestUtils.setField(customer, "roles", new HashSet<>(Set.of(role("RESTAURANT"))));
        when(userRepository.findByIdForUpdate(CUSTOMER_ID)).thenReturn(Optional.of(customer));

        assertApiError("CUSTOMER_ROLE_REQUIRED", HttpStatus.FORBIDDEN,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoInteractions(cartRepository, restaurantRepository, addressRepository, foodItemRepository,
                orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void matchingIdempotencyFingerprintReturnsPersistedOrderWithoutMutatingCartOrStock() {
        FoodItem liveItem = foodItem(501L, restaurant, "Renamed and Repriced", "999.99", 8);
        Order originalOrder = order(801L, customer, restaurant, address);
        OrderItem savedItem = OrderItem.create(originalOrder, liveItem, "Original Menu Name",
                new BigDecimal("12.50"), 2, new BigDecimal("25.00"), null);
        Payment otherPayment = Payment.create(originalOrder, "SOME_OTHER_PROVIDER", "other-key",
                new BigDecimal("25.00"), "OTHER");
        Payment codPayment = Payment.create(originalOrder, "COD", "cod:original", new BigDecimal("25.00"), "COD");
        CheckoutIdempotency record = CheckoutIdempotency.create(customer, IDEMPOTENCY_KEY,
                fingerprint(ADDRESS_ID), originalOrder);
        when(userRepository.findByIdForUpdate(CUSTOMER_ID)).thenReturn(Optional.of(customer));
        when(checkoutIdempotencyRepository.findByCustomerIdAndIdempotencyKey(CUSTOMER_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(record));
        when(orderRepository.findById(801L)).thenReturn(Optional.of(originalOrder));
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(801L)).thenReturn(List.of(savedItem));
        when(paymentRepository.findAllByOrder_IdOrderByCreatedAtAscIdAsc(801L))
                .thenReturn(List.of(otherPayment, codPayment));

        CheckoutService.CheckoutResult result = checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        assertTrue(result.replayed());
        assertEquals(801L, result.order().id());
        assertEquals("Original Menu Name", result.order().items().getFirst().name());
        assertEquals(new BigDecimal("12.50"), result.order().items().getFirst().unitPrice());
        assertEquals("PENDING", result.order().paymentStatus());
        verify(paymentRepository).findAllByOrder_IdOrderByCreatedAtAscIdAsc(801L);
        verifyNoInteractions(cartRepository, restaurantRepository, addressRepository, foodItemRepository);
        verify(orderRepository, never()).saveAndFlush(any());
        verify(orderItemRepository, never()).saveAllAndFlush(anyList());
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
        verify(orderStatusHistoryRepository, never()).saveAndFlush(any());
        assertEquals(8, liveItem.getStockQuantity());
    }

    @Test
    void reusedKeyWithDifferentFingerprintReturnsConflict() {
        Order originalOrder = order(802L, customer, restaurant, address);
        CheckoutIdempotency record = CheckoutIdempotency.create(customer, IDEMPOTENCY_KEY,
                fingerprint(999L), originalOrder);
        when(userRepository.findByIdForUpdate(CUSTOMER_ID)).thenReturn(Optional.of(customer));
        when(checkoutIdempotencyRepository.findByCustomerIdAndIdempotencyKey(CUSTOMER_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(record));

        assertApiError("IDEMPOTENCY_KEY_REUSED", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoInteractions(cartRepository, restaurantRepository, addressRepository, foodItemRepository,
                orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void replayFailsSafelyWhenPersistedOrderItemsAreMissing() {
        Order originalOrder = order(803L, customer, restaurant, address);
        CheckoutIdempotency record = CheckoutIdempotency.create(customer, IDEMPOTENCY_KEY,
                fingerprint(ADDRESS_ID), originalOrder);
        when(userRepository.findByIdForUpdate(CUSTOMER_ID)).thenReturn(Optional.of(customer));
        when(checkoutIdempotencyRepository.findByCustomerIdAndIdempotencyKey(CUSTOMER_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(record));
        when(orderRepository.findById(803L)).thenReturn(Optional.of(originalOrder));
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(803L)).thenReturn(List.of());

        assertApiError("CHECKOUT_REPLAY_UNAVAILABLE", HttpStatus.INTERNAL_SERVER_ERROR,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoInteractions(cartRepository, restaurantRepository, addressRepository, foodItemRepository);
        verify(paymentRepository, never()).findAllByOrder_IdOrderByCreatedAtAscIdAsc(any());
    }

    @Test
    void sameKeyIsLookedUpWithinCustomerScope() {
        User secondCustomer = User.registerCustomer("Second Customer", "second@example.com", "9000000002",
                "not-a-real-password-hash", role("CUSTOMER"));
        setId(secondCustomer, 12L);
        Restaurant secondRestaurant = restaurant(secondCustomer);
        setId(secondRestaurant, 32L);
        Address secondAddress = address(secondCustomer);
        FoodItem item = foodItem(502L, secondRestaurant, "Soup", "5.00", 4);
        CartItem row = CartItem.create(secondCustomer, item, 1);
        when(userRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(secondCustomer));
        when(checkoutIdempotencyRepository.findByCustomerIdAndIdempotencyKey(12L, IDEMPOTENCY_KEY))
                .thenReturn(Optional.empty());
        when(cartRepository.findAllByUserIdForUpdateOrderByIdAsc(12L)).thenReturn(List.of(row));
        when(cartRepository.findDistinctRestaurantIdsByUserId(12L)).thenReturn(List.of(32L));
        when(restaurantRepository.findByIdForUpdate(32L)).thenReturn(Optional.of(secondRestaurant));
        when(addressRepository.findByIdAndUser_Id(ADDRESS_ID, 12L)).thenReturn(Optional.of(secondAddress));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(32L)))
                .thenReturn(List.of(item));
        stubPersistence();

        CheckoutService.CheckoutResult result = checkoutService.checkout(12L, ADDRESS_ID, IDEMPOTENCY_KEY);

        assertFalse(result.replayed());
        verify(checkoutIdempotencyRepository).findByCustomerIdAndIdempotencyKey(12L, IDEMPOTENCY_KEY);
        assertEquals("Soup", result.order().items().getFirst().name());
    }

    @Test
    void emptyCartReturnsConflictWithoutCreatingOrMutatingOrder() {
        prepareCustomerAndIdempotencyLookup(customer);
        when(cartRepository.findAllByUserIdForUpdateOrderByIdAsc(CUSTOMER_ID)).thenReturn(List.of());

        assertApiError("CART_EMPTY", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoOrderPersistence();
        verify(restaurantRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void cartFromMultipleRestaurantsIsRejectedBeforeRestaurantOrInventoryLocking() {
        FoodItem first = foodItem(510L, restaurant, "First", "2.00", 5);
        Restaurant anotherRestaurant = restaurant(customer);
        setId(anotherRestaurant, RESTAURANT_ID + 1);
        FoodItem second = foodItem(511L, anotherRestaurant, "Second", "3.00", 5);
        prepareCustomerAndIdempotencyLookup(customer);
        when(cartRepository.findAllByUserIdForUpdateOrderByIdAsc(CUSTOMER_ID))
                .thenReturn(List.of(CartItem.create(customer, first, 1), CartItem.create(customer, second, 1)));
        when(cartRepository.findDistinctRestaurantIdsByUserId(CUSTOMER_ID))
                .thenReturn(List.of(RESTAURANT_ID, RESTAURANT_ID + 1));

        assertApiError("CART_RESTAURANT_CONFLICT", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(restaurantRepository, never()).findByIdForUpdate(any());
        verify(foodItemRepository, never()).findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), any());
        verifyNoOrderPersistence();
    }

    @Test
    void invalidPersistedCartQuantityIsRejected() {
        FoodItem item = foodItem(512L, restaurant, "Item", "2.00", 5);
        CartItem row = CartItem.create(customer, item, 1);
        ReflectionTestUtils.setField(row, "quantity", 0);
        prepareCustomerAndIdempotencyLookup(customer);
        when(cartRepository.findAllByUserIdForUpdateOrderByIdAsc(CUSTOMER_ID)).thenReturn(List.of(row));
        when(cartRepository.findDistinctRestaurantIdsByUserId(CUSTOMER_ID)).thenReturn(List.of(RESTAURANT_ID));

        assertApiError("CART_INVALID", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(restaurantRepository, never()).findByIdForUpdate(any());
        verifyNoOrderPersistence();
    }

    @Test
    void missingRestaurantIsRejected() {
        FoodItem item = foodItem(513L, restaurant, "Item", "2.00", 5);
        prepareThroughCart(List.of(CartItem.create(customer, item, 1)), List.of(RESTAURANT_ID));
        when(restaurantRepository.findByIdForUpdate(RESTAURANT_ID)).thenReturn(Optional.empty());

        assertApiError("RESTAURANT_NOT_ORDERABLE", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoOrderPersistence();
        verify(addressRepository, never()).findByIdAndUser_Id(any(), any());
    }

    @Test
    void unapprovedRestaurantIsRejected() {
        restaurant.transitionStatusTo(RestaurantStatus.SUSPENDED);
        FoodItem item = foodItem(514L, restaurant, "Item", "2.00", 5);
        prepareThroughCart(List.of(CartItem.create(customer, item, 1)), List.of(RESTAURANT_ID));
        when(restaurantRepository.findByIdForUpdate(RESTAURANT_ID)).thenReturn(Optional.of(restaurant));

        assertApiError("RESTAURANT_NOT_ORDERABLE", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(addressRepository, never()).findByIdAndUser_Id(any(), any());
        verify(foodItemRepository, never()).findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), any());
        verifyNoOrderPersistence();
    }

    @Test
    void closedRestaurantIsRejectedUsingFixedMarketClock() {
        restaurant.setOpeningTime(LocalTime.of(8, 0));
        restaurant.setClosingTime(LocalTime.of(9, 0));
        FoodItem item = foodItem(515L, restaurant, "Item", "2.00", 5);
        prepareThroughCart(List.of(CartItem.create(customer, item, 1)), List.of(RESTAURANT_ID));
        when(restaurantRepository.findByIdForUpdate(RESTAURANT_ID)).thenReturn(Optional.of(restaurant));

        assertApiError("RESTAURANT_CLOSED", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(addressRepository, never()).findByIdAndUser_Id(any(), any());
        verifyNoOrderPersistence();
    }

    @Test
    void missingOrForeignOwnedAddressReturnsNotFound() {
        FoodItem item = foodItem(516L, restaurant, "Item", "2.00", 5);
        prepareThroughRestaurant(List.of(CartItem.create(customer, item, 1)), List.of(RESTAURANT_ID));
        when(addressRepository.findByIdAndUser_Id(ADDRESS_ID, CUSTOMER_ID)).thenReturn(Optional.empty());

        assertApiError("ADDRESS_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(addressRepository).findByIdAndUser_Id(ADDRESS_ID, CUSTOMER_ID);
        verify(foodItemRepository, never()).findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), any());
        verifyNoOrderPersistence();
    }

    @Test
    void addressSnapshotIsBuiltFromPersistedCustomerOwnedAddress() {
        FoodItem item = foodItem(517L, restaurant, "Item", "4.25", 5);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));

        CheckoutService.CheckoutResult result = checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        assertEquals("Home", result.order().addressSnapshot().label());
        assertEquals("12 Lake Road", result.order().addressSnapshot().line1());
        assertEquals("Kolkata", result.order().addressSnapshot().city());
        verify(addressRepository).findByIdAndUser_Id(ADDRESS_ID, CUSTOMER_ID);
    }

    @Test
    void missingFoodItemReturnedByScopedLockQueryIsRejected() {
        FoodItem item = foodItem(518L, restaurant, "Item", "2.00", 5);
        prepareThroughAddress(List.of(CartItem.create(customer, item, 1)), List.of(RESTAURANT_ID));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of());

        assertApiError("FOOD_ITEM_UNAVAILABLE", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        assertEquals(5, item.getStockQuantity());
        verifyNoOrderPersistence();
    }

    @Test
    void foodItemFromDifferentRestaurantReturnedByLockQueryIsRejected() {
        FoodItem cartItem = foodItem(519L, restaurant, "Cart Item", "2.00", 5);
        Restaurant other = restaurant(customer);
        setId(other, RESTAURANT_ID + 1);
        FoodItem wrongRestaurantItem = foodItem(519L, other, "Other", "2.00", 5);
        prepareThroughAddress(List.of(CartItem.create(customer, cartItem, 1)), List.of(RESTAURANT_ID));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(wrongRestaurantItem));

        assertApiError("FOOD_ITEM_UNAVAILABLE", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        assertEquals(5, wrongRestaurantItem.getStockQuantity());
        verifyNoOrderPersistence();
    }

    @Test
    void unavailableOrOutOfStockItemIsRejectedWithoutAnyStockDeduction() {
        FoodItem unavailable = foodItem(520L, restaurant, "Unavailable", "2.00", 5);
        unavailable.changeAvailability(false);
        assertItemRejected(unavailable, 1, "FOOD_ITEM_UNAVAILABLE");

        FoodItem zeroStock = foodItem(521L, restaurant, "Empty", "2.00", 0);
        assertItemRejected(zeroStock, 1, "INSUFFICIENT_STOCK");

        FoodItem insufficient = foodItem(522L, restaurant, "Low stock", "2.00", 1);
        assertItemRejected(insufficient, 2, "INSUFFICIENT_STOCK");
    }

    @Test
    void stockExactlyEqualToRequestedQuantityIsAccepted() {
        FoodItem item = foodItem(523L, restaurant, "Exact stock", "2.00", 2);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 2)));

        checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        assertEquals(0, item.getStockQuantity());
    }

    @Test
    void validationOfAllLinesPrecedesDeductionOfAnyStock() {
        FoodItem first = foodItem(524L, restaurant, "Available", "2.00", 5);
        FoodItem second = foodItem(525L, restaurant, "Insufficient", "3.00", 1);
        prepareThroughAddress(List.of(CartItem.create(customer, first, 2), CartItem.create(customer, second, 2)),
                List.of(RESTAURANT_ID));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(first, second));

        assertApiError("INSUFFICIENT_STOCK", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        assertEquals(5, first.getStockQuantity());
        assertEquals(1, second.getStockQuantity());
        verifyNoOrderPersistence();
    }

    @Test
    void checkoutUsesCurrentPersistedPriceRatherThanPriceAtCartAddition() {
        FoodItem item = foodItem(526L, restaurant, "Price Changed", "4.00", 5);
        CartItem row = CartItem.create(customer, item, 2);
        item.updateProfile("Price Changed", null, new BigDecimal("6.75"), false, 10, null);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item), List.of(row));

        CheckoutService.CheckoutResult result = checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        assertEquals(new BigDecimal("13.50"), result.order().items().getFirst().lineTotal());
        assertEquals(new BigDecimal("13.50"), result.order().subtotal());
    }

    @Test
    void inventoryLockReceivesDistinctFoodItemIdsInAscendingOrder() {
        FoodItem higherId = foodItem(620L, restaurant, "Higher", "3.00", 5);
        FoodItem lowerId = foodItem(610L, restaurant, "Lower", "2.00", 5);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(lowerId, higherId),
                List.of(CartItem.create(customer, higherId, 1), CartItem.create(customer, lowerId, 2)));

        checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        verify(foodItemRepository).findAllByIdInAndRestaurant_IdForUpdate(
                org.mockito.ArgumentMatchers.argThat(ids -> new ArrayList<>(ids).equals(List.of(610L, 620L))),
                eq(RESTAURANT_ID));
        assertEquals(3, lowerId.getStockQuantity());
        assertEquals(4, higherId.getStockQuantity());
    }

    @Test
    void successfulCheckoutCalculatesCurrentPricesPersistsSnapshotsCodAndIdempotency() {
        FoodItem first = foodItem(630L, restaurant, "Fresh Curry", "10.25", 8);
        FoodItem second = foodItem(631L, restaurant, "Rice", "3.40", 9);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(first, second),
                List.of(CartItem.create(customer, first, 2), CartItem.create(customer, second, 3)));

        CheckoutService.CheckoutResult result = checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        assertFalse(result.replayed());
        assertNotNull(result.order().id());
        assertEquals(new BigDecimal("20.50"), result.order().items().get(0).lineTotal());
        assertEquals(new BigDecimal("10.20"), result.order().items().get(1).lineTotal());
        assertEquals(new BigDecimal("30.70"), result.order().subtotal());
        assertEquals(new BigDecimal("0.00"), result.order().deliveryFee());
        assertEquals(new BigDecimal("0.00"), result.order().tax());
        assertEquals(new BigDecimal("0.00"), result.order().discount());
        assertEquals(new BigDecimal("30.70"), result.order().total());
        assertEquals("COD", result.order().paymentMethod());
        assertEquals("PENDING", result.order().paymentStatus());
        assertEquals("Fresh Curry", result.order().items().get(0).name());
        assertEquals(6, first.getStockQuantity());
        assertEquals(6, second.getStockQuantity());

        org.mockito.ArgumentCaptor<List<OrderItem>> orderItemsCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(orderItemRepository).saveAllAndFlush(orderItemsCaptor.capture());
        assertEquals(List.of("Fresh Curry", "Rice"), orderItemsCaptor.getValue().stream()
                .map(OrderItem::getItemNameSnapshot).toList());
        assertEquals(List.of(new BigDecimal("20.50"), new BigDecimal("10.20")), orderItemsCaptor.getValue().stream()
                .map(OrderItem::getLineTotal).toList());

        org.mockito.ArgumentCaptor<Payment> paymentCaptor = org.mockito.ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).saveAndFlush(paymentCaptor.capture());
        Payment payment = paymentCaptor.getValue();
        assertEquals("COD", payment.getProvider());
        assertEquals("COD", payment.getMethod());
        assertEquals("PENDING", payment.getStatus());
        assertEquals(new BigDecimal("30.70"), payment.getAmount());
        assertTrue(payment.getIdempotencyKey().startsWith("cod:"));
        assertFalse(payment.getIdempotencyKey().equals(IDEMPOTENCY_KEY));

        org.mockito.ArgumentCaptor<CheckoutIdempotency> idempotencyCaptor =
                org.mockito.ArgumentCaptor.forClass(CheckoutIdempotency.class);
        verify(checkoutIdempotencyRepository).saveAndFlush(idempotencyCaptor.capture());
        assertEquals(CUSTOMER_ID, idempotencyCaptor.getValue().getCustomer().getId());
        assertEquals(IDEMPOTENCY_KEY, idempotencyCaptor.getValue().getIdempotencyKey());
        assertEquals(fingerprint(ADDRESS_ID), idempotencyCaptor.getValue().getRequestFingerprint());
        assertEquals(result.order().id(), idempotencyCaptor.getValue().getOrder().getId());

        org.mockito.ArgumentCaptor<OrderStatusHistory> historyCaptor =
                org.mockito.ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(orderStatusHistoryRepository).saveAndFlush(historyCaptor.capture());
        OrderStatusHistory initialHistory = historyCaptor.getValue();
        assertEquals(null, initialHistory.getFromStatus());
        assertEquals("PLACED", initialHistory.getToStatus());
        assertEquals(CUSTOMER_ID, initialHistory.getChangedBy().getId());
        assertEquals("CUSTOMER", initialHistory.getActorRole());
        assertEquals(null, initialHistory.getNote());
        assertEquals(result.order().placedAt(), initialHistory.getCreatedAt());
        verify(cartRepository).deleteAll(anyIterable());
    }

    @Test
    void subtotalBeyondDatabaseDecimalRangeReturnsConflictBeforeStockOrPersistenceChanges() {
        FoodItem first = foodItem(632L, restaurant, "First", "60000000.00", 3);
        FoodItem second = foodItem(633L, restaurant, "Second", "60000000.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(first, second),
                List.of(CartItem.create(customer, first, 1), CartItem.create(customer, second, 1)));

        assertApiError("ORDER_TOTAL_OUT_OF_RANGE", HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        assertEquals(3, first.getStockQuantity());
        assertEquals(4, second.getStockQuantity());
        verifyNoOrderPersistence();
        verify(cartRepository, never()).deleteAll(anyIterable());
    }

    @Test
    void successfulFlowAcquiresLocksAndPersistsInRequiredOrder() {
        FoodItem item = foodItem(640L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));

        checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY);

        InOrder order = inOrder(userRepository, cartRepository, restaurantRepository, addressRepository,
                foodItemRepository, orderRepository, orderStatusHistoryRepository, orderItemRepository, paymentRepository,
                checkoutIdempotencyRepository);
        order.verify(userRepository).findByIdForUpdate(CUSTOMER_ID);
        order.verify(checkoutIdempotencyRepository).findByCustomerIdAndIdempotencyKey(CUSTOMER_ID, IDEMPOTENCY_KEY);
        order.verify(cartRepository).findAllByUserIdForUpdateOrderByIdAsc(CUSTOMER_ID);
        order.verify(restaurantRepository).findByIdForUpdate(RESTAURANT_ID);
        order.verify(addressRepository).findByIdAndUser_Id(ADDRESS_ID, CUSTOMER_ID);
        order.verify(foodItemRepository).findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(RESTAURANT_ID));
        order.verify(orderRepository).saveAndFlush(any(Order.class));
        order.verify(orderStatusHistoryRepository).saveAndFlush(any(OrderStatusHistory.class));
        order.verify(orderItemRepository).saveAllAndFlush(anyList());
        order.verify(paymentRepository).saveAndFlush(any(Payment.class));
        order.verify(cartRepository).deleteAll(anyIterable());
        order.verify(checkoutIdempotencyRepository).saveAndFlush(any(CheckoutIdempotency.class));
    }

    @Test
    void stockDeductionFailurePropagatesAndPreventsPersistence() {
        FoodItem item = org.mockito.Mockito.spy(foodItem(650L, restaurant, "Item", "4.00", 4));
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        doThrow(new IllegalStateException("stock update failed")).when(item).deductStock(1);

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verifyNoOrderPersistence();
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(cartRepository, never()).deleteAll(anyIterable());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
    }

    @Test
    void orderPersistenceFailureStopsAllDependentWrites() {
        FoodItem item = foodItem(651L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        lenient().when(orderRepository.saveAndFlush(any(Order.class)))
                .thenThrow(new IllegalStateException("order persistence failed"));

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(orderItemRepository, never()).saveAllAndFlush(anyList());
        verify(orderStatusHistoryRepository, never()).saveAndFlush(any());
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(cartRepository, never()).deleteAll(anyIterable());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
    }

    @Test
    void initialHistoryPersistenceFailurePropagatesBeforeOtherOrderWrites() throws NoSuchMethodException {
        FoodItem item = foodItem(656L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        lenient().when(orderStatusHistoryRepository.saveAndFlush(any(OrderStatusHistory.class)))
                .thenThrow(new IllegalStateException("history persistence failed"));

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(orderRepository).saveAndFlush(any(Order.class));
        verify(orderItemRepository, never()).saveAllAndFlush(anyList());
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(cartRepository, never()).deleteAll(anyIterable());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
        assertNotNull(CheckoutService.class.getMethod("checkout", Long.class, Long.class, String.class)
                .getAnnotation(Transactional.class));
    }

    @Test
    void orderItemPersistenceFailureStopsPaymentAndCartChanges() {
        FoodItem item = foodItem(652L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        lenient().when(orderItemRepository.saveAllAndFlush(anyList()))
                .thenThrow(new IllegalStateException("order item persistence failed"));

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(paymentRepository, never()).saveAndFlush(any());
        verify(cartRepository, never()).deleteAll(anyIterable());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
    }

    @Test
    void paymentPersistenceFailureStopsCartAndIdempotencyChanges() {
        FoodItem item = foodItem(653L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        lenient().when(paymentRepository.saveAndFlush(any(Payment.class)))
                .thenThrow(new IllegalStateException("payment persistence failed"));

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(cartRepository, never()).deleteAll(anyIterable());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
    }

    @Test
    void cartClearingFailurePropagatesAndPreventsIdempotencyPersistence() {
        FoodItem item = foodItem(654L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        doThrow(new IllegalStateException("cart clearing failed")).when(cartRepository).deleteAll(anyIterable());

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
    }

    @Test
    void idempotencyPersistenceFailurePropagates() {
        FoodItem item = foodItem(655L, restaurant, "Item", "4.00", 4);
        prepareSuccessfulCheckout(customer, restaurant, address, List.of(item),
                List.of(CartItem.create(customer, item, 1)));
        lenient().when(checkoutIdempotencyRepository.saveAndFlush(any(CheckoutIdempotency.class)))
                .thenThrow(new IllegalStateException("idempotency persistence failed"));

        assertThrows(IllegalStateException.class,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        verify(cartRepository).deleteAll(anyIterable());
    }

    private void assertItemRejected(FoodItem item, int quantity, String code) {
        int originalStock = item.getStockQuantity();
        prepareThroughAddress(List.of(CartItem.create(customer, item, quantity)), List.of(RESTAURANT_ID));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(), eq(RESTAURANT_ID)))
                .thenReturn(List.of(item));

        assertApiError(code, HttpStatus.CONFLICT,
                () -> checkoutService.checkout(CUSTOMER_ID, ADDRESS_ID, IDEMPOTENCY_KEY));

        assertEquals(originalStock, item.getStockQuantity());
        verifyNoOrderPersistence();
    }

    private void prepareSuccessfulCheckout(User checkoutCustomer, Restaurant checkoutRestaurant,
            Address checkoutAddress, List<FoodItem> lockedItems, List<CartItem> rows) {
        prepareThroughAddress(rows, List.of(checkoutRestaurant.getId()));
        when(foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(anyCollection(),
                eq(checkoutRestaurant.getId()))).thenReturn(lockedItems);
        stubPersistence();
    }

    private void stubPersistence() {
        lenient().when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(invocation -> {
            Order saved = invocation.getArgument(0);
            setId(saved, 900L);
            return saved;
        });
        lenient().when(orderItemRepository.saveAllAndFlush(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(checkoutIdempotencyRepository.saveAndFlush(any(CheckoutIdempotency.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void prepareThroughAddress(List<CartItem> rows, List<Long> restaurantIds) {
        prepareThroughRestaurant(rows, restaurantIds);
        when(addressRepository.findByIdAndUser_Id(ADDRESS_ID, CUSTOMER_ID)).thenReturn(Optional.of(address));
    }

    private void prepareThroughRestaurant(List<CartItem> rows, List<Long> restaurantIds) {
        prepareThroughCart(rows, restaurantIds);
        if (restaurantIds.size() == 1 && restaurantIds.getFirst().equals(restaurant.getId())) {
            when(restaurantRepository.findByIdForUpdate(restaurantIds.getFirst())).thenReturn(Optional.of(restaurant));
        }
    }

    private void prepareThroughCart(List<CartItem> rows, List<Long> restaurantIds) {
        prepareCustomerAndIdempotencyLookup(customer);
        when(cartRepository.findAllByUserIdForUpdateOrderByIdAsc(CUSTOMER_ID)).thenReturn(rows);
        when(cartRepository.findDistinctRestaurantIdsByUserId(CUSTOMER_ID)).thenReturn(restaurantIds);
    }

    private void prepareCustomerAndIdempotencyLookup(User checkoutCustomer) {
        when(userRepository.findByIdForUpdate(checkoutCustomer.getId())).thenReturn(Optional.of(checkoutCustomer));
        when(checkoutIdempotencyRepository.findByCustomerIdAndIdempotencyKey(
                checkoutCustomer.getId(), IDEMPOTENCY_KEY)).thenReturn(Optional.empty());
    }

    private void verifyNoOrderPersistence() {
        verify(orderRepository, never()).saveAndFlush(any());
        verify(orderStatusHistoryRepository, never()).saveAndFlush(any());
        verify(orderItemRepository, never()).saveAllAndFlush(anyList());
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(checkoutIdempotencyRepository, never()).saveAndFlush(any());
    }

    private static Role role(String name) {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn(name);
        return role;
    }

    private static Restaurant restaurant(User owner) {
        Restaurant value = Restaurant.createProfile(owner, null, "Test Restaurant", null, "9000000010",
                "10 Test Road", "Kolkata", "Indian", LocalTime.MIDNIGHT, LocalTime.of(23, 59));
        value.transitionStatusTo(RestaurantStatus.APPROVED);
        setId(value, RESTAURANT_ID);
        return value;
    }

    private Address address(User owner) {
        Address value = Address.create(owner, null, "Home", "12 Lake Road", null, "Kolkata", "700001",
                null, null, true);
        setId(value, ADDRESS_ID);
        return value;
    }

    private FoodItem foodItem(Long id, Restaurant ownerRestaurant, String name, String price, int stock) {
        FoodItem item = FoodItem.create(ownerRestaurant, category, name, null, new BigDecimal(price), false,
                stock, 10, null);
        setId(item, id);
        return item;
    }

    private static Order order(Long id, User owner, Restaurant ownerRestaurant, Address deliveryAddress) {
        Order order = Order.create("ORD" + UUID.randomUUID().toString().replace("-", "").substring(0, 16),
                owner, ownerRestaurant, deliveryAddress, Map.of("label", "Home", "line1", "12 Lake Road",
                        "city", "Kolkata", "pincode", "700001"), null,
                new BigDecimal("25.00"), new BigDecimal("25.00"), "COD");
        setId(order, id);
        return order;
    }

    private static void setId(Object entity, Long id) {
        ReflectionTestUtils.setField(entity, "id", id);
    }

    private static String fingerprint(Long addressId) {
        try {
            String value = "v1|addressId=" + addressId + "|paymentMethod=COD";
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private static void assertApiError(String code, HttpStatus status, org.junit.jupiter.api.function.Executable action) {
        ApiException exception = assertThrows(ApiException.class, action);
        assertEquals(code, exception.getCode());
        assertEquals(status, exception.getStatus());
    }

    private record InvalidRequest(Long customerId, Long addressId, String key, String errorCode) { }
}
