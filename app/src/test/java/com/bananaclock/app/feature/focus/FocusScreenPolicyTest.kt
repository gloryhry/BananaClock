package com.bananaclock.app.feature.focus

import com.bananaclock.app.core.model.*
import com.bananaclock.app.data.preferences.UserSettings
import org.junit.Assert.*
import org.junit.Test

class FocusScreenPolicyTest {
    private val running = TimerState(running = true)

    @Test fun bothTimerModesUseOneDefaultOnPreference() {
        assertTrue(UserSettings().focusKeepScreenOn)
        for (mode in listOf(TimingMode.COUNTDOWN, TimingMode.COUNTUP)) {
            val state = running.copy(mode = mode)
            assertTrue(shouldKeepScreenOn(state, true, false, true))
            assertFalse(shouldKeepScreenOn(state, true, false, false))
            assertFalse(shouldKeepScreenOn(state, false, false, true))
        }
    }

    @Test fun idlePauseBreakSummaryAndUntimedNeverForceDisplayOn() {
        for (state in listOf(TimerState(), running.copy(running = false, paused = true),
            running.copy(phase = TimerPhase.BREAK), running.copy(mode = TimingMode.NO_TIMER),
            running.copy(completedSummary = FocusCompletionSummary("阅读", 600, 5, false)))) {
            assertFalse(shouldKeepScreenOn(state, true, false, true))
        }
    }

    @Test fun flipClockOverridesUnderlyingScreenUntilClosed() {
        assertTrue(shouldKeepScreenOn(TimerState(), false, true, false))
        assertTrue(shouldKeepScreenOn(running, true, true, false))
        assertTrue(shouldKeepScreenOn(running.copy(phase = TimerPhase.BREAK), true, true, false))
        assertFalse(shouldKeepScreenOn(running, true, false, false))
    }
}
