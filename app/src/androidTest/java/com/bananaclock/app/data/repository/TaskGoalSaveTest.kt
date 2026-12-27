package com.bananaclock.app.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.service.TodoReminderManager
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskGoalSaveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, BananaClockDatabase::class.java).build()
    private val todos = db.todoItemDao()
    private val children = db.subTodoDao()
    private val repository = TodoRepository(db.todoCollectionDao(), todos, db, TodoReminderManager(context), context)
    private val parent = TodoItemEntity(
        id = "goal-test", title = "阅读", manualGoalEnabled = true, goalTargetMinutes = 60, goalInputUnit = "HOUR",
    )
    private val first = SubTodoItemEntity(id = "a", todoId = parent.id, title = "第一章", goalTargetMinutes = 30)
    private val second = first.copy(id = "b", title = "第二章", sortOrder = 1)

    @After fun closeDatabase() = db.close()

    @Test fun staleSnapshotCannotDropANewSiblingOrPartiallyCommitTheParent() = runBlocking {
        todos.upsert(parent)
        children.upsertAll(listOf(first, second))
        val draft = parent.copy(title = "新标题", goalTargetMinutes = 120, goalInputUnit = "MINUTE")
        val edited = first.copy(goalTargetMinutes = 45, goalInputUnit = "MINUTE")
        assertEquals(GoalSaveResult.Exceeded(75, 15), repository.saveTodo(
            draft, listOf(edited), setOf(first.id), updateGoal = false,
        ))
        assertEquals(parent, todos.getById(parent.id))
        assertEquals(listOf(first, second), children.getActiveForTodo(parent.id))

        assertEquals(GoalSaveResult.Saved, repository.saveTodo(
            draft, listOf(edited), setOf(first.id), updateGoal = false, deletedChildIds = setOf(second.id),
        ))
        val saved = checkNotNull(todos.getById(parent.id))
        assertEquals("新标题", saved.title)
        assertEquals(60, saved.goalTargetMinutes)
        assertEquals("HOUR", saved.goalInputUnit)
        assertNull(children.getById(second.id))
        assertEquals(45, children.getById(first.id)?.goalTargetMinutes)
        assertEquals("MINUTE", children.getById(first.id)?.goalInputUnit)
    }

    @Test fun parentOnlyEditsUseFreshChildrenAndNeverSilentlyExpandTheManualGoal() = runBlocking {
        todos.upsert(parent)
        children.upsertAll(listOf(first, second))
        assertEquals(GoalSaveResult.Exceeded(60, 1), repository.saveTodo(parent.copy(goalTargetMinutes = 59)))
        assertEquals(parent, todos.getById(parent.id))
        assertEquals(GoalSaveResult.Saved, repository.saveTodo(parent.copy(manualGoalEnabled = false, goalTargetMinutes = 0)))
        assertEquals(0, todos.getById(parent.id)?.goalTargetMinutes)
    }

    @Test fun individualEditsReplaceTheCurrentChildAndRespectFreshSiblingGoals() = runBlocking {
        todos.upsert(parent)
        val latest = first.copy(goalTargetMinutes = 20, goalInputUnit = "HOUR", isCompleted = true)
        children.upsertAll(listOf(latest, second))
        val draft = first.copy(title = "改名", goalTargetMinutes = 31, goalInputUnit = "MINUTE")
        assertEquals(GoalSaveResult.Exceeded(61, 1), repository.saveSubTodo(draft, updateGoal = true))
        assertEquals(latest, children.getById(first.id))
        assertEquals(GoalSaveResult.Saved, repository.saveSubTodo(draft))
        val renamed = checkNotNull(children.getById(first.id))
        assertEquals(latest.copy(title = "改名", updatedAt = renamed.updatedAt), renamed)
        assertEquals(GoalSaveResult.Saved, repository.saveSubTodo(draft.copy(goalTargetMinutes = 30), updateGoal = true))
        assertEquals("MINUTE", children.getById(first.id)?.goalInputUnit)
        assertEquals(30, children.getById(first.id)?.goalTargetMinutes)
    }

    @Test fun conflictRollsBackEvenThePendingMidnightReset() = runBlocking {
        val yesterday = LocalDate.now().minusDays(1)
        val repeated = parent.copy(repeatRuleJson = "DAILY", isCompleted = true, completedAt = 1L,
            deadlineEpochDay = yesterday.toEpochDay())
        val done = first.copy(isCompleted = true, goalTargetMinutes = 80)
        todos.upsert(repeated)
        children.upsert(done)
        assertEquals(GoalSaveResult.Exceeded(80, 20), repository.saveSubTodo(done.copy(title = "新标题")))
        assertEquals(GoalSaveResult.Exceeded(70, 10), repository.saveSubTodo(done.copy(goalTargetMinutes = 70), true))
        assertEquals(repeated, todos.getById(parent.id))
        assertEquals(done, children.getById(done.id))
    }

    @Test fun deletedRowsCannotBeRevivedByEitherEditor() = runBlocking {
        todos.upsert(parent)
        children.upsert(first.copy(isDeleted = true))
        assertEquals(GoalSaveResult.Stale, repository.saveSubTodo(first, updateGoal = true))
        assertEquals(GoalSaveResult.Stale, repository.saveTodo(parent, listOf(first)))
        assertNull(children.getById(first.id))
        todos.softDelete(parent.id)
        assertEquals(GoalSaveResult.Stale, repository.saveTodo(parent))
        assertNull(todos.getById(parent.id))
    }
}
