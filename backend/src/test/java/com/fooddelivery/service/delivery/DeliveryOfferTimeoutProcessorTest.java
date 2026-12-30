package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryAssignmentRepository.ExpiredManagerOfferTarget;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class DeliveryOfferTimeoutProcessorTest {
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private DeliveryOfferTimeoutWorker worker;

    @Test
    void processesBoundedBatchAndReportsPerRecordFailuresWithoutStopping() {
        DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
        properties.setTimeoutProcessorBatchSize(3);
        DeliveryOfferTimeoutProcessor processor = new DeliveryOfferTimeoutProcessor(
                assignmentRepository, worker, properties,
                Clock.fixed(Instant.parse("2026-11-02T10:02:00Z"), ZoneId.of("UTC")));
        List<ExpiredManagerOfferTarget> targets = List.of(
                target(), target(), target());
        when(targets.get(2).getAssignmentId()).thenReturn(3L);
        when(assignmentRepository.findMaximumAssignmentId()).thenReturn(3L);
        when(assignmentRepository.findExpiredManagerOfferTargets(
                any(DeliveryAssignmentSource.class), any(LocalDateTime.class), eq(0L), eq(3L), any(Pageable.class)))
                .thenReturn(targets);
        when(worker.timeOutIfStillEligible(targets.get(0))).thenReturn(true);
        when(worker.timeOutIfStillEligible(targets.get(1))).thenReturn(false);
        when(worker.timeOutIfStillEligible(targets.get(2))).thenThrow(new IllegalStateException("test failure"));

        DeliveryOfferTimeoutProcessor.ProcessingResult result = processor.processBatch();

        assertEquals(new DeliveryOfferTimeoutProcessor.ProcessingResult(3, 1, 1, 1), result);
        verify(assignmentRepository).findExpiredManagerOfferTargets(DeliveryAssignmentSource.MANAGER,
                LocalDateTime.of(2026, 11, 2, 15, 32), 0L, 3L, PageRequest.of(0, 3));
        verify(worker).timeOutIfStillEligible(targets.get(2));
    }

    @Test
    void repeatedEarlyFailureDoesNotBlockLaterIdsAndIsRetriedOnNextSweep() {
        DeliveryAssignmentProperties properties = new DeliveryAssignmentProperties();
        properties.setTimeoutProcessorBatchSize(2);
        DeliveryOfferTimeoutProcessor processor = new DeliveryOfferTimeoutProcessor(
                assignmentRepository, worker, properties,
                Clock.fixed(Instant.parse("2026-11-02T10:02:00Z"), ZoneId.of("UTC")));
        ExpiredManagerOfferTarget first = target();
        ExpiredManagerOfferTarget second = target();
        ExpiredManagerOfferTarget third = target();
        ExpiredManagerOfferTarget fourth = target();
        when(first.getAssignmentId()).thenReturn(1L);
        when(second.getAssignmentId()).thenReturn(2L);
        when(fourth.getAssignmentId()).thenReturn(4L);
        when(assignmentRepository.findMaximumAssignmentId()).thenReturn(4L, 4L);
        when(assignmentRepository.findExpiredManagerOfferTargets(
                eq(DeliveryAssignmentSource.MANAGER), any(LocalDateTime.class), eq(0L), eq(4L),
                eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(first, second), List.of(first));
        when(assignmentRepository.findExpiredManagerOfferTargets(
                eq(DeliveryAssignmentSource.MANAGER), any(LocalDateTime.class), eq(2L), eq(4L),
                eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(third, fourth));
        when(worker.timeOutIfStillEligible(first))
                .thenThrow(new IllegalStateException("persistent row failure"))
                .thenThrow(new IllegalStateException("persistent row failure"));
        when(worker.timeOutIfStillEligible(second)).thenReturn(true);
        when(worker.timeOutIfStillEligible(third)).thenReturn(true);
        when(worker.timeOutIfStillEligible(fourth)).thenReturn(true);

        assertEquals(new DeliveryOfferTimeoutProcessor.ProcessingResult(2, 1, 0, 1), processor.processBatch());
        assertEquals(new DeliveryOfferTimeoutProcessor.ProcessingResult(2, 2, 0, 0), processor.processBatch());
        assertEquals(new DeliveryOfferTimeoutProcessor.ProcessingResult(0, 0, 0, 0), processor.processBatch());
        assertEquals(new DeliveryOfferTimeoutProcessor.ProcessingResult(1, 0, 0, 1), processor.processBatch());

        verify(worker, org.mockito.Mockito.times(2)).timeOutIfStillEligible(first);
        verify(worker).timeOutIfStillEligible(second);
        verify(worker).timeOutIfStillEligible(third);
        verify(worker).timeOutIfStillEligible(fourth);
        verify(assignmentRepository, org.mockito.Mockito.times(2)).findMaximumAssignmentId();
    }

    private static ExpiredManagerOfferTarget target() {
        return org.mockito.Mockito.mock(ExpiredManagerOfferTarget.class);
    }

}
