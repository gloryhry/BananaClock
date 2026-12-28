package com.bananaclock.app.data.sync

import android.content.Context
import android.net.Uri
import com.bananaclock.app.core.util.TaskDurations
import com.bananaclock.app.core.util.resolveGoal
import kotlinx.coroutines.flow.first
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import com.bananaclock.app.data.local.BananaClockDatabase
import kotlinx.serialization.json.Json
import java.io.OutputStream
import java.io.ByteArrayOutputStream
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import javax.inject.Inject
import javax.inject.Singleton
import com.bananaclock.app.service.LockScheduleCoordinator
import kotlinx.coroutines.CancellationException

data class SnapshotApplyResult(
    val snapshot: SyncSnapshot,
    val skippedLegacyMediaCount: Int = 0,
    val scheduleWarnings: List<String> = emptyList(),
)

@Singleton
class LocalBackupManager @Inject constructor(
    private val database: BananaClockDatabase,
    @param:ApplicationContext private val context: Context,
    private val lockScheduleCoordinator: LockScheduleCoordinator,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    /** A consistent snapshot. Device-local media records are deliberately never serialized. */
    suspend fun snapshot(): SyncSnapshot = database.withTransaction { readSnapshotInTransaction() }

    suspend fun exportJson(output: OutputStream) { output.use { stream -> stream.write(json.encodeToString(snapshot()).toByteArray(Charsets.UTF_8)) } }

    /** Import a v1 JSON backup atomically; legacy media paths are ignored and left local-only. */
    suspend fun importJson(input: String, merge: Boolean = true): SnapshotApplyResult {
        require(input.length <= MAX_MANIFEST_BYTES) { "备份文件过大" }
        val incoming = json.decodeFromString<SyncSnapshot>(input)
        require(incoming.schemaVersion in 1..1) { "暂不支持此备份版本" }
        return applySnapshot(incoming, merge)
    }

    /** Re-reads Room inside the same transaction that merges and applies an incoming WebDAV snapshot. */
    suspend fun mergeRemote(incoming: SyncSnapshot?): SnapshotApplyResult = applySnapshot(incoming, merge = true)

    internal suspend fun readForMedia() = database.withTransaction {
        readSnapshotInTransaction() to database.customMediaDao().getAllRaw()
    }

    internal suspend fun mergePortable(
        incoming: SyncSnapshot,
        expected: List<CustomMediaAssetEntity>,
        installed: List<CustomMediaAssetEntity>,
    ) = applySnapshot(incoming, merge = true) {
        val dao = database.customMediaDao()
        if (dao.getAllRaw().associateBy { it.id } != expected.associateBy { it.id }) throw MediaChangedException()
        dao.upsertAll(installed)
    }

    private suspend fun applySnapshot(
        incoming: SyncSnapshot?, merge: Boolean, writeMedia: suspend () -> Unit = {},
    ): SnapshotApplyResult {
        val (result, changedScheduleIds) = database.withTransaction {
            val current = readSnapshotInTransaction()
            val safeIncoming = incoming?.copy(mediaAssets = emptyList())
            val merged = when {
                safeIncoming == null -> current
                merge -> SyncMerger.merge(current, safeIncoming).copy(mediaAssets = emptyList())
                else -> safeIncoming
            }
            writeSnapshotInTransaction(merged)
            writeMedia()
            val before = current.lockSchedules.associateBy { it.id }
            val after = merged.lockSchedules.associateBy { it.id }
            val changed = (before.keys + after.keys).filterTo(mutableSetOf()) { before[it] != after[it] }
            SnapshotApplyResult(
                snapshot = merged,
                skippedLegacyMediaCount = incoming?.mediaAssets?.size ?: 0,
            ) to changed
        }

        val warnings = if (changedScheduleIds.isEmpty()) emptyList() else try {
            lockScheduleCoordinator.reconcile(changedScheduleIds).warnings
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            listOf(error.message ?: "定时锁机闹钟尚未完成更新")
        }
        return result.copy(scheduleWarnings = warnings)
    }

    private suspend fun readSnapshotInTransaction() = SyncSnapshot(
        collections = database.todoCollectionDao().getAllRaw(),
        todos = database.todoItemDao().getAllRaw(),
        subtodos = database.subTodoDao().getAllRaw(),
        focusRecords = database.focusRecordDao().getAllRaw(),
        lockSchedules = database.lockScheduleDao().getAllRaw(),
        futurePlans = database.futurePlanDao().getAllRaw(),
        sleepCheckins = database.sleepCheckinDao().getAllRaw(),
        achievements = database.achievementDao().getAllRaw(),
        studyRooms = database.studyRoomDao().getAllRaw(),
        studyRoomMembers = database.studyRoomMemberDao().getAllRaw(),
        // Keep customMediaAssets in Room, but never export or import device-absolute paths.
        mediaAssets = emptyList(),
    )

    private suspend fun writeSnapshotInTransaction(snapshot: SyncSnapshot) {
        database.todoCollectionDao().upsertAll(snapshot.collections)
        database.todoItemDao().upsertAll(snapshot.todos)
        database.subTodoDao().upsertAll(snapshot.subtodos)
        database.focusRecordDao().upsertAll(snapshot.focusRecords)
        database.lockScheduleDao().upsertAll(snapshot.lockSchedules)
        database.futurePlanDao().upsertAll(snapshot.futurePlans)
        database.sleepCheckinDao().upsertAll(snapshot.sleepCheckins)
        database.achievementDao().upsertAll(snapshot.achievements)
        database.studyRoomDao().upsertAll(snapshot.studyRooms)
        database.studyRoomMemberDao().upsertAll(snapshot.studyRoomMembers)
    }

    suspend fun read(uri: Uri): String = context.contentResolver.openInputStream(uri)?.use { input ->
        val output = ByteArrayOutputStream()
        copyBounded(input, output, MAX_MANIFEST_BYTES.toLong())
        output.toString(Charsets.UTF_8.name())
    } ?: error("无法读取备份文件")
    suspend fun write(uri: Uri, block: suspend (OutputStream) -> Unit) { val output = context.contentResolver.openOutputStream(uri) ?: error("无法写入备份文件"); block(output) }

    suspend fun exportCsv(type: String, output: OutputStream) {
        val text = when (type) {
            "focus" -> buildString {
                append("\uFEFF开始时间,任务,子任务,分钟,状态,打断原因,心得\r\n")
                database.focusRecordDao().getAllRaw().filterNot { it.isDeleted }.forEach { row ->
                    append(listOf(java.time.Instant.ofEpochMilli(row.startTimeMillis).toString(), row.todoTitleSnapshot, row.subTodoTitleSnapshot.orEmpty(), (row.actualDurationSec / 60).toString(), row.status, row.interruptionReason.orEmpty(), row.insightNote).joinToString(",") { csv(it) }).append("\r\n")
                }
            }
            else -> buildString {
                append("\uFEFF任务,类型,完成,目标分钟,累计分钟\r\n")
                val durations = TaskDurations.from(database.focusRecordDao().observeTaskDurations().first())
                val children = database.subTodoDao().getActiveSubTodosSnapshot().groupBy { it.todoId }
                database.todoItemDao().getAllRaw().filterNot { it.isDeleted }.forEach { row ->
                    val goal = row.resolveGoal(children[row.id].orEmpty()).effectiveMinutes
                    append(listOf(row.title, row.type, row.isCompleted.toString(), goal?.toString().orEmpty(),
                        (durations.seconds(row.id) / 60).toString()).joinToString(",") { csv(it) }).append("\r\n")
                }
            }
        }
        output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }
    private fun csv(value: String): String = "\"${value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ")}\""
}
