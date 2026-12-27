package com.bananaclock.app.core.util

import com.bananaclock.app.data.local.entity.SubTodoItemEntity

fun TaskDurations.progress(parentId: String, child: SubTodoItemEntity, liveSeconds: Long = 0L): TaskProgress {
    val goalSeconds = child.goalTargetMinutes
        ?.takeIf { it in 1..MAX_GOAL_MINUTES }
        ?.times(60L)
    return TaskProgress((seconds(parentId, child.id) + liveSeconds).coerceAtLeast(0L), goalSeconds)
}
