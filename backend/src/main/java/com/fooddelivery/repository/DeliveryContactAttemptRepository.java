package com.fooddelivery.repository;

import com.fooddelivery.entity.DeliveryContactAttempt;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryContactAttemptRepository extends JpaRepository<DeliveryContactAttempt, Long> {
    List<DeliveryContactAttempt> findAllByDeliveryFailure_IdOrderByAttemptedAtAscIdAsc(Long failureId);
}
