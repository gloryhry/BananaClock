package com.bananaclock.app.feature.stats

import com.bananaclock.app.core.util.FocusDayCalculator
import com.bananaclock.app.core.util.formatTaskWithSubtask
import java.time.Instant
import java.time.ZoneId

data class FocusSample(
    val title: String,
    val startTimeMillis: Long,
    val durationSeconds: Long,
    val status: String,
    val interruptionReason: String? = null,
    val whiteNoiseKey: String? = null,
    val collectionId: String? = null,
    val collectionName: String? = null,
    val subTitle: String? = null,
) {
    val displayTitle: String get() = formatTaskWithSubtask(title, subTitle)
    val parentTitle: String get() = title.trim().ifEmpty { "自由专注" }
}

data class FocusStats(
    val count: Int,
    val totalSeconds: Long,
    val averageDailyMinutes: Long,
    val streakDays: Int,
    val dailyMinutes: Map<Long, Long>,
    val taskMinutes: Map<String, Long>,
    val hourlyMinutes: Map<Int, Long>,
    val interruptionCounts: Map<String, Int>,
    val favoriteNoise: String?,
    val bestDay: Long?,
    // Keep the sparse maps above for reports. A trend also includes inactive days.
    val dailyTrend: Map<Long, Long> = dailyMinutes,
    val taskSeconds: Map<String, Long> = taskMinutes.mapValues { it.value * 60 },
    val hourlySeconds: Map<Int, Long> = hourlyMinutes.mapValues { it.value * 60 },
    val dailySeconds: Map<Long, Long> = dailyMinutes.mapValues { it.value * 60 },
    val parentTaskSeconds: Map<String, Long> = taskSeconds,
    val parentTaskMinutes: Map<String, Long> = taskMinutes,
) {
    val totalMinutes: Long get() = totalSeconds / 60
}

data class FocusOverview(
    val totalSeconds: Long,
    val totalCount: Int,
    val todaySeconds: Long,
    val todayCount: Int,
    val focusDays: Int,
    val streakDays: Int,
    val averageDailyMinutes: Long,
) {
    val totalMinutes: Long get() = totalSeconds / 60
    val todayMinutes: Long get() = todaySeconds / 60
}

object FocusStatsAggregator {
    /** Each session belongs to its start's focus day and local clock hour, even across midnight. */
    fun aggregate(
        samples: List<FocusSample>,
        startEpochDay: Long,
        endEpochDayInclusive: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        collectionId: String? = null,
        cutoffMinutes: Int = 0,
    ): FocusStats {
        require(endEpochDayInclusive >= startEpochDay)
        val daily = mutableMapOf<Long, Long>()
        val tasks = mutableMapOf<String, Long>()
        val parentTasks = mutableMapOf<String, Long>()
        val hours = mutableMapOf<Int, Long>()
        val reasons = mutableMapOf<String, Int>()
        val noises = mutableMapOf<String, Int>()
        var count = 0
        var total = 0L
        forEachSession(samples, zone, collectionId, cutoffMinutes) { sample, day ->
            if (day !in startEpochDay..endEpochDayInclusive) return@forEachSession
            val seconds = sample.durationSeconds
            val title = sample.displayTitle
            val parent = sample.parentTitle
            val hour = Instant.ofEpochMilli(sample.startTimeMillis).atZone(zone).hour
            count++
            total += seconds
            daily[day] = daily.getOrDefault(day, 0L) + seconds
            tasks[title] = tasks.getOrDefault(title, 0L) + seconds
            parentTasks[parent] = parentTasks.getOrDefault(parent, 0L) + seconds
            hours[hour] = hours.getOrDefault(hour, 0L) + seconds
            if (sample.status == "INTERRUPTED") {
                val reason = sample.interruptionReason.orEmpty().trim().ifEmpty { "未填写" }
                reasons[reason] = reasons.getOrDefault(reason, 0) + 1
            }
            sample.whiteNoiseKey?.takeIf { it.isNotBlank() }?.let { key ->
                noises[key] = noises.getOrDefault(key, 0) + 1
            }
        }
        val minutes = daily.mapValues { it.value / 60 }
        // Keep the ranked maps in display order so charts and posters agree on ties.
        val rankedTasks = tasks.entries.sortedByDescending { it.value }.associate { it.toPair() }
        val rankedParents = parentTasks.entries.sortedByDescending { it.value }.associate { it.toPair() }
        return FocusStats(
            count = count,
            totalSeconds = total,
            averageDailyMinutes = total / 60 / (endEpochDayInclusive - startEpochDay + 1),
            streakDays = consecutiveDays(daily.keys),
            dailyMinutes = minutes,
            taskMinutes = rankedTasks.mapValues { it.value / 60 },
            hourlyMinutes = hours.mapValues { it.value / 60 },
            interruptionCounts = reasons.entries.sortedByDescending { it.value }.associate { it.toPair() },
            favoriteNoise = noises.maxByOrNull { it.value }?.key,
            bestDay = daily.maxByOrNull { it.value }?.key,
            dailyTrend = dailyTrend(minutes, startEpochDay, endEpochDayInclusive),
            taskSeconds = rankedTasks,
            parentTaskSeconds = rankedParents,
            parentTaskMinutes = rankedParents.mapValues { it.value / 60 },
            hourlySeconds = hours,
            dailySeconds = daily,
        )
    }

