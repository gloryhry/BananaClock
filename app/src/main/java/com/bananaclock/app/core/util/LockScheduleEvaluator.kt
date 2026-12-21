package com.bananaclock.app.core.util

import java.time.DayOfWeek
import java.time.LocalDateTime

object LockScheduleEvaluator {
    /** daysMask bit 0 is Monday through bit 6 Sunday; intervals are start-inclusive/end-exclusive. */
    fun isActive(startMinute: Int, endMinute: Int, daysMask: Int, time: LocalDateTime): Boolean {
        require(startMinute in 0..1439 && endMinute in 0..1439)
        if (startMinute == endMinute) return false
        val minute = time.hour * 60 + time.minute
        val todayEnabled = daysMask and (1 shl (time.dayOfWeek.value - 1)) != 0
        return if (startMinute < endMinute) {
            todayEnabled && minute >= startMinute && minute < endMinute
        } else {
            val previousDay = time.toLocalDate().minusDays(1).dayOfWeek.value
            val previousEnabled = daysMask and (1 shl (previousDay - 1)) != 0
            (todayEnabled && minute >= startMinute) || (previousEnabled && minute < endMinute)
        }
    }

    fun dayBit(day: DayOfWeek): Int = 1 shl (day.value - 1)
}
