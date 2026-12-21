package com.bananaclock.app.core.util

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class FocusDayCalculatorTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    @Test fun timeBeforeCutoffBelongsToPreviousDay() {
        val time = LocalDate.of(2026, 12, 21).atTime(3, 59).atZone(zone).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2026, 12, 20).toEpochDay(), FocusDayCalculator.focusDayEpochDay(time, 240, zone))
    }
    @Test fun timeAfterCutoffBelongsToCurrentDay() {
        val time = LocalDate.of(2026, 12, 21).atTime(4, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2026, 12, 21).toEpochDay(), FocusDayCalculator.focusDayEpochDay(time, 240, zone))
    }
}
