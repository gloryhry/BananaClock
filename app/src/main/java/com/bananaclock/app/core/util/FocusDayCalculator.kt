package com.bananaclock.app.core.util

import java.time.Instant
import java.time.ZoneId

object FocusDayCalculator {
    /** Attributes sessions before the configured local cutoff to the previous focus day. */
    fun focusDayEpochDay(epochMillis: Long, cutoffMinutes: Int, zoneId: ZoneId = ZoneId.systemDefault()): Long {
        require(cutoffMinutes in 0..300) { "cutoffMinutes must be between 0 and 300" }
        val local = Instant.ofEpochMilli(epochMillis).atZone(zoneId)
        val localMinutes = local.hour * 60 + local.minute
        val date = if (cutoffMinutes > 0 && localMinutes < cutoffMinutes) local.toLocalDate().minusDays(1) else local.toLocalDate()
        return date.toEpochDay()
    }
}
