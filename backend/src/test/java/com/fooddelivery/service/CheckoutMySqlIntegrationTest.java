package com.fooddelivery.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.CartItem;
import com.fooddelivery.entity.CheckoutIdempotency;
import com.fooddelivery.entity.FoodCategory;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.AddressRepository;
import com.fooddelivery.repository.CartRepository;
import com.fooddelivery.repository.CheckoutIdempotencyRepository;
import com.fooddelivery.repository.FoodCategoryRepository;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.OrderItemRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.service.restaurant.RestaurantOpeningHoursPolicy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

/** Real JPA/MySQL checkout tests. Execute only with the guarded {@code test} profile. */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CheckoutService.class, RestaurantOpeningHoursPolicy.class, CheckoutMySqlIntegrationTest.FixedClockConfig.class})
@Rollback
class CheckoutMySqlIntegrationTest {
    private static final Instant CHECKOUT_INSTANT = Instant.parse("2026-06-10T12:00:00Z");

    @Autowired private CheckoutService checkoutService;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private FoodCategoryRepository foodCategoryRepository;
    @Autowired private FoodItemRepository foodItemRepository;
    @Autowired private CartRepository cartRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private CheckoutIdempotencyRepository idempotencyRepository;
    @Autowired private TestEntityManager entityManager;

    @MockitoSpyBean
    private PaymentRepository paymentRepositorySpy;

    private Role customerRole;
    private FoodCategory category;
    private String fixtureKey;
    private int userSequence;
    private int restaurantSequence;
    private int addressSequence;
    private int itemSequence;

    @BeforeEach
    void loadSeedReferencesAndFixturePrefix() {
        fixtureKey = "checkout_it_" + UUID.randomUUID().toString().replace("-", "");
        userSequence = 0;
        restaurantSequence = 0;
        addressSequence = 0;
        itemSequence = 0;
        customerRole = roleRepository.findByName("CUSTOMER")
                .orElseThrow(() -> new AssertionError("V2 CUSTOMER role seed is missing"));
        category = foodCategoryRepository.findAllByOrderByDisplayOrderAscNameAsc().stream()
                .findFirst().orElseThrow(() -> new AssertionError("V2 food category seed is missing"));
    }

    @Test
    void successfulCheckoutPersistsSnapshotsCodPaymentStockAndIdempotency() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem curry = foodItem(restaurant, "12.50", 8);
        FoodItem rice = foodItem(restaurant, "3.25", 7);
        addToCart(customer.user(), curry, 2);
        addToCart(customer.user(), rice, 3);
        String key = key("success");

        CheckoutService.CheckoutResult result = checkoutService.checkout(customer.user().getId(), address.getId(), key);
        entityManager.flush();
        entityManager.clear();

        assertFalse(result.replayed());
        assertNotNull(result.order().id());
        assertEquals(new BigDecimal("34.75"), result.order().subtotal());
        assertEquals(new BigDecimal("0.00"), result.order().deliveryFee());
        assertEquals(new BigDecimal("0.00"), result.order().tax());
        assertEquals(new BigDecimal("0.00"), result.order().discount());
        assertEquals(new BigDecimal("34.75"), result.order().total());
        assertEquals("COD", result.order().paymentMethod());
        assertEquals("PENDING", result.order().paymentStatus());
        assertEquals("Home", result.order().addressSnapshot().label());
        assertEquals("1 Test Avenue", result.order().addressSnapshot().line1());

