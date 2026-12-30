package com.fooddelivery.service.cart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fooddelivery.dto.cart.AddCartItemRequest;
import com.fooddelivery.dto.cart.CartResponse;
import com.fooddelivery.dto.cart.UpdateCartItemQuantityRequest;
import com.fooddelivery.entity.CartItem;
import com.fooddelivery.entity.FoodCategory;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.CartRepository;
import com.fooddelivery.repository.FoodCategoryRepository;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(CartService.class)
@Rollback
class CartMySqlIntegrationTest {
    @Autowired private CartService cartService;
    @Autowired private CartRepository cartRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private FoodCategoryRepository foodCategoryRepository;
    @Autowired private FoodItemRepository foodItemRepository;
    @Autowired private TestEntityManager entityManager;

    private Role customerRole;
    private FoodCategory category;
    private String fixtureKey;
    private int userSequence;
    private int restaurantSequence;
    private int itemSequence;

    @BeforeEach
    void initializeFixtures() {
        fixtureKey = "cart_it_" + UUID.randomUUID().toString().replace("-", "");
        userSequence = 0;
        restaurantSequence = 0;
        itemSequence = 0;
        customerRole = roleRepository.findByName("CUSTOMER")
                .orElseThrow(() -> new AssertionError("V2 CUSTOMER role seed is missing"));
        category = foodCategoryRepository.findAllByOrderByDisplayOrderAscNameAsc().stream()
                .findFirst().orElseThrow(() -> new AssertionError("V2 food category seed is missing"));
    }

