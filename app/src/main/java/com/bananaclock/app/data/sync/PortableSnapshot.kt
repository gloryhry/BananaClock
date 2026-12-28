package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.*
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_MEDIA_BYTES = 100L * 1024 * 1024
internal const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024
internal const val MAX_MANIFEST_BYTES = 30_000_000
internal const val MAX_ARCHIVE_BYTES = MAX_TOTAL_BYTES + MAX_MANIFEST_BYTES + 8L * 1024 * 1024
internal const val MAX_MEDIA_ENTRIES = 10_000

@Serializable
internal data class PortableMediaAsset(
    val id: String,
    val type: String,
    val displayName: String,
    val createdAt: Long,
    val updatedAt: Long,
    val isDeleted: Boolean = false,
    val durationMillis: Long? = null,
    val sha256: String? = null,
    val sizeBytes: Long? = null,
)

internal data class PortableSnapshot(
    val exportedAt: Long = System.currentTimeMillis(),
    val data: SyncSnapshot = SyncSnapshot(),
    val media: List<PortableMediaAsset> = emptyList(),
    val schemaVersion: Int = 2,
)

// An explicit wire type prevents a new local entity/credential field on SyncSnapshot
// (in particular mediaAssets.localFilePath) from becoming part of v2 by accident.
@Serializable
private data class Manifest(
    val schemaVersion: Int,
    val exportedAt: Long,
    val data: BusinessData,
    val media: List<PortableMediaAsset>,
)

@Serializable
private data class BusinessData(
    val exportedAt: Long,
    val collections: List<TodoCollectionEntity>,
    val todos: List<TodoItemEntity>,
    val subtodos: List<SubTodoItemEntity>,
    val focusRecords: List<FocusRecordEntity>,
    val lockSchedules: List<LockScheduleEntity>,
    val futurePlans: List<FuturePlanEntity>,
    val sleepCheckins: List<SleepCheckinEntity>,
    val achievements: List<AchievementUnlockEntity>,
    val studyRooms: List<StudyRoomEntity>,
    val studyRoomMembers: List<StudyRoomMemberEntity>,
) {
    constructor(s: SyncSnapshot) : this(s.exportedAt, s.collections, s.todos, s.subtodos, s.focusRecords,
        s.lockSchedules, s.futurePlans, s.sleepCheckins, s.achievements, s.studyRooms, s.studyRoomMembers)

    fun snapshot() = SyncSnapshot(exportedAt = exportedAt, collections = collections, todos = todos,
        subtodos = subtodos, focusRecords = focusRecords, lockSchedules = lockSchedules, futurePlans = futurePlans,
        sleepCheckins = sleepCheckins, achievements = achievements, studyRooms = studyRooms, studyRoomMembers = studyRoomMembers)
}

/** Legacy pure-data backups can contain logical keys for media that was never migrated. */
internal fun SyncSnapshot.missingCoverWarning(media: List<PortableMediaAsset>): String? {
    val available = media.filter { !it.isDeleted && it.type == "IMAGE" }.mapTo(mutableSetOf()) { "custom:${it.id}" }
    val covers = collections.asSequence().filterNot { it.isDeleted }.map { it.backgroundPosterKey } +
        todos.asSequence().filterNot { it.isDeleted }.map { it.customBackgroundUri }
    val count = covers.count { it != null && it.startsWith("custom:") && it !in available }
    return if (count == 0) null else "$count 处封面引用的图片已删除或未随旧备份迁移，将使用默认背景"
}

internal object PortableCodec {
    private val json = Json { encodeDefaults = true }
    private val hash = Regex("[0-9a-f]{64}")
    private val mediaId = Regex("[A-Za-z0-9_-]{1,128}")
    private val key = Regex("(?:custom:|card:)?[A-Za-z0-9_-]{1,128}")

    fun encode(snapshot: PortableSnapshot): ByteArray {
        validate(snapshot)
        val manifest = Manifest(snapshot.schemaVersion, snapshot.exportedAt, BusinessData(snapshot.data), snapshot.media)
        return json.encodeToString(manifest).encodeToByteArray().also {
            require(it.size <= MAX_MANIFEST_BYTES) { "备份清单过大" }
        }
    }

