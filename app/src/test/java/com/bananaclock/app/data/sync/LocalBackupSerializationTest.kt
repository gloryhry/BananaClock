package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.FuturePlanEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBackupSerializationTest {
    private val json = Json { encodeDefaults = true }
    @Test fun legacyHabitAndExplicitTenHourGoalAreDistinct() {
        val legacy = """{"todos":[{"id":"habit","title":"阅读","type":"HABIT","goalTargetMinutes":600}]}"""
        val old = json.decodeFromString<SyncSnapshot>(legacy)
        assertEquals(false, old.todos.single().habitGoalEnabled)
        val current = old.copy(todos = listOf(old.todos.single().copy(habitGoalEnabled = true)))
        assertEquals(current, json.decodeFromString<SyncSnapshot>(json.encodeToString(current)))
    }

    @Test fun snapshotRoundTripsWithDefaults() {
        val snapshot = SyncSnapshot(futurePlans = listOf(FuturePlanEntity(id = "1", title = "考试", targetEpochDay = 100)))
        val restored = json.decodeFromString<SyncSnapshot>(json.encodeToString(snapshot))
        assertEquals(snapshot.schemaVersion, restored.schemaVersion)
        assertEquals("考试", restored.futurePlans.single().title)
        assertTrue(restored.todos.isEmpty())
    }

    @Test fun legacyFocusRecordsAndSubtaskSnapshotsRoundTripTogether() {
        val legacy = """{"schemaVersion":1,"focusRecords":[{"id":"old","todoId":"p","todoTitleSnapshot":"英语",
            "startTimeMillis":1000,"endTimeMillis":61000,"plannedDurationSec":60,"actualDurationSec":60,
            "focusDayEpochDay":0}]}"""
        val snapshot = json.decodeFromString<SyncSnapshot>(legacy)
        val old = snapshot.focusRecords.single()
        assertEquals(null, old.subTodoId)
        assertEquals(null, old.subTodoTitleSnapshot)
        val child = old.copy(id = "new", subTodoId = "s", subTodoTitleSnapshot = "听力")
        val combined = snapshot.copy(focusRecords = listOf(old, child))
        assertEquals(combined, json.decodeFromString<SyncSnapshot>(json.encodeToString(combined)))
    }

    @Test fun v1JsonUsesDefaultsAndRoundTripsNewFields() {
        val legacy = """{"schemaVersion":1,"todos":[{"id":"a","title":"阅读"}],
            "futurePlans":[{"id":"b","title":"考试","targetEpochDay":9876}]}"""
        val snapshot = json.decodeFromString<SyncSnapshot>(legacy)
        val task = snapshot.todos.single()
        val plan = snapshot.futurePlans.single()
        assertEquals(1, task.targetPomodoros)
        assertEquals(0, task.completedPomodoros)
        assertEquals("COUNTDOWN", plan.entryType)
        assertEquals("", plan.letterContent)
        assertEquals("warm", plan.paperStyle)
        assertEquals(null, plan.openedAtMillis)
        val updated = snapshot.copy(todos = listOf(task.copy(targetPomodoros = 4, completedPomodoros = 2)),
            futurePlans = listOf(plan.copy(entryType = "LETTER", letterContent = "未来的我", paperStyle = "mint", openedAtMillis = 10L)))
        assertEquals(updated, json.decodeFromString<SyncSnapshot>(json.encodeToString(updated)))
    }
}
