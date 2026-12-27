package com.bananaclock.app.data.update

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bananaclock.app.BuildConfig
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class UpdateWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val repository: UpdateRepository,
    private val preferences: UserPreferencesDataStore,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val settings = preferences.settings.first()
        if (!settings.updateAutoCheck) return Result.success()
        return try {
            val release = repository.latest()
            if (release.versionCode > BuildConfig.VERSION_CODE) {
                preferences.update { it.copy(updateLastTag = release.tag) }
                if (settings.updateAutoDownload) repository.download(release)
            } else {
                preferences.update { it.copy(updateLastTag = "") }
            }
            Result.success()
        } catch (_: Exception) { Result.retry() }
    }
}
