package com.fooddelivery.repository;

import com.fooddelivery.entity.RecoveryCase;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RecoveryCaseRepository extends JpaRepository<RecoveryCase, Long> {
    Optional<RecoveryCase> findByOriginalOrder_IdAndOriginalOrder_Customer_Id(Long orderId, Long customerId);
    Optional<RecoveryCase> findByIdAndOriginalOrder_Customer_Id(Long id, Long customerId);
    Optional<RecoveryCase> findByOriginalOrder_Id(Long orderId);
    Page<RecoveryCase> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
    Page<RecoveryCase> findAllByStatusOrderByCreatedAtDescIdDesc(String status, Pageable pageable);
    @Query("select recoveryCase.originalOrder.id from RecoveryCase recoveryCase where recoveryCase.id = :id")
    Optional<Long> findOriginalOrderIdById(@Param("id") Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select recoveryCase from RecoveryCase recoveryCase where recoveryCase.id = :id")
    Optional<RecoveryCase> findByIdForUpdate(@Param("id") Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select recoveryCase from RecoveryCase recoveryCase where recoveryCase.id = :id and recoveryCase.originalOrder.id = :orderId")
    Optional<RecoveryCase> findByIdAndOrderIdForUpdate(@Param("id") Long id, @Param("orderId") Long orderId);
}
