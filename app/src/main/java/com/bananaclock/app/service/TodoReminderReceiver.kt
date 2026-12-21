package com.bananaclock.app.service

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.bananaclock.app.data.repository.TodoRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class TodoReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var repository: TodoRepository

    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    TodoReminderManager.ACTION_REMIND -> {
                        val id = intent.data?.lastPathSegment ?: return@launch
                        val at = intent.getLongExtra(TodoReminderManager.EXTRA_AT, 0L)
                        if (at > 0) repository.onReminder(id, at)
                    }
                    TodoReminderManager.ACTION_ROLLOVER, Intent.ACTION_DATE_CHANGED -> repository.refreshReminders()
                    Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                    Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
                    AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> repository.refreshReminders(force = true)
                }
            } catch (error: Exception) {
                Log.e("TodoReminderReceiver", "待办提醒处理失败", error)
            } finally {
                result.finish()
            }
        }
    }
}
