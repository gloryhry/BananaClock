package com.bananaclock.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskGoalMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), BananaClockDatabase::class.java)

    @Test fun upgradeFromV5KeepsOriginalTargetsAndLeavesNewFieldsInLegacyMode() {
        val name = "task-goal-v6.db"
        helper.createDatabase(name, 5).use { db ->
            db.execSQL("""INSERT INTO todo_items (
                id, title, note, type, timingMode, defaultDurationMinutes, customBreakMinutes,
                repeatRuleJson, isPinned, isCompleted, streakCount, bestStreakCount,
                goalTargetMinutes, accumulatedMinutes, taskWhitelistPackagesJson, sortOrder, updatedAt, isDeleted
            ) VALUES ('p','阅读','','NORMAL','COUNTDOWN',25,5,'NONE',0,0,0,0,600,42,'[]',0,123,0)""")
            db.execSQL("""INSERT INTO sub_todo_items (id,todoId,title,isCompleted,sortOrder,updatedAt,isDeleted,goalTargetMinutes)
                VALUES ('c','p','听力',1,0,456,0,90)""")
        }
        helper.runMigrationsAndValidate(name, 6, true, MIGRATION_5_6).use { db ->
            db.query("SELECT manualGoalEnabled,goalInputUnit,goalTargetMinutes,accumulatedMinutes,updatedAt FROM todo_items WHERE id='p'").use {
                assertTrue(it.moveToFirst())
                assertTrue(it.isNull(0)); assertTrue(it.isNull(1))
                assertEquals(600, it.getInt(2)); assertEquals(42, it.getInt(3)); assertEquals(123, it.getInt(4))
            }
            db.query("SELECT goalInputUnit,goalTargetMinutes,isCompleted,updatedAt FROM sub_todo_items WHERE id='c'").use {
                assertTrue(it.moveToFirst()); assertTrue(it.isNull(0))
                assertEquals(90, it.getInt(1)); assertEquals(1, it.getInt(2)); assertEquals(456, it.getInt(3))
            }
        }
    }
}
