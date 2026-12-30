package com.fooddelivery.repository;

import com.fooddelivery.entity.RecoveryCaseEvent;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RecoveryCaseEventRepository extends JpaRepository<RecoveryCaseEvent, Long> {
    List<RecoveryCaseEvent> findAllByRecoveryCase_IdOrderByOccurredAtAscIdAsc(Long caseId);
}
