package com.bananaclock.app.feature.focus

import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.core.model.TimerState
import com.bananaclock.app.core.model.TimingMode

internal fun shouldKeepScreenOn(
    timer: TimerState, focusVisible: Boolean, flipVisible: Boolean, enabled: Boolean,
): Boolean = flipVisible || (enabled && focusVisible && timer.phase == TimerPhase.FOCUS &&
    timer.running && !timer.paused && timer.completedSummary == null &&
    (timer.mode == TimingMode.COUNTDOWN || timer.mode == TimingMode.COUNTUP))
