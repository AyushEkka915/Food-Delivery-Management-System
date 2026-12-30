package com.fooddelivery.repository;

import com.fooddelivery.entity.DeliveryFailure;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeliveryFailureRepository extends JpaRepository<DeliveryFailure, Long> {
    boolean existsByOrder_Id(Long orderId);
    Optional<DeliveryFailure> findByOrder_Id(Long orderId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select failure from DeliveryFailure failure where failure.id = :id")
    Optional<DeliveryFailure> findByIdForUpdate(@Param("id") Long id);
}