        Order savedOrder = orderRepository.findByIdAndCustomerId(result.order().id(), customer.user().getId())
                .orElseThrow();
        List<OrderItem> savedItems = orderItemRepository.findAllByOrderIdOrderByIdAsc(savedOrder.getId());
        assertEquals(List.of("Menu item " + fixtureKey + " 1", "Menu item " + fixtureKey + " 2"),
                savedItems.stream().map(OrderItem::getItemNameSnapshot).toList());
        assertEquals(List.of(new BigDecimal("25.00"), new BigDecimal("9.75")),
                savedItems.stream().map(OrderItem::getLineTotal).toList());
        assertEquals(6, foodItemRepository.findById(curry.getId()).orElseThrow().getStockQuantity());
        assertEquals(4, foodItemRepository.findById(rice.getId()).orElseThrow().getStockQuantity());
        assertTrue(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).isEmpty());

        List<Payment> payments = paymentRepository.findAllByOrder_IdOrderByCreatedAtAscIdAsc(savedOrder.getId());
        assertEquals(1, payments.size());
        assertEquals("COD", payments.getFirst().getProvider());
        assertEquals("COD", payments.getFirst().getMethod());
        assertEquals("PENDING", payments.getFirst().getStatus());
        assertEquals(new BigDecimal("34.75"), payments.getFirst().getAmount());
        assertTrue(payments.getFirst().getIdempotencyKey().startsWith("cod:"));
        assertFalse(key.equals(payments.getFirst().getIdempotencyKey()));

        CheckoutIdempotency record = idempotencyRepository
                .findByCustomerIdAndIdempotencyKey(customer.user().getId(), key).orElseThrow();
        assertEquals(savedOrder.getId(), record.getOrder().getId());
        assertEquals(64, record.getRequestFingerprint().length());
    }

    @Test
    void sameKeyAndAddressReplaysOriginalOrderWithoutChangingLaterCartContents() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem originalItem = foodItem(restaurant, "7.50", 5);
        FoodItem laterItem = foodItem(restaurant, "4.00", 6);
        addToCart(customer.user(), originalItem, 2);
        String key = key("replay");

        CheckoutService.CheckoutResult first = checkoutService.checkout(customer.user().getId(), address.getId(), key);
        addToCart(customer.user(), laterItem, 1);
        List<Long> cartBeforeReplay = cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId())
                .stream().map(row -> row.getFoodItem().getId()).toList();
        int stockAfterFirstCheckout = foodItemRepository.findById(originalItem.getId()).orElseThrow().getStockQuantity();

        CheckoutService.CheckoutResult replay = checkoutService.checkout(customer.user().getId(), address.getId(), key);
        entityManager.flush();
        entityManager.clear();

        assertTrue(replay.replayed());
        assertEquals(first.order().id(), replay.order().id());
            assertEquals(1, ordersFor(customer.user().getId()).size());
        assertEquals(stockAfterFirstCheckout,
                foodItemRepository.findById(originalItem.getId()).orElseThrow().getStockQuantity());
        assertEquals(cartBeforeReplay, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId())
                .stream().map(row -> row.getFoodItem().getId()).toList());
        assertEquals("Menu item " + fixtureKey + " 1", replay.order().items().getFirst().name());
    }

    @Test
    void sameKeyWithDifferentAddressConflictsWithoutSecondOrderOrStockDeduction() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address firstAddress = address(customer.user());
        Address secondAddress = address(customer.user());
        FoodItem item = foodItem(restaurant, "5.00", 5);
        addToCart(customer.user(), item, 1);
        String key = key("address-change");
        CheckoutService.CheckoutResult first = checkoutService.checkout(customer.user().getId(), firstAddress.getId(), key);
        int stockAfterFirst = foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity();

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), secondAddress.getId(), key));

        assertEquals("IDEMPOTENCY_KEY_REUSED", error.getCode());
        assertEquals(1, ordersFor(customer.user().getId()).size());
        assertEquals(first.order().id(), ordersFor(customer.user().getId()).getFirst().getId());
        assertEquals(stockAfterFirst, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
    }

    @Test
    void differentCustomersCanUseTheSameIdempotencyKeyIndependently() {
        Customer first = customer();
        Customer second = customer();
        Restaurant restaurant = restaurant(first.user(), RestaurantStatus.APPROVED, true);
        Address firstAddress = address(first.user());
        Address secondAddress = address(second.user());
        FoodItem item = foodItem(restaurant, "2.25", 4);
        addToCart(first.user(), item, 1);
        addToCart(second.user(), item, 1);
        String key = key("shared");

        CheckoutService.CheckoutResult firstResult = checkoutService.checkout(first.user().getId(), firstAddress.getId(), key);
        CheckoutService.CheckoutResult secondResult = checkoutService.checkout(second.user().getId(), secondAddress.getId(), key);

        assertFalse(firstResult.replayed());
        assertFalse(secondResult.replayed());
        assertEquals(1, ordersFor(first.user().getId()).size());
        assertEquals(1, ordersFor(second.user().getId()).size());
        assertTrue(idempotencyRepository.findByCustomerIdAndIdempotencyKey(first.user().getId(), key).isPresent());
        assertTrue(idempotencyRepository.findByCustomerIdAndIdempotencyKey(second.user().getId(), key).isPresent());
        assertEquals(2, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
    }

    @Test
    void emptyCartIsRejectedWithoutCreatingAnOrder() {
        Customer customer = customer();

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), 1L, key("empty")));

        assertEquals("CART_EMPTY", error.getCode());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
    }

    @Test
    void cartContainingItemsFromMultipleRestaurantsIsRejectedWithoutChangingStock() {
        Customer customer = customer();
        Customer secondOwner = customer();
        Restaurant firstRestaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Restaurant secondRestaurant = restaurant(secondOwner.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem first = foodItem(firstRestaurant, "3.00", 4);
        FoodItem second = foodItem(secondRestaurant, "4.00", 4);
        addToCart(customer.user(), first, 1);
        addToCart(customer.user(), second, 1);

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), address.getId(), key("multi-restaurant")));

        assertEquals("CART_RESTAURANT_CONFLICT", error.getCode());
        assertEquals(4, foodItemRepository.findById(first.getId()).orElseThrow().getStockQuantity());
        assertEquals(4, foodItemRepository.findById(second.getId()).orElseThrow().getStockQuantity());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
        assertEquals(2, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    @Test
    void pendingRestaurantIsRejected() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.PENDING, true);
        Address address = address(customer.user());
        FoodItem item = foodItem(restaurant, "5.00", 3);
        addToCart(customer.user(), item, 1);

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), address.getId(), key("pending")));

        assertEquals("RESTAURANT_NOT_ORDERABLE", error.getCode());
        assertEquals(3, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
    }

    @Test
    void closedRestaurantIsRejectedAgainstFixedAsiaKolkataClock() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, false);
        Address address = address(customer.user());
        FoodItem item = foodItem(restaurant, "5.00", 3);
        addToCart(customer.user(), item, 1);

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), address.getId(), key("closed")));

        assertEquals("RESTAURANT_CLOSED", error.getCode());
        assertEquals(3, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
    }

    @Test
    void foreignAddressIsNotFoundAndCartAndStockRemainUnchanged() {
        Customer customer = customer();
        Customer other = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address foreignAddress = address(other.user());
        FoodItem item = foodItem(restaurant, "5.00", 3);
        addToCart(customer.user(), item, 1);

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), foreignAddress.getId(), key("foreign-address")));

        assertEquals("ADDRESS_NOT_FOUND", error.getCode());
        assertEquals(3, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
        assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
    }

    @Test
    void unavailableItemIsRejectedWithoutAnyInventoryDeduction() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem valid = foodItem(restaurant, "2.00", 5);
        FoodItem unavailable = foodItem(restaurant, "3.00", 5);
        unavailable.changeAvailability(false);
        foodItemRepository.saveAndFlush(unavailable);
        addToCart(customer.user(), valid, 2);
        addToCart(customer.user(), unavailable, 1);

        ApiException unavailableError = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), address.getId(), key("unavailable")));
        assertEquals("FOOD_ITEM_UNAVAILABLE", unavailableError.getCode());
        assertEquals(5, foodItemRepository.findById(valid.getId()).orElseThrow().getStockQuantity());
        assertEquals(5, foodItemRepository.findById(unavailable.getId()).orElseThrow().getStockQuantity());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
    }

    @Test
    void insufficientStockIsRejectedWithoutInventoryDeduction() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem lowStock = foodItem(restaurant, "2.00", 1);
        addToCart(customer.user(), lowStock, 2);

        ApiException error = assertThrows(ApiException.class,
                () -> checkoutService.checkout(customer.user().getId(), address.getId(), key("low-stock")));
        assertEquals("INSUFFICIENT_STOCK", error.getCode());
        assertEquals(1, foodItemRepository.findById(lowStock.getId()).orElseThrow().getStockQuantity());
        assertTrue(ordersFor(customer.user().getId()).isEmpty());
    }

    @Test
    void stockExactlyEqualToRequestedQuantityIsAccepted() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem exactStock = foodItem(restaurant, "2.00", 2);
        addToCart(customer.user(), exactStock, 2);
        CheckoutService.CheckoutResult result = checkoutService.checkout(
                customer.user().getId(), address.getId(), key("exact-stock"));

        assertFalse(result.replayed());
        assertEquals(0, foodItemRepository.findById(exactStock.getId()).orElseThrow().getStockQuantity());
        assertEquals(1, ordersFor(customer.user().getId()).size());
    }

    @Test
    void bulkInventoryLockQueryReturnsRequestedItemsInAscendingIdOrderAndOmitsUnknownIds() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        FoodItem first = foodItem(restaurant, "2.00", 4);
        FoodItem second = foodItem(restaurant, "3.00", 4);
        List<FoodItem> locked = foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                List.of(second.getId(), first.getId()), restaurant.getId());
        List<FoodItem> missing = foodItemRepository.findAllByIdInAndRestaurant_IdForUpdate(
                List.of(Long.MAX_VALUE), restaurant.getId());

        assertEquals(List.of(first.getId(), second.getId()), locked.stream().map(FoodItem::getId).toList());
        assertTrue(missing.isEmpty());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void checkoutFailureDuringPaymentPersistenceRollsBackPriorInventoryOrderAndCartWrites() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED, true);
        Address address = address(customer.user());
        FoodItem item = foodItem(restaurant, "6.25", 4);
        addToCart(customer.user(), item, 2);
        String key = key("rollback-payment");
        try {
            doThrow(new IllegalStateException("controlled payment persistence failure"))
                    .when(paymentRepositorySpy).saveAndFlush(any(Payment.class));

            assertThrows(IllegalStateException.class,
                    () -> checkoutService.checkout(customer.user().getId(), address.getId(), key));

            assertEquals(4, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
            assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
            assertTrue(ordersFor(customer.user().getId()).isEmpty());
            assertTrue(idempotencyRepository.findByCustomerIdAndIdempotencyKey(customer.user().getId(), key).isEmpty());
        } finally {
            cleanupCommittedFixture(List.of(customer), restaurant, List.of(address), List.of(item), List.of(key));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentCustomersBuyingFinalUnitProduceExactlyOneOrder() throws Exception {
        Customer first = customer();
        Customer second = customer();
        Restaurant restaurant = restaurant(first.user(), RestaurantStatus.APPROVED, true);
        Address firstAddress = address(first.user());
        Address secondAddress = address(second.user());
        FoodItem item = foodItem(restaurant, "9.00", 1);
        addToCart(first.user(), item, 1);
        addToCart(second.user(), item, 1);
        String firstKey = key("race-a");
        String secondKey = key("race-b");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<CheckoutAttempt> firstAttempt = executor.submit(() -> attemptCheckout(
                    start, first.user().getId(), firstAddress.getId(), firstKey));
            Future<CheckoutAttempt> secondAttempt = executor.submit(() -> attemptCheckout(
                    start, second.user().getId(), secondAddress.getId(), secondKey));
            start.countDown();
            CheckoutAttempt resultA = firstAttempt.get(20, TimeUnit.SECONDS);
            CheckoutAttempt resultB = secondAttempt.get(20, TimeUnit.SECONDS);

            List<CheckoutAttempt> successes = List.of(resultA, resultB).stream()
                    .filter(attempt -> attempt.result() != null).toList();
            List<CheckoutAttempt> failures = List.of(resultA, resultB).stream()
                    .filter(attempt -> attempt.error() != null).toList();
            assertEquals(1, successes.size());
            assertEquals(1, failures.size());
            assertEquals("INSUFFICIENT_STOCK", failures.getFirst().error().getCode());
            assertEquals(0, foodItemRepository.findById(item.getId()).orElseThrow().getStockQuantity());
            List<Order> createdOrders = new ArrayList<>();
            createdOrders.addAll(ordersFor(first.user().getId()));
            createdOrders.addAll(ordersFor(second.user().getId()));
            assertEquals(1, createdOrders.size());
            assertEquals(1, createdOrders.stream().mapToLong(order ->
                    orderItemRepository.findAllByOrderIdOrderByIdAsc(order.getId()).stream()
                            .filter(orderItem -> item.getId().equals(orderItem.getFoodItem().getId())).count()).sum());
        } finally {
            executor.shutdown();
            boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
            if (!terminated) {
                executor.shutdownNow();
                terminated = executor.awaitTermination(60, TimeUnit.SECONDS);
            }
            if (!terminated) {
                throw new TimeoutException("Checkout workers did not stop; fixture cleanup was not attempted while work remained active");
            }
            cleanupCommittedFixture(List.of(first, second), restaurant, List.of(firstAddress, secondAddress),
                    List.of(item), List.of(firstKey, secondKey));
        }
    }

    private CheckoutAttempt attemptCheckout(CountDownLatch start, Long customerId, Long addressId, String key) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Concurrent checkout start was not released");
            }
            return new CheckoutAttempt(checkoutService.checkout(customerId, addressId, key), null);
        } catch (ApiException error) {
            return new CheckoutAttempt(null, error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Checkout worker was interrupted", interrupted);
        }
    }

    private List<Order> ordersFor(Long customerId) {
        return orderRepository.findAll().stream()
                .filter(order -> customerId.equals(order.getCustomer().getId()))
                .toList();
    }

    private Customer customer() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        User user = User.registerCustomer("Checkout Customer", fixtureKey + "." + (++userSequence) + "@example.test",
                "+99" + suffix.substring(0, 14), "integration-test-hash", customerRole);
        User saved = userRepository.saveAndFlush(user);
        return new Customer(userRepository.findByIdWithRoles(saved.getId()).orElseThrow(), saved.getId());
    }

    private Restaurant restaurant(User owner, RestaurantStatus status, boolean open) {
        int sequence = ++restaurantSequence;
        String phone = "+98" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        LocalTime opening = open ? LocalTime.of(9, 0) : LocalTime.of(8, 0);
        LocalTime closing = open ? LocalTime.of(22, 0) : LocalTime.of(9, 0);
        Restaurant value = Restaurant.createProfile(owner, null, fixtureKey + " restaurant " + sequence,
                "Checkout fixture", phone, "10 Test Road", "Kolkata", "Indian", opening, closing);
        if (status == RestaurantStatus.APPROVED) {
            value.transitionStatusTo(RestaurantStatus.APPROVED);
        } else if (status == RestaurantStatus.SUSPENDED) {
            value.transitionStatusTo(RestaurantStatus.SUSPENDED);
        }
        return restaurantRepository.saveAndFlush(value);
    }

    private Address address(User owner) {
        int sequence = ++addressSequence;
        return addressRepository.saveAndFlush(Address.create(owner, null, "Home", sequence + " Test Avenue", null,
                "Kolkata", "700001", null, null, true));
    }

    private FoodItem foodItem(Restaurant restaurant, String price, int stock) {
        String name = "Menu item " + fixtureKey + " " + (++itemSequence);
        return foodItemRepository.saveAndFlush(FoodItem.create(restaurant, category, name, "Checkout fixture",
                new BigDecimal(price), true, stock, 15, null));
    }

    private void addToCart(User customer, FoodItem item, int quantity) {
        cartRepository.saveAndFlush(CartItem.create(customer, item, quantity));
    }

    private String key(String suffix) {
        return fixtureKey + "_" + suffix;
    }

    private void cleanupCommittedFixture(List<Customer> customers, Restaurant restaurant, List<Address> addresses,
            List<FoodItem> foodItems, List<String> keys) {
        for (int index = 0; index < customers.size(); index++) {
            Customer customer = customers.get(index);
            cartRepository.deleteAll(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.id()));
            idempotencyRepository.findByCustomerIdAndIdempotencyKey(customer.id(), keys.get(index))
                    .ifPresent(idempotencyRepository::delete);
        }
        for (Customer customer : customers) {
            for (Order order : ordersFor(customer.id())) {
                paymentRepository.deleteAll(paymentRepository.findAllByOrder_IdOrderByCreatedAtAscIdAsc(order.getId()));
                orderItemRepository.deleteAll(orderItemRepository.findAllByOrderIdOrderByIdAsc(order.getId()));
                orderRepository.delete(order);
            }
        }
        foodItems.forEach(foodItem -> foodItemRepository.deleteById(foodItem.getId()));
        addresses.forEach(address -> addressRepository.deleteById(address.getId()));
        restaurantRepository.deleteById(restaurant.getId());
        userRepository.deleteAll(customers.stream().map(Customer::user).toList());
    }

    private record Customer(User user, Long id) { }
    private record CheckoutAttempt(CheckoutService.CheckoutResult result, ApiException error) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfig {
        @Bean
        Clock checkoutTestClock() {
            return Clock.fixed(CHECKOUT_INSTANT, ZoneId.of("UTC"));
        }
    }
}
