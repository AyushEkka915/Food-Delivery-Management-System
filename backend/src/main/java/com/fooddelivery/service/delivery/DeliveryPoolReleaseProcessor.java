package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.PoolReleaseCandidate;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bounded fair coordinator; each candidate is handled in an independent worker transaction. */
@Component
public class DeliveryPoolReleaseProcessor {
    private static final Logger LOGGER = LoggerFactory.getLogger(DeliveryPoolReleaseProcessor.class);
    private static final int MAX_REMEMBERED_COORDINATE_ISSUES = 2048;

    private final DeliveryAssignmentRepository assignmentRepository;
    private final DeliveryPoolReleaseWorker worker;
    private final DeliveryAssignmentProperties properties;
    private Long sweepUpperBound;
    private long lastScannedAssignmentId;
    private final LinkedHashMap<Long, DeliveryPoolReleaseWorker.SkipReason> loggedCoordinateIssues =
            new LinkedHashMap<>();

    public DeliveryPoolReleaseProcessor(DeliveryAssignmentRepository assignmentRepository,
            DeliveryPoolReleaseWorker worker, DeliveryAssignmentProperties properties) {
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.worker = Objects.requireNonNull(worker);
        this.properties = Objects.requireNonNull(properties);
    }

    @Scheduled(fixedDelayString = "${delivery.assignment.pool-release-processor-interval-millis:5000}")
    public void processEligibleReleases() {
        ProcessingResult result = processBatch();
        if (result.candidates() > 0 || result.failed() > 0 || result.skipped() > 0) {
            LOGGER.info("Delivery pool release batch: candidates={}, released={}, skipped={}, failed={}",
                    result.candidates(), result.released(), result.skipped(), result.failed());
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

        List<PoolReleaseCandidate> candidates = assignmentRepository.findPoolReleaseCandidates(
                DeliveryAssignmentSource.MANAGER, DeliveryOrderPoolStatus.OPEN,
                lastScannedAssignmentId, sweepUpperBound,
                PageRequest.of(0, properties.getPoolReleaseProcessorBatchSize()));
        if (candidates.isEmpty()) {
            resetSweep();
            return new ProcessingResult(0, 0, 0, 0);
        }

        // Advance before processing: a failed row retries next sweep and cannot starve later IDs.
        lastScannedAssignmentId = candidates.get(candidates.size() - 1).getAssignmentId();
        int released = 0;
        int skipped = 0;
        int failed = 0;
        for (PoolReleaseCandidate candidate : candidates) {
            try {
                DeliveryPoolReleaseWorker.ReleaseResult outcome = worker.releaseIfStillEligible(candidate);
                if (outcome.released()) {
                    released++;
                    loggedCoordinateIssues.remove(candidate.getAssignmentId());
                    LOGGER.info("Released order {} to delivery pool as release {}",
                            candidate.getOrderId(), outcome.releaseNo());
                } else {
                    skipped++;
                    if (isCoordinateIssue(outcome.skipReason())) {
                        if (shouldLogCoordinateIssue(candidate.getAssignmentId(), outcome.skipReason())) {
                            LOGGER.warn("Delivery pool release skipped for assignment {}, order {}: {}",
                                    candidate.getAssignmentId(), candidate.getOrderId(), outcome.skipReason());
                        }
                    } else {
                        loggedCoordinateIssues.remove(candidate.getAssignmentId());
                        LOGGER.info("Skipped delivery pool release for assignment {}: {}",
                                candidate.getAssignmentId(), outcome.skipReason());
                    }
                }
            } catch (RuntimeException exception) {
                failed++;
                LOGGER.error("Delivery pool release failed for assignment {} ({})",
                        candidate.getAssignmentId(), exception.getClass().getSimpleName());
            }
        }
        return new ProcessingResult(candidates.size(), released, skipped, failed);
    }

    private boolean shouldLogCoordinateIssue(Long assignmentId, DeliveryPoolReleaseWorker.SkipReason reason) {
        DeliveryPoolReleaseWorker.SkipReason previous = loggedCoordinateIssues.put(assignmentId, reason);
        if (previous == reason) {
            return false;
        }
        if (loggedCoordinateIssues.size() > MAX_REMEMBERED_COORDINATE_ISSUES) {
            Iterator<Map.Entry<Long, DeliveryPoolReleaseWorker.SkipReason>> entries =
                    loggedCoordinateIssues.entrySet().iterator();
            entries.next();
            entries.remove();
        }
        return true;
    }

    private static boolean isCoordinateIssue(DeliveryPoolReleaseWorker.SkipReason reason) {
        return reason == DeliveryPoolReleaseWorker.SkipReason.MISSING_RESTAURANT_COORDINATES
                || reason == DeliveryPoolReleaseWorker.SkipReason.INVALID_RESTAURANT_COORDINATES;
    }

    private void resetSweep() {
        sweepUpperBound = null;
        lastScannedAssignmentId = 0L;
    }

    record ProcessingResult(int candidates, int released, int skipped, int failed) { }
}
