package com.bananaclock.app.data.update

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal val TRUSTED_HOSTS = setOf("github.com", "api.github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

data class ReleaseAsset(val name: String, val url: String)
data class ReleaseMetadata(val tag: String, val assets: List<ReleaseAsset>, val versionCode: Long) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(body: String): ReleaseMetadata {
            val root = json.parseToJsonElement(body).jsonObject
            require(root["draft"]?.jsonPrimitive?.content == "false") { "不是可用的正式版本" }
            require(root["prerelease"]?.jsonPrimitive?.content == "false") { "跳过预发布版本" }
            val tag = root["tag_name"]?.jsonPrimitive?.content ?: error("缺少版本标签")
            val match = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$").matchEntire(tag) ?: error("版本标签格式无效")
            val (major, minor, patch) = match.destructured
            val code = major.toLong() * 10000 + minor.toLong() * 100 + patch.toLong()
            val assets = root["assets"]?.jsonArray.orEmpty().mapNotNull { element ->
                val obj = element.jsonObject
                val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val url = obj["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val parsed = url.toHttpUrlOrNull()
                require(parsed != null && parsed.isHttps && parsed.host in TRUSTED_HOSTS) { "不受信任的下载地址" }
                ReleaseAsset(name, url)
            }
            require(assets.any { it.name == "SHA256SUMS.txt" }) { "版本缺少 SHA256SUMS.txt" }
            return ReleaseMetadata(tag, assets, code)
        }
    }
}

internal fun ReleaseMetadata.selectApk(abi: String): ReleaseAsset? {
    val suffix = when (abi) {
        "arm64-v8a" -> "arm64-v8a"
        "armeabi-v7a" -> "armeabi-v7a"
        "x86_64" -> "x86_64"
        "x86" -> "x86"
        else -> return assets.firstOrNull { it.name.contains("universal", true) && it.name.endsWith(".apk") }
    }
    return assets.firstOrNull { it.name.endsWith("-$suffix.apk") }
        ?: assets.firstOrNull { it.name.contains("universal", true) && it.name.endsWith(".apk") }
}
