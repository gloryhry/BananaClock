package com.bananaclock.app.feature.stats

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class FocusStatsAggregatorTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val startDay = LocalDate.of(2026, 12, 1).toEpochDay()
    private fun sample(day: Int, hour: Int, minutes: Long, title: String = "读书") = FocusSample(
        title, LocalDate.of(2026, 12, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), minutes * 60, "COMPLETED", whiteNoiseKey = "rain",
    )

    @Test fun aggregatesTaskDayHourAndNoise() {
        val stats = FocusStatsAggregator.aggregate(listOf(sample(1, 9, 30), sample(2, 9, 60), sample(2, 14, 15, "写作")), startDay, startDay + 2, zone)
        assertEquals(3, stats.count)
        assertEquals(105L, stats.totalMinutes)
        assertEquals(2, stats.streakDays)
        assertEquals(90L, stats.taskMinutes["读书"])
        assertEquals(90L, stats.hourlyMinutes[9])
        assertEquals("rain", stats.favoriteNoise)
    }

    @Test fun ranksChildrenIndependentlyAndRollsUpWithoutDoubleCounting() {
        val samples = listOf(
            sample(1, 9, 25, "英语").copy(subTitle = "阅读"),
            sample(1, 10, 20, "英语").copy(subTitle = "听力"),
            sample(1, 11, 30, "语文").copy(subTitle = "阅读"),
            sample(1, 12, 5, "英语").copy(subTitle = "听力"),
            sample(1, 13, 10, "英语"),
        )
        val stats = FocusStatsAggregator.aggregate(samples, startDay, startDay, zone)
        assertEquals(5, stats.count)
        assertEquals(90L * 60, stats.totalSeconds)
        assertEquals(mapOf("语文 · 阅读" to 30L, "英语 · 阅读" to 25L, "英语 · 听力" to 25L, "英语" to 10L), stats.taskMinutes)
        assertEquals(25L * 60, stats.taskSeconds["英语 · 阅读"])
        assertEquals(listOf("英语", "语文"), stats.parentTaskSeconds.keys.toList())
        assertEquals(mapOf("英语" to 60L, "语文" to 30L), stats.parentTaskMinutes)
        assertEquals(60L * 60, stats.parentTaskSeconds["英语"])
        assertEquals(stats.totalSeconds, stats.taskSeconds.values.sum())
        assertEquals(stats.totalSeconds, stats.parentTaskSeconds.values.sum())
    }

    @Test fun filtersAndRoundsAfterCombiningChildSeconds() {
        val short = sample(1, 9, 1).copy(durationSeconds = 35, collectionId = "a", subTitle = "第一章")
        val stats = FocusStatsAggregator.aggregate(listOf(short, short.copy(subTitle = "第二章", status = "INTERRUPTED"),
            short.copy(collectionId = "b")), startDay, startDay, zone, collectionId = "a")
        assertEquals(2, stats.count)
        assertEquals(0L, stats.taskMinutes.values.sum())
        assertEquals(70L, stats.parentTaskSeconds["读书"])
        assertEquals(1L, stats.parentTaskMinutes["读书"])
    }

    @Test fun legacyTitlesAndBlankSubtasksMatchBothViews() {
        val stats = FocusStatsAggregator.aggregate(listOf(sample(1, 9, 12), sample(1, 10, 8).copy(subTitle = "  "),
            sample(1, 11, 5, "")), startDay, startDay, zone)
        assertEquals(mapOf("读书" to 20L, "自由专注" to 5L), stats.taskMinutes)
        assertEquals(stats.taskSeconds, stats.parentTaskSeconds)
        assertEquals(stats.taskMinutes, stats.parentTaskMinutes)
    }

    @Test fun collectionFilterUsesIdNotSnapshotNameAndFillsGapsInOrder() {
        val samples = listOf(
            sample(3, 8, 15).copy(collectionId = "a", collectionName = "新名称"),
            sample(2, 8, 20).copy(collectionId = "b", collectionName = "新名称"),
            sample(1, 8, 25).copy(collectionId = "a", collectionName = "旧名称"),
            sample(4, 8, 10),
        )
        val stats = FocusStatsAggregator.aggregate(samples, startDay, startDay + 3, zone, collectionId = "a")
        assertEquals(2, stats.count)
        assertEquals(40L, stats.totalMinutes)
        assertEquals(10L, stats.averageDailyMinutes)
        assertEquals(1, stats.streakDays)
        assertEquals(startDay, stats.bestDay)
        assertEquals(2, stats.dailyMinutes.size)
        assertEquals((startDay..startDay + 3).toList(), stats.dailyTrend.keys.toList())
        assertEquals(listOf(25L, 0L, 15L, 0L), stats.dailyTrend.values.toList())
        assertEquals(70L, FocusStatsAggregator.aggregate(samples, startDay, startDay + 3, zone).totalMinutes)
    }

    @Test fun cutoffReassignsOnlyPreBoundaryStartsAndPreservesClockHour() {
        val before = LocalDate.of(2026, 12, 2).atTime(3, 59).atZone(zone).toInstant().toEpochMilli()
        val samples = listOf(sample(2, 3, 10).copy(startTimeMillis = before), sample(2, 4, 30))
        val day = FocusStatsAggregator.aggregate(samples, startDay, startDay, zone, cutoffMinutes = 240)
        assertEquals(10L, day.totalMinutes)
        assertEquals(10L, day.hourlyMinutes[3])
        val overview = FocusStatsAggregator.aggregateOverview(samples, startDay + 1, zone, cutoffMinutes = 240)
        assertEquals(40L, overview.totalMinutes)
        assertEquals(30L, overview.todayMinutes)
        assertEquals(1, overview.todayCount)
        assertEquals(2, overview.streakDays)
        assertEquals(40L, FocusStatsAggregator.aggregateOverview(samples, startDay + 1, zone).todayMinutes)
    }

    @Test fun overviewExcludesFutureInvalidAndUnselectedSessions() {
        val samples = listOf(sample(1, 12, 20), sample(3, 9, 35), sample(3, 15, 5), sample(3, 8, 0),
            sample(2, 11, -2), sample(4, 8, 30)).map { it.copy(collectionId = "a") } + sample(3, 15, 20)
        val overview = FocusStatsAggregator.aggregateOverview(samples, startDay + 2, zone, collectionId = "a")
        assertEquals(3, overview.totalCount)
        assertEquals(60L, overview.totalMinutes)
        assertEquals(2, overview.todayCount)
        assertEquals(40L, overview.todayMinutes)
        assertEquals(2, overview.focusDays)
        assertEquals(20L, overview.averageDailyMinutes)
        assertEquals(1, overview.streakDays)
        assertEquals(0, FocusStatsAggregator.aggregateOverview(samples, startDay + 5, zone).streakDays)
    }

    @Test fun secondsAreCombinedBeforeRoundingAndReasonsOnlyCountInterruptions() {
        val short = sample(1, 9, 1, " ").copy(durationSeconds = 35, status = "INTERRUPTED", interruptionReason = " ")
        val stats = FocusStatsAggregator.aggregate(listOf(short, short.copy(interruptionReason = " 电话 "),
            sample(1, 11, 10).copy(interruptionReason = "忽略")), startDay, startDay, zone)
        assertEquals(70L, stats.taskSeconds["自由专注"])
        assertEquals(1L, stats.taskMinutes["自由专注"])
        assertEquals(1L, stats.hourlyMinutes[9])
        assertEquals(mapOf("未填写" to 1, "电话" to 1), stats.interruptionCounts)
    }

    @Test fun defaultCollectionTrendRollsEarlyStartsIntoPreviousYear() {
        val jan1 = LocalDate.of(2027, 1, 1)
        val jan1Day = jan1.toEpochDay()
        val previous = sample(1, 9, 20).copy(startTimeMillis = jan1.atTime(1, 30).atZone(zone).toInstant().toEpochMilli())
        val trend = FocusStatsAggregator.dailyTrend(
            listOf(previous, previous.copy(collectionId = "elsewhere")), jan1Day - 1, jan1Day + 1, zone,
            collectionId = "", cutoffMinutes = 120,
        )
        assertEquals(mapOf(jan1Day - 1 to 20L, jan1Day to 0L, jan1Day + 1 to 0L), trend)
        val overview = FocusStatsAggregator.aggregateOverview(listOf(previous), jan1Day, zone, cutoffMinutes = 120)
        assertEquals(0, overview.todayCount)
        assertEquals(1, overview.streakDays)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesReversedRange() {
        FocusStatsAggregator.aggregate(emptyList(), startDay, startDay - 1, zone)
    }

    @Test fun emptyLeapYearIncludesEveryDayWithoutInventingActivity() {
        val first = LocalDate.of(2024, 1, 1).toEpochDay()
        val stats = FocusStatsAggregator.aggregate(emptyList(), first, first + 365, zone)
        assertEquals(366, stats.dailyTrend.size)
        assertEquals(0L, stats.dailyTrend[first + 59])
        assertEquals(0, stats.dailyMinutes.size)
        assertEquals(null, stats.bestDay)
        assertEquals(FocusOverview(0, 0, 0, 0, 0, 0, 0), FocusStatsAggregator.aggregateOverview(emptyList(), first, zone))
    }
}
