package com.bananaclock.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.bananaclock.app.core.util.LockScheduleEvaluator
import com.bananaclock.app.data.local.dao.LockScheduleDao
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LockScheduleReceiver : BroadcastReceiver() {
    @Inject lateinit var schedules: LockScheduleDao
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val enabled = schedules.getEnabled()
                when (intent.action) {
                    LockScheduleManager.ACTION_START -> {
                        val duration = intent.getIntExtra(LockScheduleManager.EXTRA_DURATION_MINUTES, 30).coerceAtLeast(1)
                        FocusLockService.startFree(context, duration)
                    }
                    LockScheduleManager.ACTION_STOP -> {
                        val now = java.time.LocalDateTime.now()
                        val stillActive = enabled.any { LockScheduleEvaluator.isActive(it.startMinutesOfDay, it.endMinutesOfDay, it.daysOfWeekMask, now) }
                        if (!stillActive) FocusLockService.stopScheduled(context)
                    }
                    Intent.ACTION_BOOT_COMPLETED -> {
                        val manager = LockScheduleManager(context)
                        enabled.forEach(manager::reschedule)
                        val now = java.time.LocalDateTime.now()
                        val active = enabled.filter { LockScheduleEvaluator.isActive(it.startMinutesOfDay, it.endMinutesOfDay, it.daysOfWeekMask, now) }
                        active.firstOrNull()?.let {
                            val end = if (it.endMinutesOfDay <= it.startMinutesOfDay) now.toLocalDate().plusDays(1) else now.toLocalDate()
                            val endAt = java.time.LocalDateTime.of(end, java.time.LocalTime.of(it.endMinutesOfDay / 60, it.endMinutesOfDay % 60))
                            FocusLockService.startFree(context, java.time.Duration.between(now, endAt).toMinutes().toInt().coerceAtLeast(1))
                        }
                    }
                }
                if (intent.action != Intent.ACTION_BOOT_COMPLETED) enabled.forEach(LockScheduleManager(context)::reschedule)
            } finally { result.finish() }
        }
    }
}
