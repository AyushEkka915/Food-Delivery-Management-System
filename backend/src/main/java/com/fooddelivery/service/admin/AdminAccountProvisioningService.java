package com.fooddelivery.service.admin;

import com.fooddelivery.dto.admin.AdminDeliveryPartnerAccountCreateRequest;
import com.fooddelivery.dto.admin.AdminProvisionedAccountResponse;
import com.fooddelivery.dto.admin.AdminRestaurantAccountCreateRequest;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.LocationRepository;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminAccountProvisioningService {
    private static final String RESTAURANT_ROLE = "RESTAURANT";
    private static final String DELIVERY_PARTNER_ROLE = "DELIVERY_PARTNER";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RestaurantRepository restaurantRepository;
    private final DeliveryPartnerRepository deliveryPartnerRepository;
    private final LocationRepository locationRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminAccountProvisioningService(UserRepository userRepository, RoleRepository roleRepository,
            RestaurantRepository restaurantRepository, DeliveryPartnerRepository deliveryPartnerRepository,
            LocationRepository locationRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.restaurantRepository = restaurantRepository;
        this.deliveryPartnerRepository = deliveryPartnerRepository;
        this.locationRepository = locationRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public AdminProvisionedAccountResponse createRestaurantAccount(AdminRestaurantAccountCreateRequest request) {
        String email = normalizeEmail(request.email());
        String phone = request.phone().trim();
        validatePasswordLength(request.password());
        ensureAccountIdentifiersAvailable(email, phone);
        var profile = request.restaurant();
        if (restaurantRepository.existsByNameIgnoreCaseAndCityIgnoreCaseAndAddressLineIgnoreCase(
                profile.name().trim(), profile.city().trim(), profile.addressLine().trim())) {
            throw restaurantIdentityAlreadyExists();
        }
        Role role = requireRole(RESTAURANT_ROLE);
        Location location = request.restaurant().locationId() == null ? null
                : locationRepository.findById(request.restaurant().locationId())
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LOCATION_NOT_FOUND",
                                "Selected location was not found"));

        try {
            User user = userRepository.saveAndFlush(newOperationalUser(request.name(), email, phone,
                    request.password(), role));
            Restaurant restaurant = restaurantRepository.saveAndFlush(Restaurant.createProfile(user, location,
                    profile.name(), profile.description(), profile.phone(), profile.addressLine(), profile.city(),
                    profile.cuisine(), profile.openingTime(), profile.closingTime()));
            return new AdminProvisionedAccountResponse(user.getId(), RESTAURANT_ROLE,
                    user.getStatus().name(), restaurant.getId(), restaurant.getStatus().name());
        } catch (DataIntegrityViolationException | ConstraintViolationException exception) {
            if (isAccountDuplicate(exception)) throw accountAlreadyExists();
            if (isRestaurantIdentityDuplicate(exception)) throw restaurantIdentityAlreadyExists();
            throw exception;
        }
    }

    @Transactional
    public AdminProvisionedAccountResponse createDeliveryPartnerAccount(
            AdminDeliveryPartnerAccountCreateRequest request) {
        String email = normalizeEmail(request.email());
        String phone = request.phone().trim();
        validatePasswordLength(request.password());
        ensureAccountIdentifiersAvailable(email, phone);
        Role role = requireRole(DELIVERY_PARTNER_ROLE);

        try {
            User user = userRepository.saveAndFlush(newOperationalUser(request.name(), email, phone,
                    request.password(), role));
            DeliveryPartner partner = deliveryPartnerRepository.saveAndFlush(
                    DeliveryPartner.create(user, request.vehicleType().trim(), request.vehicleNumber().trim()));
            return new AdminProvisionedAccountResponse(user.getId(), DELIVERY_PARTNER_ROLE,
                    user.getStatus().name(), partner.getId(), partner.getStatus());
        } catch (DataIntegrityViolationException | ConstraintViolationException exception) {
            if (isAccountDuplicate(exception)) throw accountAlreadyExists();
            throw exception;
        }
    }

    private User newOperationalUser(String name, String email, String phone, String rawPassword, Role role) {
        return User.provisionOperationalAccount(name, email, phone, passwordEncoder.encode(rawPassword), role);
    }

    private void ensureAccountIdentifiersAvailable(String email, String phone) {
        if (userRepository.existsByEmailIgnoreCase(email) || userRepository.existsByPhone(phone)) {
            throw accountAlreadyExists();
        }
    }

    private Role requireRole(String roleName) {
        return roleRepository.findByName(roleName).orElseThrow(() ->
                new IllegalStateException("Required operational role is missing"));
    }

    private static String normalizeEmail(String email) { return email.trim().toLowerCase(Locale.ROOT); }

    private static void validatePasswordLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Password exceeds the maximum supported length");
        }
    }

    private static boolean isAccountDuplicate(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException constraint) {
                String name = constraint.getConstraintName();
                if ("uk_users_email".equalsIgnoreCase(name) || "uk_users_phone".equalsIgnoreCase(name)) return true;
            }
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062
                    && !String.valueOf(sql.getMessage()).contains("uk_restaurants_business_identity")) return true;
        }
        return false;
    }

    private static boolean isRestaurantIdentityDuplicate(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException constraint
                    && "uk_restaurants_business_identity".equalsIgnoreCase(constraint.getConstraintName())) return true;
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062
                    && String.valueOf(sql.getMessage()).contains("uk_restaurants_business_identity")) return true;
        }
        return false;
    }

    private static ApiException accountAlreadyExists() {
        return new ApiException(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_EXISTS",
                "An account with that email or phone already exists");
    }

    private static ApiException restaurantIdentityAlreadyExists() {
        return new ApiException(HttpStatus.CONFLICT, "RESTAURANT_IDENTITY_ALREADY_EXISTS",
                "A restaurant with the same name and address is already registered");
    }
}
