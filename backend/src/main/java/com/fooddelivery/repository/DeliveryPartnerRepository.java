package com.fooddelivery.repository;

import com.fooddelivery.entity.DeliveryPartner;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeliveryPartnerRepository extends JpaRepository<DeliveryPartner, Long> {
    Optional<DeliveryPartner> findByUser_Id(Long userId);
    Page<DeliveryPartner> findByStatus(String status, Pageable pageable);

    @Query("select partner.id from DeliveryPartner partner where partner.user.id = :userId")
    Optional<Long> findPartnerIdByUserId(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select partner from DeliveryPartner partner where partner.id = :partnerId")
    Optional<DeliveryPartner> findByIdForUpdate(@Param("partnerId") Long partnerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select partner from DeliveryPartner partner where partner.user.id = :userId")
    Optional<DeliveryPartner> findByUserIdForUpdate(@Param("userId") Long userId);
}
