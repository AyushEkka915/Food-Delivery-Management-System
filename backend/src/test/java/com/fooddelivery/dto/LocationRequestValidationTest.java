package com.fooddelivery.dto;

import static org.junit.jupiter.api.Assertions.*;

import com.fooddelivery.dto.address.CustomerAddressCreateRequest;
import com.fooddelivery.dto.address.CustomerAddressCoordinatesRequest;
import com.fooddelivery.dto.restaurant.RestaurantLocationRequest;
import java.math.BigDecimal;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

class LocationRequestValidationTest {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test void acceptsCoordinateBoundariesAndOptionalAddressCoordinates() {
        assertTrue(validator.validate(new RestaurantLocationRequest(new BigDecimal("-90"), new BigDecimal("180"))).isEmpty());
        assertTrue(validator.validate(new CustomerAddressCoordinatesRequest(new BigDecimal("90"), new BigDecimal("-180"))).isEmpty());
        assertTrue(validator.validate(new CustomerAddressCreateRequest("Home", "Line", null, "City", "12345", null, null)).isEmpty());
    }

    @Test void rejectsOutOfRangeAndUnpairedAddressCoordinates() {
        assertFalse(validator.validate(new RestaurantLocationRequest(new BigDecimal("90.0001"), BigDecimal.ZERO)).isEmpty());
        assertFalse(validator.validate(new CustomerAddressCoordinatesRequest(BigDecimal.ZERO, new BigDecimal("180.0001"))).isEmpty());
        assertFalse(validator.validate(new CustomerAddressCreateRequest("Home", "Line", null, "City", "12345", BigDecimal.ONE, null)).isEmpty());
    }
}
