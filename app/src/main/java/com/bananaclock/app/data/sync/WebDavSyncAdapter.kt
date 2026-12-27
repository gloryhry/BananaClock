package com.bananaclock.app.data.sync

import com.bananaclock.app.data.preferences.WebDavCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A remote that cannot safely enforce conditional writes is intentionally not supported. */
class WebDavConfigurationException(message: String, cause: Throwable? = null) : IOException(message, cause)
class WebDavConflictException(message: String) : IOException(message)

@Singleton
class WebDavSyncAdapter @Inject constructor(
    private val client: OkHttpClient,
    private val backup: LocalBackupManager,
    private val credentials: WebDavCredentialStore,
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val syncMutex = Mutex()
    private val webDavClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    suspend fun testConnection(baseUrl: String, username: String): Result<Int> = try {
        val code = withContext(Dispatchers.IO) {
            val url = WebDavProtocol.parseHttpsUrl(baseUrl)
            val request = Request.Builder().url(url)
                .method("PROPFIND", "".toRequestBody("application/xml".toMediaType()))
                .header("Depth", "0")
                .applyAuth(username)
                .build()
            webDavClient.newCall(request).awaitResponse().use { response ->
                rejectRedirect(response.code)
                if (!response.isSuccessful && response.code != 207) throw httpFailure("连接", response.code)
                response.code
            }
        }
        Result.success(code)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun syncNow(baseUrl: String, username: String, path: String = "/BananaClock/"): Result<String> = try {
        val message = withContext(Dispatchers.IO) {
            syncMutex.withLock { syncLocked(baseUrl, username, path) }
        }
        Result.success(message)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private suspend fun syncLocked(baseUrl: String, username: String, path: String): String {
        val target = WebDavProtocol.buildTarget(WebDavProtocol.parseHttpsUrl(baseUrl), path)
        ensureDirectory(target.root, username)

        val scheduleWarnings = linkedSetOf<String>()
        repeat(MAX_CONDITIONAL_WRITES) { attempt ->
            val remote = download(target.snapshot, username)
            val result = backup.mergeRemote(remote?.snapshot)
            scheduleWarnings += result.scheduleWarnings
            val payloadSnapshot = result.snapshot.copy(mediaAssets = emptyList())
            val request = Request.Builder().url(target.snapshot)
                .put(json.encodeToString(payloadSnapshot).toRequestBody(JSON_MEDIA_TYPE))
                .apply {
                    val (headerName, value) = WebDavProtocol.conditionalWrite(remote != null, remote?.etag)
                    header(headerName, value)
                }
                .applyAuth(username)
                .build()

            webDavClient.newCall(request).awaitResponse().use { response ->
                rejectRedirect(response.code)
                when {
                    response.code == 412 -> {
                        // Re-read and merge the winner on the next iteration. Never retry an old body.
                        if (attempt == MAX_CONDITIONAL_WRITES - 1) {
                            throw WebDavConflictException("远端同步版本持续变化；本地数据已保留，请稍后重试")
                        }
                        return@use
                    }
                    response.code == 409 -> {
                        // 409 is not the normal conditional-version response. Re-read once and retry only
                        // if the resource state actually changed (e.g. another client won initial create).
                        val current = download(target.snapshot, username)
                        val changed = if (remote == null) current != null else current?.etag != remote.etag
                        if (!changed) throw WebDavConfigurationException("服务器返回 HTTP 409，但同步文件版本未变化；请检查远端目录权限与 DAV 实现")
                        if (attempt == MAX_CONDITIONAL_WRITES - 1) throw WebDavConflictException("远端同步版本持续变化；本地数据已保留，请稍后重试")
                        return@use
                    }
                    response.isSuccessful -> {
                        val latest = backup.snapshot()
                        if (sameContent(latest, payloadSnapshot)) {
                            return buildString {
                                append("同步成功")
                                if (scheduleWarnings.isNotEmpty()) append("；定时锁机闹钟更新提示：").append(scheduleWarnings.distinct().joinToString("；"))
                            }
                        }
                        if (attempt == MAX_CONDITIONAL_WRITES - 1) {
                            return "本地合并已保存；同步期间有新修改待下次同步" +
                                if (scheduleWarnings.isNotEmpty()) "；定时锁机闹钟更新提示：${scheduleWarnings.distinct().joinToString("；")}" else ""
                        }
                    }
                    else -> throw httpFailure("上传", response.code)
                }
            }
        }
        throw WebDavConflictException("远端同步版本持续变化；本地数据已保留，请稍后重试")
    }

    private suspend fun ensureDirectory(url: HttpUrl, username: String) {
        val request = Request.Builder().url(url).method("MKCOL", null).applyAuth(username).build()
        webDavClient.newCall(request).awaitResponse().use { response ->
            rejectRedirect(response.code)
            if (!response.isSuccessful && response.code != 405) throw httpFailure("创建远端目录", response.code)
        }
    }

    private suspend fun download(url: HttpUrl, username: String): RemoteSnapshot? {
        val request = Request.Builder().url(url).get().applyAuth(username).build()
        return webDavClient.newCall(request).awaitResponse().use { response ->
            rejectRedirect(response.code)
            if (response.code == 404) return@use null
            if (!response.isSuccessful) throw httpFailure("下载", response.code)
            val etag = response.header("ETag")?.takeUnless { it.startsWith("W/", ignoreCase = true) || it.isBlank() }
            val responseBody = response.body
                ?: throw WebDavConfigurationException("远端同步文件为空；未覆盖本地数据")
            if (responseBody.contentLength() > MAX_SNAPSHOT_BYTES) {
                throw WebDavConfigurationException("远端同步文件过大；未覆盖本地数据")
            }
            val body = readBodyLimited(responseBody).takeIf { it.isNotBlank() }
                ?: throw WebDavConfigurationException("远端同步文件为空；未覆盖本地数据")
            val snapshot = try {
                json.decodeFromString<SyncSnapshot>(body)
            } catch (error: SerializationException) {
                throw WebDavConfigurationException("远端同步文件格式无效；未覆盖本地数据", error)
            }
            if (snapshot.schemaVersion !in 1..1) {
                throw WebDavConfigurationException("远端同步文件版本暂不受支持；未覆盖本地数据")
            }
            RemoteSnapshot(snapshot, etag)
        }
    }

    private fun readBodyLimited(body: ResponseBody): String {
        val output = java.io.ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_SNAPSHOT_BYTES + 1 - total))
                if (count < 0) break
                if (count == 0) continue
                total += count
                if (total > MAX_SNAPSHOT_BYTES) throw WebDavConfigurationException("远端同步文件过大；未覆盖本地数据")
                output.write(buffer, 0, count)
            }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    private fun Request.Builder.applyAuth(username: String): Request.Builder {
        val password = credentials.read()
        if (username.isNotBlank() && password != null) header("Authorization", Credentials.basic(username, password))
        return this
    }

    private fun rejectRedirect(code: Int) {
        if (code in 300..399) throw WebDavConfigurationException("WebDAV 服务器返回 HTTP $code 重定向；请填写最终 HTTPS 地址")
    }

    private fun httpFailure(operation: String, code: Int): IOException =
        if (code in 400..499 && code != 408 && code != 409 && code != 412 && code != 429) {
            WebDavConfigurationException("${operation}失败：HTTP $code，请检查 HTTPS 地址、账号权限和服务器配置")
        } else IOException("${operation}失败：HTTP $code")

    private fun sameContent(first: SyncSnapshot, second: SyncSnapshot): Boolean =
        comparable(first) == comparable(second)

    private fun comparable(snapshot: SyncSnapshot) = snapshot.copy(
        exportedAt = 0L,
        collections = snapshot.collections.sortedBy { it.id },
        todos = snapshot.todos.sortedBy { it.id },
        subtodos = snapshot.subtodos.sortedBy { it.id },
        focusRecords = snapshot.focusRecords.sortedBy { it.id },
        lockSchedules = snapshot.lockSchedules.sortedBy { it.id },
        futurePlans = snapshot.futurePlans.sortedBy { it.id },
        sleepCheckins = snapshot.sleepCheckins.sortedBy { it.id },
        achievements = snapshot.achievements.sortedBy { it.id },
        studyRooms = snapshot.studyRooms.sortedBy { it.id },
        studyRoomMembers = snapshot.studyRoomMembers.sortedBy { it.id },
        mediaAssets = emptyList(),
    )

    private data class RemoteSnapshot(val snapshot: SyncSnapshot, val etag: String?)

    private companion object {
        const val MAX_CONDITIONAL_WRITES = 3
        const val MAX_SNAPSHOT_BYTES = 30_000_000
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}
