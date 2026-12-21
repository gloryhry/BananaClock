package com.bananaclock.app.core.util

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class LockScheduleEvaluatorTest {
    @Test fun ordinaryIntervalUsesStartInclusiveEndExclusive() {
        val monday = 1 shl 0
        assertTrue(LockScheduleEvaluator.isActive(540, 600, monday, LocalDateTime.of(2026, 12, 21, 9, 0)))
        assertFalse(LockScheduleEvaluator.isActive(540, 600, monday, LocalDateTime.of(2026, 12, 21, 10, 0)))
        assertFalse(LockScheduleEvaluator.isActive(540, 600, monday, LocalDateTime.of(2026, 12, 22, 9, 30)))
    }
    @Test fun overnightIntervalUsesStartDayForAfterMidnightSegment() {
        val monday = 1
        assertTrue(LockScheduleEvaluator.isActive(1320, 420, monday, LocalDateTime.of(2026, 12, 21, 23, 0)))
        assertTrue(LockScheduleEvaluator.isActive(1320, 420, monday, LocalDateTime.of(2026, 12, 22, 6, 59)))
        assertFalse(LockScheduleEvaluator.isActive(1320, 420, monday, LocalDateTime.of(2026, 12, 22, 7, 0)))
    }
}
