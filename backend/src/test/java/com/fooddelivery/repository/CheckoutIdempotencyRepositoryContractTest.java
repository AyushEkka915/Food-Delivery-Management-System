package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.fooddelivery.entity.CheckoutIdempotency;
import java.lang.reflect.Method;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;

class CheckoutIdempotencyRepositoryContractTest {
    @Test
    void lookupIsScopedToCustomerAndKeyAndFetchesTheAssociatedOrder() throws Exception {
        Method lookup = CheckoutIdempotencyRepository.class.getMethod(
                "findByCustomerIdAndIdempotencyKey", Long.class, String.class);

        assertEquals(Optional.class, lookup.getReturnType());
        assertEquals(CheckoutIdempotency.class,
                ((java.lang.reflect.ParameterizedType) lookup.getGenericReturnType())
                        .getActualTypeArguments()[0]);
        assertEquals("select record from CheckoutIdempotency record "
                        + "where record.customer.id = :customerId and record.idempotencyKey = :idempotencyKey",
                lookup.getAnnotation(Query.class).value());
        EntityGraph entityGraph = lookup.getAnnotation(EntityGraph.class);
        assertNotNull(entityGraph);
        assertEquals("order", entityGraph.attributePaths()[0]);
    }
}
