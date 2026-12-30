package com.fooddelivery.service.cart;

import com.fooddelivery.dto.cart.AddCartItemRequest;
import com.fooddelivery.dto.cart.CartItemResponse;
import com.fooddelivery.dto.cart.CartResponse;
import com.fooddelivery.dto.cart.UpdateCartItemQuantityRequest;
import com.fooddelivery.entity.CartItem;
import com.fooddelivery.entity.FoodItem;
import com.fooddelivery.entity.Restaurant;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CartService {
    private static final int MIN_QUANTITY = 1;
    private static final int MAX_QUANTITY = 20;
    private static final String CUSTOMER_AUTHORITY = "ROLE_CUSTOMER";

    private final CartRepository cartRepository;
    private final FoodItemRepository foodItemRepository;
    private final UserRepository userRepository;

    public CartService(CartRepository cartRepository, FoodItemRepository foodItemRepository,
                       UserRepository userRepository) {
        this.cartRepository = cartRepository;
        this.foodItemRepository = foodItemRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public CartResponse getCart(AuthenticatedUser principal) {
        User customer = findActiveCustomer(principal);
        return toCartResponse(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.getId()));
    }

    @Transactional
    public CartResponse addItem(AddCartItemRequest request, AuthenticatedUser principal) {
        validateQuantity(request == null ? null : request.quantity());
        if (request.foodItemId() == null || request.foodItemId() <= 0) {
            throw invalidFoodItemId();
        }

        User customer = lockActiveCustomer(principal);
        FoodItem foodItem = findFoodItem(request.foodItemId());
        validateOrderable(foodItem);

        List<CartItem> currentItems = cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.getId());
        ensureSameRestaurant(currentItems, foodItem.getRestaurant());

        CartItem existing = cartRepository.findByUserIdAndFoodItemIdForUpdate(customer.getId(), foodItem.getId())
                .orElse(null);
        if (existing == null) {
            cartRepository.save(CartItem.create(customer, foodItem, request.quantity()));
        } else {
            int newQuantity = existing.getQuantity() + request.quantity();
            validateQuantity(newQuantity);
            existing.setQuantity(newQuantity);
        }

        return currentCart(customer.getId());
    }

    @Transactional
    public CartResponse updateItemQuantity(Long foodItemId, UpdateCartItemQuantityRequest request,
                                           AuthenticatedUser principal) {
        validateFoodItemId(foodItemId);
        validateQuantity(request == null ? null : request.quantity());
        User customer = lockActiveCustomer(principal);
        CartItem cartItem = findLockedCartItem(customer.getId(), foodItemId);
        validateOrderable(cartItem.getFoodItem());
        cartItem.setQuantity(request.quantity());
        return currentCart(customer.getId());
    }

    @Transactional
    public CartResponse removeItem(Long foodItemId, AuthenticatedUser principal) {
        validateFoodItemId(foodItemId);
        User customer = lockActiveCustomer(principal);
        CartItem cartItem = findLockedCartItem(customer.getId(), foodItemId);
        cartRepository.delete(cartItem);
        return currentCart(customer.getId());
    }

    @Transactional
    public CartResponse clearCart(AuthenticatedUser principal) {
        User customer = lockActiveCustomer(principal);
        List<CartItem> cartItems = cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customer.getId());
        cartRepository.deleteAll(cartItems);
        return emptyCart();
    }

    private CartResponse currentCart(Long customerId) {
        return toCartResponse(cartRepository.findAllByUser_IdOrderByAddedAtAscIdAsc(customerId));
    }

    private User findActiveCustomer(AuthenticatedUser principal) {
        Long customerId = requireCustomerPrincipal(principal);
        User customer = userRepository.findById(customerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND",
                        "Customer account was not found"));
        ensureActive(customer);
        return customer;
    }

    private User lockActiveCustomer(AuthenticatedUser principal) {
        Long customerId = requireCustomerPrincipal(principal);
        User customer = userRepository.findByIdForUpdate(customerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND",
                        "Customer account was not found"));
        ensureActive(customer);
        return customer;
    }

    private static Long requireCustomerPrincipal(AuthenticatedUser principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
                    "Authentication is required");
        }
        boolean customer = principal.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(CUSTOMER_AUTHORITY::equals);
        if (!customer) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_ROLE_REQUIRED",
                    "Only customers can access a cart");
        }
        return principal.getUserId();
    }

    private static void ensureActive(User user) {
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE",
                    "An active customer account is required");
        }
    }

    private FoodItem findFoodItem(Long foodItemId) {
        return foodItemRepository.findById(foodItemId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "FOOD_ITEM_NOT_FOUND",
                        "Food item was not found"));
    }

    private CartItem findLockedCartItem(Long customerId, Long foodItemId) {
        return cartRepository.findByUserIdAndFoodItemIdForUpdate(customerId, foodItemId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CART_ITEM_NOT_FOUND",
                        "Cart item was not found"));
    }

    private static void validateOrderable(FoodItem item) {
        if (item.getRestaurant().getStatus() != RestaurantStatus.APPROVED) {
            throw new ApiException(HttpStatus.CONFLICT, "RESTAURANT_NOT_ORDERABLE",
                    "The restaurant is not currently available for ordering");
        }
        if (!item.isAvailable() || item.getStockQuantity() == null || item.getStockQuantity() <= 0) {
            throw new ApiException(HttpStatus.CONFLICT, "FOOD_ITEM_UNAVAILABLE",
                    "The food item is not currently available");
        }
    }

    private static void ensureSameRestaurant(List<CartItem> cartItems, Restaurant requestedRestaurant) {
        for (CartItem cartItem : cartItems) {
            if (!cartItem.getFoodItem().getRestaurant().getId().equals(requestedRestaurant.getId())) {
                throw new ApiException(HttpStatus.CONFLICT, "CART_RESTAURANT_CONFLICT",
                        "Your cart already contains items from another restaurant; clear it before adding this item");
            }
        }
    }

    private static void validateQuantity(Integer quantity) {
        if (quantity == null || quantity < MIN_QUANTITY || quantity > MAX_QUANTITY) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CART_QUANTITY",
                    "Quantity must be between 1 and 20");
        }
    }

    private static void validateFoodItemId(Long foodItemId) {
        if (foodItemId == null || foodItemId <= 0) {
            throw invalidFoodItemId();
        }
    }

    private static ApiException invalidFoodItemId() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FOOD_ITEM_ID",
                "Food item ID must be positive");
    }

    private static CartResponse toCartResponse(List<CartItem> cartItems) {
        if (cartItems.isEmpty()) {
            return emptyCart();
        }

        Restaurant restaurant = cartItems.getFirst().getFoodItem().getRestaurant();
        ensureSameRestaurant(cartItems, restaurant);
        List<CartItemResponse> items = cartItems.stream().map(CartService::toCartItemResponse).toList();
        int totalItemCount = cartItems.stream().mapToInt(CartItem::getQuantity).sum();
        BigDecimal subtotal = items.stream()
                .map(CartItemResponse::itemSubtotal)
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        return new CartResponse(new CartResponse.RestaurantInfo(restaurant.getId(), restaurant.getName()),
                items, totalItemCount, subtotal);
    }

    private static CartItemResponse toCartItemResponse(CartItem cartItem) {
        FoodItem foodItem = cartItem.getFoodItem();
        BigDecimal unitPrice = foodItem.getPrice();
        BigDecimal itemSubtotal = unitPrice.multiply(BigDecimal.valueOf(cartItem.getQuantity()));
        String unavailableReason = unavailableReason(foodItem);
        return new CartItemResponse(foodItem.getId(), foodItem.getName(), unitPrice,
                cartItem.getQuantity(), itemSubtotal, unavailableReason == null, unavailableReason);
    }

    private static String unavailableReason(FoodItem item) {
        if (item.getRestaurant().getStatus() != RestaurantStatus.APPROVED) {
            return "RESTAURANT_NOT_APPROVED";
        }
        if (!item.isAvailable()) {
            return "FOOD_ITEM_UNAVAILABLE";
        }
        if (item.getStockQuantity() == null || item.getStockQuantity() <= 0) {
            return "OUT_OF_STOCK";
        }
        return null;
    }

    private static CartResponse emptyCart() {
        return new CartResponse(null, List.of(), 0, BigDecimal.ZERO.setScale(2));
    }
}
