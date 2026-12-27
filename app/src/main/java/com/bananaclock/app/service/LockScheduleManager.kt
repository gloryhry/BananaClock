package com.bananaclock.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.bananaclock.app.core.util.LockScheduleEvaluator
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

internal data class LockWindow(val start: Long, val end: Long)

internal fun LockScheduleEntity.canSchedule() = isEnabled && !isDeleted && id.isNotBlank() &&
    daysOfWeekMask in 1..127 && startMinutesOfDay in 0..1439 && endMinutesOfDay in 0..1439 &&
    startMinutesOfDay != endMinutesOfDay

private fun LockScheduleEntity.windowOn(date: LocalDate, zone: ZoneId): LockWindow {
    val endDate = if (endMinutesOfDay < startMinutesOfDay) date.plusDays(1) else date
    val start = date.atTime(startMinutesOfDay / 60, startMinutesOfDay % 60).atZone(zone)
    val end = endDate.atTime(endMinutesOfDay / 60, endMinutesOfDay % 60).atZone(zone).withLaterOffsetAtOverlap()
    return LockWindow(start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli())
}

internal fun LockScheduleEntity.activeWindow(now: ZonedDateTime): LockWindow? {
    if (!canSchedule() || !LockScheduleEvaluator.isActive(
            startMinutesOfDay, endMinutesOfDay, daysOfWeekMask, now.toLocalDateTime(),
        )) return null
    // An overnight window belongs to the weekday on which it started, not the date of delivery.
    val date = if (now.hour * 60 + now.minute < startMinutesOfDay) now.toLocalDate().minusDays(1) else now.toLocalDate()
    val at = now.toInstant().toEpochMilli()
    return windowOn(date, now.zone).takeIf { at >= it.start && at < it.end }
}

/** The next stop may belong to an occurrence that began yesterday, before the next start. */
internal data class LockBoundaries(val nextStart: Long, val nextStop: Long)

internal fun LockScheduleEntity.nextBoundaries(now: ZonedDateTime): LockBoundaries {
    val at = now.toInstant().toEpochMilli()
    var stop: Long? = null
    // Include a second week in case a daylight-saving gap swallowed this week's entire window.
    for (offset in -1L..14L) {
        val date = now.toLocalDate().plusDays(offset)
        if (daysOfWeekMask and LockScheduleEvaluator.dayBit(date.dayOfWeek) == 0) continue
        val window = windowOn(date, now.zone)
        if (window.end <= window.start || window.end <= at) continue
        if (stop == null) stop = window.end
        if (window.start > at) return LockBoundaries(window.start, stop)
    }
    error("No future lock schedule boundary")
}

internal interface LockAlarmScheduler {
    fun registeredIds(): Set<String>
    fun cancel(id: String)
    fun schedule(row: LockScheduleEntity, boundaries: LockBoundaries)
}

/** Called only under the coordinator's mutex. Room is authoritative; the index just tracks orphan IDs. */
internal class LockScheduleManager(private val context: Context) : LockAlarmScheduler {
    private val alarm by lazy { checkNotNull(context.getSystemService(AlarmManager::class.java)) }
    private val registry by lazy { context.getSharedPreferences("lock_schedule_alarms", Context.MODE_PRIVATE) }

    override fun registeredIds(): Set<String> = registry.all.keys

    override fun cancel(id: String) {
        // Older versions used only a hash-based request code and no Intent data. Remove both
        // identities without creating new PendingIntents or overwriting an in-flight event's extras.
        var failure: RuntimeException? = null
        for (action in listOf(ACTION_START, ACTION_STOP)) {
            for (legacy in listOf(false, true)) {
                try {
                    val code = if (legacy) id.hashCode() xor (if (action == ACTION_START) 1 else 2) else 0
                    val intent = alarmIntent(id, action, legacy)
                    val token = PendingIntent.getBroadcast(context, code, intent,
                        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: continue
                    alarm.cancel(token)
                    token.cancel()
                } catch (error: RuntimeException) {
                    failure = error // Still attempt cancellation of the other boundary.
                }
            }
        }
        failure?.let { throw it }
        registry.edit().remove(id).apply()
    }

    override fun schedule(row: LockScheduleEntity, boundaries: LockBoundaries) {
        cancel(row.id)
        registry.edit().putBoolean(row.id, true).apply()
        // Never register a new start if even its stop could not be registered.
        set(row, ACTION_STOP, boundaries.nextStop)
        set(row, ACTION_START, boundaries.nextStart)
    }

    private fun set(row: LockScheduleEntity, action: String, at: Long) {
        val intent = alarmIntent(row.id, action).putExtra(EXTRA_UPDATED_AT, row.updatedAt).putExtra(EXTRA_AT, at)
        val token = PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
                return
            }
        } catch (_: SecurityException) {
            // Access can be revoked between checking and setting the exact alarm.
        }
        // If this also fails, propagate the error to the coordinator for reporting and retry.
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
    }

    private fun alarmIntent(id: String, action: String, legacy: Boolean = false) =
        Intent(context, LockScheduleReceiver::class.java).setAction(action).apply {
            if (!legacy) data = Uri.Builder().scheme("bananaclock").authority("lock-schedule").appendPath(id).build()
        }

    companion object {
        const val ACTION_START = "com.bananaclock.app.action.SCHEDULE_START"
        const val ACTION_STOP = "com.bananaclock.app.action.SCHEDULE_STOP"
        const val EXTRA_SCHEDULE_ID = "schedule_id" // Legacy alarms only.
        const val EXTRA_UPDATED_AT = "schedule_updated_at"
        const val EXTRA_AT = "boundary_at_millis"
    }
}
