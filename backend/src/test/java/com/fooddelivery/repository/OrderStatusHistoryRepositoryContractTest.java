package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

class OrderStatusHistoryRepositoryContractTest {
    @Test
    void repositorySupportsPersistenceAndStableOrderScopedHistory() throws Exception {
        assertTrue(JpaRepository.class.isAssignableFrom(OrderStatusHistoryRepository.class));
        Method method = OrderStatusHistoryRepository.class.getMethod(
                "findAllByOrder_IdOrderByCreatedAtAscIdAsc", Long.class);

        assertEquals(List.class, method.getReturnType());
        assertTrue(method.getName().contains("OrderByCreatedAtAscIdAsc"));
    }

    @Test
    void customerTimelineQueryScopesThroughTheOwningOrderAndHasStableOrdering() throws Exception {
        Method method = OrderStatusHistoryRepository.class.getMethod(
                "findAllByOrderIdAndCustomerIdOrderByCreatedAtAscIdAsc", Long.class, Long.class);

        assertEquals("select history from OrderStatusHistory history "
                        + "where history.order.id = :orderId and history.order.customer.id = :customerId "
                        + "order by history.createdAt asc, history.id asc",
                method.getAnnotation(Query.class).value());
        assertEquals(List.class, method.getReturnType());
    }
}
