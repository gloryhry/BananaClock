package com.bananaclock.app.feature.achievement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementEvaluatorTest {
    @Test fun catalogHasTwentyFourAndUnlocksByThreshold() {
        assertEquals(24, AchievementEvaluator.catalog.size)
        val result = AchievementEvaluator.evaluate(AchievementMetrics(totalMinutes = 600, streakDays = 7), completedSessions = 1)
        assertTrue(result.first { it.definition.id == "first_focus" }.unlocked)
        assertTrue(result.first { it.definition.id == "hour_10" }.unlocked)
        assertTrue(result.first { it.definition.id == "streak_7" }.unlocked)
        assertFalse(result.first { it.definition.id == "hour_50" }.unlocked)
    }
}
