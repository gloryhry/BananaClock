package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.entity.SubTodoItemEntity

const val MAX_SUB_TODO_GOAL_MINUTES = 6_000_000

sealed interface SubTodoGoalInput {
    data object Clear : SubTodoGoalInput
    data object Invalid : SubTodoGoalInput
    data class Value(val minutes: Int) : SubTodoGoalInput
}

fun parseSubTodoGoalInput(raw: String): SubTodoGoalInput {
    if (raw.isBlank()) return SubTodoGoalInput.Clear
    val value = raw.trim().toIntOrNull()?.takeIf { it in 1..MAX_SUB_TODO_GOAL_MINUTES }
        ?: return SubTodoGoalInput.Invalid
    return SubTodoGoalInput.Value(value)
}

fun TaskDurations.progress(parentId: String, child: SubTodoItemEntity, liveSeconds: Long = 0L): TaskProgress {
    val goalSeconds = child.goalTargetMinutes
        ?.takeIf { it in 1..MAX_SUB_TODO_GOAL_MINUTES }
        ?.times(60L)
    return TaskProgress((seconds(parentId, child.id) + liveSeconds).coerceAtLeast(0L), goalSeconds)
}
