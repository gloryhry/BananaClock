package com.bananaclock.app.service

import com.bananaclock.app.core.model.TimerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Shared in-process state lets Compose observe the foreground service's timer ticks. */
object FocusTimerRuntime {
    private val mutableState = MutableStateFlow(TimerState())
    val state = mutableState.asStateFlow()
    internal fun update(state: TimerState) { mutableState.value = state }
}
