package com.bananaclock.app.data.local

import androidx.room.Database
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.RoomDatabase
import com.bananaclock.app.data.local.dao.*
import com.bananaclock.app.data.local.entity.*

@Database(
    entities = [TodoCollectionEntity::class, TodoItemEntity::class, SubTodoItemEntity::class, FocusRecordEntity::class,
        LockScheduleEntity::class, FuturePlanEntity::class, SleepCheckinEntity::class, AchievementUnlockEntity::class,
        StudyRoomEntity::class, StudyRoomMemberEntity::class, CustomMediaAssetEntity::class],
    version = 6, exportSchema = true,
)
abstract class BananaClockDatabase : RoomDatabase() {
    abstract fun todoCollectionDao(): TodoCollectionDao
    abstract fun todoItemDao(): TodoItemDao
    abstract fun subTodoDao(): SubTodoDao
    abstract fun focusRecordDao(): FocusRecordDao
    abstract fun lockScheduleDao(): LockScheduleDao
    abstract fun futurePlanDao(): FuturePlanDao
    abstract fun sleepCheckinDao(): SleepCheckinDao
    abstract fun achievementDao(): AchievementDao
    abstract fun studyRoomDao(): StudyRoomDao
    abstract fun studyRoomMemberDao(): StudyRoomMemberDao
    abstract fun customMediaDao(): CustomMediaDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE todo_items ADD COLUMN targetPomodoros INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE todo_items ADD COLUMN completedPomodoros INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE future_plans ADD COLUMN entryType TEXT NOT NULL DEFAULT 'COUNTDOWN'")
        db.execSQL("ALTER TABLE future_plans ADD COLUMN letterContent TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE future_plans ADD COLUMN paperStyle TEXT NOT NULL DEFAULT 'warm'")
        db.execSQL("ALTER TABLE future_plans ADD COLUMN openedAtMillis INTEGER")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE focus_records ADD COLUMN subTodoId TEXT")
        db.execSQL("ALTER TABLE focus_records ADD COLUMN subTodoTitleSnapshot TEXT")
        // Existing sessions have no reliable child attribution. Only reconcile live checklists.
        db.execSQL("""UPDATE todo_items SET isCompleted = 0, completedAt = NULL
            WHERE isDeleted = 0 AND id IN (
                SELECT todoId FROM sub_todo_items WHERE isDeleted = 0 AND isCompleted = 0
            )""")
        db.execSQL("""UPDATE todo_items SET isCompleted = 1, completedAt = COALESCE(completedAt, updatedAt)
            WHERE isDeleted = 0 AND id IN (
                SELECT todoId FROM sub_todo_items WHERE isDeleted = 0 GROUP BY todoId HAVING MIN(isCompleted) = 1
            )""")
    }
}

// Legacy habits also carry a default goalTargetMinutes of 600, but never opted in.
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE todo_items ADD COLUMN habitGoalEnabled INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sub_todo_items ADD COLUMN goalTargetMinutes INTEGER")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE todo_items ADD COLUMN manualGoalEnabled INTEGER")
        db.execSQL("ALTER TABLE todo_items ADD COLUMN goalInputUnit TEXT")
        db.execSQL("ALTER TABLE sub_todo_items ADD COLUMN goalInputUnit TEXT")
    }
}
