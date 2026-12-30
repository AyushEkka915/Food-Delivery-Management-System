package com.fooddelivery.security;

import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.repository.RestaurantRepository;
import org.springframework.stereotype.Component;

/** Method-security guard for operations that require an approved restaurant profile. */
@Component("restaurantApprovalGuard")
public class RestaurantApprovalGuard {
    private final RestaurantRepository restaurantRepository;

    public RestaurantApprovalGuard(RestaurantRepository restaurantRepository) {
        this.restaurantRepository = restaurantRepository;
    }

    public boolean isApproved(Object principal) {
        if (!(principal instanceof AuthenticatedUser user)) return false;
        return restaurantRepository.existsByOwner_IdAndStatus(user.getUserId(), RestaurantStatus.APPROVED);
    }
}
