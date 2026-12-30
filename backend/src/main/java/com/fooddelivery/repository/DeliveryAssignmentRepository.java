package com.fooddelivery.repository;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeliveryAssignmentRepository extends JpaRepository<DeliveryAssignment, Long> {
    interface ExpiredManagerOfferTarget {
        Long getAssignmentId();
        Long getOrderId();
        Long getPartnerId();
    }

    interface ActiveAssignmentLockTarget {
        Long getAssignmentId();
        Long getPartnerId();
    }

    interface LatestManagerAttemptLockTarget {
        Long getAssignmentId();
        Long getPartnerId();
    }

    interface PoolReleaseCandidate {
        Long getAssignmentId();
        Long getOrderId();
    }

    @EntityGraph(attributePaths = {"partner.currentLocation"})
    Optional<DeliveryAssignment> findFirstByOrder_IdOrderByIdDesc(Long orderId);

    List<DeliveryAssignment> findAllByOrder_IdOrderByAttemptNoAscIdAsc(Long orderId);

    @Query("select max(assignment.id) from DeliveryAssignment assignment")
    Long findMaximumAssignmentId();

    @Query("select candidate.id as assignmentId, candidate.order.id as orderId "
            + "from DeliveryAssignment candidate where candidate.assignmentSource = :source "
            + "and candidate.status in ('DECLINED', 'TIMED_OUT') and candidate.order.status = 'ASSIGNED' "
            + "and candidate.id > :afterId and candidate.id <= :upperBound "
            + "and not exists (select newer.id from DeliveryAssignment newer "
            + "where newer.order.id = candidate.order.id and newer.assignmentSource = :source "
            + "and (newer.attemptNo > candidate.attemptNo or "
            + "(newer.attemptNo = candidate.attemptNo and newer.id > candidate.id))) "
            + "and not exists (select active.id from DeliveryAssignment active "
            + "where active.order.id = candidate.order.id "
            + "and active.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')) "
            + "and not exists (select pool.id from DeliveryOrderPool pool "
            + "where pool.order.id = candidate.order.id and pool.status = :openStatus) "
            + "order by candidate.id asc")
    List<PoolReleaseCandidate> findPoolReleaseCandidates(
            @Param("source") DeliveryAssignmentSource source,
            @Param("openStatus") DeliveryOrderPoolStatus openStatus,
            @Param("afterId") Long afterId,
            @Param("upperBound") Long upperBound,
            Pageable pageable);

    @Query("select latest.id as assignmentId, latest.partner.id as partnerId "
            + "from DeliveryAssignment latest where latest.order.id = :orderId "
            + "and latest.assignmentSource = :source "
            + "and not exists (select newer.id from DeliveryAssignment newer "
            + "where newer.order.id = latest.order.id and newer.assignmentSource = :source "
            + "and (newer.attemptNo > latest.attemptNo or "
            + "(newer.attemptNo = latest.attemptNo and newer.id > latest.id)))")
    Optional<LatestManagerAttemptLockTarget> findLatestManagerAttemptLockTargetByOrderId(
            @Param("orderId") Long orderId, @Param("source") DeliveryAssignmentSource source);

    @Query("select assignment.id as assignmentId, assignment.order.id as orderId, "
            + "assignment.partner.id as partnerId from DeliveryAssignment assignment "
            + "where assignment.assignmentSource = :source "
            + "and assignment.status = 'ASSIGNED' and assignment.responseDeadlineAt <= :now "
            + "and assignment.id > :afterId and assignment.id <= :upperBound "
            + "order by assignment.id asc")
    List<ExpiredManagerOfferTarget> findExpiredManagerOfferTargets(
            @Param("source") DeliveryAssignmentSource source,
            @Param("now") LocalDateTime now,
            @Param("afterId") Long afterId,
            @Param("upperBound") Long upperBound,
            Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId "
            + "and assignment.order.id = :orderId and assignment.partner.id = :partnerId")
    Optional<DeliveryAssignment> findByIdAndOrderIdAndPartnerIdForUpdate(
            @Param("assignmentId") Long assignmentId,
            @Param("orderId") Long orderId,
            @Param("partnerId") Long partnerId);

    @Query("select assignment.id as assignmentId, assignment.partner.id as partnerId "
            + "from DeliveryAssignment assignment "
            + "where assignment.order.id = :orderId "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')")
    Optional<ActiveAssignmentLockTarget> findActiveLockTargetByOrderId(@Param("orderId") Long orderId);

    @Query(value = "select new com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse("
            + "assignment.id, assignment.order.id, assignment.status, assignment.attemptNo, "
            + "assignment.assignedAt, assignment.responseDeadlineAt, assignment.acceptedAt, assignment.declinedAt) "
            + "from DeliveryAssignment assignment where assignment.partner.user.id = :userId "
            + "and assignment.status = 'ASSIGNED' and assignment.responseDeadlineAt > :now "
            + "order by assignment.assignedAt desc, assignment.id desc",
            countQuery = "select count(assignment) from DeliveryAssignment assignment "
                    + "where assignment.partner.user.id = :userId and assignment.status = 'ASSIGNED' "
                    + "and assignment.responseDeadlineAt > :now")
    Page<DeliveryPartnerOfferResponse> findPendingOffersByPartnerUserId(
            @Param("userId") Long userId, @Param("now") LocalDateTime now, Pageable pageable);

    @Query("select assignment.order.id from DeliveryAssignment assignment "
            + "where assignment.id = :assignmentId and assignment.partner.user.id = :userId")
    Optional<Long> findOrderIdByIdAndPartnerUserId(
            @Param("assignmentId") Long assignmentId, @Param("userId") Long userId);

    @Query("select new com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse(assignment.id, assignment.order.id, "
            + "assignment.status, assignment.attemptNo, assignment.assignedAt, assignment.responseDeadlineAt, "
            + "assignment.acceptedAt, assignment.declinedAt) from DeliveryAssignment assignment "
            + "where assignment.partner.user.id = :userId and assignment.partner.status = 'APPROVED' "
            + "and assignment.partner.user.status = com.fooddelivery.entity.enums.UserStatus.ACTIVE "
            + "and assignment.status in ('ACCEPTED', 'PICKED_UP') "
            + "order by assignment.id desc")
    List<DeliveryPartnerOfferResponse> findAcceptedAssignmentsForPartnerUserId(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId "
            + "and assignment.partner.user.id = :userId")
    Optional<DeliveryAssignment> findByIdAndPartnerUserIdForUpdate(
            @Param("assignmentId") Long assignmentId, @Param("userId") Long userId);

    @EntityGraph(attributePaths = {"order", "order.restaurant", "order.restaurant.location", "partner", "partner.user"})
    @Query("select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId "
            + "and assignment.partner.user.id = :userId")
    Optional<DeliveryAssignment> findForSimulationByIdAndPartnerUserId(
            @Param("assignmentId") Long assignmentId, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId "
            + "and assignment.order.id = :orderId and assignment.partner.id = :partnerId "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')")
    Optional<DeliveryAssignment> findActiveByIdAndOrderIdAndPartnerIdForUpdate(
            @Param("assignmentId") Long assignmentId,
            @Param("orderId") Long orderId,
            @Param("partnerId") Long partnerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.id = :assignmentId")
    Optional<DeliveryAssignment> findByIdForUpdate(@Param("assignmentId") Long assignmentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.order.id = :orderId "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')")
    Optional<DeliveryAssignment> findActiveByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.partner.id = :partnerId "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') order by assignment.id asc")
    List<DeliveryAssignment> findActiveByPartnerIdForUpdate(@Param("partnerId") Long partnerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.partner.id in :partnerIds "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') order by assignment.id asc")
    List<DeliveryAssignment> findActiveByPartnerIdsForUpdate(@Param("partnerIds") Collection<Long> partnerIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select assignment from DeliveryAssignment assignment where assignment.order.id = :orderId "
            + "and assignment.partner.user.id = :userId "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')")
    Optional<DeliveryAssignment> findActiveByOrderIdAndPartnerUserIdForUpdate(
            @Param("orderId") Long orderId, @Param("userId") Long userId);

    @Query("select case when count(assignment) > 0 then true else false end "
            + "from DeliveryAssignment assignment where assignment.partner.user.id = :userId "
            + "and assignment.status in ('ASSIGNED', 'ACCEPTED', 'PICKED_UP')")
    boolean existsActiveAssignmentForPartnerUserId(@Param("userId") Long userId);
}
