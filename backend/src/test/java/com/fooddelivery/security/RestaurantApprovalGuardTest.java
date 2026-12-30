package com.fooddelivery.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.User;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.repository.RestaurantRepository;
import org.junit.jupiter.api.Test;

class RestaurantApprovalGuardTest {
    private final RestaurantRepository restaurants = mock(RestaurantRepository.class);
    private final RestaurantApprovalGuard guard = new RestaurantApprovalGuard(restaurants);

    @Test
    void permitsRestaurantOperationsOnlyForOwnerWithApprovedProfile() {
        User user = mock(User.class);
        when(user.getId()).thenReturn(47L);
        when(user.getEmail()).thenReturn("owner@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        Role restaurantRole = mock(Role.class);
        when(restaurantRole.getName()).thenReturn("RESTAURANT");
        when(user.getRoles()).thenReturn(java.util.Set.of(restaurantRole));
        AuthenticatedUser principal = AuthenticatedUser.from(user);
        when(restaurants.existsByOwner_IdAndStatus(47L, RestaurantStatus.APPROVED)).thenReturn(true);

        assertTrue(guard.isApproved(principal));
        when(restaurants.existsByOwner_IdAndStatus(47L, RestaurantStatus.APPROVED)).thenReturn(false);
        assertFalse(guard.isApproved(principal));
        assertFalse(guard.isApproved("untrusted principal"));
    }
}
