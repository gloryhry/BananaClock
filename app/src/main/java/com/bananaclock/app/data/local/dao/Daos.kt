package com.bananaclock.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.bananaclock.app.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao interface TodoCollectionDao {
    @Query("UPDATE todo_collections SET isDeleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM todo_collections WHERE isDeleted = 0 AND isArchived = 0 ORDER BY sortOrder, name") fun observeAll(): Flow<List<TodoCollectionEntity>>
    @Query("SELECT * FROM todo_collections ORDER BY sortOrder") suspend fun getAllRaw(): List<TodoCollectionEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: TodoCollectionEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<TodoCollectionEntity>)
    @Query("SELECT * FROM todo_collections WHERE id = :id LIMIT 1") suspend fun get(id: String): TodoCollectionEntity?
}
@Dao interface TodoItemDao {
    @Query("UPDATE todo_items SET completedPomodoros = completedPomodoros + 1, updatedAt = :now WHERE id = :id AND isDeleted = 0")
    suspend fun incrementCompletedPomodoros(id: String, now: Long = System.currentTimeMillis())
    @Query("UPDATE todo_items SET sortOrder = :sortOrder, updatedAt = :now WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM todo_items WHERE isDeleted = 0 ORDER BY isPinned DESC, sortOrder, updatedAt DESC")
    suspend fun getActiveTodosSnapshot(): List<TodoItemEntity>
    @Query("SELECT * FROM todo_items WHERE id = :id AND isDeleted = 0 LIMIT 1")
    suspend fun getById(id: String): TodoItemEntity?
    @Query("SELECT * FROM todo_items WHERE id = :id AND isDeleted = 0 LIMIT 1")
    fun observeById(id: String): Flow<TodoItemEntity?>
    @Query("UPDATE todo_items SET collectionId = NULL, updatedAt = :now WHERE collectionId = :collectionId AND isDeleted = 0")
    suspend fun clearCollection(collectionId: String, now: Long = System.currentTimeMillis())
    @Query("UPDATE todo_items SET accumulatedMinutes = accumulatedMinutes + :minutes, updatedAt = :now WHERE id = :id AND isDeleted = 0 AND type = 'GOAL'")
    suspend fun addAccumulatedMinutes(id: String, minutes: Int, now: Long = System.currentTimeMillis())
    @Query("UPDATE todo_items SET isPinned = NOT isPinned, updatedAt = :now WHERE id = :id AND isDeleted = 0")
    suspend fun togglePin(id: String, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM todo_items WHERE isDeleted = 0 ORDER BY isPinned DESC, sortOrder, updatedAt DESC") fun observeAll(): Flow<List<TodoItemEntity>>
    @Query("SELECT * FROM todo_items WHERE isDeleted = 0 AND collectionId = :collectionId ORDER BY isPinned DESC, sortOrder, updatedAt DESC") fun observeByCollection(collectionId: String): Flow<List<TodoItemEntity>>
    @Query("SELECT * FROM todo_items ORDER BY updatedAt") suspend fun getAllRaw(): List<TodoItemEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: TodoItemEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<TodoItemEntity>)
    @Query("UPDATE todo_items SET isCompleted = :completed, completedAt = :completedAt, updatedAt = :updatedAt WHERE id = :id") suspend fun setCompleted(id: String, completed: Boolean, completedAt: Long?, updatedAt: Long = System.currentTimeMillis())
    @Query("UPDATE todo_items SET isDeleted = 1, updatedAt = :now WHERE id = :id") suspend fun softDelete(id: String, now: Long = System.currentTimeMillis())
}
@Dao interface SubTodoDao {
    @Query("SELECT * FROM sub_todo_items WHERE id = :id AND isDeleted = 0 LIMIT 1")
    suspend fun getById(id: String): SubTodoItemEntity?
    @Query("SELECT * FROM sub_todo_items WHERE isDeleted = 0 ORDER BY sortOrder, updatedAt, id")
    suspend fun getActiveSubTodosSnapshot(): List<SubTodoItemEntity>
    @Query("SELECT * FROM sub_todo_items WHERE todoId = :todoId AND isDeleted = 0 ORDER BY sortOrder, updatedAt, id")
    suspend fun getActiveForTodo(todoId: String): List<SubTodoItemEntity>
    @Query("SELECT * FROM sub_todo_items WHERE isDeleted = 0 ORDER BY sortOrder, updatedAt")
    fun observeAllActive(): Flow<List<SubTodoItemEntity>>
    @Query("UPDATE sub_todo_items SET isDeleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM sub_todo_items WHERE todoId = :todoId AND isDeleted = 0 ORDER BY sortOrder") fun observeForTodo(todoId: String): Flow<List<SubTodoItemEntity>>
    @Query("SELECT * FROM sub_todo_items ORDER BY updatedAt") suspend fun getAllRaw(): List<SubTodoItemEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: SubTodoItemEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<SubTodoItemEntity>)
}

