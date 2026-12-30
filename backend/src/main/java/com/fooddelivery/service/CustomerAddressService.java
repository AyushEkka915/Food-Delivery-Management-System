package com.fooddelivery.service;

import com.fooddelivery.dto.address.CustomerAddressCreateRequest;
import com.fooddelivery.dto.address.CustomerAddressResponse;
import com.fooddelivery.dto.address.CustomerAddressCoordinatesRequest;
import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.AddressRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerAddressService {
    private final AddressRepository addressRepository;
    private final UserRepository userRepository;

    public CustomerAddressService(AddressRepository addressRepository, UserRepository userRepository) {
        this.addressRepository = Objects.requireNonNull(addressRepository);
        this.userRepository = Objects.requireNonNull(userRepository);
    }

    @Transactional(readOnly = true)
    public List<CustomerAddressResponse> listMine(AuthenticatedUser principal) {
        long customerId = requireCustomer(principal);
        return addressRepository.findAllForCustomer(customerId).stream().map(CustomerAddressService::response).toList();
    }

    @Transactional
    public CustomerAddressResponse create(AuthenticatedUser principal, CustomerAddressCreateRequest request) {
        long customerId = requireCustomer(principal);
        if ((request.latitude() == null) != (request.longitude() == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COORDINATES",
                    "Latitude and longitude must be supplied together");
        }
        User customer = userRepository.findById(customerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND",
                        "Customer account was not found"));
        if (customer.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active customer account is required");
        }
        try {
            Address address = Address.create(customer, null, request.label().trim(), request.line1().trim(),
                    request.line2() == null ? null : request.line2().trim(), request.city().trim(),
                    request.pincode().trim(), request.latitude(), request.longitude(), false);
            return response(addressRepository.saveAndFlush(address));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ADDRESS", "Address fields are invalid");
        }
    }

    @Transactional
    public CustomerAddressResponse updateCoordinates(long addressId, CustomerAddressCoordinatesRequest request,
            AuthenticatedUser principal) {
        long customerId = requireCustomer(principal);
        Address address = addressRepository.findByIdAndUser_Id(addressId, customerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ADDRESS_NOT_FOUND",
                        "Saved address was not found"));
        try {
            address.updateCoordinates(request.latitude(), request.longitude());
            return response(addressRepository.saveAndFlush(address));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COORDINATES", "Coordinates are invalid");
        }
    }

    private static long requireCustomer(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        boolean customerRole = principal.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_CUSTOMER".equals(authority.getAuthority()));
        if (!customerRole) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_ROLE_REQUIRED", "Only customers can access addresses");
        }
        return principal.getUserId();
    }

    private static CustomerAddressResponse response(Address address) {
        return new CustomerAddressResponse(address.getId(), address.getLabel(), address.getLine1(), address.getLine2(),
                address.getCity(), address.getPincode(), address.isDefaultAddress(),
                address.getLocation() == null ? null : address.getLocation().getId(),
                address.getLocation() == null ? null : address.getLocation().getName(),
                address.getLatitude(), address.getLongitude());
    }
}
