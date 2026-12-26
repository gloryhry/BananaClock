package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.dao.TaskDurationRow
import com.bananaclock.app.data.local.entity.TodoItemEntity

/** Each record contributes once to its parent, and optionally once to a child lookup. */
class TaskDurations private constructor(
    private val parents: Map<String, Long>,
    private val children: Map<Pair<String, String>, Long>,
) {
    fun seconds(parentId: String, childId: String? = null): Long =
        if (childId == null) parents[parentId] ?: 0L else children[parentId to childId] ?: 0L

    companion object {
        fun from(rows: List<TaskDurationRow>): TaskDurations {
            val parents = mutableMapOf<String, Long>()
            val children = mutableMapOf<Pair<String, String>, Long>()
            for (row in rows) {
                val parent = row.todoId
                parents[parent] = (parents[parent] ?: 0L) + row.totalSeconds
                row.subTodoId?.let { children[parent to it] = row.totalSeconds }
            }
            return TaskDurations(parents, children)
        }
    }
}

fun TodoItemEntity.focusGoalMinutes(): Int? = goalTargetMinutes.takeIf {
    it > 0 && (type == "GOAL" || (type == "HABIT" && habitGoalEnabled))
}

/** Round once, after summing seconds. One tenth of a minute is 6s; of an hour, 360s. */
fun taskDurationText(seconds: Long): String {
    if (seconds < 60) return "${seconds}秒"
    val minutes = (seconds + 3) / 6
    val hours = minutes >= 600
    val tenths = if (hours) (seconds + 180) / 360 else minutes
    val decimal = if (tenths % 10 == 0L) "" else ".${tenths % 10}"
    return "${tenths / 10}$decimal" + if (hours) "小时" else "分钟"
}

data class TaskProgress(val seconds: Long, val goalSeconds: Long?) {
    val reached: Boolean get() = goalSeconds != null && seconds >= goalSeconds
    val fraction: Float? get() = goalSeconds?.let { (seconds.toFloat() / it).coerceIn(0f, 1f) }

    fun label(): String {
        val elapsed = taskDurationText(seconds)
        val goal = goalSeconds ?: return elapsed
        val target = taskDurationText(goal)
        val status = when {
            reached -> " · 目标达成"
            elapsed == target -> " · 还差 ${taskDurationText(goal - seconds)}"
            else -> ""
        }
        return "$elapsed / $target$status"
    }
}

fun TaskDurations.progress(task: TodoItemEntity, liveSeconds: Long = 0L) =
    TaskProgress(seconds(task.id) + liveSeconds, task.focusGoalMinutes()?.times(60L))