data class TaskDurationRow(val todoId: String, val subTodoId: String?, val totalSeconds: Long)

// Use record IDs for attribution even if a child has since been removed or renamed.
private const val TASK_DURATIONS = """SELECT todoId, subTodoId, SUM(actualDurationSec) AS totalSeconds
    FROM focus_records WHERE isDeleted = 0 AND todoId IS NOT NULL AND todoId != '' AND actualDurationSec > 0"""
private const val GROUP_BY_TASK = " GROUP BY todoId, subTodoId"

@Dao interface FocusRecordDao {
    @Query(TASK_DURATIONS + GROUP_BY_TASK)
    fun observeTaskDurations(): Flow<List<TaskDurationRow>>
    @Query(TASK_DURATIONS + " AND todoId = :parentId AND id != :currentRecordId" + GROUP_BY_TASK)
    fun observeTaskHistory(parentId: String, currentRecordId: String): Flow<List<TaskDurationRow>>

    @Query("SELECT * FROM focus_records WHERE isDeleted = 0 AND startTimeMillis >= :sinceMillis ORDER BY startTimeMillis DESC")
    suspend fun getRecordsSince(sinceMillis: Long): List<FocusRecordEntity>
    @Query("UPDATE focus_records SET insightNote = :note, updatedAt = :now WHERE id = :id AND isDeleted = 0")
    suspend fun updateNote(id: String, note: String, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM focus_records WHERE isDeleted = 0 ORDER BY startTimeMillis DESC") fun observeAll(): Flow<List<FocusRecordEntity>>
    @Query("SELECT * FROM focus_records ORDER BY updatedAt") suspend fun getAllRaw(): List<FocusRecordEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: FocusRecordEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<FocusRecordEntity>)
    @Query("""UPDATE focus_records SET todoTitleSnapshot = :newTitle, updatedAt = :now
        WHERE todoTitleSnapshot = :oldTitle AND (subTodoTitleSnapshot IS NULL OR TRIM(subTodoTitleSnapshot) = '')
        AND isDeleted = 0""")
    suspend fun renameParentOnlySnapshot(oldTitle: String, newTitle: String, now: Long = System.currentTimeMillis())
    @Query("""UPDATE focus_records SET todoTitleSnapshot = :newParentTitle, subTodoTitleSnapshot = :newSubTitle,
        subTodoId = CASE WHEN :newSubTitle IS NULL THEN NULL ELSE subTodoId END, updatedAt = :now
        WHERE todoTitleSnapshot = :oldParentTitle AND subTodoTitleSnapshot = :oldSubTitle AND isDeleted = 0""")
    suspend fun renameSubTaskSnapshot(oldParentTitle: String, oldSubTitle: String, newParentTitle: String,
                                      newSubTitle: String?, now: Long = System.currentTimeMillis())
    @Query("UPDATE focus_records SET isDeleted = 1, updatedAt = :now WHERE id = :id") suspend fun softDelete(id: String, now: Long = System.currentTimeMillis())
}
@Dao interface LockScheduleDao {
    @Query("SELECT * FROM lock_schedules WHERE isDeleted = 0 ORDER BY startMinutesOfDay") fun observeAll(): Flow<List<LockScheduleEntity>>
    @Query("SELECT * FROM lock_schedules WHERE isDeleted = 0 AND isEnabled = 1") suspend fun getEnabled(): List<LockScheduleEntity>
    @Query("SELECT * FROM lock_schedules ORDER BY updatedAt") suspend fun getAllRaw(): List<LockScheduleEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: LockScheduleEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<LockScheduleEntity>)
}
@Dao interface FuturePlanDao {
    @Query("SELECT * FROM future_plans WHERE isDeleted = 0 AND entryType = 'COUNTDOWN' AND isCompleted = 0 ORDER BY isCountdownPinned DESC, targetEpochDay LIMIT 1")
    suspend fun getPinnedCountdownSnapshot(): FuturePlanEntity?
    @Query("SELECT * FROM future_plans WHERE isDeleted = 0 ORDER BY isCountdownPinned DESC, targetEpochDay") fun observeAll(): Flow<List<FuturePlanEntity>>
    @Query("SELECT * FROM future_plans ORDER BY updatedAt") suspend fun getAllRaw(): List<FuturePlanEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: FuturePlanEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<FuturePlanEntity>)
}
@Dao interface SleepCheckinDao {
    @Query("SELECT * FROM sleep_checkins WHERE isDeleted = 0 ORDER BY actualTimeMillis DESC") fun observeAll(): Flow<List<SleepCheckinEntity>>
    @Query("SELECT * FROM sleep_checkins ORDER BY updatedAt") suspend fun getAllRaw(): List<SleepCheckinEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: SleepCheckinEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<SleepCheckinEntity>)
}
@Dao interface AchievementDao {
    @Query("SELECT * FROM achievement_unlocks WHERE isDeleted = 0 ORDER BY unlockedAtMillis DESC") fun observeAll(): Flow<List<AchievementUnlockEntity>>
    @Query("SELECT * FROM achievement_unlocks ORDER BY updatedAt") suspend fun getAllRaw(): List<AchievementUnlockEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: AchievementUnlockEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<AchievementUnlockEntity>)
}
@Dao interface StudyRoomDao {
    @Query("SELECT * FROM study_rooms WHERE isDeleted = 0 ORDER BY name") fun observeAll(): Flow<List<StudyRoomEntity>>
    @Query("SELECT * FROM study_rooms ORDER BY updatedAt") suspend fun getAllRaw(): List<StudyRoomEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: StudyRoomEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<StudyRoomEntity>)
}
@Dao interface StudyRoomMemberDao {
    @Query("SELECT * FROM study_room_members WHERE roomId = :roomId AND isDeleted = 0 ORDER BY todayFocusMinutes DESC") fun observeForRoom(roomId: String): Flow<List<StudyRoomMemberEntity>>
    @Query("SELECT * FROM study_room_members ORDER BY updatedAt") suspend fun getAllRaw(): List<StudyRoomMemberEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: StudyRoomMemberEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<StudyRoomMemberEntity>)
}
@Dao interface CustomMediaDao {
    @Query("UPDATE custom_media_assets SET isDeleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long = System.currentTimeMillis())
    @Query("SELECT * FROM custom_media_assets WHERE isDeleted = 0 ORDER BY createdAt DESC") fun observeAll(): Flow<List<CustomMediaAssetEntity>>
    @Query("SELECT * FROM custom_media_assets ORDER BY updatedAt") suspend fun getAllRaw(): List<CustomMediaAssetEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(item: CustomMediaAssetEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(items: List<CustomMediaAssetEntity>)
}
