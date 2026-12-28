package com.bananaclock.app.data.sync

import com.bananaclock.app.data.preferences.WebDavCredentialStore
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient

/** Permanent configuration or integrity failure; automatic retries cannot repair it. */
class WebDavConfigurationException(message: String, cause: Throwable? = null) : IOException(message, cause)
class WebDavConflictException(message: String) : IOException(message)

@Singleton
class WebDavSyncAdapter @Inject constructor(
    private val client: OkHttpClient,
    private val backup: LocalBackupManager,
    private val portable: PortableBackupManager,
    private val credentials: WebDavCredentialStore,
) {
    private val syncMutex = Mutex()
    private val verified = WebDavObjectCache()

    private fun transport(username: String): WebDavTransport {
        // Hold one credential for the whole attempt, including retries and transfers.
        val auth = if (username.isBlank()) null else Credentials.basic(username,
            credentials.read() ?: throw WebDavConfigurationException("请重新保存 WebDAV 密码"))
        return WebDavTransport(client, auth)
    }

    suspend fun testConnection(baseUrl: String, username: String): Result<Int> = onIo {
        transport(username).testConnection(WebDavProtocol.parseHttpsUrl(baseUrl))
    }

    suspend fun syncNow(
        baseUrl: String,
        username: String,
        path: String = "/BananaClock/",
        includeMedia: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): Result<String> = onIo {
        syncMutex.withLock {
            val target = WebDavProtocol.buildTarget(WebDavProtocol.parseHttpsUrl(baseUrl), path)
            verified.selectTarget(target, username)
            WebDavSession(transport(username), target, verified, onProgress).sync(local, includeMedia)
        }
    }

    private val local = object : WebDavLocal {
        override suspend fun <T> withStaging(block: suspend (File) -> T): T = portable.withStaging(block)

        override suspend fun prepare(remote: PortableSnapshot?, staging: File?): WebDavCandidate {
            if (staging == null) {
                val current = backup.snapshot()
                val merged = remote?.let { SyncMerger.merge(current, it.data) } ?: current
                val data = merged.copy(mediaAssets = emptyList())
                return WebDavCandidate(PortableSnapshot(data = data)) { backup.mergeRemote(data) }
            }
            val prepared = portable.prepare(remote, staging)
            return WebDavCandidate(
                snapshot = prepared.snapshot,
                files = prepared.files,
                verify = { portable.verify(prepared, it) },
                apply = { portable.apply(prepared, it) },
            )
        }
    }

    private suspend fun <T> onIo(action: suspend () -> T): Result<T> = try {
        Result.success(withContext(Dispatchers.IO) { action() })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}
