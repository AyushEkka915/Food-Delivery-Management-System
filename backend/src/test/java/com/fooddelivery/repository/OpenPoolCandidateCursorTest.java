package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class OpenPoolCandidateCursorTest {
    @Test
    void firstCursorUsesNoAfterKeyAndRetainsFixedHighWaterMark() {
        assertEquals(new OpenPoolCandidateCursor(null, null, 100L),
                OpenPoolCandidateCursor.firstPage(100L));
        assertEquals(new OpenPoolCandidateCursor(null, null, 0L),
                OpenPoolCandidateCursor.firstPage(null));
    }

    @Test
    void cursorAdvancesByReleasedAtThenPoolIdAndPreservesHighWater() {
        LocalDateTime releasedAt = LocalDateTime.of(2026, 11, 2, 10, 15);
        OpenPoolCandidate candidate = new OpenPoolCandidate(25L, 88L, releasedAt,
                releasedAt.plusMinutes(30), new BigDecimal("3.00"),
                new BigDecimal("12.971600"), new BigDecimal("77.594600"));

        assertEquals(new OpenPoolCandidateCursor(releasedAt, 25L, 100L),
                OpenPoolCandidateCursor.after(candidate, 100L));
    }

    @Test
    void rejectsIncompleteOrOutOfBoundCursor() {
        assertThrows(IllegalArgumentException.class,
                () -> new OpenPoolCandidateCursor(LocalDateTime.now(), null, 100L));
        assertThrows(IllegalArgumentException.class,
                () -> new OpenPoolCandidateCursor(null, 25L, 100L));
        assertThrows(IllegalArgumentException.class,
                () -> new OpenPoolCandidateCursor(LocalDateTime.now(), 101L, 100L));
    }
}
