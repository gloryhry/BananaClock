package com.bananaclock.app.core.model

import com.bananaclock.app.core.util.formatTaskWithSubtask
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity

enum class TodoType { NORMAL, HABIT, GOAL }
enum class TimingMode { COUNTDOWN, COUNTUP, NO_TIMER }
enum class FocusStatus { COMPLETED, INTERRUPTED, MANUAL_BACKFILL }

enum class TimerPhase { FOCUS, BREAK }

data class FocusTarget(val task: TodoItemEntity, val subTodo: SubTodoItemEntity? = null) {
    val displayTitle: String get() = formatTaskWithSubtask(task.title, subTodo?.title)
    val key: String get() = subTodo?.let { "${task.id}:${it.id}" } ?: task.id
}

data class FocusChainItem(
    val taskId: String, val title: String, val collectionId: String?, val mode: TimingMode,
    val durationSeconds: Long, val breakSeconds: Long,
    val subTodoId: String? = null, val subTodoTitle: String? = null,
) {
    val displayTitle: String get() = formatTaskWithSubtask(title, subTodoTitle)
}

data class FocusCompletionSummary(
    val taskTitle: String, val elapsedSeconds: Long, val breakMinutes: Int,
    val hasNextInChain: Boolean, val nextTaskTitle: String? = null, val recordId: String? = null,
    val todoId: String? = null, val subTodoId: String? = null, val subTodoTitle: String? = null,
)

data class TimerState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val remainingSeconds: Long = 25 * 60L,
    val elapsedSeconds: Long = 0,
    val mode: TimingMode = TimingMode.COUNTDOWN,
    val taskTitle: String = "自由专注",
    val taskId: String? = null,
    val collectionId: String? = null,
    val startedAtMillis: Long = 0L,
    val plannedDurationSeconds: Long = 25 * 60L,
    val phase: TimerPhase = TimerPhase.FOCUS,
    val breakDurationSeconds: Long = 5 * 60L,
    val strictMode: Boolean = false,
    val chainQueue: List<FocusChainItem> = emptyList(),
    val chainIndex: Int = 0,
    val liveNote: String = "",
    val completedSummary: FocusCompletionSummary? = null,
    val parentTaskTitle: String = taskTitle,
    val focusRecordId: String = "",
    val subTodoId: String? = null,
    val subTodoTitle: String? = null,
) {
    val active: Boolean get() = running || paused || completedSummary != null
}
