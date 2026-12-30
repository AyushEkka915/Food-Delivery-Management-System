package com.fooddelivery.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void mapsSpringOptimisticLockFailureToOrderVersionConflict() {
        var response = handler.handleOptimisticLockConflict(
                new ObjectOptimisticLockingFailureException("Order", 99L));

        assertEquals(409, response.getStatusCode().value());
        assertEquals("ORDER_VERSION_CONFLICT", response.getBody().code());
    }

    @Test
    void mapsJpaOptimisticLockFailureToOrderVersionConflict() {
        var response = handler.handleOptimisticLockConflict(new OptimisticLockException("stale order"));

        assertEquals(409, response.getStatusCode().value());
        assertEquals("ORDER_VERSION_CONFLICT", response.getBody().code());
    }
}
