package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryPartner;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

class DeliveryDispatchRepositoryContractTest {
    @Test
    void assignmentHistoryAndActiveLocksHaveExpectedOrderingAndScope() throws Exception {
        DeliveryAssignmentRepository.class.getMethod("findAllByOrder_IdOrderByAttemptNoAscIdAsc", Long.class);
        Method byOrder = DeliveryAssignmentRepository.class.getMethod("findActiveByOrderIdForUpdate", Long.class);
        assertLockQuery(byOrder, "select assignment from DeliveryAssignment assignment where assignment.order.id = :orderId "
                + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')");

        Method byPartner = DeliveryAssignmentRepository.class.getMethod("findActiveByPartnerIdForUpdate", Long.class);
        assertLockQuery(byPartner, "select assignment from DeliveryAssignment assignment where assignment.partner.id = :partnerId "
                + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') order by assignment.id asc");

        Method scopedActive = DeliveryAssignmentRepository.class.getMethod(
                "findActiveByOrderIdAndPartnerUserIdForUpdate", Long.class, Long.class);
        assertLockQuery(scopedActive, "select assignment from DeliveryAssignment assignment where assignment.order.id = :orderId "
                + "and assignment.partner.user.id = :userId "
                + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')");
        assertLockQuery(DeliveryAssignmentRepository.class.getMethod("findByIdForUpdate", Long.class),
                "select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId");
        assertEquals(List.class, DeliveryAssignmentRepository.class
                .getMethod("findAllByOrder_IdOrderByAttemptNoAscIdAsc", Long.class).getReturnType());
        assertMissingAssignmentMethod("findByOrder_Id", Long.class);
        assertMissingAssignmentMethod("findByOrderIdForUpdate", Long.class);
        assertMissingAssignmentMethod("findByOrderIdAndPartnerUserIdForUpdate", Long.class, Long.class);
    }

    @Test
    void poolRepositoryProvidesScopedLocksAndDeterministicExpiredScan() throws Exception {
        assertEquals(List.class, DeliveryOrderPoolRepository.class.getMethod(
                "findAllByOrder_IdAndStatusOrderByReleaseNoAscIdAsc", Long.class,
                com.fooddelivery.entity.DeliveryOrderPoolStatus.class).getReturnType());
        Method open = DeliveryOrderPoolRepository.class.getMethod("findOpenByOrderId", Long.class);
        assertEquals("select pool from DeliveryOrderPool pool where pool.order.id = :orderId "
                        + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN",
                open.getAnnotation(Query.class).value());
        assertEquals(Optional.class, open.getReturnType());
        assertMissingPoolMethod("findByOrder_IdAndStatus", Long.class,
                com.fooddelivery.entity.DeliveryOrderPoolStatus.class);
        assertLockQuery(DeliveryOrderPoolRepository.class.getMethod("findOpenByIdForUpdate", Long.class),
                "select pool from DeliveryOrderPool pool where pool.id = :poolId "
                        + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN");
        assertLockQuery(DeliveryOrderPoolRepository.class.getMethod("findOpenByOrderIdForUpdate", Long.class),
                "select pool from DeliveryOrderPool pool where pool.order.id = :orderId "
                        + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN");
        Method expired = DeliveryOrderPoolRepository.class.getMethod(
                "findExpiredOpenBeforeOrderByExpiresAtAscIdAsc", java.time.LocalDateTime.class, Pageable.class);
        assertEquals("select pool from DeliveryOrderPool pool where pool.status = "
                        + "com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN and pool.expiresAt <= :cutoff "
                        + "order by pool.expiresAt asc, pool.id asc",
                expired.getAnnotation(Query.class).value());
        Method openPage = DeliveryOrderPoolRepository.class.getMethod(
                "findAllByStatusAndExpiresAtAfterOrderByReleasedAtAscIdAsc",
                com.fooddelivery.entity.DeliveryOrderPoolStatus.class, java.time.LocalDateTime.class, Pageable.class);
        assertTrue(Page.class.isAssignableFrom(openPage.getReturnType()));
    }

    @Test
    void assignmentEntityNoLongerDeclaresUniqueOrderAndGeneratedKeysAreUnmapped() throws Exception {
        assertEquals(0, DeliveryAssignment.class.getAnnotation(Table.class).uniqueConstraints().length);
        Field order = DeliveryAssignment.class.getDeclaredField("order");
        assertTrue(!order.getAnnotation(JoinColumn.class).unique());
        assertNoField(DeliveryAssignment.class, "activeOrderId");
        assertNoField(DeliveryAssignment.class, "activePartnerId");
        assertNoField(DeliveryOrderPool.class, "openOrderId");
    }

    @Test
    void claimedAssignmentUsesOnlyNullableJoinColumnAndPartnerLookupLocksUserScopedRow() throws Exception {
        Field claimed = DeliveryOrderPool.class.getDeclaredField("claimedAssignment");
        JoinColumn claimJoin = claimed.getAnnotation(JoinColumn.class);
        assertEquals("claimed_assignment_id", claimJoin.name());
        assertEquals("id", claimJoin.referencedColumnName());
        assertEquals(null, claimed.getAnnotation(jakarta.persistence.JoinColumns.class));
        assertEquals(jakarta.persistence.FetchType.LAZY, claimed.getAnnotation(jakarta.persistence.ManyToOne.class).fetch());
        assertTrue(claimJoin.nullable());
        assertEquals("order_id", DeliveryOrderPool.class.getDeclaredField("order")
                .getAnnotation(JoinColumn.class).name());

        Method lockPartner = DeliveryPartnerRepository.class.getMethod("findByUserIdForUpdate", Long.class);
        assertLockQuery(lockPartner,
                "select partner from DeliveryPartner partner where partner.user.id = :userId");
        assertEquals(Optional.class, lockPartner.getReturnType());
        assertEquals("userId", lockPartner.getParameters()[0].getAnnotation(Param.class).value());
        assertTrue(DeliveryPartner.class.isAnnotationPresent(jakarta.persistence.Entity.class));
    }

    @Test
    void poolReleaseCandidateQueryIsBoundedOrderedAndChecksLatestManagerAttemptAndOpenPool() throws Exception {
        Method candidates = DeliveryAssignmentRepository.class.getMethod("findPoolReleaseCandidates",
                com.fooddelivery.entity.DeliveryAssignmentSource.class,
                com.fooddelivery.entity.DeliveryOrderPoolStatus.class, Long.class, Long.class, Pageable.class);
        String query = candidates.getAnnotation(Query.class).value();
        assertTrue(query.contains("candidate.assignmentSource = :source"));
        assertTrue(query.contains("candidate.status in ('DECLINED', 'TIMED_OUT')"));
        assertTrue(query.contains("candidate.order.status = 'ASSIGNED'"));
        assertTrue(query.contains("candidate.id > :afterId and candidate.id <= :upperBound"));
        assertTrue(query.contains("newer.attemptNo > candidate.attemptNo"));
        assertTrue(query.contains("active.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')"));
        assertTrue(query.contains("pool.status = :openStatus"));
        assertTrue(query.endsWith("order by candidate.id asc"));
        assertEquals(List.class, candidates.getReturnType());
        assertLockQuery(DeliveryAssignmentRepository.class.getMethod(
                "findByIdAndOrderIdAndPartnerIdForUpdate", Long.class, Long.class, Long.class),
                "select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId "
                        + "and assignment.order.id = :orderId and assignment.partner.id = :partnerId");
        assertLockQuery(DeliveryOrderPoolRepository.class.getMethod("findOpenByOrderIdForUpdate", Long.class),
                "select pool from DeliveryOrderPool pool where pool.order.id = :orderId "
                        + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN");
    }

    private static void assertLockQuery(Method method, String query) {
        assertEquals(LockModeType.PESSIMISTIC_WRITE, method.getAnnotation(Lock.class).value());
        assertEquals(query, method.getAnnotation(Query.class).value());
    }

    private static void assertNoField(Class<?> type, String name) {
        try {
            type.getDeclaredField(name);
            throw new AssertionError("Generated helper field must not be mapped: " + name);
        } catch (NoSuchFieldException expected) {
            // Expected: generated helper columns are database-only.
        }
    }

    private static void assertMissingAssignmentMethod(String name, Class<?>... parameterTypes) {
        try {
            DeliveryAssignmentRepository.class.getMethod(name, parameterTypes);
            throw new AssertionError("Ambiguous assignment repository method must be removed: " + name);
        } catch (NoSuchMethodException expected) {
            // The replaced contract cannot return an arbitrary row from repeated history.
        }
    }

    private static void assertMissingPoolMethod(String name, Class<?>... parameterTypes) {
        try {
            DeliveryOrderPoolRepository.class.getMethod(name, parameterTypes);
            throw new AssertionError("Ambiguous pool repository method must be removed: " + name);
        } catch (NoSuchMethodException expected) {
            // Arbitrary status lookup has collection semantics in the replacement API.
        }
    }
}
