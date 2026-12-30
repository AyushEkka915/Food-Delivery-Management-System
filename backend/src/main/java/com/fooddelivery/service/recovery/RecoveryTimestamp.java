package com.fooddelivery.service.recovery;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** UTC DATETIME(6) conversion helpers; truncate before both persistence and comparisons. */
public final class RecoveryTimestamp {
    private RecoveryTimestamp() { }
    public static Instant normalize(Instant instant) { return instant.truncatedTo(ChronoUnit.MICROS); }
    public static LocalDateTime utc(Instant instant) { return LocalDateTime.ofInstant(normalize(instant), ZoneOffset.UTC); }
}