    @Test
    void persistsRowsAndIsolatesCartsByCustomer() {
        Customer firstCustomer = customer();
        Customer secondCustomer = customer();
        Restaurant restaurant = restaurant(firstCustomer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "11.25", true, 8);

        cartService.addItem(new AddCartItemRequest(item.getId(), 2), firstCustomer.principal());
        cartService.addItem(new AddCartItemRequest(item.getId(), 1), secondCustomer.principal());
        entityManager.flush();
        entityManager.clear();

        CartResponse firstCart = cartService.getCart(firstCustomer.principal());
        CartResponse secondCart = cartService.getCart(secondCustomer.principal());

        assertEquals(List.of(item.getId()), firstCart.items().stream().map(row -> row.foodItemId()).toList());
        assertEquals(2, firstCart.totalItemCount());
        assertEquals(new BigDecimal("22.50"), firstCart.subtotal());
        assertEquals(List.of(item.getId()), secondCart.items().stream().map(row -> row.foodItemId()).toList());
        assertEquals(1, secondCart.totalItemCount());
        assertEquals(new BigDecimal("11.25"), secondCart.subtotal());
        assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(firstCustomer.user().getId()).size());
        assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(secondCustomer.user().getId()).size());
    }

    @Test
    void repeatedAddCombinesQuantityInOnePersistedCartRow() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "8.00", true, 5);

        cartService.addItem(new AddCartItemRequest(item.getId(), 2), customer.principal());
        cartService.addItem(new AddCartItemRequest(item.getId(), 3), customer.principal());
        entityManager.flush();
        entityManager.clear();

        List<CartItem> persistedRows = cartRepository
                .findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId());
        assertEquals(1, persistedRows.size());
        assertEquals(item.getId(), persistedRows.getFirst().getFoodItem().getId());
        assertEquals(5, persistedRows.getFirst().getQuantity());
    }

    @Test
    void quantityUpdateIsPersisted() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "9.50", true, 6);
        cartService.addItem(new AddCartItemRequest(item.getId(), 1), customer.principal());

        cartService.updateItemQuantity(item.getId(), new UpdateCartItemQuantityRequest(4), customer.principal());
        entityManager.flush();
        entityManager.clear();

        List<CartItem> rows = cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId());
        assertEquals(1, rows.size());
        assertEquals(4, rows.getFirst().getQuantity());
    }

    @Test
    void removeDeletesOnlyRequestedCustomerItem() {
        Customer firstCustomer = customer();
        Customer secondCustomer = customer();
        Restaurant restaurant = restaurant(firstCustomer.user(), RestaurantStatus.APPROVED);
        FoodItem firstItem = foodItem(restaurant, "4.00", true, 5);
        FoodItem secondItem = foodItem(restaurant, "6.00", true, 5);
        cartService.addItem(new AddCartItemRequest(firstItem.getId(), 1), firstCustomer.principal());
        cartService.addItem(new AddCartItemRequest(secondItem.getId(), 1), firstCustomer.principal());
        cartService.addItem(new AddCartItemRequest(firstItem.getId(), 2), secondCustomer.principal());

        cartService.removeItem(firstItem.getId(), firstCustomer.principal());
        entityManager.flush();
        entityManager.clear();

        List<CartItem> remainingFirstCustomerItems = cartRepository
                .findAllByUser_IdOrderByAddedAtAscIdAsc(firstCustomer.user().getId());
        List<CartItem> secondCustomerItems = cartRepository
                .findAllByUser_IdOrderByAddedAtAscIdAsc(secondCustomer.user().getId());
        assertEquals(List.of(secondItem.getId()), remainingFirstCustomerItems.stream()
                .map(row -> row.getFoodItem().getId()).toList());
        assertEquals(List.of(firstItem.getId()), secondCustomerItems.stream()
                .map(row -> row.getFoodItem().getId()).toList());
        assertEquals(2, secondCustomerItems.getFirst().getQuantity());
    }

    @Test
    void clearDeletesOnlyAuthenticatedCustomersRows() {
        Customer firstCustomer = customer();
        Customer secondCustomer = customer();
        Restaurant restaurant = restaurant(firstCustomer.user(), RestaurantStatus.APPROVED);
        FoodItem firstItem = foodItem(restaurant, "4.00", true, 5);
        FoodItem secondItem = foodItem(restaurant, "6.00", true, 5);
        cartService.addItem(new AddCartItemRequest(firstItem.getId(), 1), firstCustomer.principal());
        cartService.addItem(new AddCartItemRequest(secondItem.getId(), 1), firstCustomer.principal());
        cartService.addItem(new AddCartItemRequest(firstItem.getId(), 2), secondCustomer.principal());

        cartService.clearCart(firstCustomer.principal());
        entityManager.flush();
        entityManager.clear();

        assertEquals(0, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(firstCustomer.user().getId()).size());
        List<CartItem> otherRows = cartRepository
                .findAllByUser_IdOrderByAddedAtAscIdAsc(secondCustomer.user().getId());
        assertEquals(1, otherRows.size());
        assertEquals(firstItem.getId(), otherRows.getFirst().getFoodItem().getId());
        assertEquals(2, otherRows.getFirst().getQuantity());
    }

    @Test
    void addingAnotherRestaurantReturnsConflictAndPreservesExistingCart() {
        Customer customer = customer();
        Restaurant firstRestaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        Restaurant secondRestaurant = restaurant(customer().user(), RestaurantStatus.APPROVED);
        FoodItem firstItem = foodItem(firstRestaurant, "10.00", true, 4);
        FoodItem secondItem = foodItem(secondRestaurant, "12.00", true, 4);
        cartService.addItem(new AddCartItemRequest(firstItem.getId(), 2), customer.principal());

        ApiException error = assertThrows(ApiException.class,
                () -> cartService.addItem(new AddCartItemRequest(secondItem.getId(), 1), customer.principal()));
        entityManager.flush();
        entityManager.clear();

        assertEquals("CART_RESTAURANT_CONFLICT", error.getCode());
        assertEquals(409, error.getStatus().value());
        List<CartItem> persistedRows = cartRepository
                .findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId());
        assertEquals(1, persistedRows.size());
        assertEquals(firstItem.getId(), persistedRows.getFirst().getFoodItem().getId());
        assertEquals(2, persistedRows.getFirst().getQuantity());
    }

    @Test
    void unapprovedRestaurantCannotBeAddedToCart() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.PENDING);
        FoodItem item = foodItem(restaurant, "10.00", true, 4);

        ApiException error = assertThrows(ApiException.class,
                () -> cartService.addItem(new AddCartItemRequest(item.getId(), 1), customer.principal()));
        entityManager.flush();

        assertEquals("RESTAURANT_NOT_ORDERABLE", error.getCode());
        assertEquals(0, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    @Test
    void unavailableItemCannotBeAddedToCart() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "10.00", false, 4);

        ApiException error = assertThrows(ApiException.class,
                () -> cartService.addItem(new AddCartItemRequest(item.getId(), 1), customer.principal()));
        entityManager.flush();

        assertEquals("FOOD_ITEM_UNAVAILABLE", error.getCode());
        assertEquals(0, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    @Test
    void zeroStockItemCannotBeAddedToCart() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "10.00", true, 0);

        ApiException error = assertThrows(ApiException.class,
                () -> cartService.addItem(new AddCartItemRequest(item.getId(), 1), customer.principal()));
        entityManager.flush();

        assertEquals("FOOD_ITEM_UNAVAILABLE", error.getCode());
        assertEquals(0, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    @Test
    void subtotalUsesPersistedCurrentFoodPrice() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "10.00", true, 4);
        cartService.addItem(new AddCartItemRequest(item.getId(), 3), customer.principal());

        item.updateProfile(item.getName(), item.getDescription(), new BigDecimal("12.35"), item.isVegetarian(),
                item.getPreparationTimeMinutes(), item.getImageUrl());
        foodItemRepository.saveAndFlush(item);
        entityManager.flush();
        entityManager.clear();

        CartResponse cart = cartService.getCart(customer.principal());

        assertEquals(new BigDecimal("12.35"), cart.items().getFirst().unitPrice());
        assertEquals(new BigDecimal("37.05"), cart.items().getFirst().itemSubtotal());
        assertEquals(new BigDecimal("37.05"), cart.subtotal());
    }

    @Test
    void cartReflectsRestaurantStatusChangedAfterItemWasAddedAndRetainsRow() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "10.00", true, 4);
        cartService.addItem(new AddCartItemRequest(item.getId(), 2), customer.principal());

        restaurant.transitionStatusTo(RestaurantStatus.SUSPENDED);
        restaurantRepository.saveAndFlush(restaurant);
        entityManager.flush();
        entityManager.clear();

        CartResponse cart = cartService.getCart(customer.principal());

        assertEquals(1, cart.items().size());
        assertEquals(false, cart.items().getFirst().available());
        assertEquals("RESTAURANT_NOT_APPROVED", cart.items().getFirst().unavailableReason());
        assertEquals(2, cart.items().getFirst().quantity());
        assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    @Test
    void cartReflectsFoodAvailabilityChangedAfterItemWasAddedAndRetainsRow() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "10.00", true, 4);
        cartService.addItem(new AddCartItemRequest(item.getId(), 2), customer.principal());

        item.changeAvailability(false);
        foodItemRepository.saveAndFlush(item);
        entityManager.flush();
        entityManager.clear();

        CartResponse cart = cartService.getCart(customer.principal());

        assertEquals(false, cart.items().getFirst().available());
        assertEquals("FOOD_ITEM_UNAVAILABLE", cart.items().getFirst().unavailableReason());
        assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    @Test
    void cartReflectsStockChangedToZeroAfterItemWasAddedAndRetainsRow() {
        Customer customer = customer();
        Restaurant restaurant = restaurant(customer.user(), RestaurantStatus.APPROVED);
        FoodItem item = foodItem(restaurant, "10.00", true, 4);
        cartService.addItem(new AddCartItemRequest(item.getId(), 2), customer.principal());

        item.updateStockQuantity(0);
        foodItemRepository.saveAndFlush(item);
        entityManager.flush();
        entityManager.clear();

        CartResponse cart = cartService.getCart(customer.principal());

        assertEquals(false, cart.items().getFirst().available());
        assertEquals("OUT_OF_STOCK", cart.items().getFirst().unavailableReason());
        assertEquals(1, cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.user().getId()).size());
    }

    private Customer customer() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        User user = User.registerCustomer("Cart Customer", fixtureKey + "." + (++userSequence) + "@example.test",
                "+99" + suffix.substring(0, 14), "integration-test-hash", customerRole);
        User persisted = userRepository.saveAndFlush(user);
        User withRoles = userRepository.findByIdWithRoles(persisted.getId()).orElseThrow();
        return new Customer(withRoles, AuthenticatedUser.from(withRoles));
    }

    private Restaurant restaurant(User owner, RestaurantStatus status) {
        int sequence = ++restaurantSequence;
        String phoneSuffix = UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        Restaurant restaurant = Restaurant.createProfile(owner, null,
                fixtureKey + " restaurant " + sequence, "Integration fixture", "+98" + phoneSuffix,
                "Test address", "Test city", "Test cuisine", LocalTime.of(9, 0), LocalTime.of(22, 0));
        if (status != RestaurantStatus.PENDING) {
            restaurant.transitionStatusTo(status);
        }
        return restaurantRepository.saveAndFlush(restaurant);
    }

    private FoodItem foodItem(Restaurant restaurant, String price, boolean available, int stock) {
        String name = fixtureKey + " item " + (++itemSequence);
        FoodItem item = FoodItem.create(restaurant, category, name, "Cart integration fixture",
                new BigDecimal(price), true, stock, 15, null);
        if (!available) {
            item.changeAvailability(false);
        }
        return foodItemRepository.saveAndFlush(item);
    }

    private record Customer(User user, AuthenticatedUser principal) { }
}
