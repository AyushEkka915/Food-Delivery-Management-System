package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.ExpiredManagerOfferTarget;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bounded scheduler coordinator; each row is committed or rolled back independently. */
@Component
public class DeliveryOfferTimeoutProcessor {
    private static final Logger LOGGER = LoggerFactory.getLogger(DeliveryOfferTimeoutProcessor.class);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final DeliveryAssignmentRepository assignmentRepository;
    private final DeliveryOfferTimeoutWorker worker;
    private final DeliveryAssignmentProperties properties;
    private final Clock clock;
    private Long sweepUpperBound;
    private long lastScannedAssignmentId;

    public DeliveryOfferTimeoutProcessor(DeliveryAssignmentRepository assignmentRepository,
            DeliveryOfferTimeoutWorker worker, DeliveryAssignmentProperties properties, Clock clock) {
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.worker = Objects.requireNonNull(worker);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Scheduled(fixedDelayString = "${delivery.assignment.timeout-processor-interval-millis:5000}")
    public void processExpiredOffers() {
        ProcessingResult result = processBatch();
        if (result.candidates() > 0 || result.failed() > 0) {
            LOGGER.info("Private-offer timeout batch: candidates={}, timedOut={}, skipped={}, failed={}",
                    result.candidates(), result.timedOut(), result.skipped(), result.failed());
        }
    }

    synchronized ProcessingResult processBatch() {
        if (sweepUpperBound == null) {
            sweepUpperBound = assignmentRepository.findMaximumAssignmentId();
            if (sweepUpperBound == null) {
                sweepUpperBound = 0L;
            }
            lastScannedAssignmentId = 0L;
        }
        if (sweepUpperBound <= lastScannedAssignmentId) {
            resetSweep();
            return new ProcessingResult(0, 0, 0, 0);
        }

        LocalDateTime selectionTime = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        List<ExpiredManagerOfferTarget> targets = assignmentRepository.findExpiredManagerOfferTargets(
                DeliveryAssignmentSource.MANAGER, selectionTime,
                lastScannedAssignmentId, sweepUpperBound,
                PageRequest.of(0, properties.getTimeoutProcessorBatchSize()));
        if (targets.isEmpty()) {
            resetSweep();
            return new ProcessingResult(0, 0, 0, 0);
        }

        // Advance before processing so a failing candidate cannot monopolize the next bounded batch.
        lastScannedAssignmentId = targets.get(targets.size() - 1).getAssignmentId();
        int timedOut = 0;
        int skipped = 0;
        int failed = 0;
        for (ExpiredManagerOfferTarget target : targets) {
            try {
                if (worker.timeOutIfStillEligible(target)) {
                    timedOut++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException exception) {
                failed++;
                LOGGER.error("Private-offer timeout failed for assignment {} ({})",
                        target.getAssignmentId(), exception.getClass().getSimpleName());
            }
        }
        return new ProcessingResult(targets.size(), timedOut, skipped, failed);
    }

    private void resetSweep() {
        sweepUpperBound = null;
        lastScannedAssignmentId = 0L;
    }

    record ProcessingResult(int candidates, int timedOut, int skipped, int failed) { }
}
