package com.bananaclock.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class LockScheduleManager(private val context: Context) {
    private val alarm = context.getSystemService(AlarmManager::class.java)

    fun reschedule(schedule: LockScheduleEntity) {
        cancel(schedule.id)
        if (!schedule.isEnabled || schedule.isDeleted || schedule.startMinutesOfDay == schedule.endMinutesOfDay) return
        val now = LocalDateTime.now()
        val candidates = mutableListOf<Boundary>()
        for (offset in -1L..8L) {
            val date = LocalDate.now().plusDays(offset)
            val bit = 1 shl (date.dayOfWeek.value - 1)
            if (schedule.daysOfWeekMask and bit == 0) continue
            val start = LocalDateTime.of(date, LocalTime.of(schedule.startMinutesOfDay / 60, schedule.startMinutesOfDay % 60))
            val endDate = if (schedule.endMinutesOfDay <= schedule.startMinutesOfDay) date.plusDays(1) else date
            val end = LocalDateTime.of(endDate, LocalTime.of(schedule.endMinutesOfDay / 60, schedule.endMinutesOfDay % 60))
            if (start.isAfter(now)) candidates += Boundary(start, true, maxOf(1L, java.time.Duration.between(start, end).toMinutes()))
            if (end.isAfter(now)) candidates += Boundary(end, false, maxOf(1L, java.time.Duration.between(now, end).toMinutes()))
        }
        candidates.filter { it.start }.minByOrNull { it.at }?.let { set(schedule.id, it, START_REQUEST) }
        candidates.filterNot { it.start }.minByOrNull { it.at }?.let { set(schedule.id, it, STOP_REQUEST) }
    }

    fun cancel(id: String) { cancelOne(id, START_REQUEST); cancelOne(id, STOP_REQUEST) }
    private fun cancelOne(id: String, action: Int) { val pi = pending(id, action, null); alarm.cancel(pi) }
    private fun set(id: String, boundary: Boundary, requestBase: Int) {
        val pi = pending(id, requestBase, boundary.durationMinutes)
        val at = boundary.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        try {
            if (Build.VERSION.SDK_INT >= 31 && alarm.canScheduleExactAlarms()) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: SecurityException) { try { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) } catch (_: SecurityException) { } }
    }
    private fun pending(id: String, action: Int, durationMinutes: Long?): PendingIntent {
        val intent = Intent(context, LockScheduleReceiver::class.java).apply {
            this.action = if (action == START_REQUEST) ACTION_START else ACTION_STOP
            putExtra(EXTRA_SCHEDULE_ID, id); durationMinutes?.let { putExtra(EXTRA_DURATION_MINUTES, it.toInt()) }
        }
        return PendingIntent.getBroadcast(context, id.hashCode() xor action, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    private data class Boundary(val at: LocalDateTime, val start: Boolean, val durationMinutes: Long)
    companion object {
        const val ACTION_START = "com.bananaclock.app.action.SCHEDULE_START"
        const val ACTION_STOP = "com.bananaclock.app.action.SCHEDULE_STOP"
        const val EXTRA_SCHEDULE_ID = "schedule_id"; const val EXTRA_DURATION_MINUTES = "duration_minutes"
        private const val START_REQUEST = 1; private const val STOP_REQUEST = 2
    }
}
