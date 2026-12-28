package com.bananaclock.app.data.sync

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.bananaclock.app.data.local.dao.CustomMediaDao
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.repository.LocalMediaResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class MediaChangedException : IOException("媒体库在传输期间发生变化，请重试")

internal data class PreparedMedia(
    val snapshot: PortableSnapshot,
    val files: Map<String, File>,
    val before: List<CustomMediaAssetEntity>,
    val reusable: Map<Pair<String, String>, File>,
    val staging: File,
)

@Singleton
class PortableBackupManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backup: LocalBackupManager,
    private val dao: CustomMediaDao,
    private val local: LocalMediaResolver,
) {
    // Long transfers are serialized separately: users can still edit the library during network I/O.
    private val transfers = Mutex()
    val mediaLock = Mutex()
    private val transferRoot get() = File(context.noBackupFilesDir, "media-transfers")

    internal suspend fun <T> withStaging(block: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        transfers.withLock {
            val root = transferRoot
            check(root.isDirectory || root.mkdirs()) { "无法创建备份临时目录" }
            val staging = Files.createTempDirectory(root.toPath(), "transfer-").toFile()
            try { block(staging) } finally { staging.deleteRecursively() }
        }
    }

    /** Only invoked with a newly created document returned by CreateDocument. */
    suspend fun exportArchive(uri: Uri, onProgress: (String) -> Unit = {}): String {
        var completed = false
        try {
            return withStaging { staging ->
                onProgress("正在检查本机媒体…")
                val prepared = prepare(null, staging)
                val archive = File(staging, "backup.zip")
                onProgress("正在打包并校验 ${prepared.files.size} 个媒体文件…")
                MediaArchive.write(archive, prepared.snapshot, prepared.files)
                onProgress("正在保存完整备份…")
                val resolver = context.contentResolver
                resolver.openOutputStream(uri, "wt")?.use { output ->
                    archive.inputStream().use { copyBounded(it, output, MAX_ARCHIVE_BYTES) }
                } ?: error("无法写入备份文件")
                completed = true
                val warning = prepared.snapshot.data.missingCoverWarning(prepared.snapshot.media)
                "完整备份已导出（${prepared.files.size} 个媒体文件，未加密）" + warning?.let { "；$it" }.orEmpty()
            }
        } catch (failure: Exception) {
            val removed = completed || withContext(NonCancellable + Dispatchers.IO) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
            }
            if (!removed && failure !is CancellationException) {
                throw IOException("${failure.message ?: "导出失败"}；请删除未完成的备份文件", failure)
            }
            throw failure
        }
    }

    suspend fun importArchive(uri: Uri, onProgress: (String) -> Unit = {}): String = withStaging { staging ->
        val archive = File(staging, "restore.zip")
        onProgress("正在读取完整备份…")
        context.contentResolver.openInputStream(uri)?.use { input ->
            archive.outputStream().use { copyBounded(input, it, MAX_ARCHIVE_BYTES) }
        } ?: error("无法读取备份文件")
        onProgress("正在校验备份内容…")
        val (incoming, restored) = MediaArchive.read(archive, staging)
        archive.delete()
        // Validate even objects that will lose a timestamp conflict: a corrupt archive is never partial success.
        validateTypes(incoming.media, restored)
        val prepared = prepare(incoming, staging)
        val files = restored + prepared.files
        verify(prepared, files)
        onProgress("正在合并资料和媒体…")
        val result = apply(prepared, files)
        val count = incoming.media.count { !it.isDeleted }
        val coverWarning = result.snapshot.missingCoverWarning(prepared.snapshot.media)
        val warnings = (result.scheduleWarnings + listOfNotNull(coverWarning)).joinToString("；")
        "完整备份已合并（备份含 $count 项媒体）" + if (warnings.isBlank()) "" else "；$warnings"
    }

    /** A private immutable copy is needed before passing local files to a network request. */
    internal suspend fun prepare(remote: PortableSnapshot?, staging: File): PreparedMedia {
        remote?.let(PortableCodec::validate)
        val (data, rows) = backup.readForMedia()
        val incoming = remote?.media.orEmpty().associateBy { it.id }
        val files = mutableMapOf<String, File>()
        val reusable = mutableMapOf<Pair<String, String>, File>()
        val staged = mutableMapOf<File, Pair<String, Long>>()
        var total = 0L
        val current = rows.mapNotNull { row ->
            currentCoroutineContext().ensureActive()
            val other = incoming[row.id]
            if (row.isDeleted) return@mapNotNull row.portable()
            val file = local.privateCopy(row)
            if (file == null) {
                require(other != null && other.updatedAt >= row.updatedAt) { "缺少本机媒体：${row.displayName}，请重新导入或移除失效记录" }
                return@mapNotNull null
            }
            // A newer record (including a tombstone) replaces this one without needing its old bytes.
            if (other != null && (other.updatedAt > row.updatedAt || (other.updatedAt == row.updatedAt && other.isDeleted))) {
                return@mapNotNull null
            }
            val (hash, length) = staged.getOrPut(file) {
                require(file.length() in 1..MAX_MEDIA_BYTES) { "媒体为空或超过 100 MiB：${row.displayName}" }
                val copy = File.createTempFile("local-", ".bin", staging)
                val info = file.inputStream().use { source -> copy.outputStream().use { digestMedia(source, it) } }
                if (info.first in files) copy.delete() else {
                    total += info.second
                    require(total <= MAX_TOTAL_BYTES) { "媒体总量超过 1 GiB" }
                    files[info.first] = copy
                }
                info
            }
            reusable[row.type to hash] = file
            row.portable(hash, length)
        }
        val snapshot = PortableSnapshot(
            data = if (remote == null) data else SyncMerger.merge(data, remote.data),
            media = mergeMedia(current, incoming.values.toList()),
        )
        PortableCodec.validate(snapshot)
        val localItems = snapshot.media.filter { it.sha256 in files }
        validateTypes(localItems, files)
        val needed = localItems.mapNotNullTo(mutableSetOf()) { it.sha256 }
        return PreparedMedia(snapshot, files.filterKeys { it in needed }, rows, reusable, staging)
    }

    internal suspend fun verify(prepared: PreparedMedia, files: Map<String, File>) {
        val seen = mutableSetOf<String>()
        for (asset in prepared.snapshot.media) {
            val hash = asset.sha256 ?: continue
            if (!seen.add(hash)) continue
            val file = requireNotNull(files[hash]) { "缺少媒体：${asset.displayName}" }
            require(file.canonicalFile.parentFile == prepared.staging.canonicalFile && !Files.isSymbolicLink(file.toPath())) { "媒体暂存位置无效" }
            val actual = file.inputStream().use { digestMedia(it, limit = requireNotNull(asset.sizeBytes)) }
            require(actual.first == hash && actual.second == asset.sizeBytes) { "媒体校验失败：${asset.displayName}" }
        }
        validateTypes(prepared.snapshot.media, files)
        if (dao.getAllRaw().associateBy { it.id } != prepared.before.associateBy { it.id }) throw MediaChangedException()
    }

    /** Called only after verify. A rename publishes fresh bytes; Room is the single reference switch. */
    internal suspend fun apply(prepared: PreparedMedia, files: Map<String, File>): SnapshotApplyResult = mediaLock.withLock {
        val installed = mutableListOf<File>()
        val destinations = mutableMapOf<Pair<String, String>, File>()
        val previous = prepared.before.mapNotNull(local::privateCopy).toSet()
        try {
            val rows = prepared.snapshot.media.map { asset ->
                currentCoroutineContext().ensureActive()
                val path = asset.sha256?.let { hash ->
                    destinations.getOrPut(asset.type to hash) {
                        prepared.reusable[asset.type to hash]?.takeIf { it.isFile && it.canRead() } ?: run {
                            val directory = local.directory(asset.type)
                            check(directory.isDirectory || directory.mkdirs()) { "无法创建媒体目录" }
                            val target = File(directory.canonicalFile, "restored-${UUID.randomUUID()}.bin")
                            val source = files.getValue(hash)
                            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                            installed += target
                            target
                        }
                    }.absolutePath
                }.orEmpty()
                CustomMediaAssetEntity(asset.id, asset.type, asset.displayName, path, asset.durationMillis,
                    asset.createdAt, asset.updatedAt, asset.isDeleted)
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) { backup.mergePortable(prepared.snapshot.data, prepared.before, rows) }
        } finally {
            // Even cancellation immediately after COMMIT must never unlink a live file.
            withContext(NonCancellable) { cleanUnreferenced(previous + installed) }
        }
    }

    internal suspend fun cleanInterruptedTransfers() = withContext(Dispatchers.IO) {
        transfers.withLock {
            mediaLock.withLock {
                try {
                    transferRoot.listFiles()?.filter { it.name.startsWith("transfer-") }?.forEach { it.deleteRecursively() }
                    val candidates = listOf("IMAGE", "AUDIO").flatMap { type ->
                        local.directory(type).listFiles().orEmpty().filter { it.name.matches(RESTORED_NAME) && !Files.isSymbolicLink(it.toPath()) }
                    }
                    cleanUnreferenced(candidates)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Best effort; a cleanup error must not prevent app startup. */ }
            }
        }
    }

    private suspend fun cleanUnreferenced(candidates: Collection<File>) {
        if (candidates.isEmpty()) return
        try {
            // An unreadable file can still be referenced. Do not treat it as garbage.
            val active = dao.getAllRaw().filterNot { it.isDeleted }.mapTo(mutableSetOf()) { File(it.localFilePath).canonicalFile }
            candidates.forEach { if (it.canonicalFile !in active) it.delete() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Never guess whether the commit succeeded. Leave cleanup for the next startup.
        }
    }

    private fun CustomMediaAssetEntity.portable(hash: String? = null, size: Long? = null) =
        PortableMediaAsset(id, type, displayName, createdAt, updatedAt, isDeleted, durationMillis, hash, size)

    private suspend fun validateTypes(items: List<PortableMediaAsset>, files: Map<String, File>) {
        val seen = mutableSetOf<String>()
        for (item in items) {
            currentCoroutineContext().ensureActive()
            val hash = item.sha256 ?: continue
            if (!seen.add(hash)) continue
            val file = files.getValue(hash)
            if (item.type == "IMAGE") {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000L) {
                    "图片无效或像素过多：${item.displayName}"
                }
            } else {
                val audio = MediaMetadataRetriever()
                try {
                    audio.setDataSource(file.path)
                    require(audio.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                } catch (error: RuntimeException) {
                    throw IllegalArgumentException("音频无效：${item.displayName}", error)
                } finally { audio.release() }
            }
        }
    }

    private companion object {
        val RESTORED_NAME = Regex("restored-[a-f0-9-]{36}\\.bin")
    }
}
