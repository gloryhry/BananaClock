package com.bananaclock.app.data.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class UpdateRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val client: OkHttpClient,
) {
    suspend fun latest(): ReleaseMetadata = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("https://api.github.com/repos/gloryhry/BananaClock/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        trustedCall(request).use { response ->
            check(response.isSuccessful) { "检查更新失败（HTTP ${response.code}）" }
            ReleaseMetadata.parse(response.body?.string() ?: error("版本信息为空"))
        }
    }

    suspend fun download(release: ReleaseMetadata): File = withContext(Dispatchers.IO) {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val apk = release.selectApk(abi) ?: error("没有适用于此设备的 APK")
        val sumsAsset = release.assets.first { it.name == "SHA256SUMS.txt" }
        val sums = fetchText(sumsAsset.url)
        val expected = sums.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"), limit = 2)
            if (parts.size == 2) parts[1].trimStart('*').removePrefix("./") to parts[0].lowercase() else null
        }.toMap()[apk.name] ?: error("校验清单中找不到 APK")
        require(expected.matches(Regex("[0-9a-f]{64}"))) { "SHA-256 格式无效" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val part = File(dir, "${apk.name}.part")
        val target = File(dir, apk.name)
        val request = Request.Builder().url(apk.url).build()
        trustedCall(request).use { response ->
            check(response.isSuccessful) { "下载失败（HTTP ${response.code}）" }
            val body = response.body ?: error("下载内容为空")
            require(body.contentLength() in 1..(250L * 1024 * 1024)) { "APK 文件大小异常" }
            body.byteStream().use { input -> part.outputStream().use { output -> input.copyTo(output) } }
        }
        require(sha256(part) == expected) { part.delete(); "APK SHA-256 校验失败" }
        validatePackage(part, release.versionCode)
        if (target.exists()) target.delete()
        check(part.renameTo(target)) { "无法保存 APK" }
        target
    }

    private fun fetchText(url: String): String {
        require(url.toHttpUrlOrNull()?.let { it.isHttps && it.host in TRUSTED_HOSTS } == true) { "不受信任的校验清单地址" }
        trustedCall(Request.Builder().url(url).build()).use { response ->
            check(response.isSuccessful) { "获取校验清单失败" }
            return response.body?.string()?.takeIf { it.length <= 1_000_000 } ?: error("校验清单为空或过大")
        }
    }

    private fun trustedCall(initial: Request): okhttp3.Response {
        var request = initial
        val noRedirect = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        repeat(6) {
            val response = noRedirect.newCall(request).execute()
            if (response.code !in 300..399) return response
            val location = response.header("Location") ?: run { response.close(); error("下载跳转地址缺失") }
            val next = request.url.resolve(location) ?: run { response.close(); error("下载跳转地址无效") }
            response.close()
            require(next.isHttps && next.host in TRUSTED_HOSTS) { "下载跳转至不受信任的主机" }
            request = request.newBuilder().url(next).build()
        }
        error("下载跳转次数过多")
    }

    private fun validatePackage(apk: File, versionCode: Long) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags) ?: error("APK 无法读取")
        require(archive.packageName == context.packageName) { "APK 包名不匹配" }
        require(PackageInfoCompat.getLongVersionCode(archive) == versionCode) { "APK 版本号不匹配" }
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val archiveSignatures = if (Build.VERSION.SDK_INT >= 28) archive.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") archive.signatures
        val installedSignatures = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") installed.signatures
        require(!archiveSignatures.isNullOrEmpty() && !installedSignatures.isNullOrEmpty()) { "无法读取 APK 签名" }
        val expected = installedSignatures.map { sha256(it.toByteArray()) }.toSet()
        require(archiveSignatures.any { sha256(it.toByteArray()) in expected }) { "APK 签名与已安装版本不一致" }
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
