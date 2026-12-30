package com.fooddelivery.repository;

import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeliveryOrderPoolRepository extends JpaRepository<DeliveryOrderPool, Long>,
        DeliveryOrderPoolCandidateRepository {
    interface ExpiredOpenPoolTarget {
        Long getPoolId();
        Long getOrderId();
    }

    @Query("select max(pool.id) from DeliveryOrderPool pool")
    Long findMaximumPoolId();

    @Query("select pool.order.id from DeliveryOrderPool pool where pool.id = :poolId")
    Optional<Long> findOrderIdById(@Param("poolId") Long poolId);

    @Query("select pool.id as poolId, pool.order.id as orderId from DeliveryOrderPool pool "
            + "where pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN "
            + "and pool.expiresAt <= :cutoff and pool.id > :afterId and pool.id <= :upperBound "
            + "order by pool.id asc")
    List<ExpiredOpenPoolTarget> findExpiredOpenPoolTargets(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("afterId") Long afterId,
            @Param("upperBound") Long upperBound,
            Pageable pageable);

    @Query("select max(pool.releaseNo) from DeliveryOrderPool pool where pool.order.id = :orderId")
    Integer findMaximumReleaseNoByOrderId(@Param("orderId") Long orderId);

    List<DeliveryOrderPool> findAllByOrder_IdAndStatusOrderByReleaseNoAscIdAsc(
            Long orderId, DeliveryOrderPoolStatus status);

    @Query("select pool from DeliveryOrderPool pool where pool.order.id = :orderId "
            + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN")
    Optional<DeliveryOrderPool> findOpenByOrderId(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pool from DeliveryOrderPool pool where pool.id = :poolId")
    Optional<DeliveryOrderPool> findByIdForUpdate(@Param("poolId") Long poolId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pool from DeliveryOrderPool pool where pool.id = :poolId "
            + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN")
    Optional<DeliveryOrderPool> findOpenByIdForUpdate(@Param("poolId") Long poolId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pool from DeliveryOrderPool pool where pool.order.id = :orderId "
            + "and pool.status = com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN")
    Optional<DeliveryOrderPool> findOpenByOrderIdForUpdate(@Param("orderId") Long orderId);

    Page<DeliveryOrderPool> findAllByStatusAndExpiresAtAfterOrderByReleasedAtAscIdAsc(
            DeliveryOrderPoolStatus status, LocalDateTime now, Pageable pageable);

    @Query("select pool from DeliveryOrderPool pool where pool.status = "
            + "com.fooddelivery.entity.DeliveryOrderPoolStatus.OPEN and pool.expiresAt <= :cutoff "
            + "order by pool.expiresAt asc, pool.id asc")
    List<DeliveryOrderPool> findExpiredOpenBeforeOrderByExpiresAtAscIdAsc(
            @Param("cutoff") LocalDateTime cutoff, Pageable pageable);
}
