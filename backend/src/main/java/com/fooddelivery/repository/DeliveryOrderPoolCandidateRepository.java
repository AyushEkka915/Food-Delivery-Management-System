package com.fooddelivery.repository;

import com.fooddelivery.service.delivery.GeographicBoundingBox;
import java.time.LocalDateTime;
import java.util.List;

/** Bounded candidate retrieval only; callers must perform exact per-snapshot-radius distance checks. */
public interface DeliveryOrderPoolCandidateRepository {
    List<OpenPoolCandidate> findNearbyOpenCandidates(
            GeographicBoundingBox boundingBox,
            LocalDateTime now,
            OpenPoolCandidateCursor cursor,
            Integer pageSize);
}
