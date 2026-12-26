package com.bananaclock.app.feature.stats

import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BackfillTasksTest {
    private val folder = TodoCollectionEntity(id = "f", name = "学习")
    private val parent = TodoItemEntity(id = "a", title = "English", isCompleted = true, collectionId = folder.id)
    private val other = TodoItemEntity(id = "b", title = parent.title)
    private val child = SubTodoItemEntity(id = "c", title = "阅读", todoId = parent.id, isCompleted = true)
    private val link = BackfillLink(parent.id, child.id, folder.id)
    private val record = FocusRecordEntity(
        todoTitleSnapshot = "手填", subTodoTitleSnapshot = "另一项", startTimeMillis = 0, endTimeMillis = 45_000,
        plannedDurationSec = 45, actualDurationSec = 45, focusDayEpochDay = 0, status = "MANUAL_BACKFILL",
    )

    @Test fun searchKeepsCompletedAndSeparatesSameTitlesByIdAndCollection() {
        val tasks = BackfillTasks(
            listOf(parent, other, other.copy(id = "deleted", isDeleted = true)),
            listOf(child, child.copy(id = "deleted", isDeleted = true)),
        )
        assertEquals(listOf(parent, other), tasks.search(" eng ", null))
        assertEquals(setOf(parent.title), tasks.duplicateTitles)
        assertEquals(listOf(parent), tasks.search("", folder.id))
        assertEquals(listOf(other), tasks.search("", ""))
        assertEquals(listOf(child), tasks.byParent[parent.id])
    }

    @Test fun explicitLinkUsesCurrentSnapshotsAndKeepsSeconds() {
        val resolved = link.applyTo(record, parent.copy(title = "英语"), child, folder)
        assertEquals(parent.id, resolved.todoId)
        assertEquals("英语", resolved.todoTitleSnapshot)
        assertEquals(child.id, resolved.subTodoId)
        assertEquals(child.title, resolved.subTodoTitleSnapshot)
        assertEquals(folder.id, resolved.collectionId)
        assertEquals(folder.name, resolved.collectionNameSnapshot)
        assertEquals(45L, resolved.actualDurationSec)
    }

    @Test fun parentOnlyInDefaultCollectionDiscardsFreeformChild() {
        val resolved = BackfillLink(other.id, null, "").applyTo(record, other, null, null)
        assertEquals(other.id, resolved.todoId)
        assertNull(resolved.subTodoId)
        assertNull(resolved.subTodoTitleSnapshot)
        assertNull(resolved.collectionId)
        assertEquals("默认待办集", resolved.collectionNameSnapshot)
    }

    @Test fun staleOrMismatchedIdsNeverFallBackToFreeformOrParentOnly() {
        fun stale(p: TodoItemEntity? = parent, c: SubTodoItemEntity? = child, f: TodoCollectionEntity? = folder) {
            assertThrows(StaleBackfillLink::class.java) { link.applyTo(record, p, c, f) }
        }
        stale(p = null)
        stale(p = parent.copy(isDeleted = true))
        stale(p = parent.copy(collectionId = null))
        stale(p = parent.copy(id = other.id))
        stale(c = null)
        stale(c = child.copy(isDeleted = true))
        stale(c = child.copy(todoId = other.id))
        stale(c = child.copy(id = "replacement"))
        stale(f = null)
        stale(f = folder.copy(isDeleted = true))
    }
}
