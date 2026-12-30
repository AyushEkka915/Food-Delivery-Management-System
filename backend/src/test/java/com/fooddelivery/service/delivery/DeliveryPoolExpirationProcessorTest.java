package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository.ExpiredOpenPoolTarget;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.mockito.Mockito;

class DeliveryPoolExpirationProcessorTest {
    @Test
    void boundedKeysetSweepContinuesAfterFailureAndRetriesFailedCandidateNextSweep() {
        DeliveryOrderPoolRepository repository = Mockito.mock(DeliveryOrderPoolRepository.class);
        DeliveryPoolExpirationWorker worker = Mockito.mock(DeliveryPoolExpirationWorker.class);
        DeliveryAssignmentProperties properties = properties(2);
        DeliveryPoolExpirationProcessor processor = new DeliveryPoolExpirationProcessor(
                repository, worker, properties, fixedClock());
        ExpiredOpenPoolTarget first = candidate(1L);
        ExpiredOpenPoolTarget second = candidate(2L);
        ExpiredOpenPoolTarget third = candidate(3L);
        when(repository.findMaximumPoolId()).thenReturn(3L, 3L);
        when(repository.findExpiredOpenPoolTargets(any(), eq(0L), eq(3L), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(first, second), List.of(first));
        when(repository.findExpiredOpenPoolTargets(any(), eq(2L), eq(3L), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(third), List.of());
        when(worker.expireIfStillEligible(first)).thenThrow(new IllegalStateException("persistent failure"));
        when(worker.expireIfStillEligible(second)).thenReturn(DeliveryPoolExpirationWorker.ExpirationResult.EXPIRED);
        when(worker.expireIfStillEligible(third)).thenReturn(DeliveryPoolExpirationWorker.ExpirationResult.EXPIRED);

        assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(2, 1, 0, 1), processor.processBatch());
        assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(1, 1, 0, 0), processor.processBatch());
        assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(0, 0, 0, 0), processor.processBatch());
        assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(1, 0, 0, 1), processor.processBatch());

        verify(worker, times(2)).expireIfStillEligible(first);
        verify(worker).expireIfStillEligible(second);
        verify(worker).expireIfStillEligible(third);
        verify(repository, times(2)).findExpiredOpenPoolTargets(any(), eq(0L), eq(3L), eq(PageRequest.of(0, 2)));
        verify(repository).findExpiredOpenPoolTargets(any(), eq(2L), eq(3L), eq(PageRequest.of(0, 2)));
    }

    @Test
    void candidateSelectionUsesFixedHighWaterAndAscendingIdCursor() {
        DeliveryOrderPoolRepository repository = Mockito.mock(DeliveryOrderPoolRepository.class);
        DeliveryPoolExpirationWorker worker = Mockito.mock(DeliveryPoolExpirationWorker.class);
        DeliveryPoolExpirationProcessor processor = new DeliveryPoolExpirationProcessor(
                repository, worker, properties(1), fixedClock());
        ExpiredOpenPoolTarget candidate = candidate(8L);
        when(repository.findMaximumPoolId()).thenReturn(12L);
        when(repository.findExpiredOpenPoolTargets(any(), eq(0L), eq(12L), eq(PageRequest.of(0, 1))))
                .thenReturn(List.of(candidate));
        when(worker.expireIfStillEligible(candidate)).thenReturn(
                DeliveryPoolExpirationWorker.ExpirationResult.EXPIRED);

        assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(1, 1, 0, 0), processor.processBatch());

        verify(repository).findExpiredOpenPoolTargets(any(), eq(0L), eq(12L), eq(PageRequest.of(0, 1)));
    }

    @Test
    void overlappingInvocationsSerializeAccessToSweepCursor() throws Exception {
        DeliveryOrderPoolRepository repository = Mockito.mock(DeliveryOrderPoolRepository.class);
        DeliveryPoolExpirationWorker worker = Mockito.mock(DeliveryPoolExpirationWorker.class);
        DeliveryPoolExpirationProcessor processor = new DeliveryPoolExpirationProcessor(
                repository, worker, properties(1), fixedClock());
        CountDownLatch firstReadEntered = new CountDownLatch(1);
        CountDownLatch allowFirstReadToFinish = new CountDownLatch(1);
        when(repository.findMaximumPoolId()).thenAnswer(invocation -> {
            firstReadEntered.countDown();
            if (!allowFirstReadToFinish.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test synchronization timed out");
            }
            return 0L;
        });
        when(repository.findExpiredOpenPoolTargets(any(), any(), any(), any())).thenReturn(List.of());

        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(processor::processBatch);
            org.junit.jupiter.api.Assertions.assertTrue(firstReadEntered.await(2, TimeUnit.SECONDS));
            var second = executor.submit(processor::processBatch);
            allowFirstReadToFinish.countDown();

            assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(0, 0, 0, 0),
                    first.get(2, TimeUnit.SECONDS));
            assertEquals(new DeliveryPoolExpirationProcessor.ProcessingResult(0, 0, 0, 0),
                    second.get(2, TimeUnit.SECONDS));
        } finally {
            allowFirstReadToFinish.countDown();
            executor.shutdownNow();
        }
        verify(repository, times(2)).findMaximumPoolId();
    }

    private static DeliveryAssignmentProperties properties(int batchSize) {
        DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
        properties.setPoolExpirationProcessorBatchSize(batchSize);
        return properties;
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-02T10:00:00Z"), ZoneId.of("UTC"));
    }

    private static ExpiredOpenPoolTarget candidate(long poolId) {
        ExpiredOpenPoolTarget target = Mockito.mock(ExpiredOpenPoolTarget.class);
        when(target.getPoolId()).thenReturn(poolId);
        when(target.getOrderId()).thenReturn(poolId + 100L);
        return target;
    }
}
