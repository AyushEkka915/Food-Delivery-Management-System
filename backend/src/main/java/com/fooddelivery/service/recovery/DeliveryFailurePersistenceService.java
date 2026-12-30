package com.fooddelivery.service.recovery;

import com.fooddelivery.dto.delivery.DeliveryContactAttemptRequest;
import com.fooddelivery.entity.*;
import com.fooddelivery.repository.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Persists the structured failure graph in the caller's existing lifecycle transaction. */
@Service
public class DeliveryFailurePersistenceService {
    public record RecordedFailure(DeliveryFailure failure, RecoveryCase recoveryCase) { }
    private final DeliveryFailureRepository failureRepository;
    private final DeliveryContactAttemptRepository contactRepository;
    private final RecoveryCaseRepository caseRepository;
    private final RecoveryCaseEventService eventService;
    private final InAppNotificationService notificationService;
    private final Clock clock;

    public DeliveryFailurePersistenceService(DeliveryFailureRepository failureRepository,
            DeliveryContactAttemptRepository contactRepository, RecoveryCaseRepository caseRepository,
            RecoveryCaseEventService eventService, InAppNotificationService notificationService, Clock clock) {
        this.failureRepository=Objects.requireNonNull(failureRepository); this.contactRepository=Objects.requireNonNull(contactRepository);
        this.caseRepository=Objects.requireNonNull(caseRepository); this.eventService=Objects.requireNonNull(eventService);
        this.notificationService=Objects.requireNonNull(notificationService); this.clock=Objects.requireNonNull(clock);
    }

    @Transactional
    public RecordedFailure record(Order order, DeliveryAssignment assignment, User actor, String actorRole,
            String reason, DeliveryFailureClassification classification, String note,
            List<DeliveryContactAttemptRequest> contacts, LocalDateTime occurredAt) {
        Objects.requireNonNull(order); Objects.requireNonNull(assignment); Objects.requireNonNull(actor);
        Objects.requireNonNull(occurredAt);
        if (failureRepository.existsByOrder_Id(order.getId())) {
            throw new IllegalStateException("A structured failure is already recorded for this order");
        }
        DeliveryFailure failure = failureRepository.saveAndFlush(DeliveryFailure.create(order, assignment,
                reason, classification, note, actor, actorRole, occurredAt));
        LocalDateTime deadline = occurredAt.plusMinutes(15);
        RecoveryCase recoveryCase = caseRepository.saveAndFlush(RecoveryCase.create(order, failure, deadline, occurredAt));
        if (contacts != null) {
            for (DeliveryContactAttemptRequest contact : contacts) {
                if (contact == null || contact.method() == null || contact.outcome() == null) {
                    throw new IllegalArgumentException("Contact method and outcome are required");
                }
                // V6 has no client occurrence-time column. This records the server receipt/failure time,
                // never a client-asserted timestamp.
                LocalDateTime attemptedAt = RecoveryTimestamp.utc(clock.instant());
                contactRepository.save(DeliveryContactAttempt.create(failure, actor, actorRole, attemptedAt,
                        contact.method(), contact.outcome(), contact.note()));
            }
        }
        RecoveryCaseEvent event = eventService.record(recoveryCase,
                "DELIVERY_FAILURE_RECORDED", actor, actorRole, reason,
                Map.of("failureId", failure.getId(), "assignmentId", assignment.getId(), "orderId", order.getId(),
                        "classification", classification.name(), "requestDeadlineAt", deadline.toString()), occurredAt,
                "DELIVERY_FAILURE", failure.getId().toString());
        notificationService.createRecoveryUpdate(order.getCustomer(), event,
                "DELIVERY_FAILURE", "Delivery issue reported",
                "Delivery could not be completed: " + reason + ". You may submit a recovery request before " + deadline + " UTC.",
                Map.of("recoveryCaseId", recoveryCase.getId(), "requestDeadlineAt", deadline.toString()), occurredAt);
        return new RecordedFailure(failure, recoveryCase);
    }
}
