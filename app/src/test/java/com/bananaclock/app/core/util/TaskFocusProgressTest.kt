package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.dao.TaskDurationRow
import com.bananaclock.app.data.local.entity.TodoItemEntity
import org.junit.Assert.*
import org.junit.Test

class TaskFocusProgressTest {
    private val task = TodoItemEntity(id = "p", title = "阅读", type = "GOAL", goalTargetMinutes = 1800)
    private val child = com.bananaclock.app.data.local.entity.SubTodoItemEntity(id = "c", todoId = "p", title = "听力")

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
        assertEquals("6.1小时 / 30小时", totals.progress(task, emptyList()).label())
        assertEquals(7200L, totals.seconds("p", "a"))
        assertEquals(31L, totals.seconds("other", "a"))
        assertEquals(0L, totals.seconds("p", "unknown"))
        assertEquals(0L, totals.seconds("unknown"))
    }

    @Test fun liveToSavedAndChangingGoalsPreserveActualSeconds() {
        val history = TaskDurations.from(listOf(TaskDurationRow("p", "a", 30)))
        val saved = TaskDurations.from(listOf(TaskDurationRow("p", "a", 61)))
        assertEquals(history.progress(task, emptyList(), 31), saved.progress(task, emptyList()))
        val newGoal = task.copy(type = "HABIT", habitGoalEnabled = true, goalTargetMinutes = 1, repeatRuleJson = "DAILY")
        assertTrue(saved.progress(newGoal, emptyList()).reached)
        assertEquals(61L, saved.progress(newGoal.copy(habitGoalEnabled = false), emptyList()).seconds)
        assertEquals(0L, history.progress(task.copy(id = "next"), emptyList()).seconds)
    }

    @Test fun subtaskGoalsUseOnlyTheirOwnRecordedSecondsAndExactTarget() {
        val durations = TaskDurations.from(listOf(
            TaskDurationRow("p", "c", 3599), TaskDurationRow("p", null, 30),
            TaskDurationRow("other", "c", 600),
        ))
        assertEquals("1小时 / 1小时 · 还差 1秒", durations.progress("p", child.copy(goalTargetMinutes = 60)).label())
        assertEquals("1小时 / 1小时 · 目标达成", durations.progress("p", child.copy(goalTargetMinutes = 60), 1).label())
        assertEquals("1小时 / 1小时 · 目标达成", durations.progress("p", child.copy(goalTargetMinutes = 60), 2).label())
        assertEquals("1小时", durations.progress("p", child).label())
        assertEquals("0秒", durations.progress("missing", child).label())
    }

    @Test fun parentUsesAllActiveChildGoalsWithoutChangingRecordedSeconds() {
        val parent = task.copy(manualGoalEnabled = false)
        val active = child.copy(goalTargetMinutes = 60, isCompleted = true)
        val removed = child.copy(id = "old", isDeleted = true, goalTargetMinutes = 15)
        val history = TaskDurations.from(listOf(TaskDurationRow("p", "old", 3599)))
        val children = listOf(active, removed)
        assertFalse(history.progress(parent, children).reached)
        assertTrue(history.progress(parent, children, 1).reached)
        assertEquals(TaskProgress(3599, null), history.progress(parent, listOf(removed)))
        assertEquals(TaskProgress(3599, 108000), history.progress(task, children))
    }

    @Test fun onlyExplicitHabitGoalsUseLegacyMinuteField() {
        val habit = task.copy(type = "HABIT", goalTargetMinutes = 600)
        assertNull(habit.manualGoalMinutes())
        assertNull(task.copy(type = "NORMAL", habitGoalEnabled = true).manualGoalMinutes())
        assertEquals(600, habit.copy(habitGoalEnabled = true).manualGoalMinutes())
        assertNull(task.copy(goalTargetMinutes = 0).manualGoalMinutes())
        assertEquals("0秒", TaskDurations.from(emptyList()).progress(habit, emptyList()).label())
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
