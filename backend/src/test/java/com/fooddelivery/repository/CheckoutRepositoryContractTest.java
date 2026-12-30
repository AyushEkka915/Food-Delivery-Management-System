package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.LockModeType;
import java.lang.reflect.Method;
import java.util.Collection;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

class CheckoutRepositoryContractTest {
    @Test
    void addressLookupRequiresBothAddressAndOwningCustomer() throws Exception {
        Method method = AddressRepository.class.getMethod("findByIdAndUser_Id", Long.class, Long.class);

        assertEquals("select address from Address address "
                        + "where address.id = :addressId and address.user.id = :userId",
                method.getAnnotation(Query.class).value());
        assertEquals("location", method.getAnnotation(EntityGraph.class).attributePaths()[0]);
    }

    @Test
    void orderItemLookupIsOrderScopedAndOrderedByItemId() throws Exception {
        Method method = OrderItemRepository.class.getMethod("findAllByOrderIdOrderByIdAsc", Long.class);

        assertEquals("select item from OrderItem item where item.order.id = :orderId order by item.id asc",
                method.getAnnotation(Query.class).value());
    }

    @Test
    void bulkInventoryLookupLocksTheExpectedRestaurantAndOrdersByItemId() throws Exception {
        Method method = FoodItemRepository.class.getMethod(
                "findAllByIdInAndRestaurant_IdForUpdate", Collection.class, Long.class);

        assertEquals(LockModeType.PESSIMISTIC_WRITE, method.getAnnotation(Lock.class).value());
        assertEquals("select item from FoodItem item where item.id in :itemIds "
                        + "and item.restaurant.id = :restaurantId order by item.id asc",
                method.getAnnotation(Query.class).value());
    }

    @Test
    void restaurantLookupUsesPessimisticWriteLock() throws Exception {
        Method method = RestaurantRepository.class.getMethod("findByIdForUpdate", Long.class);

        assertEquals(LockModeType.PESSIMISTIC_WRITE, method.getAnnotation(Lock.class).value());
        assertEquals("select r from Restaurant r where r.id = :restaurantId",
                method.getAnnotation(Query.class).value());
    }

    @Test
    void orderAndPaymentRepositoriesExposePersistenceAndCustomerScopedLookups() throws Exception {
        assertTrue(JpaRepository.class.isAssignableFrom(OrderRepository.class));
        Method orderLookup = OrderRepository.class.getMethod("findByIdAndCustomerId", Long.class, Long.class);
        assertEquals("select customerOrder from Order customerOrder "
                        + "where customerOrder.id = :orderId and customerOrder.customer.id = :customerId",
                orderLookup.getAnnotation(Query.class).value());
        assertTrue(JpaRepository.class.isAssignableFrom(PaymentRepository.class));
        assertNotNull(PaymentRepository.class.getMethod("findAllByOrder_IdOrderByCreatedAtAscIdAsc", Long.class));
    }
}
