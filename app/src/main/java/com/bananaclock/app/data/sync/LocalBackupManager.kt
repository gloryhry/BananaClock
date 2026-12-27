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
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalBackupManager @Inject constructor(private val database: BananaClockDatabase, @param:ApplicationContext private val context: Context) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun snapshot(): SyncSnapshot = SyncSnapshot(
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
        mediaAssets = database.customMediaDao().getAllRaw(),
    )

    suspend fun exportJson(output: OutputStream) { output.use { stream -> stream.write(json.encodeToString(snapshot()).toByteArray(Charsets.UTF_8)) } }

    suspend fun importJson(input: String, merge: Boolean = true) {
        require(input.length <= 30_000_000) { "备份文件过大" }
        val incoming = json.decodeFromString<SyncSnapshot>(input)
        require(incoming.schemaVersion in 1..1) { "暂不支持此备份版本" }
        val local = if (merge) snapshot() else SyncSnapshot()
        val merged = SyncMerger.merge(local, incoming)
        database.withTransaction {
            database.todoCollectionDao().upsertAll(merged.collections)
            database.todoItemDao().upsertAll(merged.todos)
            database.subTodoDao().upsertAll(merged.subtodos)
            database.focusRecordDao().upsertAll(merged.focusRecords)
            database.lockScheduleDao().upsertAll(merged.lockSchedules)
            database.futurePlanDao().upsertAll(merged.futurePlans)
            database.sleepCheckinDao().upsertAll(merged.sleepCheckins)
            database.achievementDao().upsertAll(merged.achievements)
            database.studyRoomDao().upsertAll(merged.studyRooms)
            database.studyRoomMemberDao().upsertAll(merged.studyRoomMembers)
            database.customMediaDao().upsertAll(merged.mediaAssets)
        }
    }

    suspend fun read(uri: Uri): String = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: error("无法读取备份文件")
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
