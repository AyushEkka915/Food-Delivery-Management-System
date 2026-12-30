package com.fooddelivery.repository;

import java.time.LocalDateTime;

/** Keyset position and fixed pool-ID high-water mark for one discovery traversal. */
public record OpenPoolCandidateCursor(LocalDateTime afterReleasedAt, Long afterPoolId, Long upperBoundPoolId) {
    public OpenPoolCandidateCursor {
        if (upperBoundPoolId == null || upperBoundPoolId < 0) {
            throw new IllegalArgumentException("upperBoundPoolId must be non-negative");
        }
        if ((afterReleasedAt == null) != (afterPoolId == null)) {
            throw new IllegalArgumentException("Both keyset position fields must be supplied together");
        }
        if (afterPoolId != null && (afterPoolId <= 0 || afterPoolId > upperBoundPoolId)) {
            throw new IllegalArgumentException("afterPoolId must be within the fixed upper bound");
        }
    }

    public static OpenPoolCandidateCursor firstPage(Long upperBoundPoolId) {
        return new OpenPoolCandidateCursor(null, null, upperBoundPoolId == null ? 0L : upperBoundPoolId);
    }

    /** Advance from the last retrieved candidate, including one later rejected by exact distance filtering. */
    public static OpenPoolCandidateCursor after(OpenPoolCandidate candidate, Long upperBoundPoolId) {
        if (candidate == null) {
            throw new IllegalArgumentException("A candidate is required to advance the cursor");
        }
        return new OpenPoolCandidateCursor(candidate.releasedAt(), candidate.poolId(), upperBoundPoolId);
    }
}
