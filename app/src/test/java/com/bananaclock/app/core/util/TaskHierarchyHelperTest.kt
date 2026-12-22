package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskHierarchyHelperTest {
    private val parent = TodoItemEntity(id = "p", title = "学习")
    private val standalone = TodoItemEntity(id = "t", title = "散步")
    private fun child(id: String, rank: Int = 0, done: Boolean = false) =
        SubTodoItemEntity(id = id, todoId = parent.id, title = id, sortOrder = rank, isCompleted = done, updatedAt = 0)

    @Test fun labelsKeepParentAndHandleBlankSnapshots() {
        assertEquals("学习 · 阅读", formatTaskWithSubtask(" 学习 ", " 阅读 "))
        assertEquals("学习", formatTaskWithSubtask(" 学习 ", null))
        assertEquals("学习", formatTaskWithSubtask("学习", "  "))
        assertEquals("自由专注", formatTaskWithSubtask("  ", null))
        assertEquals("自由专注 · 阅读", formatTaskWithSubtask("", "阅读"))
    }

    @Test fun standaloneCountsOnceEvenIfAllChildrenAreDeleted() {
        val tasks = listOf(parent, standalone.copy(isCompleted = true))
        val children = mapOf(parent.id to listOf(child("旧任务", done = true).copy(isDeleted = true)))
        assertEquals(TaskUnitCounts(1, 1, 2), countTaskUnits(tasks, emptyMap()))
        assertEquals(TaskUnitCounts(1, 1, 2), countTaskUnits(tasks, children))
        assertEquals("学习", expandPendingFocusTargets(tasks, children).single().displayTitle)
    }

    @Test fun pendingAndCompletedCountChildrenInsteadOfParent() {
        val tasks = listOf(parent, standalone)
        val rows = listOf(child("阅读"), child("听力"), child("写作"))
        for (done in 0..3) {
            val children = mapOf(parent.id to rows.mapIndexed { i, row -> row.copy(isCompleted = i < done) })
            val counts = countTaskUnits(tasks, children)
            assertEquals(TaskUnitCounts(4 - done, done, 4), counts)
            assertEquals(counts.pending, expandPendingFocusTargets(tasks, children).size)
        }
    }

    @Test fun finishedChecklistDoesNotFallBackToItsParent() {
        val children = mapOf(parent.id to listOf(child("阅读", done = true), child("移除").copy(isDeleted = true)))
        assertEquals(TaskUnitCounts(0, 1, 1), countTaskUnits(listOf(parent), children))
        assertTrue(expandPendingFocusTargets(listOf(parent), children).isEmpty())
    }

    @Test fun targetsRespectParentOrderThenChildRankTimeAndId() {
        val children = mapOf(parent.id to listOf(child("b", 1), child("a", 1), child("first"),
            child("old", 1).copy(updatedAt = -1), child("checked", done = true), child("gone").copy(isDeleted = true)))
        val tasks = listOf(standalone, parent.copy(isCompleted = true))
        val targets = expandPendingFocusTargets(tasks, children)
        assertEquals(listOf("t", "p:first", "p:old", "p:a", "p:b"), targets.map { it.key })
        assertEquals("学习 · first", targets[1].displayTitle)
        assertEquals(TaskUnitCounts(5, 1, 6), countTaskUnits(tasks, children))
    }

    @Test fun deletedParentsAndOrphansContributeNothing() {
        val tasks = listOf(parent.copy(isDeleted = true))
        val children = mapOf(parent.id to listOf(child("a")), "missing" to listOf(child("b").copy(todoId = "missing")))
        assertEquals(TaskUnitCounts(0, 0, 0), countTaskUnits(tasks, children))
        assertTrue(expandPendingFocusTargets(tasks, children).isEmpty())
    }
}