    /** Chronological minutes, including a zero for every inactive day in the inclusive range. */
    fun dailyTrend(
        samples: List<FocusSample>,
        startEpochDay: Long,
        endEpochDayInclusive: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        collectionId: String? = null,
        cutoffMinutes: Int = 0,
    ): Map<Long, Long> = aggregate(samples, startEpochDay, endEpochDayInclusive, zone, collectionId, cutoffMinutes).dailyTrend

    fun dailyTrend(dailyMinutes: Map<Long, Long>, startEpochDay: Long, endEpochDayInclusive: Long): Map<Long, Long> {
        require(endEpochDayInclusive >= startEpochDay)
        return (startEpochDay..endEpochDayInclusive).associateWith { dailyMinutes[it] ?: 0L }
    }

    /** Lifetime totals through today, without materializing a calendar for the entire history. */
    fun aggregateOverview(
        samples: List<FocusSample>,
        todayEpochDay: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        collectionId: String? = null,
        cutoffMinutes: Int = 0,
    ): FocusOverview {
        val days = mutableSetOf<Long>()
        var totalSeconds = 0L
        var todaySeconds = 0L
        var count = 0
        var todayCount = 0
        forEachSession(samples, zone, collectionId, cutoffMinutes) { sample, day ->
            if (day > todayEpochDay) return@forEachSession
            days += day
            totalSeconds += sample.durationSeconds
            count++
            if (day == todayEpochDay) {
                todaySeconds += sample.durationSeconds
                todayCount++
            }
        }
        val first = days.minOrNull() ?: todayEpochDay
        // Yesterday's streak is still active until the current focus day ends.
        val streak = if (todayEpochDay in days || todayEpochDay - 1 in days) consecutiveDays(days) else 0
        return FocusOverview(
            totalSeconds, count, todaySeconds, todayCount, days.size, streak,
            totalSeconds / 60 / (todayEpochDay - first + 1),
        )
    }

    private inline fun forEachSession(
        samples: List<FocusSample>, zone: ZoneId, collectionId: String?, cutoffMinutes: Int,
        block: (FocusSample, Long) -> Unit,
    ) {
        require(cutoffMinutes in 0..300)
        for (sample in samples) {
            if (sample.durationSeconds <= 0 || (collectionId != null && sample.collectionId.orEmpty() != collectionId)) continue
            block(sample, FocusDayCalculator.focusDayEpochDay(sample.startTimeMillis, cutoffMinutes, zone))
        }
    }

    private fun consecutiveDays(days: Set<Long>): Int {
        var day = days.maxOrNull() ?: return 0
        var length = 0
        while (day in days) {
            length++
            day--
        }
        return length
    }
}
