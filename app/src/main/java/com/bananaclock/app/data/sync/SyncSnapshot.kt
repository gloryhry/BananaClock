package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.*
import kotlinx.serialization.Serializable

@Serializable
data class SyncSnapshot(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val collections: List<TodoCollectionEntity> = emptyList(),
    val todos: List<TodoItemEntity> = emptyList(),
    val subtodos: List<SubTodoItemEntity> = emptyList(),
    val focusRecords: List<FocusRecordEntity> = emptyList(),
    val lockSchedules: List<LockScheduleEntity> = emptyList(),
    val futurePlans: List<FuturePlanEntity> = emptyList(),
    val sleepCheckins: List<SleepCheckinEntity> = emptyList(),
    val achievements: List<AchievementUnlockEntity> = emptyList(),
    val studyRooms: List<StudyRoomEntity> = emptyList(),
    val studyRoomMembers: List<StudyRoomMemberEntity> = emptyList(),
    val mediaAssets: List<CustomMediaAssetEntity> = emptyList(),
)

object SyncMerger {
    fun <T> merge(local: List<T>, remote: List<T>, id: (T) -> String, updatedAt: (T) -> Long, isDeleted: (T) -> Boolean, withDeleted: (T) -> T): List<T> {
        val result = linkedMapOf<String, T>()
        (local + remote).forEach { incoming ->
            val key = id(incoming)
            val current = result[key]
            if (current == null || updatedAt(incoming) > updatedAt(current)) result[key] = incoming
            else if (updatedAt(incoming) == updatedAt(current) && (isDeleted(incoming) || isDeleted(current))) result[key] = withDeleted(current)
        }
        return result.values.toList()
    }

    fun merge(local: SyncSnapshot, remote: SyncSnapshot): SyncSnapshot {
        val todos = merge(local.todos, remote.todos, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) }
        val subtodos = merge(local.subtodos, remote.subtodos, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) }
        val byParent = subtodos.filterNot { it.isDeleted }.groupBy { it.todoId }
        // Parent and child rows merge independently. Derive the status without changing the winning timestamp.
        val reconciled = todos.map { task ->
            val active = byParent[task.id].orEmpty()
            if (task.isDeleted || active.isEmpty()) return@map task
            val done = active.all { it.isCompleted }
            if (task.isCompleted == done) task else task.copy(
                isCompleted = done,
                completedAt = if (done) task.completedAt ?: maxOf(task.updatedAt, active.maxOf { it.updatedAt }) else null,
            )
        }
        return SyncSnapshot(
            schemaVersion = maxOf(local.schemaVersion, remote.schemaVersion), exportedAt = maxOf(local.exportedAt, remote.exportedAt),
            collections = merge(local.collections, remote.collections, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            todos = reconciled,
            subtodos = subtodos,
            focusRecords = merge(local.focusRecords, remote.focusRecords, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            lockSchedules = merge(local.lockSchedules, remote.lockSchedules, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            futurePlans = merge(local.futurePlans, remote.futurePlans, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            sleepCheckins = merge(local.sleepCheckins, remote.sleepCheckins, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            achievements = merge(local.achievements, remote.achievements, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            studyRooms = merge(local.studyRooms, remote.studyRooms, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            studyRoomMembers = merge(local.studyRoomMembers, remote.studyRoomMembers, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
            mediaAssets = merge(local.mediaAssets, remote.mediaAssets, { it.id }, { it.updatedAt }, { it.isDeleted }) { it.copy(isDeleted = true) },
        )
    }
}
