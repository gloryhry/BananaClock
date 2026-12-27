package com.bananaclock.app.service

import android.content.Context
import android.util.Log
import com.bananaclock.app.data.local.dao.LockScheduleDao
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** All alarm writers, including broadcast delivery, re-read Room under this process-wide lock. */
@Singleton
class LockScheduleCoordinator internal constructor(
    private val readRows: suspend () -> List<LockScheduleEntity>,
    private val alarms: LockAlarmScheduler,
    private val startScheduled: (Long) -> Unit,
    private val stopScheduled: () -> Unit,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val report: (Exception) -> Unit = {},
    private val retryScope: CoroutineScope? = null,
) {
    @Inject constructor(schedules: LockScheduleDao, @ApplicationContext context: Context) : this(
        readRows = schedules::getAllRaw,
        alarms = LockScheduleManager(context),
        startScheduled = { FocusLockService.startScheduled(context, it) },
        stopScheduled = { FocusLockService.stopScheduled(context) },
        report = { Log.w("LockScheduleCoordinator", "定时锁机闹钟协调失败", it) },
        retryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    data class Result(val success: Boolean, val warnings: List<String> = emptyList())

    private val mutex = Mutex()
    private var retry: Job? = null

    /** Only future boundaries are armed after a save or merge. Never start a lock here. */
    suspend fun reconcile(ids: Set<String>): Result = if (ids.isEmpty()) Result(true) else update(ids)

    suspend fun reconcileAll(): Result = update(ids = null)

    internal suspend fun onBoot(): Result = update(ids = null, boot = true)

    internal suspend fun onAlarm(id: String, start: Boolean, version: Long, at: Long): Result =
        update(setOf(id), event = if (start) StartEvent(id, version, at) else null)

    private data class StartEvent(val id: String, val version: Long, val at: Long)

    private suspend fun update(
        ids: Set<String>?, event: StartEvent? = null, boot: Boolean = false, allowRetry: Boolean = true,
    ): Result = withContext(Dispatchers.IO) {
        mutex.withLock {
            var failed = false
            try {
                val rows = readRows().associateBy { it.id }
                val time = now()
                val active = rows.mapNotNull { (id, row) -> row.activeWindow(time)?.let { id to it } }.toMap()
                // A late alarm may still be useful, but only for this exact occurrence and version.
                val end = when {
                    boot -> active.values.maxOfOrNull { it.end }
                    event != null && rows[event.id]?.updatedAt == event.version ->
                        active[event.id]?.takeIf { it.start == event.at }?.end
                    else -> null
                }
                if (end != null) startScheduled(end - time.toInstant().toEpochMilli())
                if (active.isEmpty()) stopScheduled()

                for (id in ids ?: (rows.keys + alarms.registeredIds())) {
                    try {
                        val row = rows[id]
                        if (row == null || !row.canSchedule()) alarms.cancel(id)
                        else alarms.schedule(row, row.nextBoundaries(time))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // Failure for one pair must not silently skip the rest of the committed rows.
                        report(error)
                        failed = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report(error)
                failed = true
            }
            if (!failed) return@withLock Result(true)
            if (allowRetry && retry?.isActive != true) {
                // Coalesce failures, retry once outside the caller's lifetime, then rely on full
                // startup/permission recovery. A retry must never replay a start event.
                retry = retryScope?.launch {
                    delay(30_000L)
                    update(ids = null, allowRetry = false)
                }
            }
            Result(false, listOf("定时锁机计划已保存，部分系统闹钟尚未完成更新，请检查闹钟权限"))
        }
    }
}
