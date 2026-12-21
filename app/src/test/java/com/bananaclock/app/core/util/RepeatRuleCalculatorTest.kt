package com.bananaclock.app.core.util

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RepeatRuleCalculatorTest {
    private val start = LocalDate.of(2026, 12, 1)
    @Test fun dailyAndWeeklyRules() {
        assertTrue(RepeatRuleCalculator.occursOn("DAILY", start, start.plusDays(3)))
        assertTrue(RepeatRuleCalculator.occursOn("WEEKLY:2,4", start, LocalDate.of(2026, 12, 3)))
        assertFalse(RepeatRuleCalculator.occursOn("WEEKLY:2,4", start, LocalDate.of(2026, 12, 4)))
    }
    @Test fun intervalAndMonthlyRules() {
        assertTrue(RepeatRuleCalculator.occursOn("INTERVAL:3", start, start.plusDays(6)))
        assertFalse(RepeatRuleCalculator.occursOn("INTERVAL:0", start, start.plusDays(1)))
        assertTrue(RepeatRuleCalculator.occursOn("MONTHLY:15", start, LocalDate.of(2026, 12, 15)))
    }

    @Test fun reviewScheduleHasAnAnchorAndAnEnd() {
        val actual = (-1L..45L).filter { RepeatRuleCalculator.occursOn("EBBINGHAUS", start, start.plusDays(it)) }
        assertEquals(listOf(0L, 1L, 2L, 4L, 7L, 15L, 30L), actual)
    }

    @Test fun readableRepeatRules() {
        assertEquals("不重复", RepeatRuleCalculator.describe("NONE"))
        assertEquals("每周一、三、五", RepeatRuleCalculator.describe("WEEKLY:1,3,5"))
        assertEquals("每月 15 日", RepeatRuleCalculator.describe("MONTHLY:15"))
        assertEquals("艾宾浩斯复习", RepeatRuleCalculator.describe("EBBINGHAUS"))
    }
}
