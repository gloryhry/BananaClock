package com.bananaclock.app.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.core.content.FileProvider
import com.bananaclock.app.BuildConfig
import com.bananaclock.app.data.update.ReleaseMetadata
import com.bananaclock.app.data.update.UpdateRepository
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Constraints
import androidx.work.NetworkType
import com.bananaclock.app.data.update.UpdateWorker
import com.bananaclock.app.core.designsystem.HomeWallpaperPresets
import com.bananaclock.app.core.designsystem.TomatoThemePresets
import com.bananaclock.app.data.local.dao.CustomMediaDao
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.data.preferences.WebDavCredentialStore
import com.bananaclock.app.data.preferences.WebDavDestination
import com.bananaclock.app.data.preferences.WebDavSyncRequest
import com.bananaclock.app.data.preferences.webDavRequest
import com.bananaclock.app.data.preferences.withMediaConsent
import com.bananaclock.app.data.repository.LocalMediaResolver
import com.bananaclock.app.data.sync.LocalBackupManager
import com.bananaclock.app.data.sync.PortableBackupManager
import com.bananaclock.app.data.sync.SyncWorker
import com.bananaclock.app.data.sync.WebDavProtocol
import com.bananaclock.app.data.sync.syncConfigured
import com.bananaclock.app.data.sync.WebDavSyncAdapter
import com.bananaclock.app.widget.WidgetRefreshHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class LibraryItem(val asset: CustomMediaAssetEntity, val file: File?) {
    val wallpaperKey get() = "custom:${asset.id}"

    suspend fun audioCover(): ByteArray? = withContext(Dispatchers.IO) {
        if (asset.type != "AUDIO" || file == null) return@withContext null
        runCatching { file.readAudio { embeddedPicture } }.getOrNull()
    }
}

