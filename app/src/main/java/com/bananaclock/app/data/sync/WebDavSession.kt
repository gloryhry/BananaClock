package com.bananaclock.app.data.sync

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The local transaction is deliberately deferred until the server accepts the candidate. */
internal interface WebDavLocal {
    suspend fun <T> withStaging(block: suspend (File) -> T): T
    suspend fun prepare(remote: PortableSnapshot?, staging: File?): WebDavCandidate
}

internal class WebDavCandidate(
    val snapshot: PortableSnapshot,
    val files: Map<String, File> = emptyMap(),
    val verify: suspend (Map<String, File>) -> Unit = {},
    val apply: suspend (Map<String, File>) -> SnapshotApplyResult,
)

internal class WebDavSession(
    private val http: WebDavTransport,
    private val target: WebDavTarget,
    private val cache: WebDavObjectCache,
    private val progress: (String) -> Unit,
) {
    suspend fun sync(local: WebDavLocal, includeMedia: Boolean): String = try {
        syncLocked(local, includeMedia)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: WebDavConfigurationException) {
        throw error
    } catch (error: WebDavConflictException) {
        throw error
    } catch (error: Exception) {
        when (error) {
            is IllegalArgumentException, is IllegalStateException -> throw WebDavConfigurationException(
                "同步尚未完成：${error.message ?: "数据校验失败"}，请检查后重试", error,
            )
            else -> throw IOException("同步尚未完成，请重试：${error.message ?: "网络或本地读写失败"}", error)
        }
    }

    private suspend fun syncLocked(local: WebDavLocal, includeMedia: Boolean): String {
        progress("正在连接 WebDAV…")
        http.ensureDirectory(target.root)
        val warnings = linkedSetOf<String>()
        var coverWarning: String? = null
        var skipped = 0
        var localChanged = false
        repeat(3) {
            progress("正在读取远端同步文件…")
            val remote = http.download(target.snapshot, includeMedia)
            val condition = WebDavProtocol.conditionalWrite(remote != null, remote?.etag)
            skipped = maxOf(skipped, remote?.skippedPaths ?: 0)
            suspend fun attempt(staging: File?): Boolean {
                progress("正在合并并校验本地数据…")
                val candidate = local.prepare(remote?.snapshot, staging)
                val snapshot = candidate.snapshot
                val changed = remote == null || remote.skippedPaths > 0 ||
                    (includeMedia && remote.version == 1) || !WebDavProtocol.sameContent(remote.snapshot, snapshot)
                // An unchanged candidate is equivalent to the validated remote; new data must pass
                // validation and the encoded size limit before sending even a single object.
                val payload = if (changed) WebDavProtocol.encode(snapshot, includeMedia) else null
                val files = candidate.files.toMutableMap()
                if (staging != null) {
                    val media = snapshot.media.filterNot { it.isDeleted }.distinctBy { it.sha256 }
                    if (media.isNotEmpty()) http.ensureDirectory(target.media)
                    media.forEachIndexed { index, asset ->
                        progress("正在同步媒体 ${index + 1}/${media.size}…")
                        val hash = requireNotNull(asset.sha256)
                        files[hash] = http.ensureObject(target.media, asset, files[hash], staging, cache)
                    }
                    candidate.verify(files)
                }
                if (payload != null) {
                    progress("正在发布同步文件…")
                    when (http.publish(target.snapshot, payload, condition)) {
                        412 -> return false // Never replay the old body; re-read and re-merge.
                        409 -> {
                            val latest = http.download(target.snapshot, includeMedia)
                            val changedVersion = when {
                                remote == null -> latest != null
                                latest == null -> true
                                else -> latest.etag?.let { WebDavProtocol.isStrongEtag(it) && it != remote.etag } == true
                            }
                            if (!changedVersion) throw WebDavConfigurationException(
                                "服务器返回 HTTP 409，但无法确认同步版本变化；请检查目录权限与 DAV 配置",
                            )
                            return false
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                progress("正在保存本地数据…")
                val result = candidate.apply(files)
                warnings += result.scheduleWarnings
                if (includeMedia) coverWarning = result.snapshot.missingCoverWarning(snapshot.media)
                localChanged = !WebDavProtocol.sameData(result.snapshot, snapshot.data)
                return !localChanged
            }

            val complete = try {
                if (includeMedia) local.withStaging { attempt(it) } else attempt(null)
            } catch (_: MediaChangedException) {
                localChanged = true
                false
            }
            if (complete) return buildString {
                append("同步成功")
                if (skipped > 0) append("；已忽略 $skipped 条旧版媒体路径，旧快照不含原件")
                coverWarning?.let { append("；").append(it) }
                if (warnings.isNotEmpty()) append("；定时锁机闹钟更新提示：").append(warnings.joinToString("；"))
            }
        }
        throw WebDavConflictException(if (localChanged) "本地有新修改待同步，请重试" else "远端同步版本持续变化，请稍后重试")
    }
}
