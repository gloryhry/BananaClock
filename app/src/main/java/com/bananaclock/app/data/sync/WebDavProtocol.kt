package com.bananaclock.app.data.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Pure URL, version dispatch and precondition rules. */
internal object WebDavProtocol {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun parseHttpsUrl(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull()
            ?: throw WebDavConfigurationException("WebDAV 地址无效，请填写完整的 HTTPS 地址")
        if (url.scheme != "https") throw WebDavConfigurationException("WebDAV 仅支持 HTTPS；请填写服务端的最终 HTTPS 地址")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw WebDavConfigurationException("请勿把账号或密码写入 WebDAV 地址；凭据会单独安全保存")
        }
        if (url.query != null || url.fragment != null) {
            throw WebDavConfigurationException("WebDAV 地址不能包含查询参数或片段，请填写最终 HTTPS DAV 地址")
        }
        return url
    }

    fun buildTarget(base: HttpUrl, path: String): WebDavTarget {
        if (base.pathSegments.any { it == "." || it == ".." }) {
            throw WebDavConfigurationException("WebDAV 地址路径无效")
        }
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.any { it == "." || it == ".." || '\\' in it }) {
            throw WebDavConfigurationException("WebDAV 目录路径无效")
        }
        val rootBuilder = base.newBuilder()
        segments.forEach { rootBuilder.addPathSegment(it) }
        return WebDavTarget(rootBuilder.build())
    }

    fun conditionalWrite(resourceExists: Boolean, strongEtag: String?): Pair<String, String> {
        if (!resourceExists) return "If-None-Match" to "*"
        val etag = strongEtag?.takeIf(::isStrongEtag)
            ?: throw WebDavConfigurationException("服务器未提供有效强 ETag；为避免覆盖其他设备，已暂停同步")
        return "If-Match" to etag
    }

    // OkHttp request headers only accept printable ASCII. Reject lists, weak tags and '*'.
    fun isStrongEtag(etag: String): Boolean = etag.length >= 2 && etag.first() == '"' && etag.last() == '"' &&
        etag.substring(1, etag.lastIndex).all { it == '!' || it.code in 0x23..0x7E }

    @Serializable private data class Header(val schemaVersion: Int)

    fun decode(bytes: ByteArray, etag: String?, includeMedia: Boolean): WebDavRemote {
        try {
            require(bytes.size <= MAX_MANIFEST_BYTES)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            val version = json.decodeFromString<Header>(text).schemaVersion
            return when (version) {
                1 -> {
                    // Never deserialize legacy absolute paths, even when migrating to v2.
                    val root = json.parseToJsonElement(text).jsonObject
                    require("data" !in root && "media" !in root)
                    val skipped = root["mediaAssets"]?.jsonArray?.size ?: 0
                    val data = json.decodeFromJsonElement<SyncSnapshot>(JsonObject(root - "mediaAssets"))
                    val snapshot = PortableSnapshot(data = data)
                    PortableCodec.validate(snapshot)
                    WebDavRemote(snapshot, etag, version, skipped)
                }
                2 -> {
                    if (!includeMedia) throw WebDavConfigurationException(
                        "此目录已启用 v2 媒体同步；请确认开启媒体同步或更换目录，已暂停同步",
                    )
                    WebDavRemote(PortableCodec.decode(bytes), etag, version)
                }
                else -> throw WebDavConfigurationException("远端同步文件版本暂不受支持，已暂停同步")
            }
        } catch (error: WebDavConfigurationException) {
            throw error
        } catch (error: Exception) {
            throw WebDavConfigurationException("远端同步文件格式、记录或媒体信息无效，已暂停同步", error)
        }
    }

    fun encode(snapshot: PortableSnapshot, includeMedia: Boolean): ByteArray {
        if (includeMedia) return PortableCodec.encode(snapshot)
        require(snapshot.media.isEmpty()) { "未授权同步媒体" }
        PortableCodec.validate(snapshot)
        return json.encodeToString(snapshot.data).encodeToByteArray().also {
            require(it.size <= MAX_MANIFEST_BYTES) { "同步文件过大" }
        }
    }

    fun sameContent(first: PortableSnapshot, second: PortableSnapshot): Boolean =
        sameData(first.data, second.data) && first.media.sortedBy { it.id } == second.media.sortedBy { it.id }

    fun sameData(first: SyncSnapshot, second: SyncSnapshot): Boolean = comparable(first) == comparable(second)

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
}

internal data class WebDavTarget(val root: HttpUrl) {
    val snapshot: HttpUrl = root.newBuilder().addPathSegment("sync_snapshot.json").build()
    val media: HttpUrl = root.newBuilder().addPathSegment("media").build()
}

internal data class WebDavRemote(
    val snapshot: PortableSnapshot,
    val etag: String?,
    val version: Int,
    val skippedPaths: Int = 0,
)
