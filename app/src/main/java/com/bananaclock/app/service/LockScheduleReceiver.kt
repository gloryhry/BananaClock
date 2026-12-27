package com.bananaclock.app.service

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LockScheduleReceiver : BroadcastReceiver() {
    @Inject lateinit var coordinator: LockScheduleCoordinator

    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    LockScheduleManager.ACTION_START, LockScheduleManager.ACTION_STOP -> {
                        // Legacy broadcasts have no occurrence/version. They may refresh alarms,
                        // but cannot start a session based on an obsolete duration extra.
                        val id = intent.data?.lastPathSegment
                            ?: intent.getStringExtra(LockScheduleManager.EXTRA_SCHEDULE_ID) ?: return@launch
                        coordinator.onAlarm(
                            id, intent.action == LockScheduleManager.ACTION_START,
                            intent.getLongExtra(LockScheduleManager.EXTRA_UPDATED_AT, Long.MIN_VALUE),
                            intent.getLongExtra(LockScheduleManager.EXTRA_AT, Long.MIN_VALUE),
                        )
                    }
                    Intent.ACTION_BOOT_COMPLETED -> coordinator.onBoot()
                    Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
                    Intent.ACTION_DATE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                        coordinator.reconcileAll()
                }
            } finally {
                result.finish()
            }
        }
    }
}
