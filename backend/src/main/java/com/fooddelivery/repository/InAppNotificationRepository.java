package com.fooddelivery.repository;

import com.fooddelivery.entity.InAppNotification;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InAppNotificationRepository extends JpaRepository<InAppNotification, Long> {
    List<InAppNotification> findTop100ByRecipient_IdOrderByCreatedAtDescIdDesc(Long userId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select notification from InAppNotification notification where notification.id = :id and notification.recipient.id = :userId")
    Optional<InAppNotification> findByIdAndRecipientIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);
}