    fun decode(bytes: ByteArray): PortableSnapshot {
        require(bytes.size <= MAX_MANIFEST_BYTES) { "备份清单过大" }
        val wire = try {
            json.decodeFromString<Manifest>(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (error: Exception) {
            throw IllegalArgumentException("备份清单格式错误或版本不受支持", error)
        }
        return PortableSnapshot(wire.exportedAt, wire.data.snapshot(), wire.media, wire.schemaVersion).also(::validate)
    }

    fun validate(snapshot: PortableSnapshot) {
        val data = snapshot.data
        require(snapshot.schemaVersion == 2 && data.schemaVersion == 1 && data.mediaAssets.isEmpty()) { "备份版本或媒体结构无效" }
        require(snapshot.media.size <= MAX_MEDIA_ENTRIES) { "媒体记录超过 $MAX_MEDIA_ENTRIES 条" }
        require(data.todos.all { it.customBackgroundUri?.matches(key) != false } &&
            data.collections.all { it.backgroundPosterKey?.matches(key) != false } &&
            data.focusRecords.all { it.whiteNoiseKey?.let { sound -> '/' !in sound && '\\' !in sound } != false }) { "备份包含无效的媒体引用" }
        unique(data.collections) { it.id }
        unique(data.todos) { it.id }
        unique(data.subtodos) { it.id }
        unique(data.focusRecords) { it.id }
        unique(data.lockSchedules) { it.id }
        unique(data.futurePlans) { it.id }
        unique(data.sleepCheckins) { it.id }
        unique(data.achievements) { it.id }
        unique(data.studyRooms) { it.id }
        unique(data.studyRoomMembers) { it.id }
        unique(snapshot.media) { it.id }
        val objects = mutableMapOf<String, Pair<String, Long>>()
        for (asset in snapshot.media) {
            require(asset.type == "IMAGE" || asset.type == "AUDIO") { "未知媒体类型" }
            require(asset.id.matches(mediaId) && asset.displayName.isNotBlank() && asset.displayName.length <= 160 &&
                asset.displayName.none { it == '/' || it == '\\' || it.isISOControl() } &&
                (asset.durationMillis ?: 0) >= 0) { "媒体名称或元数据无效" }
            if (asset.isDeleted) {
                require(asset.sha256 == null && asset.sizeBytes == null) { "删除标记不能指向媒体文件" }
                continue
            }
            val digest = asset.sha256
            val size = asset.sizeBytes
            require(digest != null && digest.matches(hash)) { "媒体哈希无效" }
            require(size != null && size in 1..MAX_MEDIA_BYTES) { "媒体为空或超过 100 MiB：${asset.displayName}" }
            val descriptor = asset.type to size
            val previous = objects.put(digest, descriptor)
            require(previous == null || previous == descriptor) { "相同媒体的类型或长度不一致" }
        }
        require(objects.values.sumOf { it.second } <= MAX_TOTAL_BYTES) { "媒体总量超过 1 GiB" }
    }

    private inline fun <T> unique(items: List<T>, id: (T) -> String) {
        val seen = HashSet<String>()
        for (item in items) {
            val value = id(item)
            require(value.isNotBlank() && seen.add(value)) { "备份中的记录 ID 为空或重复" }
        }
    }
}

// A total order, including equal timestamps, prevents two devices oscillating on ties.
private val mediaVersion = compareBy<PortableMediaAsset>({ it.updatedAt }, { it.isDeleted }, { it.sha256 },
    { it.type }, { it.displayName }, { it.createdAt }, { it.durationMillis }, { it.sizeBytes })

internal fun mergeMedia(local: List<PortableMediaAsset>, remote: List<PortableMediaAsset>): List<PortableMediaAsset> {
    val result = local.associateByTo(mutableMapOf()) { it.id }
    for (incoming in remote) {
        val current = result[incoming.id]
        if (current == null || mediaVersion.compare(incoming, current) > 0) result[incoming.id] = incoming
    }
    return result.values.sortedBy { it.id }
}

internal suspend fun copyBounded(input: InputStream, output: OutputStream?, limit: Long, digest: MessageDigest? = null): Long {
    val buffer = ByteArray(64 * 1024)
    var count = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read == -1) return count
        count += read
        require(count <= limit) { "文件超过允许大小或声明长度" }
        digest?.update(buffer, 0, read)
        output?.write(buffer, 0, read)
    }
}

internal suspend fun digestMedia(input: InputStream, output: OutputStream? = null, limit: Long = MAX_MEDIA_BYTES): Pair<String, Long> {
    val digest = MessageDigest.getInstance("SHA-256")
    val count = copyBounded(input, output, minOf(limit, MAX_MEDIA_BYTES), digest)
    return digest.digest().toHexString() to count
}
