package com.fooddelivery.service.cart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.dto.cart.AddCartItemRequest;
import com.fooddelivery.dto.cart.CartResponse;
import com.fooddelivery.dto.cart.UpdateCartItemQuantityRequest;
import com.fooddelivery.entity.CartItem;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.CartRepository;
import com.fooddelivery.repository.FoodItemRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;

class CartServiceTest {
    private CartRepository cartRepository;
    private FoodItemRepository foodItemRepository;
    private UserRepository userRepository;
    private CartService service;
    private AuthenticatedUser principal;
    private User customer;

    @BeforeEach
    void setUp() {
        cartRepository = mock(CartRepository.class);
        foodItemRepository = mock(FoodItemRepository.class);
        userRepository = mock(UserRepository.class);
        service = new CartService(cartRepository, foodItemRepository, userRepository);
        principal = principal(17L, "CUSTOMER");
        customer = mock(User.class);
        when(customer.getId()).thenReturn(17L);
        when(customer.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(userRepository.findById(17L)).thenReturn(Optional.of(customer));
        when(userRepository.findByIdForUpdate(17L)).thenReturn(Optional.of(customer));
    }

    @Test
    void retrievesAnEmptyCartWithZeroSubtotal() {
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of());

        CartResponse response = service.getCart(principal);

        assertEquals(List.of(), response.items());
        assertEquals(0, response.totalItemCount());
        assertEquals(new BigDecimal("0.00"), response.subtotal());
        assertEquals(null, response.restaurant());
        verify(cartRepository).findAllByUser_IdOrderByAddedAtAscIdAsc(17L);
    }

    @Test
    void retrievesPopulatedCartUsingCurrentPricesAndCalculatesSubtotals() {
        Restaurant restaurant = restaurant(29L, "Curry House", RestaurantStatus.APPROVED);
        CartItem first = cartItem(restaurant, 3L, "Paneer", "12.50", 2);
        CartItem second = cartItem(restaurant, 4L, "Rice", "5.25", 1);
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of(first, second));

        CartResponse response = service.getCart(principal);

