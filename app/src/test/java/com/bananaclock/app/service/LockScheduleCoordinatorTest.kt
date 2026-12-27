package com.bananaclock.app.service

import com.bananaclock.app.data.local.entity.LockScheduleEntity
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScheduleCoordinatorTest {
    private val monday = ZonedDateTime.parse("2026-12-21T00:00:00+08:00[Asia/Shanghai]")
    private var time = monday.plusHours(8)
    private val plan = LockScheduleEntity(
        id = "id", name = "自习", startMinutesOfDay = 540, endMinutesOfDay = 600,
        daysOfWeekMask = 1, updatedAt = 10L,
    )
    private val rows = mutableMapOf(plan.id to plan)
    private val alarms = FakeAlarms()
    private val starts = mutableListOf<Long>()
    private var stops = 0
    private var reads = 0
    private fun coordinator(retryScope: CoroutineScope? = null) = LockScheduleCoordinator(
        readRows = { reads++; rows.values.toList() }, alarms = alarms,
        startScheduled = { starts += it }, stopScheduled = { stops++ },
        now = { time }, retryScope = retryScope,
    )

    @Test fun changedIdsReadCurrentRowsAndReplaceBothBoundariesIdempotently() = runBlocking {
        val coordinator = coordinator()
        assertTrue(coordinator.reconcile(emptySet()).success)
        assertEquals(0, reads)
        assertTrue(coordinator.reconcile(setOf(plan.id)).success)
        assertEquals(LockBoundaries(at(9), at(10)), alarms.pending[plan.id])

        // Even a delayed notification about the old row must schedule the latest committed edit.
        rows[plan.id] = plan.copy(startMinutesOfDay = 660, endMinutesOfDay = 720, updatedAt = 20L)
        repeat(2) { coordinator.reconcile(setOf(plan.id)) }
        assertEquals(mapOf(plan.id to LockBoundaries(at(11), at(12))), alarms.pending)
        assertTrue(starts.isEmpty())
    }

    @Test fun disabledDeletedInvalidAndMissingIdsCancelAndFullRecoveryRemovesOrphans() = runBlocking {
        val coordinator = coordinator()
        for (bad in listOf(plan.copy(isEnabled = false), plan.copy(isDeleted = true),
            plan.copy(daysOfWeekMask = 128), plan.copy(startMinutesOfDay = -1),
            plan.copy(endMinutesOfDay = 1440), plan.copy(endMinutesOfDay = 540), null)) {
            alarms.pending[plan.id] = LockBoundaries(at(9), at(10))
            if (bad == null) rows.remove(plan.id) else rows[plan.id] = bad
            assertTrue(coordinator.reconcile(setOf(plan.id)).success)
            assertTrue(alarms.pending.isEmpty())
        }
        alarms.pending["orphan"] = LockBoundaries(at(9), at(10))
        assertTrue(coordinator.reconcileAll().success)
        assertTrue(alarms.pending.isEmpty())
    }

    @Test fun activeOvernightMergeDoesNotStartButBootResumesOnlyRemainingWindow() = runBlocking {
        val coordinator = coordinator()
        rows[plan.id] = plan.copy(startMinutesOfDay = 1320, endMinutesOfDay = 420)
        time = monday.plusDays(1).plusHours(6).plusMinutes(59).plusSeconds(45)
        coordinator.reconcile(setOf(plan.id))
        coordinator.reconcileAll()
        assertEquals(LockBoundaries(at(7 * 24 + 22), at(24 + 7)), alarms.pending[plan.id])
        assertTrue(starts.isEmpty())
        assertEquals(0, stops)
        coordinator.onBoot()
        assertEquals(listOf(15_000L), starts)
    }

    @Test fun startRequiresCurrentIdVersionAndOccurrenceAndUsesRemainingTime() = runBlocking {
        val coordinator = coordinator()
        time = monday.plusHours(9).plusMinutes(59).plusSeconds(50)
        coordinator.onAlarm("missing", true, plan.updatedAt, at(9))
        coordinator.onAlarm(plan.id, true, plan.updatedAt - 1, at(9))
        coordinator.onAlarm(plan.id, true, plan.updatedAt, at(9 - 7 * 24))
        rows[plan.id] = plan.copy(startMinutesOfDay = 550)
        coordinator.onAlarm(plan.id, true, plan.updatedAt, at(9))
        rows[plan.id] = plan.copy(isDeleted = true)
        coordinator.onAlarm(plan.id, true, plan.updatedAt, at(9))
        rows[plan.id] = plan.copy(isEnabled = false)
        coordinator.onAlarm(plan.id, true, plan.updatedAt, at(9))
        assertTrue(starts.isEmpty())
        rows[plan.id] = plan
        coordinator.onAlarm(plan.id, true, plan.updatedAt, at(9))
        assertEquals(listOf(10_000L), starts)
        time = monday.plusHours(10)
        coordinator.onAlarm(plan.id, true, plan.updatedAt, at(9))
        assertEquals(1, starts.size)
    }

    @Test fun otherActiveWindowPreventsScheduledStopUntilLastOneIsDisabled() = runBlocking {
        val coordinator = coordinator()
        time = monday.plusHours(10)
        rows["second"] = plan.copy(id = "second", endMinutesOfDay = 660)
        coordinator.onAlarm(plan.id, false, plan.updatedAt, at(10))
        assertEquals(0, stops)
        rows["second"] = rows.getValue("second").copy(isEnabled = false)
        coordinator.reconcile(setOf("second"))
        assertEquals(1, stops)
        assertTrue(starts.isEmpty())
    }

    @Test fun partialFailureReportsWarningSchedulesOtherRowsAndRetriesWithoutStarting() {
        rows["second"] = plan.copy(id = "second")
        alarms.failOnce = plan.id
        runTest {
            val result = coordinator(retryScope = this).reconcile(rows.keys)
            assertFalse(result.success)
            assertTrue(result.warnings.isNotEmpty())
            // runTest also runs the process-scope retry using virtual time before it returns.
        }
        assertEquals(2, reads)
        assertEquals(listOf(plan.id, "second", plan.id, "second"), alarms.attempts)
        assertEquals(rows.keys, alarms.pending.keys)
        assertTrue(starts.isEmpty())
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotReportedAsAnAlarmFailure() {
        runBlocking {
            LockScheduleCoordinator(
                readRows = { throw CancellationException() }, alarms = alarms,
                startScheduled = {}, stopScheduled = {}, now = { time },
            ).reconcileAll()
        }
    }

    private fun at(hours: Int) = monday.plusHours(hours.toLong()).toInstant().toEpochMilli()

    private class FakeAlarms : LockAlarmScheduler {
        val pending = mutableMapOf<String, LockBoundaries>()
        val attempts = mutableListOf<String>()
        var failOnce: String? = null

        override fun registeredIds() = pending.keys.toSet()
        override fun cancel(id: String) { pending.remove(id) }
        override fun schedule(row: LockScheduleEntity, boundaries: LockBoundaries) {
            attempts += row.id
            if (row.id == failOnce) {
                failOnce = null
                throw SecurityException("AlarmManager unavailable")
            }
            pending[row.id] = boundaries
        }
    }
}
