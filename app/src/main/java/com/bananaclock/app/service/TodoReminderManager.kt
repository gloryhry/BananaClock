package com.bananaclock.app.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bananaclock.app.MainActivity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.data.repository.nextRollover
import com.bananaclock.app.data.repository.reminderAt
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Called by TodoRepository on IO, after the corresponding Room transaction commits. */
@Singleton
class TodoReminderManager @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val alarms = checkNotNull(context.getSystemService(AlarmManager::class.java))
    private val notifications = NotificationManagerCompat.from(context)
    // A pending alarm can be late under Doze. Reopening the list must not push it to tomorrow.
    // This index contains no task text; Room remains authoritative for all reminder settings.
    private val pending by lazy { context.getSharedPreferences("todo_pending_alarms", Context.MODE_PRIVATE) }

    // Exact-alarm access can be revoked while the process is dead. The token's existence
    // alone does not prove that Android still has an alarm for it on our first restore.
    private var restored = false

    internal fun restore(tasks: List<TodoItemEntity>, force: Boolean) {
        val scheduled = pending.all.keys.toMutableSet()
        for (task in tasks) {
            val known = scheduled.remove(task.id)
            if (known || task.reminderTimeMinutes != null) update(task, force = force || !restored)
        }
        scheduled.forEach(::cancel)
        scheduleRollover(tasks)
        restored = true
    }

    internal fun scheduleRollover(tasks: List<TodoItemEntity>) {
        val zone = ZoneId.systemDefault()
        val next = tasks.asSequence().mapNotNull { it.nextRollover(zone) }.minOrNull()
        val intent = Intent(context, TodoReminderReceiver::class.java).setAction(ACTION_ROLLOVER)
        val operation = PendingIntent.getBroadcast(context, 0, intent, FLAGS)
        if (next == null) {
            alarms.cancel(operation)
            return
        }
        // Only one housekeeping alarm. It need not wake a sleeping device; a user-facing
        // reminder is scheduled independently and performs the same rollover before delivery.
        try {
            alarms.set(AlarmManager.RTC, next.atStartOfDay(zone).toInstant().toEpochMilli(), operation)
        } catch (error: RuntimeException) {
            Log.w(TAG, "无法安排待办跨日更新", error)
        }
    }

    internal fun update(task: TodoItemEntity, delivered: Boolean = false, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val previous = pending.getLong(task.id, 0L)
        val zone = ZoneId.systemDefault()
        // Include delays across midnight, e.g. an inexact 23:59 alarm still pending at 00:01.
        val late = !delivered && previous in 1L..now &&
            (task.repeatRuleJson == "NONE" || now - previous < TimeUnit.DAYS.toMillis(1)) &&
            task.reminderAt(previous - 1, zone) == previous
        val next = if (late) previous else task.reminderAt(now, zone)
        if (next == null) {
            cancel(task.id)
            return
        }
        // Completing a recurring task after today's notification may not change the next alarm.
        if (!delivered && (task.isCompleted || previous != next)) dismiss(task.id)
        if (!force && !delivered && previous == next && existing(task.id) != null) return
        val intent = alarmIntent(task.id).putExtra(EXTRA_AT, next)
        val operation = PendingIntent.getBroadcast(context, 0, intent, FLAGS)
        // AlarmManager replaces an existing alarm with this exact PendingIntent identity.
        if (schedule(next, operation)) {
            if (previous != next) pending.edit().putLong(task.id, next).apply()
        } else {
            // Don't leave the previous trigger in the index after a failed replacement.
            cancel(task.id)
        }
    }

    internal fun isPending(id: String, at: Long) = pending.getLong(id, 0L) == at

    internal fun cancel(id: String) {
        existing(id)?.let { operation ->
            alarms.cancel(operation)
            operation.cancel()
        }
        pending.edit().remove(id).apply()
        dismiss(id)
    }

    private fun schedule(at: Long, operation: PendingIntent): Boolean {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return true
            }
        } catch (_: SecurityException) {
            // Special access can be revoked between the check and setExactAndAllowWhileIdle.
        } catch (error: RuntimeException) {
            Log.w(TAG, "无法安排精确待办提醒", error)
        }
        return try {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "无法安排待办提醒", error)
            false
        }
    }

    private fun existing(id: String): PendingIntent? = PendingIntent.getBroadcast(
        context, 0, alarmIntent(id), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    )

    // Intent extras do not participate in PendingIntent equality. An encoded path, unlike
    // String.hashCode(), gives distinct alarm and tap identities even for colliding IDs.
    private fun taskUri(id: String) = Uri.Builder().scheme("bananaclock").authority("todo").appendPath(id).build()
    private fun alarmIntent(id: String) = Intent(context, TodoReminderReceiver::class.java)
        .setAction(ACTION_REMIND).setData(taskUri(id))

    private fun dismiss(id: String) = notifications.cancel(id, NOTIFICATION_ID)

    internal fun notify(task: TodoItemEntity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!notifications.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "待办提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "按设定时间提醒你开始待办"
                },
            )
        }
        val open = Intent(context, MainActivity::class.java).apply {
            data = taskUri(task.id)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_START_TODO_ID, task.id)
        }
        val contentIntent = PendingIntent.getActivity(context, 0, open, FLAGS)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(task.title)
            .setContentText("待办时间到了，点击开始专注")
            .setContentIntent(contentIntent)
            .addAction(0, "开始专注", contentIntent)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        try {
            notifications.notify(task.id, NOTIFICATION_ID, notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "待办通知权限已关闭", error)
        }
    }

    companion object {
        internal const val ACTION_REMIND = "com.bananaclock.app.action.TODO_REMIND"
        internal const val ACTION_ROLLOVER = "com.bananaclock.app.action.TODO_ROLLOVER"
        internal const val EXTRA_AT = "todo_reminder_at"
        private const val TAG = "TodoReminderManager"
        private const val CHANNEL = "todo_reminders"
        private const val NOTIFICATION_ID = 1
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}
