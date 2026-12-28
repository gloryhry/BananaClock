package com.bananaclock.app.data.sync

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** An in-memory hint only. A missing local copy always forces a fresh GET. Guarded by syncMutex. */
internal class WebDavObjectCache {
    private var target: Pair<WebDavTarget, String>? = null
    private val tags = linkedMapOf<String, Pair<Long, String>>()

    fun selectTarget(directory: WebDavTarget, username: String) {
        val next = directory to username
        if (next != target) tags.clear()
        target = next
    }

    fun find(hash: String, size: Long) = tags[hash]?.takeIf { it.first == size }?.second

    fun remember(hash: String, size: Long, etag: String?) {
        tags.remove(hash)
        if (etag != null && WebDavProtocol.isStrongEtag(etag)) {
            if (tags.size >= MAX_MEDIA_ENTRIES) tags.remove(tags.keys.first())
            tags[hash] = size to etag
        }
    }
}

/** All requests run on Dispatchers.IO. No redirects, automatic PUT replay or unbounded reads. */
internal class WebDavTransport(client: OkHttpClient, private val authorization: String?) {
    private val http = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun request(url: HttpUrl) = Request.Builder().url(url).apply {
        if (authorization != null) header("Authorization", authorization)
        // Validators must describe the actual bytes, not the gzip representation.
        header("Accept-Encoding", "identity")
        header("Cache-Control", "no-cache")
    }

    private suspend fun <T> execute(
        request: Request.Builder,
        media: Boolean = false,
        consume: suspend (Response) -> T,
    ): T {
        val context = currentCoroutineContext()
        context.ensureActive()
        val call = http.newCall(request.build())
        if (media) call.timeout().timeout(30, TimeUnit.MINUTES)
        // A child job is cancelled immediately by its parent, including while execute() or a
        // response-body read is blocking. Keep the hook installed through the entire transfer.
        val cancellation = Job(context.job)
        cancellation.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            return call.execute().use { response ->
                context.ensureActive()
                if (response.code in 300..399 && response.code != 304) {
                    throw WebDavConfigurationException("WebDAV 返回 HTTP ${response.code} 重定向；请填写最终 HTTPS 地址")
                }
                consume(response)
            }
        } catch (error: IOException) {
            context.ensureActive()
            if (error is SSLHandshakeException || error is SSLPeerUnverifiedException) {
                throw WebDavConfigurationException("WebDAV HTTPS 证书或连接配置无效", error)
            }
            throw error
        } finally {
            cancellation.complete()
        }
    }

    suspend fun testConnection(url: HttpUrl): Int = execute(
        request(url).method("PROPFIND", "".toRequestBody("application/xml".toMediaType())).header("Depth", "0"),
    ) { response ->
        if (!response.isSuccessful) throw httpFailure("连接", response.code)
        response.code
    }

    suspend fun ensureDirectory(url: HttpUrl) = execute(request(url).method("MKCOL", null)) { response ->
        if (response.code !in setOf(201, 200, 204, 405)) throw httpFailure("创建远端目录", response.code)
    }

    suspend fun download(url: HttpUrl, includeMedia: Boolean): WebDavRemote? = execute(request(url)) { response ->
        if (response.code == 404) return@execute null
        if (response.code != 200) throw httpFailure("下载同步文件", response.code)
        val body = response.body ?: throw WebDavConfigurationException("远端同步文件为空")
        require(body.contentLength() <= MAX_MANIFEST_BYTES) { "远端同步文件过大" }
        val output = ByteArrayOutputStream()
        copyBounded(body.byteStream(), output, MAX_MANIFEST_BYTES.toLong())
        WebDavProtocol.decode(output.toByteArray(), response.headers("ETag").singleOrNull(), includeMedia)
    }

    suspend fun publish(url: HttpUrl, payload: ByteArray, condition: Pair<String, String>): Int {
        val put = request(url).header(condition.first, condition.second)
            .put(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        return execute(put) { response ->
            when (response.code) {
                200, 201, 204, 409, 412 -> response.code
                else -> throw httpFailure("上传同步文件", response.code)
            }
        }
    }

    /** Read and hash the remote bytes even if a local file exists, unless a verified tag matches. */
    suspend fun ensureObject(
        directory: HttpUrl,
        asset: PortableMediaAsset,
        local: File?,
        staging: File,
        cache: WebDavObjectCache,
    ): File {
        // PortableCodec validated the complete candidate before any remote media operations.
        val hash = requireNotNull(asset.sha256)
        val size = requireNotNull(asset.sizeBytes)
        val url = directory.newBuilder().addPathSegment(hash).build()
        suspend fun fetch(tag: String?): File? {
            val get = request(url).apply { if (tag != null) header("If-None-Match", tag) }
            return execute(get, media = true) { response ->
                val etag = response.headers("ETag").singleOrNull()
                when (response.code) {
                    404 -> return@execute null
                    304 -> {
                        // If-None-Match uses weak comparison. A weak or absent response validator
                        // is insufficient to vouch for exact bytes, so retry without the hint.
                        if (tag == null) throw httpFailure("下载媒体", response.code)
                        return@execute if (etag == tag) local else fetch(null)
                    }
                    200 -> Unit
                    else -> throw httpFailure("下载媒体", response.code)
                }
                val body = response.body ?: throw WebDavConfigurationException("远端媒体为空：${asset.displayName}")
                require(body.contentLength() == -1L || body.contentLength() == size) { "远端媒体长度不符：${asset.displayName}" }
                val file = local ?: File.createTempFile("dav-", ".part", staging)
                val actual = if (local == null) {
                    file.outputStream().use { digestMedia(body.byteStream(), it, size) }
                } else digestMedia(body.byteStream(), limit = size)
                require(actual == (hash to size)) { "远端媒体内容损坏：${asset.displayName}" }
                cache.remember(hash, size, etag)
                file
            }
        }

        fetch(if (local == null) null else cache.find(hash, size))?.let { return it }
        cache.remember(hash, size, null)
        if (local == null) throw WebDavConfigurationException("远端缺少媒体原件：${asset.displayName}")
        require(local.length() == size) { "本机媒体长度不符：${asset.displayName}" }
        val put = request(url).header("If-None-Match", "*")
            .put(local.asRequestBody("application/octet-stream".toMediaType()))
        val created = execute(put, media = true) { response ->
            when (response.code) {
                200, 201, 204 -> true
                412 -> false
                else -> throw httpFailure("创建远端媒体", response.code)
            }
        }
        // A successful PUT streamed an immutable, verified staged file. A competing PUT did not.
        if (created) return local
        return fetch(null) ?: throw WebDavConflictException("远端媒体在同步期间已变化，请重试")
    }

    private fun httpFailure(operation: String, code: Int): IOException =
        if (code in setOf(408, 423, 425, 429) || (code in 500..599 && code !in setOf(501, 505, 507))) {
            IOException("${operation}失败：HTTP $code")
        } else WebDavConfigurationException("${operation}失败：HTTP $code，请检查 HTTPS 地址、权限、容量与服务器配置")
}
