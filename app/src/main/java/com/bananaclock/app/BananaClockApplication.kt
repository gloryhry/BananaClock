package com.bananaclock.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.bananaclock.app.service.LockScheduleCoordinator
import com.bananaclock.app.data.sync.PortableBackupManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@HiltAndroidApp
class BananaClockApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var lockSchedules: LockScheduleCoordinator
    @Inject lateinit var portable: PortableBackupManager

    override fun onCreate() {
        super.onCreate()
        // A previous process may have died after a Room commit or lost exact-alarm access.
        CoroutineScope(Dispatchers.IO).launch { lockSchedules.reconcileAll() }
        CoroutineScope(Dispatchers.IO).launch { portable.cleanInterruptedTransfers() }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()
}
