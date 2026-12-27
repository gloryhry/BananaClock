package com.bananaclock.app.data.sync

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Pure URL and precondition rules shared by the connection test and sync request builder. */
internal object WebDavProtocol {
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
        val root = rootBuilder.build()
        return WebDavTarget(root, root.newBuilder().addPathSegment("sync_snapshot.json").build())
    }

    fun conditionalWrite(resourceExists: Boolean, strongEtag: String?): Pair<String, String> {
        if (!resourceExists) return "If-None-Match" to "*"
        val etag = strongEtag?.takeIf(::isStrongEtag)
            ?: throw WebDavConfigurationException("远端数据已合并到本机，但服务器未提供有效强 ETag；为避免覆盖其他设备，已阻止上传")
        return "If-Match" to etag
    }

    private fun isStrongEtag(etag: String): Boolean {
        if (etag.length < 2 || etag.first() != '\"' || etag.last() != '\"') return false
        return etag.substring(1, etag.lastIndex).all { char ->
            char == '!' || char.code in 0x23..0x7E || char.code >= 0x80
        }
    }
}

internal data class WebDavTarget(val root: HttpUrl, val snapshot: HttpUrl)
