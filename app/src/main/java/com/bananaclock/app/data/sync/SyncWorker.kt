package com.bananaclock.app.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.WebDavSyncRequest
import com.bananaclock.app.data.preferences.backgroundWebDavRequest
import com.bananaclock.app.widget.WidgetRefreshHelper
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val adapter: WebDavSyncAdapter,
    private val preferences: UserPreferencesDataStore,
) : CoroutineWorker(appContext, params) {
    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun doWork(): Result {
        // Abort in-flight work if the user revokes consent, changes target or stops automatic sync.
        val (request, result) = preferences.settings.map { it.backgroundWebDavRequest }
            .distinctUntilChanged().mapLatest { request ->
                request?.let { it to adapter.syncConfigured(it) }
            }.first() ?: return Result.success()
        val error = result.exceptionOrNull()
        if (error == null) {
            WidgetRefreshHelper.refreshAll(applicationContext)
            return Result.success()
        }
        if (error is CancellationException) throw error
        if (error is IOException && error !is WebDavConfigurationException) return Result.retry()
        // Periodic work runs again even after failure. Keep it paused pending a successful manual sync.
        preferences.update { current ->
            if (current.backgroundWebDavRequest == request) {
                current.copy(webDavSyncError = error.message?.take(500).orEmpty().ifBlank { "请检查同步设置和媒体文件" })
            } else current
        }
        return Result.failure()
    }
}

internal suspend fun WebDavSyncAdapter.syncConfigured(
    request: WebDavSyncRequest,
    onProgress: (String) -> Unit = {},
): Result<String> = with(request.destination) {
    syncNow(url, username, path, includeMedia = request.includeMedia, onProgress = onProgress)
}
