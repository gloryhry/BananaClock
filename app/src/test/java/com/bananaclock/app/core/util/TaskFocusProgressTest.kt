package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.dao.TaskDurationRow
import com.bananaclock.app.data.local.entity.TodoItemEntity
import org.junit.Assert.*
import org.junit.Test

class TaskFocusProgressTest {
    private val task = TodoItemEntity(id = "p", title = "阅读", type = "GOAL", goalTargetMinutes = 1800)

    @Test fun chooseUnitsAndRoundOnlyOnce() {
        mapOf(0L to "0秒", 45L to "45秒", 59L to "59秒", 60L to "1分钟", 750L to "12.5分钟",
            3596L to "59.9分钟", 3599L to "1小时", 3600L to "1小时", 20220L to "5.6小时",
            108000L to "30小时", 360000000L to "100000小时").forEach { (seconds, expected) ->
            assertEquals(expected, taskDurationText(seconds))
        }
    }

    @Test fun parentIncludesLegacyAndRemovedChildRecordsWithoutCountingChildrenTwice() {
        val totals = TaskDurations.from(listOf(
            TaskDurationRow("p", null, 1800), TaskDurationRow("p", "a", 7200),
            TaskDurationRow("p", "removed", 13020), TaskDurationRow("other", "a", 31),
        ))
        assertEquals(22020L, totals.seconds("p"))
        assertEquals("6.1小时 / 30小时", totals.progress(task).label())
        assertEquals(7200L, totals.seconds("p", "a"))
        assertEquals(31L, totals.seconds("other", "a"))
        assertEquals(0L, totals.seconds("p", "unknown"))
        assertEquals(0L, totals.seconds("unknown"))
    }

    @Test fun liveToSavedAndChangingGoalsPreserveActualSeconds() {
        val history = TaskDurations.from(listOf(TaskDurationRow("p", "a", 30)))
        val saved = TaskDurations.from(listOf(TaskDurationRow("p", "a", 61)))
        assertEquals(history.progress(task, 31), saved.progress(task))
        val newGoal = task.copy(type = "HABIT", habitGoalEnabled = true, goalTargetMinutes = 1, repeatRuleJson = "DAILY")
        assertTrue(saved.progress(newGoal).reached)
        assertEquals(61L, saved.progress(newGoal.copy(habitGoalEnabled = false)).seconds)
        assertEquals(0L, history.progress(task.copy(id = "next")).seconds)
    }

    @Test fun onlyExplicitHabitGoalsUseLegacyMinuteField() {
        val habit = task.copy(type = "HABIT", goalTargetMinutes = 600)
        assertNull(habit.focusGoalMinutes())
        assertNull(task.copy(type = "NORMAL", habitGoalEnabled = true).focusGoalMinutes())
        assertEquals(600, habit.copy(habitGoalEnabled = true).focusGoalMinutes())
        assertNull(task.copy(goalTargetMinutes = 0).focusGoalMinutes())
        assertEquals("0秒", TaskDurations.from(emptyList()).progress(habit).label())
    }

    @Test fun roundedValuesNeverAwardAnEarlyGoal() {
        val close = TaskProgress(107999, 108000)
        assertFalse(close.reached)
        assertEquals("30小时 / 30小时 · 还差 1秒", close.label())
        assertTrue(TaskProgress(108000, 108000).reached)
        val extra = TaskProgress(111600, 108000)
        assertEquals(1f, extra.fraction!!, 0f)
        assertEquals("31小时 / 30小时 · 目标达成", extra.label())
    }
}
