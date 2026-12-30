package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository.ExpiredOpenPoolTarget;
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

/** Bounded keyset coordinator; each pool generation is handled by a separate worker transaction. */
@Component
public class DeliveryPoolExpirationProcessor {
    private static final Logger LOGGER = LoggerFactory.getLogger(DeliveryPoolExpirationProcessor.class);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final DeliveryOrderPoolRepository poolRepository;
    private final DeliveryPoolExpirationWorker worker;
    private final DeliveryAssignmentProperties properties;
    private final Clock clock;
    private Long sweepUpperBound;
    private long lastScannedPoolId;

    public DeliveryPoolExpirationProcessor(DeliveryOrderPoolRepository poolRepository,
            DeliveryPoolExpirationWorker worker, DeliveryAssignmentProperties properties, Clock clock) {
        this.poolRepository = Objects.requireNonNull(poolRepository);
        this.worker = Objects.requireNonNull(worker);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Scheduled(fixedDelayString = "${delivery.assignment.pool-expiration-processor-interval-millis:5000}")
    public void processExpiredPoolEntries() {
        ProcessingResult result = processBatch();
        if (result.candidates() > 0 || result.failed() > 0) {
            LOGGER.info("Open-pool expiration batch: candidates={}, expired={}, skipped={}, failed={}",
                    result.candidates(), result.expired(), result.skipped(), result.failed());
        }
    }

    synchronized ProcessingResult processBatch() {
        if (sweepUpperBound == null) {
            sweepUpperBound = poolRepository.findMaximumPoolId();
            if (sweepUpperBound == null) {
                sweepUpperBound = 0L;
            }
            lastScannedPoolId = 0L;
        }
        if (sweepUpperBound <= lastScannedPoolId) {
            resetSweep();
            return new ProcessingResult(0, 0, 0, 0);
        }

        LocalDateTime selectionTime = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        List<ExpiredOpenPoolTarget> targets = poolRepository.findExpiredOpenPoolTargets(
                selectionTime, lastScannedPoolId, sweepUpperBound,
                PageRequest.of(0, properties.getPoolExpirationProcessorBatchSize()));
        if (targets.isEmpty()) {
            resetSweep();
            return new ProcessingResult(0, 0, 0, 0);
        }

        // Advance before processing: failures do not monopolize batches and retry on a later sweep.
        lastScannedPoolId = targets.get(targets.size() - 1).getPoolId();
        int expired = 0;
        int skipped = 0;
        int failed = 0;
        for (ExpiredOpenPoolTarget target : targets) {
            try {
                if (worker.expireIfStillEligible(target) == DeliveryPoolExpirationWorker.ExpirationResult.EXPIRED) {
                    expired++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException exception) {
                failed++;
                LOGGER.error("Open-pool expiration failed for pool entry {} ({})",
                        target.getPoolId(), exception.getClass().getSimpleName());
            }
        }
        return new ProcessingResult(targets.size(), expired, skipped, failed);
    }

    private void resetSweep() {
        sweepUpperBound = null;
        lastScannedPoolId = 0L;
    }

    record ProcessingResult(int candidates, int expired, int skipped, int failed) { }
}
