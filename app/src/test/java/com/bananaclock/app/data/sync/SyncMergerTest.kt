package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.FuturePlanEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergerTest {
    private fun item(id: String, updated: Long, deleted: Boolean = false) = FuturePlanEntity(id = id, title = "item-$updated", targetEpochDay = 1, updatedAt = updated, isDeleted = deleted)
    @Test fun newerTimestampWins() {
        val result = SyncMerger.merge(SyncSnapshot(futurePlans = listOf(item("a", 1))), SyncSnapshot(futurePlans = listOf(item("a", 2))))
        assertEquals("item-2", result.futurePlans.single().title)
    }
    @Test fun tombstoneWinsWhenTimestampsEqualAndOldDataCannotRevive() {
        val deleted = SyncMerger.merge(SyncSnapshot(futurePlans = listOf(item("a", 4, true))), SyncSnapshot(futurePlans = listOf(item("a", 4))))
        assertTrue(deleted.futurePlans.single().isDeleted)
        val older = SyncMerger.merge(deleted, SyncSnapshot(futurePlans = listOf(item("a", 3))))
        assertTrue(older.futurePlans.single().isDeleted)
    }
    @Test fun nonConflictingRowsAreRetained() {
        val merged = SyncMerger.merge(SyncSnapshot(futurePlans = listOf(item("a", 1))), SyncSnapshot(futurePlans = listOf(item("b", 1))))
        assertEquals(setOf("a", "b"), merged.futurePlans.map { it.id }.toSet())
    }

    @Test fun latestLetterAndPomodoroCountersSurviveMerge() {
        val task = com.bananaclock.app.data.local.entity.TodoItemEntity(id = "task", title = "写作", updatedAt = 1)
        val letter = item("b", 3).copy(entryType = "LETTER", letterContent = "继续加油", paperStyle = "sky", openedAtMillis = 42)
        val newer = task.copy(updatedAt = 4, targetPomodoros = 6, completedPomodoros = 3)
        val merged = SyncMerger.merge(SyncSnapshot(todos = listOf(task), futurePlans = listOf(letter)),
            SyncSnapshot(todos = listOf(newer), futurePlans = listOf(item("b", 2))))
        assertEquals(newer, merged.todos.single())
        assertEquals(letter, merged.futurePlans.single())
    }
}
