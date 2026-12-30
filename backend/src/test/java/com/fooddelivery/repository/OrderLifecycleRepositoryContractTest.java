package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.LockModeType;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

class OrderLifecycleRepositoryContractTest {
    @Test
    void orderLocksArePessimisticAndOwnerScopedInTheirQueries() throws Exception {
        assertLockedQuery(OrderRepository.class.getMethod("findByIdForUpdate", Long.class),
                "select orderRecord from Order orderRecord where orderRecord.id = :orderId");
        assertLockedQuery(OrderRepository.class.getMethod("findByIdAndCustomerIdForUpdate", Long.class, Long.class),
                "select orderRecord from Order orderRecord "
                        + "where orderRecord.id = :orderId and orderRecord.customer.id = :customerId");
        assertLockedQuery(OrderRepository.class.getMethod(
                        "findByIdAndRestaurantOwnerIdForUpdate", Long.class, Long.class),
                "select orderRecord from Order orderRecord "
                        + "where orderRecord.id = :orderId and orderRecord.restaurant.owner.id = :ownerId");
    }

    @Test
    void codPaymentLockFiltersBothCodFieldsAndOrdersById() throws Exception {
        Method method = PaymentRepository.class.getMethod("findCodPaymentsByOrderIdForUpdateOrderByIdAsc", Long.class);

        assertEquals(LockModeType.PESSIMISTIC_WRITE, method.getAnnotation(Lock.class).value());
        assertEquals("select payment from Payment payment where payment.order.id = :orderId "
                        + "and payment.provider = 'COD' and payment.method = 'COD' order by payment.id asc",
                method.getAnnotation(Query.class).value());
    }

    @Test
    void assignmentLookupsAreOrderOrAuthenticatedUserScoped() throws Exception {
        assertEquals(java.util.List.class, DeliveryAssignmentRepository.class.getMethod(
                "findAllByOrder_IdOrderByAttemptNoAscIdAsc", Long.class).getReturnType());
        assertLockedQuery(DeliveryAssignmentRepository.class.getMethod("findByIdForUpdate", Long.class),
                "select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId");
        assertLockedQuery(DeliveryAssignmentRepository.class.getMethod(
                        "findActiveByOrderIdAndPartnerUserIdForUpdate", Long.class, Long.class),
                "select assignment from DeliveryAssignment assignment where assignment.order.id = :orderId "
                        + "and assignment.partner.user.id = :userId "
                        + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')");
    }

    @Test
    void activeAssignmentCheckIsScopedToPartnerUserAndExcludesTerminalStatuses() throws Exception {
        Method method = DeliveryAssignmentRepository.class.getMethod(
                "existsActiveAssignmentForPartnerUserId", Long.class);

        assertEquals("select case when count(assignment) > 0 then true else false end "
                        + "from DeliveryAssignment assignment where assignment.partner.user.id = :userId "
                        + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')",
                method.getAnnotation(Query.class).value());
    }

    private static void assertLockedQuery(Method method, String expectedQuery) {
        assertEquals(LockModeType.PESSIMISTIC_WRITE, method.getAnnotation(Lock.class).value());
        assertEquals(expectedQuery, method.getAnnotation(Query.class).value());
    }
}
