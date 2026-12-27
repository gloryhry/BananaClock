package com.bananaclock.app.data.sync

import com.bananaclock.app.core.util.resolveGoal
import com.bananaclock.app.data.local.entity.FuturePlanEntity
import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergerTest {
    private fun item(id: String, updated: Long, deleted: Boolean = false) = FuturePlanEntity(id = id, title = "item-$updated", targetEpochDay = 1, updatedAt = updated, isDeleted = deleted)
    @Test fun syncPreservesHabitOptInAndCountsLinkedBackfillOnlyOnce() {
        val habit = TodoItemEntity(id = "task", title = "阅读", type = "HABIT", updatedAt = 1)
        val linked = FocusRecordEntity(id = "linked", todoId = habit.id, todoTitleSnapshot = habit.title,
            subTodoId = "child", subTodoTitleSnapshot = "第一章", startTimeMillis = 0, endTimeMillis = 61000,
            plannedDurationSec = 61, actualDurationSec = 61, focusDayEpochDay = 0, status = "MANUAL_BACKFILL")
        val old = SyncSnapshot(todos = listOf(habit), focusRecords = listOf(linked))
        val newer = old.copy(todos = listOf(habit.copy(habitGoalEnabled = true, updatedAt = 2)))
        val result = SyncMerger.merge(old, newer)
        assertTrue(result.todos.single().habitGoalEnabled)
        assertEquals(linked, result.focusRecords.single())
    }

    @Test fun newerTimestampWins() {
        val result = SyncMerger.merge(SyncSnapshot(futurePlans = listOf(item("a", 1))), SyncSnapshot(futurePlans = listOf(item("a", 2))))
        assertEquals("item-2", result.futurePlans.single().title)
    }
    @Test fun tombstoneWinsWhenTimestampsEqualAndOldDataCannotRevive() {
        val deleted = SyncMerger.merge(SyncSnapshot(futurePlans = listOf(item("a", 4, true))), SyncSnapshot(futurePlans = listOf(item("a", 4))))
        assertTrue(deleted.futurePlans.single().isDeleted)
        val older = SyncMerger.merge(deleted, SyncSnapshot(futurePlans = listOf(item("a", 3))))
        assertTrue(older.futurePlans.single().isDeleted)
    }
    @Test fun nonConflictingRowsAreRetained() {
        val merged = SyncMerger.merge(SyncSnapshot(futurePlans = listOf(item("a", 1))), SyncSnapshot(futurePlans = listOf(item("b", 1))))
        assertEquals(setOf("a", "b"), merged.futurePlans.map { it.id }.toSet())
    }

    @Test fun mergedActiveChildrenDetermineParentStatusWithoutOverwritingVersion() {
        val parent = TodoItemEntity(id = "p", title = "复习", updatedAt = 10)
        val child = SubTodoItemEntity(id = "a", todoId = "p", title = "听力", updatedAt = 11)
        val removed = child.copy(id = "b", isDeleted = true, updatedAt = 30)
        val local = SyncSnapshot(todos = listOf(parent), subtodos = listOf(child, removed))
        val remote = SyncSnapshot(subtodos = listOf(child.copy(isCompleted = true, updatedAt = 20)))
        val done = SyncMerger.merge(local, remote)
        assertEquals(parent.copy(isCompleted = true, completedAt = 20), done.todos.single())
        assertEquals(done.todos, SyncMerger.merge(remote, local).todos)
        val reopened = SyncMerger.merge(done, SyncSnapshot(subtodos = listOf(child.copy(updatedAt = 25))))
        assertEquals(parent, reopened.todos.single())
        assertEquals(reopened.todos, SyncMerger.merge(reopened, remote).todos)
    }

    @Test fun independentlyMergedGoalsPreserveManualInputAndUseActiveChildTotal() {
        val parent = TodoItemEntity(id = "p", title = "复习", type = "GOAL", updatedAt = 10,
            manualGoalEnabled = true, goalTargetMinutes = 120, goalInputUnit = "HOUR")
        val child = SubTodoItemEntity(id = "a", todoId = parent.id, title = "听力", updatedAt = 20,
            goalTargetMinutes = 150, goalInputUnit = "MINUTE")
        val local = SyncSnapshot(todos = listOf(parent), subtodos = listOf(
            child.copy(updatedAt = 5, goalTargetMinutes = 60, goalInputUnit = "HOUR"),
            child.copy(id = "b", isDeleted = true),
        ))
        val remote = SyncSnapshot(todos = listOf(parent.copy(updatedAt = 5, manualGoalEnabled = false)),
            subtodos = listOf(child))
        for (merged in listOf(SyncMerger.merge(local, remote), SyncMerger.merge(remote, local))) {
            assertEquals(parent, merged.todos.single())
            assertEquals(child, merged.subtodos.single { !it.isDeleted })
            val goal = merged.todos.single().resolveGoal(merged.subtodos)
            assertEquals(120, goal.manualMinutes)
            assertEquals(30L, goal.shortfall)
            assertEquals(150L, goal.effectiveMinutes)
        }
    }

    @Test fun latestLetterAndPomodoroCountersSurviveMerge() {
        val task = com.bananaclock.app.data.local.entity.TodoItemEntity(id = "task", title = "写作", updatedAt = 1)
        val letter = item("b", 3).copy(entryType = "LETTER", letterContent = "继续加油", paperStyle = "sky", openedAtMillis = 42)
        val newer = task.copy(updatedAt = 4, targetPomodoros = 6, completedPomodoros = 3)
        val merged = SyncMerger.merge(SyncSnapshot(todos = listOf(task), futurePlans = listOf(letter)),
            SyncSnapshot(todos = listOf(newer), futurePlans = listOf(item("b", 2))))
        assertEquals(newer, merged.todos.single())
        assertEquals(letter, merged.futurePlans.single())
    }
}
