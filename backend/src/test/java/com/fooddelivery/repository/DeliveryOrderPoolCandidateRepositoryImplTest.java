package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.service.delivery.GeographicBoundingBox;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DeliveryOrderPoolCandidateRepositoryImplTest {
    private final EntityManager entityManager = mock(EntityManager.class);
    private final TypedQuery<OpenPoolCandidate> query = mock(TypedQuery.class);
    private final DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
    private DeliveryOrderPoolCandidateRepositoryImpl repository;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repository = new DeliveryOrderPoolCandidateRepositoryImpl(entityManager, properties);
        when(entityManager.createQuery(anyString(), eq(OpenPoolCandidate.class))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.setMaxResults(anyInt())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());
    }

    @Test
    void firstPageQueryUsesOrderablePoolFiltersPrivacySafeProjectionAndBound() {
        GeographicBoundingBox box = GeographicBoundingBox.aroundPartner(0.0, 0.0);
        OpenPoolCandidateCursor cursor = OpenPoolCandidateCursor.firstPage(500L);

        repository.findNearbyOpenCandidates(box, LocalDateTime.of(2026, 11, 2, 10, 0), cursor, null);

        ArgumentCaptor<String> queryText = ArgumentCaptor.forClass(String.class);
        verify(entityManager).createQuery(queryText.capture(), eq(OpenPoolCandidate.class));
        String jpql = queryText.getValue();
        org.junit.jupiter.api.Assertions.assertAll(
                () -> org.junit.jupiter.api.Assertions.assertTrue(jpql.contains("pool.status = ")),
                () -> org.junit.jupiter.api.Assertions.assertTrue(jpql.contains("pool.expiresAt > :now")),
                () -> org.junit.jupiter.api.Assertions.assertTrue(jpql.contains("pool.order.status = 'ASSIGNED'")),
                () -> org.junit.jupiter.api.Assertions.assertTrue(jpql.contains("pool.id <= :upperBoundPoolId")),
                () -> org.junit.jupiter.api.Assertions.assertTrue(jpql.contains("not exists")),
                () -> org.junit.jupiter.api.Assertions.assertTrue(jpql.contains("order by pool.releasedAt asc, pool.id asc")),
                () -> org.junit.jupiter.api.Assertions.assertFalse(jpql.contains("customer")));
        verify(query).setMaxResults(20);
    }

    @Test
    void continuationQueryUsesCompositeKeysetAndConfiguredPageLimit() {
        LocalDateTime releasedAt = LocalDateTime.parse("2026-11-02T10:00:00.123456");
        OpenPoolCandidateCursor cursor = new OpenPoolCandidateCursor(releasedAt, 20L, 500L);

        repository.findNearbyOpenCandidates(GeographicBoundingBox.aroundPartner(0.0, 179.9),
                releasedAt, cursor, 50);

        ArgumentCaptor<String> queryText = ArgumentCaptor.forClass(String.class);
        verify(entityManager).createQuery(queryText.capture(), eq(OpenPoolCandidate.class));
        org.junit.jupiter.api.Assertions.assertTrue(queryText.getValue()
                .contains("pool.releasedAt > :afterReleasedAt"));
        org.junit.jupiter.api.Assertions.assertTrue(queryText.getValue()
                .contains("or (pool.releasedAt = :afterReleasedAt and pool.id > :afterPoolId)"));
        verify(query).setParameter("afterReleasedAt", releasedAt);
        verify(query).setParameter("afterPoolId", 20L);
        verify(query).setMaxResults(50);
    }

    @Test
    void rejectsLimitOutsideConfiguredRangeInsteadOfClamping() {
        assertThrows(IllegalArgumentException.class, () -> repository.findNearbyOpenCandidates(
                GeographicBoundingBox.aroundPartner(0.0, 0.0), LocalDateTime.now(),
                OpenPoolCandidateCursor.firstPage(50L), 51));
        assertThrows(IllegalArgumentException.class, () -> repository.findNearbyOpenCandidates(
                GeographicBoundingBox.aroundPartner(0.0, 0.0), LocalDateTime.now(),
                OpenPoolCandidateCursor.firstPage(50L), 0));
    }
}
