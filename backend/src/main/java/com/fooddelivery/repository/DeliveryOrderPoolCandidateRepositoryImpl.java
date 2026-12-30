package com.fooddelivery.repository;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.service.delivery.GeographicBoundingBox;
import com.fooddelivery.service.delivery.GeographicBoundingBox.LongitudeRange;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** EntityManager fragment required to enforce a result limit without offset pagination. */
public class DeliveryOrderPoolCandidateRepositoryImpl implements DeliveryOrderPoolCandidateRepository {
    private static final String SELECT_FROM_WHERE = "select new com.fooddelivery.repository.OpenPoolCandidate("
            + "pool.id, pool.order.id, pool.releasedAt, pool.expiresAt, pool.radiusKm, "
            + "pool.restaurantLatitude, pool.restaurantLongitude) "
            + "from DeliveryOrderPool pool where pool.status = "
            + "com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN "
            + "and pool.expiresAt > :now and pool.order.status = 'ASSIGNED' "
            + "and pool.id <= :upperBoundPoolId "
            + "and pool.restaurantLatitude between :minimumLatitude and :maximumLatitude "
            + "and ((pool.restaurantLongitude between :minimumLongitude1 and :maximumLongitude1) "
            + "or (pool.restaurantLongitude between :minimumLongitude2 and :maximumLongitude2)) "
            + "and not exists (select active.id from DeliveryAssignment active "
            + "where active.order.id = pool.order.id "
            + "and active.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')) ";
    private static final String FIRST_PAGE_QUERY = SELECT_FROM_WHERE
            + "order by pool.releasedAt asc, pool.id asc";
    private static final String AFTER_CURSOR_QUERY = SELECT_FROM_WHERE
            + "and (pool.releasedAt > :afterReleasedAt "
            + "or (pool.releasedAt = :afterReleasedAt and pool.id > :afterPoolId)) "
            + "order by pool.releasedAt asc, pool.id asc";

    private final EntityManager entityManager;
    private final DeliveryAssignmentProperties properties;

    public DeliveryOrderPoolCandidateRepositoryImpl(
            EntityManager entityManager, DeliveryAssignmentProperties properties) {
        this.entityManager = Objects.requireNonNull(entityManager);
        this.properties = Objects.requireNonNull(properties);
    }

    @Override
    public List<OpenPoolCandidate> findNearbyOpenCandidates(
            GeographicBoundingBox boundingBox,
            LocalDateTime now,
            OpenPoolCandidateCursor cursor,
            Integer pageSize) {
        Objects.requireNonNull(boundingBox, "boundingBox is required");
        Objects.requireNonNull(now, "now is required");
        Objects.requireNonNull(cursor, "cursor is required");

        int effectivePageSize = pageSize == null ? properties.getPoolDefaultPageSize() : pageSize;
        if (effectivePageSize < 1 || effectivePageSize > properties.getPoolMaxPageSize()) {
            throw new IllegalArgumentException("pageSize must be between 1 and the configured maximum");
        }

        List<LongitudeRange> ranges = boundingBox.longitudeRanges();
        LongitudeRange first = ranges.getFirst();
        LongitudeRange second = ranges.size() == 1 ? first : ranges.get(1);
        String queryText = cursor.afterPoolId() == null ? FIRST_PAGE_QUERY : AFTER_CURSOR_QUERY;
        TypedQuery<OpenPoolCandidate> query = entityManager.createQuery(queryText, OpenPoolCandidate.class)
                .setParameter("now", now)
                .setParameter("upperBoundPoolId", cursor.upperBoundPoolId())
                .setParameter("minimumLatitude", boundingBox.minimumLatitude())
                .setParameter("maximumLatitude", boundingBox.maximumLatitude())
                .setParameter("minimumLongitude1", first.minimum())
                .setParameter("maximumLongitude1", first.maximum())
                .setParameter("minimumLongitude2", second.minimum())
                .setParameter("maximumLongitude2", second.maximum())
                .setMaxResults(effectivePageSize);

        if (cursor.afterPoolId() != null) {
            query.setParameter("afterReleasedAt", cursor.afterReleasedAt())
                    .setParameter("afterPoolId", cursor.afterPoolId());
        }
        return query.getResultList();
    }
}
