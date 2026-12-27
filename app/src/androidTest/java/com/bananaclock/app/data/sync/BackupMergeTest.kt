package com.bananaclock.app.data.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.local.entity.FuturePlanEntity
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import com.bananaclock.app.service.LockAlarmScheduler
import com.bananaclock.app.service.LockBoundaries
import com.bananaclock.app.service.LockScheduleCoordinator
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupMergeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = Room.inMemoryDatabaseBuilder(context, BananaClockDatabase::class.java).build()
    private val scheduled = mutableMapOf<String, LockScheduleEntity>()
    private val backup = LocalBackupManager(
        database = database,
        context = context,
        lockScheduleCoordinator = LockScheduleCoordinator(
            readRows = database.lockScheduleDao()::getAllRaw,
            alarms = object : LockAlarmScheduler {
                override fun registeredIds() = scheduled.keys
                override fun cancel(id: String) { scheduled.remove(id) }
                override fun schedule(row: LockScheduleEntity, boundaries: LockBoundaries) { scheduled[row.id] = row }
            },
            startScheduled = {},
            stopScheduled = {},
        ),
    )

    @After fun close() = database.close()

    @Test fun remoteMergeReReadsLocalRowsAndPreservesEditCommittedDuringDownload() = runBlocking {
        val old = FuturePlanEntity(id = "plan", title = "远端旧值", targetEpochDay = 10, updatedAt = 10)
        val fresh = old.copy(title = "下载期间本地新值", updatedAt = 20)
        database.futurePlanDao().upsert(old)

        // The request may have read `old` before waiting on the server. Commit an edit while it waits.
        val remote = SyncSnapshot(futurePlans = listOf(old.copy(title = "另一个设备的旧值", updatedAt = 10)))
        database.futurePlanDao().upsert(fresh)
        backup.mergeRemote(remote)

        assertEquals(fresh, database.futurePlanDao().getAllRaw().single())
    }

    @Test fun remoteMergeDoesNotReviveNewerLocalTombstone() = runBlocking {
        val row = FuturePlanEntity(id = "plan", title = "已删除", targetEpochDay = 10, updatedAt = 20, isDeleted = true)
        database.futurePlanDao().upsert(row)
        backup.mergeRemote(SyncSnapshot(futurePlans = listOf(row.copy(title = "旧版本", updatedAt = 10, isDeleted = false))))
        assertEquals(row, database.futurePlanDao().getAllRaw().single())
    }

    @Test fun legacyMediaPathsAreNotImportedOrExportedAndDoNotReplaceLocalMedia() = runBlocking {
        val local = CustomMediaAssetEntity(id = "asset", type = "IMAGE", displayName = "本机图片", localFilePath = "/private/device/media/images/local.jpg")
        database.customMediaDao().upsert(local)
        val legacy = SyncSnapshot(mediaAssets = listOf(local.copy(displayName = "外部图片", localFilePath = "/other/device/private.jpg")))

        val result = backup.mergeRemote(legacy)
        assertEquals(1, result.skippedLegacyMediaCount)
        assertEquals(local, database.customMediaDao().getAllRaw().single())
        assertEquals(emptyList<CustomMediaAssetEntity>(), backup.snapshot().mediaAssets)

        val output = ByteArrayOutputStream()
        backup.exportJson(output)
        val exported = Json { ignoreUnknownKeys = true }.decodeFromString<SyncSnapshot>(output.toString(Charsets.UTF_8.name()))
        assertFalse(output.toString(Charsets.UTF_8.name()).contains("/private/device/media"))
        assertFalse(output.toString(Charsets.UTF_8.name()).contains("/other/device/private"))
        assertEquals(emptyList<CustomMediaAssetEntity>(), exported.mediaAssets)
    }

    @Test fun importedSchedulesAreAppliedBeforeCoordinatorReconcilesThem() = runBlocking {
        val schedule = LockScheduleEntity(id = "schedule", name = "测试", startMinutesOfDay = 600, endMinutesOfDay = 660, daysOfWeekMask = 127)
        backup.mergeRemote(SyncSnapshot(lockSchedules = listOf(schedule)))
        assertEquals(schedule, scheduled[schedule.id])
    }
}
