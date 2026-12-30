package com.fooddelivery.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fooddelivery.dto.address.CustomerAddressCoordinatesRequest;
import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.AddressRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CustomerAddressCoordinatesServiceTest {
    private AddressRepository addresses;
    private UserRepository users;
    private CustomerAddressService service;

    @BeforeEach void setUp() {
        addresses = mock(AddressRepository.class);
        users = mock(UserRepository.class);
        service = new CustomerAddressService(addresses, users);
    }

    @Test void updatesCoordinatesOnlyForTheAuthenticatedOwnersAddress() {
        AuthenticatedUser principal = principal(12L);
        Address address = mock(Address.class);
        when(addresses.findByIdAndUser_Id(4L, 12L)).thenReturn(Optional.of(address));
        when(addresses.saveAndFlush(address)).thenReturn(address);
        when(address.getId()).thenReturn(4L);
        when(address.getLabel()).thenReturn("Home");
        when(address.getLine1()).thenReturn("Main Road");
        when(address.getCity()).thenReturn("Rewa");
        when(address.getPincode()).thenReturn("486001");
        when(address.getLatitude()).thenReturn(new BigDecimal("24.53"));
        when(address.getLongitude()).thenReturn(new BigDecimal("81.30"));
        when(address.isDefaultAddress()).thenReturn(false);

        service.updateCoordinates(4L, new CustomerAddressCoordinatesRequest(
                new BigDecimal("24.53"), new BigDecimal("81.30")), principal);
        verify(address).updateCoordinates(new BigDecimal("24.53"), new BigDecimal("81.30"));
        verify(addresses).saveAndFlush(address);
    }

    @Test void refusesAddressOwnedByAnotherCustomer() {
        when(addresses.findByIdAndUser_Id(4L, 12L)).thenReturn(Optional.empty());
        ApiException error = assertThrows(ApiException.class, () -> service.updateCoordinates(4L,
                new CustomerAddressCoordinatesRequest(BigDecimal.ONE, BigDecimal.ONE), principal(12L)));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(addresses, never()).saveAndFlush(any());
    }

    private static AuthenticatedUser principal(long id) {
        Role role = mock(Role.class); when(role.getName()).thenReturn("CUSTOMER");
        User user = mock(User.class); when(user.getId()).thenReturn(id); when(user.getEmail()).thenReturn("customer@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("hash"); when(user.getRoles()).thenReturn(Set.of(role));
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        return AuthenticatedUser.from(user);
    }
}
