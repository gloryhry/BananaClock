package com.bananaclock.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubTodoGoalMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), BananaClockDatabase::class.java)

    @Test fun addsNullableGoalWithoutChangingExistingSubtasks() {
        val name = "subtodo-goal-migration-test.db"
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("INSERT INTO sub_todo_items (id,todoId,title,isCompleted,sortOrder,updatedAt,isDeleted) VALUES ('child','parent','阅读',0,2,123,0)")
        }
        helper.runMigrationsAndValidate(name, 5, true, MIGRATION_4_5).use { db ->
            db.query("SELECT id,todoId,title,sortOrder,goalTargetMinutes FROM sub_todo_items WHERE id='child'").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals("child", row.getString(0)); assertEquals("parent", row.getString(1))
                assertEquals("阅读", row.getString(2)); assertEquals(2, row.getInt(3)); assertTrue(row.isNull(4))
            }
        }
    }
}