        assertEquals(new CartResponse.RestaurantInfo(29L, "Curry House"), response.restaurant());
        assertEquals(3, response.totalItemCount());
        assertEquals(new BigDecimal("30.25"), response.subtotal());
        assertEquals(new BigDecimal("25.00"), response.items().get(0).itemSubtotal());
        assertEquals(new BigDecimal("5.25"), response.items().get(1).itemSubtotal());
        assertEquals(new BigDecimal("12.50"), response.items().get(0).unitPrice());
        assertEquals(true, response.items().get(0).available());
        assertEquals(null, response.items().get(0).unavailableReason());
        assertEquals(true, response.items().get(1).available());
        assertEquals(null, response.items().get(1).unavailableReason());
    }

    @Test
    void cartReportsRestaurantStatusBeforeItemAndStockConditions() {
        assertCartItemUnavailable(RestaurantStatus.SUSPENDED, false, 0, "RESTAURANT_NOT_APPROVED");
        assertCartItemUnavailable(RestaurantStatus.PENDING, true, 5, "RESTAURANT_NOT_APPROVED");
    }

    @Test
    void cartReportsUnavailableFoodItemBeforeStockCondition() {
        assertCartItemUnavailable(RestaurantStatus.APPROVED, false, 0, "FOOD_ITEM_UNAVAILABLE");
    }

    @Test
    void cartReportsOutOfStockItem() {
        assertCartItemUnavailable(RestaurantStatus.APPROVED, true, 0, "OUT_OF_STOCK");
    }

    @Test
    void getCartRetainsUnavailableRowsWithoutChangingQuantityOrStock() {
        Restaurant restaurant = restaurant(29L, "Curry House", RestaurantStatus.SUSPENDED);
        CartItem item = cartItem(restaurant, 3L, "Paneer", "12.50", 2);
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of(item));

        CartResponse response = service.getCart(principal);

        assertEquals(1, response.items().size());
        assertEquals(false, response.items().getFirst().available());
        assertEquals("RESTAURANT_NOT_APPROVED", response.items().getFirst().unavailableReason());
        assertEquals(2, response.items().getFirst().quantity());
        assertEquals(new BigDecimal("25.00"), response.items().getFirst().itemSubtotal());
        verify(cartRepository, never()).delete(any(CartItem.class));
        verify(cartRepository, never()).deleteAll(any());
        verify(item, never()).setQuantity(any(Integer.class));
    }

    @Test
    void addsAvailableItemToEmptyCartWithoutChangingStock() {
        FoodItem item = foodItem(31L, restaurant(29L, "Curry House", RestaurantStatus.APPROVED), true, 4, "12.50");
        CartItem persisted = cartItem(item.getRestaurant(), 31L, "Paneer", "12.50", 2);
        when(foodItemRepository.findById(31L)).thenReturn(Optional.of(item));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L))
                .thenReturn(List.of(), List.of(persisted));
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.empty());

        CartResponse response = service.addItem(new AddCartItemRequest(31L, 2), principal);

        assertEquals(2, response.totalItemCount());
        assertEquals(new BigDecimal("25.00"), response.subtotal());
        var captor = org.mockito.ArgumentCaptor.forClass(CartItem.class);
        verify(cartRepository).save(captor.capture());
        assertEquals(17L, captor.getValue().getUser().getId());
        assertEquals(31L, captor.getValue().getFoodItem().getId());
        assertEquals(2, captor.getValue().getQuantity());
        verify(foodItemRepository, never()).save(any());
        verify(userRepository).findByIdForUpdate(17L);
    }

    @Test
    void combinesQuantityWhenItemIsAlreadyInCart() {
        Restaurant restaurant = restaurant(29L, "Curry House", RestaurantStatus.APPROVED);
        CartItem existing = cartItem(restaurant, 31L, "Paneer", "12.50", 3);
        FoodItem item = foodItem(31L, restaurant, true, 4, "12.50");
        when(foodItemRepository.findById(31L)).thenReturn(Optional.of(item));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L))
                .thenReturn(List.of(existing), List.of(existing));
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.of(existing));

        CartResponse response = service.addItem(new AddCartItemRequest(31L, 2), principal);

        verify(existing).setQuantity(5);
        assertEquals(5, response.totalItemCount());
        assertEquals(new BigDecimal("62.50"), response.subtotal());
        verify(userRepository).findByIdForUpdate(17L);
    }

    @Test
    void rejectsCombinedQuantityOverTwentyWithoutChangingExistingItem() {
        Restaurant restaurant = restaurant(29L, "Curry House", RestaurantStatus.APPROVED);
        CartItem existing = cartItem(restaurant, 31L, "Paneer", "12.50", 19);
        FoodItem item = foodItem(31L, restaurant, true, 4, "12.50");
        when(foodItemRepository.findById(31L)).thenReturn(Optional.of(item));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of(existing));
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.of(existing));

        ApiException error = assertThrows(ApiException.class,
                () -> service.addItem(new AddCartItemRequest(31L, 2), principal));

        assertEquals("INVALID_CART_QUANTITY", error.getCode());
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        verify(existing, never()).setQuantity(any(Integer.class));
        verify(cartRepository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 21})
    void rejectsQuantityOutsideSchemaRange(int quantity) {
        ApiException error = assertThrows(ApiException.class,
                () -> service.addItem(new AddCartItemRequest(31L, quantity), principal));

        assertEquals("INVALID_CART_QUANTITY", error.getCode());
        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void rejectsMissingFoodItem() {
        when(foodItemRepository.findById(31L)).thenReturn(Optional.empty());

        ApiException error = assertThrows(ApiException.class,
                () -> service.addItem(new AddCartItemRequest(31L, 1), principal));

        assertEquals("FOOD_ITEM_NOT_FOUND", error.getCode());
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(userRepository).findByIdForUpdate(17L);
        verify(cartRepository, never()).save(any());
    }

    @Test
    void rejectsUnapprovedRestaurant() {
        assertItemRejected(foodItem(31L, restaurant(29L, "Pending", RestaurantStatus.PENDING), true, 4, "12.50"),
                "RESTAURANT_NOT_ORDERABLE");
    }

    @Test
    void rejectsUnavailableItem() {
        assertItemRejected(foodItem(31L, restaurant(29L, "Curry House", RestaurantStatus.APPROVED), false, 4,
                "12.50"), "FOOD_ITEM_UNAVAILABLE");
    }

    @Test
    void rejectsItemWithZeroStock() {
        assertItemRejected(foodItem(31L, restaurant(29L, "Curry House", RestaurantStatus.APPROVED), true, 0,
                "12.50"), "FOOD_ITEM_UNAVAILABLE");
    }

    @Test
    void restaurantConflictLeavesCurrentCartUnchanged() {
        Restaurant existingRestaurant = restaurant(29L, "Curry House", RestaurantStatus.APPROVED);
        Restaurant requestedRestaurant = restaurant(30L, "Noodle Bar", RestaurantStatus.APPROVED);
        CartItem existing = cartItem(existingRestaurant, 31L, "Paneer", "12.50", 2);
        FoodItem requested = foodItem(32L, requestedRestaurant, true, 4, "8.00");
        when(foodItemRepository.findById(32L)).thenReturn(Optional.of(requested));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of(existing));

        ApiException error = assertThrows(ApiException.class,
                () -> service.addItem(new AddCartItemRequest(32L, 1), principal));

        assertEquals("CART_RESTAURANT_CONFLICT", error.getCode());
        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        verify(cartRepository, never()).save(any());
        verify(cartRepository, never()).delete(any(CartItem.class));
        verify(cartRepository, never()).findByUserIdAndFoodItemIdForUpdate(17L, 32L);
        verify(existing, never()).setQuantity(any(Integer.class));
    }

    @Test
    void updatesExistingCartItemAndRevalidatesAvailability() {
        Restaurant restaurant = restaurant(29L, "Curry House", RestaurantStatus.APPROVED);
        CartItem cartItem = cartItem(restaurant, 31L, "Paneer", "12.50", 2);
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.of(cartItem));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of(cartItem));

        CartResponse response = service.updateItemQuantity(31L, new UpdateCartItemQuantityRequest(4), principal);

        verify(userRepository).findByIdForUpdate(17L);
        verify(cartRepository).findByUserIdAndFoodItemIdForUpdate(17L, 31L);
        verify(cartItem).setQuantity(4);
        assertEquals(4, response.totalItemCount());
        assertEquals(new BigDecimal("50.00"), response.subtotal());
    }

    @Test
    void updateForMissingCartItemReturnsNotFound() {
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.empty());

        ApiException error = assertThrows(ApiException.class,
                () -> service.updateItemQuantity(31L, new UpdateCartItemQuantityRequest(2), principal));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        assertEquals("CART_ITEM_NOT_FOUND", error.getCode());
        verify(userRepository).findByIdForUpdate(17L);
    }

    @Test
    void removesExistingItemAndReturnsUpdatedCart() {
        CartItem item = cartItem(restaurant(29L, "Curry House", RestaurantStatus.SUSPENDED),
                31L, "Paneer", "12.50", 2);
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.of(item));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of());

        CartResponse response = service.removeItem(31L, principal);

        verify(userRepository).findByIdForUpdate(17L);
        verify(cartRepository).delete(item);
        assertEquals(0, response.totalItemCount());
        assertEquals(new BigDecimal("0.00"), response.subtotal());
    }

    @Test
    void removingMissingItemReturnsNotFound() {
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.empty());

        ApiException error = assertThrows(ApiException.class, () -> service.removeItem(31L, principal));

        assertEquals("CART_ITEM_NOT_FOUND", error.getCode());
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(userRepository).findByIdForUpdate(17L);
        verify(cartRepository, never()).delete(any(CartItem.class));
    }

    @Test
    void clearsOnlyAuthenticatedCustomersCart() {
        List<CartItem> customerItems = List.of(
                cartItem(restaurant(29L, "Curry House", RestaurantStatus.APPROVED),
                        31L, "Paneer", "12.50", 2));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(customerItems);

        CartResponse response = service.clearCart(principal);

        verify(userRepository).findByIdForUpdate(17L);
        verify(cartRepository).findAllByUser_IdOrderByAddedAtAscIdAsc(17L);
        verify(cartRepository).deleteAll(customerItems);
        assertEquals(0, response.totalItemCount());
        assertEquals(new BigDecimal("0.00"), response.subtotal());
    }

    @Test
    void everyMutationLocksCustomerBeforeAccessingCartRows() {
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of());
        FoodItem item = foodItem(31L, restaurant(29L, "Curry House", RestaurantStatus.APPROVED), true, 4, "12.50");
        CartItem existing = cartItem(item.getRestaurant(), 31L, "Paneer", "12.50", 1);
        when(foodItemRepository.findById(31L)).thenReturn(Optional.of(item));
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.of(existing));

        service.addItem(new AddCartItemRequest(31L, 1), principal);
        service.updateItemQuantity(31L, new UpdateCartItemQuantityRequest(1), principal);
        service.removeItem(31L, principal);
        service.clearCart(principal);

        verify(userRepository, org.mockito.Mockito.times(4)).findByIdForUpdate(17L);
        InOrder order = inOrder(userRepository, cartRepository);
        order.verify(userRepository).findByIdForUpdate(17L);
        order.verify(cartRepository).findAllByUser_IdOrderByAddedAtAscIdAsc(17L);
        order.verify(userRepository).findByIdForUpdate(17L);
        order.verify(cartRepository).findByUserIdAndFoodItemIdForUpdate(17L, 31L);
        order.verify(userRepository).findByIdForUpdate(17L);
        order.verify(cartRepository).findByUserIdAndFoodItemIdForUpdate(17L, 31L);
        order.verify(userRepository).findByIdForUpdate(17L);
        order.verify(cartRepository).findAllByUser_IdOrderByAddedAtAscIdAsc(17L);
    }

    @Test
    void cartMutationsDoNotReserveOrDeductStock() {
        FoodItem item = foodItem(31L, restaurant(29L, "Curry House", RestaurantStatus.APPROVED), true, 4, "12.50");
        when(foodItemRepository.findById(31L)).thenReturn(Optional.of(item));
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of());
        when(cartRepository.findByUserIdAndFoodItemIdForUpdate(17L, 31L)).thenReturn(Optional.empty());

        service.addItem(new AddCartItemRequest(31L, 3), principal);

        assertEquals(4, item.getStockQuantity());
        verify(foodItemRepository, never()).save(any());
        verify(foodItemRepository, never()).findByIdAndRestaurant_IdForUpdate(any(), any());
    }

    @Test
    void rejectsNonCustomerPrincipal() {
        ApiException error = assertThrows(ApiException.class,
                () -> service.getCart(principal(18L, "RESTAURANT")));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        assertEquals("CUSTOMER_ROLE_REQUIRED", error.getCode());
        verify(cartRepository, never()).findAllByUser_IdOrderByAddedAtAscIdAsc(any());
    }

    private void assertItemRejected(FoodItem item, String expectedCode) {
        when(foodItemRepository.findById(item.getId())).thenReturn(Optional.of(item));

        ApiException error = assertThrows(ApiException.class,
                () -> service.addItem(new AddCartItemRequest(item.getId(), 1), principal));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(expectedCode, error.getCode());
        verify(cartRepository, never()).save(any());
    }

    private void assertCartItemUnavailable(RestaurantStatus restaurantStatus, boolean available, int stock,
                                           String reason) {
        Restaurant restaurant = restaurant(29L, "Curry House", restaurantStatus);
        CartItem item = cartItem(restaurant, 31L, "Paneer", "12.50", 2);
        FoodItem foodItem = item.getFoodItem();
        when(foodItem.isAvailable()).thenReturn(available);
        when(foodItem.getStockQuantity()).thenReturn(stock);
        when(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(17L)).thenReturn(List.of(item));

        CartResponse response = service.getCart(principal);

        assertEquals(false, response.items().getFirst().available());
        assertEquals(reason, response.items().getFirst().unavailableReason());
        assertEquals(new BigDecimal("12.50"), response.items().getFirst().unitPrice());
        assertEquals(new BigDecimal("25.00"), response.items().getFirst().itemSubtotal());
        assertEquals(new BigDecimal("25.00"), response.subtotal());
    }

    private static AuthenticatedUser principal(Long id, String roleName) {
        Role role = mock(Role.class);
        when(role.getName()).thenReturn(roleName);
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getEmail()).thenReturn("customer@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    private static Restaurant restaurant(Long id, String name, RestaurantStatus status) {
        Restaurant restaurant = mock(Restaurant.class);
        when(restaurant.getId()).thenReturn(id);
        when(restaurant.getName()).thenReturn(name);
        when(restaurant.getStatus()).thenReturn(status);
        return restaurant;
    }

    private static FoodItem foodItem(Long id, Restaurant restaurant, boolean available, int stock, String price) {
        FoodItem item = mock(FoodItem.class);
        when(item.getId()).thenReturn(id);
        when(item.getName()).thenReturn("Paneer");
        when(item.getPrice()).thenReturn(new BigDecimal(price));
        when(item.getRestaurant()).thenReturn(restaurant);
        when(item.isAvailable()).thenReturn(available);
        when(item.getStockQuantity()).thenReturn(stock);
        return item;
    }

    private static CartItem cartItem(Restaurant restaurant, Long foodItemId, String name, String price,
                                     int quantity) {
        FoodItem item = foodItem(foodItemId, restaurant, true, 4, price);
        when(item.getName()).thenReturn(name);
        CartItem cartItem = mock(CartItem.class);
        AtomicInteger currentQuantity = new AtomicInteger(quantity);
        when(cartItem.getFoodItem()).thenReturn(item);
        when(cartItem.getQuantity()).thenAnswer(ignored -> currentQuantity.get());
        doAnswer(invocation -> {
            currentQuantity.set(invocation.getArgument(0));
            return null;
        }).when(cartItem).setQuantity(any(Integer.class));
        return cartItem;
    }
}