private fun <T> File.readAudio(read: MediaMetadataRetriever.() -> T): T {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(absolutePath)
        retriever.read()
    } finally {
        retriever.release()
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferences: UserPreferencesDataStore,
    private val backup: LocalBackupManager,
    private val portable: PortableBackupManager,
    private val webDav: WebDavSyncAdapter,
    private val credentials: WebDavCredentialStore,
    private val mediaDao: CustomMediaDao,
    private val localMedia: LocalMediaResolver,
    @param:ApplicationContext private val context: Context,
    private val updates: UpdateRepository,
) : ViewModel() {
    val settings = preferences.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())
    private val _update = MutableStateFlow<ReleaseMetadata?>(null)
    val update = _update
    private val _updateBusy = MutableStateFlow(false)
    val updateBusy = _updateBusy
    private val library = mediaDao.observeAll().map { assets ->
        assets.map { LibraryItem(it, privateCopy(it)) }
    }.flowOn(Dispatchers.IO)
    internal val media = library.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val mediaSummary: StateFlow<String?> = library.map { items ->
        val images = items.count { it.asset.type == "IMAGE" }
        val audio = items.count { it.asset.type == "AUDIO" }
        val missing = items.count { it.file == null }
        val size = Formatter.formatFileSize(context, items.sumOf { it.file?.length() ?: 0L })
        "本机：$images 张图片、$audio 段音频，去重前约 $size" +
            if (missing == 0) "" else "（其中 $missing 项缺少本机副本）"
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    private val mediaLock get() = portable.mediaLock
    private var transferJob: Job? = null
    private val _transferProgress = MutableStateFlow<String?>(null)
    val transferProgress: StateFlow<String?> = _transferProgress
    private val _transferResult = MutableStateFlow<String?>(null)
    val transferResult: StateFlow<String?> = _transferResult
    fun dismissTransferResult() { _transferResult.value = null }
    fun cancelTransfer() { transferJob?.cancel() }

    private var pendingRefresh: Job? = null
    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status
    fun clearStatus(message: String) { _status.compareAndSet(message, "") }

    fun setPalette(key: String) = update { it.copy(themePalette = key) }
    fun setThemeMode(mode: String) = update { it.copy(themeMode = mode, darkTheme = mode == "DARK") }
    fun setCardOpacity(value: Int) = update { it.copy(cardOpacity = value.coerceIn(70, 100)) }
    fun setShowFuturePaperTab(value: Boolean) = update { it.copy(showFuturePaperTab = value) }
    fun setShowStudyRoomTab(value: Boolean) = update { it.copy(showStudyRoomTab = value) }
    fun setWidgetColor(key: String) {
        if (key == "follow" || TomatoThemePresets.any { it.key == key }) update { it.copy(widgetColor = key) }
    }
    fun setWidgetOpacity(value: Int) = update { it.copy(widgetOpacity = value.coerceIn(10, 100)) }
    fun setNickname(value: String) = update { it.copy(nickname = value) }
    fun setMotto(value: String) = update { it.copy(studyMotto = value) }
    fun setMidnightMode(value: Boolean) = update { it.copy(midnightMode = value) }
    fun setMidnightCutoff(value: Int) = update { it.copy(midnightCutoffMinutes = value) }
    fun setWebDavUrl(value: String) = update { it.copy(webDavUrl = value) }
    fun setWebDavUsername(value: String) = update { it.copy(webDavUsername = value) }
    fun setWebDavPath(value: String) = update { it.copy(webDavPath = value) }
    fun setFocusMinutes(value: Int) = update { it.copy(defaultFocusMinutes = value) }
    fun setBreakMinutes(value: Int) = update { it.copy(defaultBreakMinutes = value) }
    fun setAutoBreak(value: Boolean) = update { it.copy(autoStartBreak = value) }

    fun setHomeWallpaper(key: String) = runTask("壁纸设置失败") {
        mediaLock.withLock {
            if (key.startsWith("custom:")) {
                val id = key.removePrefix("custom:")
                val image = mediaDao.observeAll().first().find { it.id == id && it.type == "IMAGE" }
                check(image != null && withContext(Dispatchers.IO) { privateCopy(image) } != null) {
                    "本机找不到这张图片，请重新导入"
                }
            } else {
                require(HomeWallpaperPresets.any { it.key == key }) { "未知壁纸" }
            }
            save { it.copy(homeWallpaperPreset = key) }
        }
    }

    fun setUpdateAutoCheck(enabled: Boolean) = viewModelScope.launch {
        preferences.update { it.copy(updateAutoCheck = enabled) }
        scheduleUpdateChecks(enabled, preferences.settings.first().updateAutoDownload)
    }
    fun setUpdateAutoDownload(enabled: Boolean) = viewModelScope.launch {
        preferences.update { it.copy(updateAutoDownload = enabled) }
        scheduleUpdateChecks(preferences.settings.first().updateAutoCheck, enabled)
    }

    private fun scheduleUpdateChecks(enabled: Boolean, autoDownload: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) { manager.cancelUniqueWork("bananaclock-update-check"); return }
        val request = PeriodicWorkRequestBuilder<com.bananaclock.app.data.update.UpdateWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (autoDownload) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork("bananaclock-update-check", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun checkForUpdate() = viewModelScope.launch {
        if (!_updateBusy.compareAndSet(false, true)) return@launch
        try {
            val release = updates.latest()
            _update.value = release.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
            _status.value = if (_update.value == null) "当前已是最新版本" else "发现 ${release.tag}，可下载更新"
        } catch (e: Exception) { _status.value = "检查更新失败：${e.message ?: "网络错误"}" }
        finally { _updateBusy.value = false }
    }

    fun downloadAndInstall() = viewModelScope.launch {
        val release = _update.value ?: return@launch
        if (!_updateBusy.compareAndSet(false, true)) return@launch
        try {
            val apk = updates.download(release)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            if (!context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(settingsIntent)
                _status.value = "请授权本应用安装未知来源应用后，再次点击安装"
            } else {
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                _status.value = "已交由 Android 安装器确认"
            }
        } catch (e: Exception) { _status.value = "更新失败：${e.message ?: "未知错误"}" }
        finally { _updateBusy.value = false }
    }

    internal fun setMediaSync(target: WebDavDestination, enabled: Boolean) = runTask("媒体同步设置失败") {
        if (enabled) {
            require(target.username.isNotBlank()) { "请填写 WebDAV 账号" }
            WebDavProtocol.buildTarget(WebDavProtocol.parseHttpsUrl(target.url), target.path)
        }
        save { it.withMediaConsent(target, enabled) }
    }

    fun setAutoSync(enabled: Boolean) = runTask("自动同步设置失败") {
        save {
            check(!enabled || it.webDavRequest != null) { "请重新授权媒体同步，或改用新的纯数据目录" }
            it.copy(autoSync = enabled)
        }
        val manager = WorkManager.getInstance(context)
        if (enabled) manager.enqueueUniquePeriodicWork(
            "bananaclock-webdav", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).build(),
        ) else manager.cancelUniqueWork("bananaclock-webdav")
    }

    fun savePassword(value: String) = runIo("密码保存失败") {
        credentials.save(value)
        "WebDAV 密码已加密保存"
    }

    fun testWebDav() = runIo("连接失败") {
        val s = preferences.settings.first()
        val code = webDav.testConnection(s.webDavUrl, s.webDavUsername).getOrThrow()
        "连接成功（HTTP $code）"
    }

    internal fun syncNow(request: WebDavSyncRequest) = transfer("正在同步…", "同步失败") { progress ->
        check(preferences.settings.first().webDavRequest == request) { "同步设置已变更，请确认后重试" }
        val result = webDav.syncConfigured(request, progress).getOrThrow()
        preferences.update { if (it.webDavRequest == request) it.copy(webDavSyncError = "") else it }
        refreshAfterMerge()
        result
    }

    fun exportArchive(uri: Uri) = transfer("正在准备完整备份…", "完整备份导出失败") { progress ->
        portable.exportArchive(uri, progress)
    }

    fun importArchive(uri: Uri) = transfer("正在检查完整备份…", "完整备份恢复失败") { progress ->
        portable.importArchive(uri, progress).also { refreshAfterMerge() }
    }

    private fun transfer(initial: String, failure: String, action: suspend ((String) -> Unit) -> String) {
        if (transferJob?.isCompleted == false) return
        transferJob = viewModelScope.launch {
            _transferProgress.value = initial
            try {
                _transferResult.value = withContext(Dispatchers.IO) {
                    action { _transferProgress.value = it }
                }
            } catch (e: CancellationException) {
                _transferResult.value = "操作已取消。已提交的更改不会撤销；同步中断后请重试，导出中断后请检查并删除不完整的文件。"
                throw e
            } catch (e: Exception) {
                _transferResult.value = "$failure：${e.message ?: "请稍后重试"}"
            } finally {
                _transferProgress.value = null
            }
        }
    }

    fun exportJson(uri: Uri) = runIo("导出失败") {
        backup.write(uri) { backup.exportJson(it) }
        "JSON 数据备份已导出（不包含自定义图片和音频文件）"
    }

    fun importJson(uri: Uri) = runIo("恢复失败") {
        val applied = backup.importJson(backup.read(uri))
        refreshAfterMerge()
        buildString {
            append("备份已合并恢复（媒体文件不随备份迁移）")
            if (applied.skippedLegacyMediaCount > 0) append("；已跳过 ${applied.skippedLegacyMediaCount} 条旧媒体路径记录")
            if (applied.scheduleWarnings.isNotEmpty()) append("；").append(applied.scheduleWarnings.joinToString("；"))
        }
    }

    fun exportCsv(uri: Uri, type: String) = runIo("CSV 导出失败") {
        backup.write(uri) { backup.exportCsv(type, it) }
        "CSV 已导出"
    }

    private suspend fun refreshAfterMerge() = mediaLock.withLock {
        val key = preferences.settings.first().homeWallpaperPreset
        val missing = key.startsWith("custom:") && mediaDao.observeAll().first().none {
            it.type == "IMAGE" && "custom:${it.id}" == key && privateCopy(it) != null
        }
        if (missing) clearWallpaper(key) else WidgetRefreshHelper.refreshAll(context)
    }

    fun importMedia(uri: Uri, type: String) {
        if (!_importing.compareAndSet(false, true)) return
        runTask("导入失败") {
            try {
                withContext(Dispatchers.IO) { copyMedia(uri, type) }
                _status.value = if (type == "AUDIO") "音频已导入" else "背景图片已导入"
            } finally {
                _importing.value = false
            }
        }
    }

    private suspend fun copyMedia(uri: Uri, type: String) {
        val directory = localMedia.directory(type)
        check(directory.isDirectory || directory.mkdirs()) { "无法创建媒体目录" }
        val resolver = context.contentResolver
        val label = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
        val name = label.orEmpty().substringAfterLast('/').trim().take(160)
            .ifBlank { if (type == "AUDIO") "本地音频" else "本地图片" }
        // Provider names are labels only. Duplicate names must never overwrite existing imports.
        val suffix = name.substringAfterLast('.', "").takeIf { it.matches(Regex("[a-zA-Z0-9]{1,10}")) }
        val target = File.createTempFile("import_", suffix?.let { ".$it" } ?: ".bin", directory)
        try {
            resolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                ?: error("无法读取所选文件")
            val duration = if (type == "AUDIO") {
                target.readAudio {
                    check(extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") { "没有可用的音轨" }
                    extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(target.path, bounds)
                check(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法识别图片格式" }
                null
            }
            mediaLock.withLock {
                currentCoroutineContext().ensureActive()
                // Once the insert starts, cancellation must not remove a successfully committed copy.
                withContext(NonCancellable) {
                    mediaDao.upsert(CustomMediaAssetEntity(
                        type = type, displayName = name, localFilePath = target.absolutePath, durationMillis = duration,
                    ))
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    fun deleteMedia(id: String) = runIo("删除失败") {
        mediaLock.withLock {
            val active = mediaDao.observeAll().first()
            clearWallpaper("custom:$id")
            val asset = active.find { it.id == id } ?: return@withLock "该媒体已移除"
            val file = privateCopy(asset)
            // Older imports could share a path. Keep a copy while another live row uses it.
            val shared = file != null && active.any {
                it.id != id && privateCopy(it) == file
            }
            mediaDao.upsert(asset.copy(
                isDeleted = true, localFilePath = "", updatedAt = maxOf(asset.updatedAt, System.currentTimeMillis()),
            ))
            when {
                file != null && !shared && !file.delete() && file.exists() -> "已移除记录，但未能清理本地副本"
                else -> "已从媒体库移除，原文件未改动"
            }
        }
    }

    private suspend fun clearWallpaper(key: String) {
        save { if (it.homeWallpaperPreset == key) it.copy(homeWallpaperPreset = "none") else it }
    }

    private fun privateCopy(asset: CustomMediaAssetEntity): File? = localMedia.privateCopy(asset)

    fun refreshWidgets() {
        pendingRefresh?.cancel()
        WidgetRefreshHelper.refreshAll(context)
        _status.value = "小组件刷新请求已发送"
    }

    private fun update(transform: (UserSettings) -> UserSettings) = runTask("设置保存失败") { save(transform) }

    private suspend fun save(transform: (UserSettings) -> UserSettings) {
        var changed = false
        preferences.update { current -> transform(current).also { changed = it != current } }
        if (changed) withContext(Dispatchers.Main.immediate) {
            // Coalesce refreshes during rapid edits, without delaying preference writes.
            pendingRefresh?.cancel()
            pendingRefresh = viewModelScope.launch {
                delay(250)
                WidgetRefreshHelper.refreshAll(context)
            }
        }
    }

    private fun runIo(failure: String, action: suspend () -> String) = runTask(failure) {
        _status.value = withContext(Dispatchers.IO) { action() }
    }

    private fun runTask(failure: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = "$failure：${e.message ?: "请稍后重试"}"
            }
        }
    }
}
