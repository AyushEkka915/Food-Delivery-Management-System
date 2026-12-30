package com.fooddelivery.service.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.dto.admin.AdminDeliveryPartnerAccountCreateRequest;
import com.fooddelivery.dto.admin.AdminRestaurantAccountCreateRequest;
import com.fooddelivery.dto.restaurant.RestaurantCreateRequest;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.LocationRepository;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import java.time.LocalTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AdminAccountProvisioningServiceTest {
    @Mock private UserRepository users;
    @Mock private RoleRepository roles;
    @Mock private RestaurantRepository restaurants;
    @Mock private DeliveryPartnerRepository partners;
    @Mock private LocationRepository locations;
    @Mock private PasswordEncoder passwordEncoder;
    private AdminAccountProvisioningService service;

    @BeforeEach
    void setUp() {
        service = new AdminAccountProvisioningService(users, roles, restaurants, partners, locations,
                passwordEncoder);
        lenient().when(passwordEncoder.encode("SafePass123!")).thenReturn("bcrypt-test-hash");
        when(users.existsByEmailIgnoreCase(any())).thenReturn(false);
        when(users.existsByPhone(any())).thenReturn(false);
        lenient().when(users.saveAndFlush(any(User.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void createsRestaurantAccountWithOnlyRestaurantRoleAndPendingProfile() {
        Role role = role("RESTAURANT");
        when(roles.findByName("RESTAURANT")).thenReturn(Optional.of(role));
        when(restaurants.saveAndFlush(any(Restaurant.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.createRestaurantAccount(new AdminRestaurantAccountCreateRequest("Owner Name",
                " OWNER@example.com ", "+919876543210", "SafePass123!",
                new RestaurantCreateRequest("Meal House", null, "+919876543210", "Market Road", "Rewa",
                        null, "Indian", LocalTime.of(10, 0), LocalTime.of(22, 0))));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(userCaptor.capture());
        User user = userCaptor.getValue();
        assertEquals("owner@example.com", user.getEmail());
        assertEquals("bcrypt-test-hash", user.getPasswordHashForAuthentication());
        assertEquals("RESTAURANT", user.getRoles().iterator().next().getName());
        assertEquals("RESTAURANT", result.role());
        assertEquals("ACTIVE", result.accountStatus());
        assertEquals(RestaurantStatus.PENDING.name(), result.profileStatus());
        verify(passwordEncoder).encode("SafePass123!");
    }

    @Test
    void createsDeliveryPartnerWithPendingUnavailableProfileAndCorrectRole() {
        Role role = role("DELIVERY_PARTNER");
        when(roles.findByName("DELIVERY_PARTNER")).thenReturn(Optional.of(role));
        when(partners.saveAndFlush(any(DeliveryPartner.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.createDeliveryPartnerAccount(new AdminDeliveryPartnerAccountCreateRequest("Partner",
                "partner@example.com", "+919876543211", "SafePass123!", "BIKE", "MP17AB1234"));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(userCaptor.capture());
        assertEquals("DELIVERY_PARTNER", userCaptor.getValue().getRoles().iterator().next().getName());
        ArgumentCaptor<DeliveryPartner> partnerCaptor = ArgumentCaptor.forClass(DeliveryPartner.class);
        verify(partners).saveAndFlush(partnerCaptor.capture());
        assertEquals("PENDING", partnerCaptor.getValue().getStatus());
        assertEquals(false, partnerCaptor.getValue().isAvailable());
        assertEquals("PENDING", result.profileStatus());
    }

    @Test
    void rejectsDuplicateEmailAndPhoneWithoutSaving() {
        when(users.existsByEmailIgnoreCase("duplicate@example.com")).thenReturn(true);
        ApiException email = assertThrows(ApiException.class, () -> service.createRestaurantAccount(
                restaurantRequest("duplicate@example.com", "+910000000001")));
        assertEquals("ACCOUNT_ALREADY_EXISTS", email.getCode());

        when(users.existsByPhone("+910000000002")).thenReturn(true);
        ApiException phone = assertThrows(ApiException.class, () -> service.createRestaurantAccount(
                restaurantRequest("unique@example.com", "+910000000002")));
        assertEquals("ACCOUNT_ALREADY_EXISTS", phone.getCode());
        verify(users, never()).saveAndFlush(any(User.class));
    }

    private static AdminRestaurantAccountCreateRequest restaurantRequest(String email, String phone) {
        return new AdminRestaurantAccountCreateRequest("Owner Name", email, phone, "SafePass123!",
                new RestaurantCreateRequest("Meal House", null, "+919876543211", "Market Road", "Rewa",
                        null, "Indian", null, null));
    }

    @Test
    void rejectsDuplicateRestaurantBusinessIdentityWithoutSavingAccount() {
        when(restaurants.existsByNameIgnoreCaseAndCityIgnoreCaseAndAddressLineIgnoreCase(
                "Meal House", "Rewa", "Market Road")).thenReturn(true);

        ApiException exception = assertThrows(ApiException.class, () -> service.createRestaurantAccount(
                new AdminRestaurantAccountCreateRequest("Owner Name", "owner@example.com", "+919876543210",
                        "SafePass123!", new RestaurantCreateRequest("Meal House", null, "+919876543211",
                        "Market Road", "Rewa", null, "Indian", null, null))));

        assertEquals("RESTAURANT_IDENTITY_ALREADY_EXISTS", exception.getCode());
        verify(users, never()).saveAndFlush(any(User.class));
    }

    private static Role role(String name) {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn(name);
        return role;
    }
}
