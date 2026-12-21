package com.bananaclock.app.data.repository

import com.bananaclock.app.data.local.entity.TodoItemEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TodoScheduleLogicTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val baseDate = LocalDate.of(2026, 12, 21) // Monday

    private fun millis(date: LocalDate, hour: Int, minute: Int) =
        LocalDateTime.of(date, java.time.LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    @Test fun oneShotReminderBeforeAndAfterTime() {
        val task = TodoItemEntity(
            id = "t1", title = "交报告", repeatRuleJson = "NONE", reminderTimeMinutes = 9 * 60 + 30,
        )
        assertEquals(millis(baseDate, 9, 30), task.reminderAt(millis(baseDate, 8, 0), zone))
        assertEquals(millis(baseDate.plusDays(1), 9, 30), task.reminderAt(millis(baseDate, 9, 30), zone))
        assertNull(task.copy(isCompleted = true).reminderAt(millis(baseDate, 8, 0), zone))
        assertNull(task.nextRollover(zone))
    }

    @Test fun dailyTaskRollsOverAfterCompletion() {
        val doneAt = millis(baseDate, 10, 0)
        val task = TodoItemEntity(
            id = "t2", title = "背单词", repeatRuleJson = "DAILY", reminderTimeMinutes = 8 * 60,
            deadlineEpochDay = baseDate.toEpochDay(), isCompleted = true, completedAt = doneAt,
        )
        assertEquals(baseDate.plusDays(1), task.nextRollover(zone))
        assertEquals(millis(baseDate.plusDays(1), 8, 0), task.reminderAt(millis(baseDate, 7, 0), zone))
    }

    @Test fun weeklyRuleSkipsInactiveWeekdays() {
        val task = TodoItemEntity(
            id = "t3", title = "跑步", repeatRuleJson = "WEEKLY:1,3,5", reminderTimeMinutes = 18 * 60,
            deadlineEpochDay = baseDate.toEpochDay(),
        )
        // Tuesday morning -> Wednesday 18:00
        assertEquals(millis(baseDate.plusDays(2), 18, 0), task.reminderAt(millis(baseDate.plusDays(1), 9, 0), zone))
        val completedWed = task.copy(isCompleted = true, completedAt = millis(baseDate.plusDays(2), 19, 0))
        assertEquals(baseDate.plusDays(4), completedWed.nextRollover(zone))
    }

    @Test fun monthlyRuleHandlesShortMonth() {
        val task = TodoItemEntity(
            id = "t4", title = "月度复盘", repeatRuleJson = "MONTHLY:31", reminderTimeMinutes = 20 * 60,
            deadlineEpochDay = LocalDate.of(2027, 1, 31).toEpochDay(),
        )
        // Feb 1 -> skips Feb, lands on Mar 31
        assertEquals(
            millis(LocalDate.of(2027, 3, 31), 20, 0),
            task.reminderAt(millis(LocalDate.of(2027, 2, 1), 8, 0), zone),
        )
    }

    @Test fun ebbinghausRuleFollowsReviewIntervalsAndEnds() {
        val task = TodoItemEntity(
            id = "t5", title = "高数笔记", repeatRuleJson = "EBBINGHAUS", reminderTimeMinutes = 19 * 60,
            deadlineEpochDay = baseDate.toEpochDay(),
        )
        // Day 0 completed -> next review day 1
        assertEquals(
            baseDate.plusDays(1),
            task.copy(isCompleted = true, completedAt = millis(baseDate, 20, 0)).nextRollover(zone),
        )
        // Day 2 completed -> next review day 4
        assertEquals(
            baseDate.plusDays(4),
            task.copy(isCompleted = true, completedAt = millis(baseDate.plusDays(2), 20, 0)).nextRollover(zone),
        )
        // After day 30 -> no more scheduled reminders
        assertNull(task.reminderAt(millis(baseDate.plusDays(31), 8, 0), zone))
    }
}
