package com.bananaclock.app.core.util

import com.bananaclock.app.core.model.FocusTarget
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity

data class TaskUnitCounts(val pending: Int, val completed: Int, val total: Int)

fun formatTaskWithSubtask(parentTitle: String, subTodoTitle: String?): String {
    val parent = parentTitle.trim().ifEmpty { "自由专注" }
    val sub = subTodoTitle?.trim().orEmpty()
    return if (sub.isEmpty()) parent else "$parent · $sub"
}

private fun Map<String, List<SubTodoItemEntity>>.activeChildren(id: String) =
    get(id).orEmpty().filter { !it.isDeleted && it.todoId == id }

/** A parent contributes one unit only when it has no active children. */
fun countTaskUnits(
    tasks: List<TodoItemEntity>, subTodosByParent: Map<String, List<SubTodoItemEntity>>,
): TaskUnitCounts {
    var total = 0
    var completed = 0
    for (task in tasks) {
        if (task.isDeleted) continue
        val children = subTodosByParent.activeChildren(task.id)
        if (children.isEmpty()) {
            total++
            if (task.isCompleted) completed++
        } else {
            total += children.size
            completed += children.count { it.isCompleted }
        }
    }
    return TaskUnitCounts(total - completed, completed, total)
}

private val childOrder = compareBy<SubTodoItemEntity> { it.sortOrder }.thenBy { it.updatedAt }.thenBy { it.id }

fun expandPendingFocusTargets(
    tasks: List<TodoItemEntity>, subTodosByParent: Map<String, List<SubTodoItemEntity>>,
): List<FocusTarget> = buildList {
    for (task in tasks) {
        if (task.isDeleted) continue
        val children = subTodosByParent.activeChildren(task.id)
        if (children.isEmpty()) {
            if (!task.isCompleted) add(FocusTarget(task))
        } else {
            for (child in children.sortedWith(childOrder)) {
                if (!child.isCompleted) add(FocusTarget(task, child))
            }
        }
    }
}
