package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.PoolReleaseCandidate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class DeliveryPoolReleaseProcessorTest {
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private DeliveryPoolReleaseWorker worker;

    @Test
    void persistentEarlyFailureDoesNotBlockLaterCandidatesAndIsRetriedNextSweep() {
        DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
        properties.setPoolReleaseProcessorBatchSize(2);
        DeliveryPoolReleaseProcessor processor = new DeliveryPoolReleaseProcessor(
                assignmentRepository, worker, properties);
        PoolReleaseCandidate first = candidate(1L);
        PoolReleaseCandidate second = candidate(2L);
        PoolReleaseCandidate third = candidate(3L);
        when(assignmentRepository.findMaximumAssignmentId()).thenReturn(3L, 3L);
        when(assignmentRepository.findPoolReleaseCandidates(eq(DeliveryAssignmentSource.MANAGER),
                eq(DeliveryOrderPoolStatus.OPEN), eq(0L), eq(3L), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(first, second), List.of(first));
        when(assignmentRepository.findPoolReleaseCandidates(eq(DeliveryAssignmentSource.MANAGER),
                eq(DeliveryOrderPoolStatus.OPEN), eq(2L), eq(3L), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(third), List.of());
        when(worker.releaseIfStillEligible(first)).thenThrow(new IllegalStateException("persistent failure"));
        when(worker.releaseIfStillEligible(second)).thenReturn(
                new DeliveryPoolReleaseWorker.ReleaseResult(true, 1, null));
        when(worker.releaseIfStillEligible(third)).thenReturn(
                new DeliveryPoolReleaseWorker.ReleaseResult(true, 1, null));

        assertEquals(new DeliveryPoolReleaseProcessor.ProcessingResult(2, 1, 0, 1), processor.processBatch());
        assertEquals(new DeliveryPoolReleaseProcessor.ProcessingResult(1, 1, 0, 0), processor.processBatch());
        assertEquals(new DeliveryPoolReleaseProcessor.ProcessingResult(0, 0, 0, 0), processor.processBatch());
        assertEquals(new DeliveryPoolReleaseProcessor.ProcessingResult(1, 0, 0, 1), processor.processBatch());

        verify(worker, org.mockito.Mockito.times(2)).releaseIfStillEligible(first);
        verify(worker).releaseIfStillEligible(second);
        verify(worker).releaseIfStillEligible(third);
        verify(assignmentRepository, org.mockito.Mockito.times(2)).findPoolReleaseCandidates(DeliveryAssignmentSource.MANAGER,
                DeliveryOrderPoolStatus.OPEN, 0L, 3L, PageRequest.of(0, 2));
        verify(assignmentRepository).findPoolReleaseCandidates(DeliveryAssignmentSource.MANAGER,
                DeliveryOrderPoolStatus.OPEN, 2L, 3L, PageRequest.of(0, 2));
    }

    @Test
    void batchIsBoundedAndCandidateQueryReceivesConfiguredLimit() {
        DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
        properties.setPoolReleaseProcessorBatchSize(1);
        DeliveryPoolReleaseProcessor processor = new DeliveryPoolReleaseProcessor(
                assignmentRepository, worker, properties);
        PoolReleaseCandidate only = candidate(4L);
        when(assignmentRepository.findMaximumAssignmentId()).thenReturn(4L);
        when(assignmentRepository.findPoolReleaseCandidates(DeliveryAssignmentSource.MANAGER,
                DeliveryOrderPoolStatus.OPEN, 0L, 4L, PageRequest.of(0, 1))).thenReturn(List.of(only));
        when(worker.releaseIfStillEligible(only)).thenReturn(
                new DeliveryPoolReleaseWorker.ReleaseResult(false, null,
                        DeliveryPoolReleaseWorker.SkipReason.OPEN_POOL_ENTRY_EXISTS));

        assertEquals(new DeliveryPoolReleaseProcessor.ProcessingResult(1, 0, 1, 0), processor.processBatch());
        verify(assignmentRepository).findPoolReleaseCandidates(DeliveryAssignmentSource.MANAGER,
                DeliveryOrderPoolStatus.OPEN, 0L, 4L, PageRequest.of(0, 1));
    }

    private static PoolReleaseCandidate candidate(long assignmentId) {
        PoolReleaseCandidate candidate = org.mockito.Mockito.mock(PoolReleaseCandidate.class);
        when(candidate.getAssignmentId()).thenReturn(assignmentId);
        org.mockito.Mockito.lenient().when(candidate.getOrderId()).thenReturn(assignmentId + 100L);
        return candidate;
    }
}
