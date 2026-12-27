package com.bananaclock.app.data.repository

import com.bananaclock.app.core.util.manualGoalMinutes
import com.bananaclock.app.core.util.resolveGoal
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskGoalMergeTest {
    private val parent = TodoItemEntity(id = "p", title = "阅读", goalInputUnit = "MINUTE")
    private val first = SubTodoItemEntity(
        id = "a", todoId = parent.id, title = "第一章", updatedAt = 10, goalTargetMinutes = 30, goalInputUnit = "MINUTE",
    )

    @Test fun typeChangesDoNotEnableTheLegacyDefaultOrDiscardManualGoals() {
        val changed = parent.copy(type = "GOAL", goalInputUnit = "HOUR").withGoalFrom(parent)
        assertEquals(false, changed.manualGoalEnabled)
        assertNull(changed.manualGoalMinutes())
        val legacy = parent.copy(type = "HABIT", habitGoalEnabled = true, goalTargetMinutes = 90)
        val normal = parent.copy(goalInputUnit = "HOUR").withGoalFrom(legacy)
        assertEquals(90, normal.manualGoalMinutes())
        assertEquals("MINUTE", normal.goalInputUnit)
        assertEquals(600, parent.withGoalFrom(parent.copy(type = "GOAL")).manualGoalMinutes())
    }

    @Test fun mergesFreshGoalsAndConcurrentSiblingsBeforeCheckingTheLimit() {
        val latest = first.copy(goalTargetMinutes = 60, goalInputUnit = "HOUR", isCompleted = true, updatedAt = 20)
        val sibling = first.copy(id = "b", sortOrder = 1)
        val removed = first.copy(id = "c")
        val rows = listOf(latest, sibling, removed, first.copy(id = "d", todoId = "other"), first.copy(id = "e", isDeleted = true))
        val merged = mergeChildren(parent.id, rows.associateBy { it.id }, listOf(first.copy(title = "改名")),
            goalEditedChildIds = emptySet(), deletedChildIds = setOf(removed.id), now = 30)
        assertEquals(setOf(latest.copy(title = "改名", updatedAt = 30), sibling), merged.toSet())
        val goal = parent.copy(manualGoalEnabled = true, goalTargetMinutes = 75).resolveGoal(merged)
        assertEquals(90L, goal.childMinutes)
        assertEquals(15L, goal.shortfall)
    }

    @Test fun editedGoalAndUnitReplaceOldValuesTogetherIncludingAnExplicitClear() {
        val clear = first.copy(goalTargetMinutes = null, goalInputUnit = "HOUR")
        val new = first.copy(id = "b", sortOrder = 1)
        val merged = mergeChildren(parent.id, mapOf(first.id to first), listOf(clear, new),
            goalEditedChildIds = setOf(first.id), deletedChildIds = emptySet(), now = 40)
        assertEquals(listOf(clear.copy(updatedAt = 40), new.copy(updatedAt = 40)), merged)
        assertEquals(30L, parent.resolveGoal(merged).effectiveMinutes)
    }
}
