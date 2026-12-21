package com.bananaclock.app.data.sync

import com.bananaclock.app.data.preferences.WebDavCredentialStore
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebDavSyncAdapter @Inject constructor(private val client: OkHttpClient, private val backup: LocalBackupManager, private val credentials: WebDavCredentialStore) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    suspend fun testConnection(baseUrl: String, username: String): Result<Int> = runCatching {
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) { "WebDAV 地址必须以 http(s) 开头" }
        val request = Request.Builder().url(normalize(baseUrl)).method("PROPFIND", "".toRequestBody("application/xml".toMediaType())).header("Depth", "0").applyAuth(username).build()
        client.newCall(request).execute().use { response -> require(response.isSuccessful || response.code == 207) { "连接失败：HTTP ${response.code}" }; response.code }
    }
    suspend fun syncNow(baseUrl: String, username: String, path: String = "/BananaClock/"): Result<String> = runCatching {
        val root = normalize(baseUrl.trimEnd('/') + "/" + path.trim('/'))
        ensureDirectory(root, username)
        val snapshotUrl = "$root/sync_snapshot.json"
        val local = backup.snapshot()
        val remote = download(snapshotUrl, username)
        val merged = if (remote.isNullOrBlank()) local else SyncMerger.merge(local, json.decodeFromString<SyncSnapshot>(remote))
        backup.importJson(json.encodeToString(merged), merge = false)
        val payload = json.encodeToString(merged).toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(snapshotUrl).put(payload).applyAuth(username).build()
        client.newCall(request).execute().use { response -> require(response.isSuccessful) { "上传失败：HTTP ${response.code}" } }
        "同步成功"
    }
    private fun ensureDirectory(url: String, username: String) {
        val request = Request.Builder().url(url).method("MKCOL", null).applyAuth(username).build()
        client.newCall(request).execute().use { response -> require(response.isSuccessful || response.code == 405 || response.code == 301 || response.code == 409) { "创建远端目录失败：HTTP ${response.code}" } }
    }
    private fun download(url: String, username: String): String? {
        val request = Request.Builder().url(url).get().applyAuth(username).build()
        return client.newCall(request).execute().use { response -> if (response.code == 404) null else { require(response.isSuccessful) { "下载失败：HTTP ${response.code}" }; response.body?.string() } }
    }
    private fun Request.Builder.applyAuth(username: String): Request.Builder { val password = credentials.read(); if (username.isNotBlank() && password != null) header("Authorization", Credentials.basic(username, password)); return this }
    private fun normalize(url: String): String = url.trimEnd('/')
}
