package com.bananaclock.app.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bananaclock.app.data.local.entity.TodoItemEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HabitGoalMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, BananaClockDatabase::class.java)

    @Test
    fun upgradeFromV3PreservesHabitWithoutEnablingLegacyTarget() {
        val name = "habit-goal-migration-test.db"
        helper.createDatabase(name, 3).use { db -> db.execSQL(INSERT_LEGACY_HABIT) }

        helper.runMigrationsAndValidate(name, 4, true, MIGRATION_3_4).use { db ->
            db.query("SELECT goalTargetMinutes, habitGoalEnabled, accumulatedMinutes, streakCount FROM todo_items WHERE id = 'habit'").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(600, row.getInt(0))
                assertEquals(0, row.getInt(1))
                assertEquals(42, row.getInt(2))
                assertEquals(3, row.getInt(3))
            }
        }
    }

    @Test
    fun freshDatabaseDefaultsGoalsOffAndPersistsExplicitOptIn() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, BananaClockDatabase::class.java).build()
        try {
            val dao = db.todoItemDao()
            // Omit the flag to exercise the SQL default independently of Kotlin's default.
            db.openHelper.writableDatabase.execSQL(INSERT_LEGACY_HABIT)
            assertFalse(requireNotNull(dao.getById("habit")).habitGoalEnabled)

            val habit = TodoItemEntity(id = "new", title = "阅读", type = "HABIT")
            dao.upsert(habit)
            assertFalse(requireNotNull(dao.getById(habit.id)).habitGoalEnabled)
            val enabled = habit.copy(habitGoalEnabled = true, goalTargetMinutes = 30)
            dao.upsert(enabled)
            assertEquals(enabled, dao.getById(habit.id))
        } finally {
            db.close()
        }
    }

    private companion object {
        const val INSERT_LEGACY_HABIT = """
            INSERT INTO todo_items (
                id, title, note, type, timingMode, defaultDurationMinutes, customBreakMinutes,
                repeatRuleJson, isPinned, isCompleted, streakCount, bestStreakCount,
                goalTargetMinutes, accumulatedMinutes, taskWhitelistPackagesJson, sortOrder, updatedAt, isDeleted
            ) VALUES ('habit', '阅读', '', 'HABIT', 'COUNTDOWN', 25, 5,
                'NONE', 0, 0, 3, 4, 600, 42, '[]', 0, 123, 0)
        """
    }
}
