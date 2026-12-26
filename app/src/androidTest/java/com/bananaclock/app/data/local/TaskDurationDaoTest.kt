package com.bananaclock.app.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bananaclock.app.data.local.dao.TaskDurationRow
import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.feature.stats.BackfillLink
import com.bananaclock.app.feature.stats.StaleBackfillLink
import com.bananaclock.app.feature.stats.insertBackfill
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskDurationDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, BananaClockDatabase::class.java,
    ).build()
    private val dao = db.focusRecordDao()

    @After
    fun closeDatabase() = db.close()

    @Test
    fun groupsActualSecondsByRecordedIdsNotNamesOrCurrentChecklist() = runBlocking {
        db.subTodoDao().upsert(SubTodoItemEntity(id = "child", todoId = "b", title = "同名子任务"))
        dao.upsertAll(listOf(
            record("direct", "a", null, 11),
            record("first", "a", "child", 21),
            record("second", "a", "child", 32).copy(status = "INTERRUPTED", todoTitleSnapshot = "旧标题"),
            record("other-child", "a", "sibling", 43),
            record("other-parent", "b", "child", 54),
            record("backfill", "b", null, 65).copy(status = "MANUAL_BACKFILL"),
            record("unlinked", null, null, 76).copy(status = "MANUAL_BACKFILL"),
            record("orphan", null, "child", 87),
            record("empty-id", "", null, 12),
            record("zero", "a", "zero", 0),
            record("negative", "a", "child", -1),
            record("deleted", "a", "child", 98).copy(isDeleted = true),
        ))
        db.subTodoDao().softDelete("child")

        val rows = dao.observeTaskDurations().first()
        assertEquals(5, rows.size)
        assertEquals(
            setOf(
                TaskDurationRow("a", null, 11),
                TaskDurationRow("a", "child", 53),
                TaskDurationRow("a", "sibling", 43),
                TaskDurationRow("b", "child", 54),
                TaskDurationRow("b", null, 65),
            ),
            rows.toSet(),
        )
    }

    @Test
    fun historyIncludesOnlyThisParentAndExcludesCurrentSessionBeforeSumming() = runBlocking {
        dao.upsertAll(listOf(
            record("direct", "a", null, 15),
            record("previous", "a", "child", 20),
            record("current", "a", "child", 30),
            record("other", "b", "child", 40),
            record("deleted", "a", "child", 50).copy(isDeleted = true),
        ))

        val rows = dao.observeTaskHistory(parentId = "a", currentRecordId = "current").first()
        assertEquals(2, rows.size)
        assertEquals(setOf(TaskDurationRow("a", null, 15), TaskDurationRow("a", "child", 20)), rows.toSet())
    }

    @Test
    fun backfillUsesCurrentSnapshotsAndDoesNotLinkFreeTextByName() = runBlocking {
        db.todoItemDao().upsert(TodoItemEntity(id = "a", title = "阅读"))
        db.subTodoDao().upsert(SubTodoItemEntity(id = "child", todoId = "a", title = "第一章"))
        val draft = record("linked", null, null, 45).copy(status = "MANUAL_BACKFILL")
        db.insertBackfill(draft, BackfillLink("a", "child", ""))
        val freeText = draft.copy(id = "free", todoTitleSnapshot = "阅读", subTodoTitleSnapshot = "第一章")
        db.insertBackfill(freeText, null)

        val records = dao.getAllRaw().associateBy { it.id }
        assertEquals(freeText, records["free"])
        assertEquals(freeText.copy(id = "linked", todoId = "a", subTodoId = "child"), records["linked"])
        assertEquals(listOf(TaskDurationRow("a", "child", 45)), dao.observeTaskDurations().first())
    }

    @Test
    fun staleChildSelectionRejectsBackfillInsteadOfFallingBackToParent() = runBlocking {
        db.todoItemDao().upsert(TodoItemEntity(id = "a", title = "阅读"))
        db.subTodoDao().upsert(SubTodoItemEntity(id = "child", todoId = "a", title = "第一章"))
        val link = BackfillLink("a", "child", "")
        db.subTodoDao().softDelete("child")
        val draft = record("stale", null, null, 45).copy(status = "MANUAL_BACKFILL")
        val error = runCatching { db.insertBackfill(draft, link) }.exceptionOrNull()
        assertTrue(error is StaleBackfillLink)
        assertTrue(dao.getAllRaw().isEmpty())
    }

    @Test
    fun editsAndSoftDeletionRefreshTheSameObserver() = runBlocking {
        val original = record("session", "a", "child", 61)
        dao.upsert(original)
        withTimeout(10_000) {
            val changes = dao.observeTaskDurations().distinctUntilChanged().produceIn(this)
            try {
                assertEquals(61L, changes.receive().single().totalSeconds)
                dao.upsert(original.copy(actualDurationSec = 27, subTodoId = null, subTodoTitleSnapshot = null))
                val edited = changes.receive().single()
                assertNull(edited.subTodoId)
                assertEquals(27L, edited.totalSeconds)
                dao.softDelete(original.id)
                assertTrue(changes.receive().isEmpty())
            } finally {
                changes.cancel()
            }
        }
    }

    private fun record(id: String, parent: String?, child: String?, seconds: Long) = FocusRecordEntity(
        id = id, todoId = parent, subTodoId = child, todoTitleSnapshot = "同名任务",
        subTodoTitleSnapshot = child?.let { "同名子任务" }, startTimeMillis = 0, endTimeMillis = 120_000,
        focusDayEpochDay = 0, plannedDurationSec = 120, actualDurationSec = seconds,
    )
}
