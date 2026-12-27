package com.bananaclock.app.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val adapter: WebDavSyncAdapter,
    private val preferences: UserPreferencesDataStore,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val settings = preferences.settings.first()
        if (!settings.autoSync || settings.webDavUrl.isBlank() || settings.webDavUsername.isBlank()) return Result.success()
        return adapter.syncNow(settings.webDavUrl, settings.webDavUsername, settings.webDavPath).fold(
            onSuccess = { Result.success() },
            onFailure = { error -> if (error is WebDavConfigurationException) Result.success() else Result.retry() },
        )
    }
}
