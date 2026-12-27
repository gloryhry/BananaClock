package com.bananaclock.app.feature.todo

import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubTodoEditTest {
    private val first = SubTodoItemEntity(id = "a", todoId = "parent", title = "阅读", updatedAt = 10)
    private val second = first.copy(id = "b", sortOrder = 1)
    private val children = mapOf(first.todoId to listOf(first, second))

    @Test fun renamesOnlyTheSelectedChildEvenWhenTitlesMatch() {
        val draft = second.copy(title = "  听力  ")
        assertEquals(second.copy(title = "听力"), editedSubTodo(draft, children))
    }

    @Test fun keepsCurrentCompletionAndOrderAfterListChanges() {
        val draft = second.copy(title = "精读")
        val current = second.copy(isCompleted = true, sortOrder = 0, updatedAt = 20)
        val reordered = mapOf(first.todoId to listOf(current, first.copy(sortOrder = 1)))
        assertEquals(current.copy(title = "精读"), editedSubTodo(draft, reordered))
    }

    @Test fun rejectsBlankNames() {
        assertNull(editedSubTodo(second.copy(title = " \t　"), children))
    }

    @Test fun doesNotRestoreMissingOrDeletedChildren() {
        assertNull(editedSubTodo(second, emptyMap()))
        assertNull(editedSubTodo(second, mapOf(first.todoId to listOf(first))))
        assertNull(editedSubTodo(second, mapOf(first.todoId to listOf(second.copy(isDeleted = true)))))
    }

    @Test fun rejectsChildrenThatNoLongerBelongToTheParent() {
        val moved = second.copy(todoId = "other")
        assertNull(editedSubTodo(second, mapOf(moved.todoId to listOf(moved))))
        assertNull(editedSubTodo(second, mapOf(first.todoId to listOf(moved))))
    }
}
