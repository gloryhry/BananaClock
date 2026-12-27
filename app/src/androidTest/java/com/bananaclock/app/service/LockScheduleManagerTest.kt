package com.bananaclock.app.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LockScheduleManagerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alarms = LockScheduleManager(context)
    private val actions = listOf(LockScheduleManager.ACTION_START, LockScheduleManager.ACTION_STOP)

    @Test fun legacyTokensAreRemovedAndCollidingIdsHaveIndependentAlarmPairs() {
        val prefix = "test/${UUID.randomUUID()}/"
        val first = LockScheduleEntity(id = "${prefix}Aa", name = "test", startMinutesOfDay = 1,
            endMinutesOfDay = 2, daysOfWeekMask = 1)
        val second = first.copy(id = "${prefix}BB")
        assertEquals(first.id.hashCode(), second.id.hashCode())
        // Schedule only far-future boundaries. No service should be started by this test.
        val tomorrow = System.currentTimeMillis() + 86_400_000L
        val boundaries = LockBoundaries(tomorrow, tomorrow + 60_000L)
        try {
            for (action in actions) assertNotNull(token(first.id, action, legacy = true, create = true))
            alarms.schedule(first, boundaries)
            for (action in actions) assertNull(token(first.id, action, legacy = true))
            alarms.schedule(second, boundaries)
            for (action in actions) {
                assertNotNull(token(first.id, action))
                assertNotNull(token(second.id, action))
            }
            alarms.cancel(first.id)
            for (action in actions) {
                assertNull(token(first.id, action))
                assertNotNull(token(second.id, action))
            }
        } finally {
            alarms.cancel(first.id)
            alarms.cancel(second.id)
        }
    }

    private fun token(id: String, action: String, legacy: Boolean = false, create: Boolean = false): PendingIntent? {
        val intent = Intent(context, LockScheduleReceiver::class.java).setAction(action)
        if (!legacy) intent.data = Uri.Builder().scheme("bananaclock").authority("lock-schedule").appendPath(id).build()
        val code = if (legacy) id.hashCode() xor (actions.indexOf(action) + 1) else 0
        val flags = if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, code, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }
}
