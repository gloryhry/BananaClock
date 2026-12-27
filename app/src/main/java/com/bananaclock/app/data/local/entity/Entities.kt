package com.bananaclock.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "todo_collections")
data class TodoCollectionEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val name: String, val colorHex: String = "#FFD166",
    val iconKey: String = "banana", val sortOrder: Int = 0, val isArchived: Boolean = false,
    val backgroundPosterKey: String? = null, val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)

@Serializable
@Entity(tableName = "todo_items")
data class TodoItemEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val collectionId: String? = null, val title: String,
    val note: String = "", val type: String = "NORMAL", val timingMode: String = "COUNTDOWN",
    val defaultDurationMinutes: Int = 25, val customBreakMinutes: Int = 5, val repeatRuleJson: String = "NONE",
    val reminderTimeMinutes: Int? = null, val isPinned: Boolean = false, val isCompleted: Boolean = false,
    val completedAt: Long? = null, val streakCount: Int = 0, val bestStreakCount: Int = 0,
    val goalTargetMinutes: Int = 600, val accumulatedMinutes: Int = 0, val deadlineEpochDay: Long? = null,
    val taskWhitelistPackagesJson: String = "[]", val customBackgroundUri: String? = null, val sortOrder: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
    @ColumnInfo(defaultValue = "1") val targetPomodoros: Int = 1,
    @ColumnInfo(defaultValue = "0") val completedPomodoros: Int = 0,
    @ColumnInfo(defaultValue = "0") val habitGoalEnabled: Boolean = false,
    // Null is the legacy format: only goals and opted-in habits had a target.
    val manualGoalEnabled: Boolean? = null,
    val goalInputUnit: String? = null,
)

@Serializable
@Entity(tableName = "sub_todo_items")
data class SubTodoItemEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val todoId: String, val title: String,
    val isCompleted: Boolean = false, val sortOrder: Int = 0, val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
    val goalTargetMinutes: Int? = null,
    val goalInputUnit: String? = null,
)

@Serializable
@Entity(tableName = "focus_records")
data class FocusRecordEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val todoId: String? = null, val todoTitleSnapshot: String,
    val collectionId: String? = null, val collectionNameSnapshot: String = "默认待办集", val timingMode: String = "COUNTDOWN",
    val startTimeMillis: Long, val endTimeMillis: Long, val plannedDurationSec: Long, val actualDurationSec: Long,
    val focusDayEpochDay: Long, val status: String = "COMPLETED", val interruptionReason: String? = null,
    val insightNote: String = "", val isStrictMode: Boolean = false, val whiteNoiseKey: String? = null,
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
    val subTodoId: String? = null, val subTodoTitleSnapshot: String? = null,
)

@Serializable
@Entity(tableName = "lock_schedules")
data class LockScheduleEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val name: String, val startMinutesOfDay: Int,
    val endMinutesOfDay: Int, val daysOfWeekMask: Int, val isEnabled: Boolean = true, val strictMode: Boolean = false,
    val allowGlobalWhitelist: Boolean = true, val customWhitelistJson: String = "[]",
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)

@Serializable
@Entity(tableName = "future_plans")
data class FuturePlanEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val title: String, val note: String = "",
    val category: String = "其他", val targetEpochDay: Long, val isCountdownPinned: Boolean = false,
    val colorHex: String = "#FFD166", val reminderEnabled: Boolean = false, val isCompleted: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
    @ColumnInfo(defaultValue = "'COUNTDOWN'") val entryType: String = "COUNTDOWN",
    @ColumnInfo(defaultValue = "''") val letterContent: String = "",
    @ColumnInfo(defaultValue = "'warm'") val paperStyle: String = "warm",
    val openedAtMillis: Long? = null,
)

@Serializable
@Entity(tableName = "sleep_checkins")
data class SleepCheckinEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val epochDay: Long, val type: String,
    val actualTimeMillis: Long, val targetMinutesOfDay: Int, val isBackfilled: Boolean = false, val note: String = "",
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)

@Serializable
@Entity(tableName = "achievement_unlocks")
data class AchievementUnlockEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val badgeId: String, val unlockedAtMillis: Long,
    val progressValue: Long, val targetValue: Long, val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)

@Serializable
@Entity(tableName = "study_rooms")
data class StudyRoomEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val name: String, val joinCode: String,
    val slogan: String = "今天也要专注一点", val category: String = "自习", val targetDailyMinutes: Int = 120,
    val maxMembers: Int = 20, val isJoined: Boolean = false, val createdBySelf: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)

@Serializable
@Entity(tableName = "study_room_members")
data class StudyRoomMemberEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val roomId: String, val displayName: String,
    val avatarSeed: Int = 0, val status: String = "IDLE", val currentTaskTitle: String = "",
    val todayFocusMinutes: Int = 0, val totalFocusMinutes: Int = 0, val isSelf: Boolean = false,
    val lastActiveMillis: Long = System.currentTimeMillis(), val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)

@Serializable
@Entity(tableName = "custom_media_assets")
data class CustomMediaAssetEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val type: String, val displayName: String,
    val localFilePath: String, val durationMillis: Long? = null, val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(), val isDeleted: Boolean = false,
)
