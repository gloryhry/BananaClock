package com.bananaclock.app.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.bananaclock.app.MainActivity
import com.bananaclock.app.core.util.LockScheduleEvaluator
import com.bananaclock.app.data.local.dao.LockScheduleDao
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.feature.lock.LockPermissionHelper
import com.bananaclock.app.feature.lock.LockPolicyStore
import dagger.hilt.android.AndroidEntryPoint
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class FocusLockService : Service() {
    @Inject lateinit var policy: LockPolicyStore
    @Inject lateinit var schedules: LockScheduleDao
    @Inject lateinit var preferences: UserPreferencesDataStore

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var monitor: Job? = null
    private var scheduleWatch: Job? = null
    private var overlay: FocusOverlayManager? = null
    private var lastStartId = 0
    private var notifiedEnd = 0L
    private var palette = "coral"

    // Only the main thread mutates session ownership. Durations use elapsed time (including sleep);
    // weekly windows follow the local wall clock, including overnight and time-zone changes.
    private var manualEnd = 0L
    private var focusEnd = 0L
    private var pendingFreeEnd = 0L
    private var followingSchedules = false
    private var scheduleRows: List<LockScheduleEntity>? = null
    private var temporaryPackage: String? = null
    private var temporaryEnd = 0L
    private var navigatingUntil = 0L

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            preferences.settings.catch { /* The default palette is usable without preferences. */ }
                .collect { palette = it.themePalette }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_START_FREE, ACTION_START_FOCUS -> {
                val duration = intent.getLongExtra(EXTRA_DURATION_MILLIS, 0L)
                if (duration <= 0L || !canMonitor(this)) {
                    shutdown()
                    return START_NOT_STICKY
                }
                val end = SystemClock.elapsedRealtime() + duration
                when {
                    intent.action == ACTION_START_FOCUS -> focusEnd = end
                    intent.getBooleanExtra(EXTRA_MANUAL, false) -> manualEnd = maxOf(manualEnd, end)
                    else -> {
                        // The existing alarm/boot receiver uses startFree without a schedule id.
                        // Resolve its actual window from Room instead of trusting a delayed alarm's duration.
                        pendingFreeEnd = maxOf(pendingFreeEnd, end)
                        watchSchedules()
                    }
                }
            }
            ACTION_STOP_FOCUS -> focusEnd = 0L
            ACTION_STOP_SCHEDULE -> {
                pendingFreeEnd = 0L
                followingSchedules = false
                scheduleRows = null
                scheduleWatch?.cancel()
                scheduleWatch = null
            }
            else -> {
                shutdown()
                return START_NOT_STICKY
            }
        }
        if (publishSession() != null && monitor?.isActive != true) startMonitoring()
        return START_NOT_STICKY
    }

    private fun watchSchedules() {
        if (scheduleWatch != null) return
        scheduleWatch = scope.launch {
            schedules.observeAll().catch { emit(emptyList()) }.collect { rows ->
                scheduleRows = rows.filter { it.isEnabled && !it.isDeleted &&
                    it.startMinutesOfDay in 0..1439 && it.endMinutesOfDay in 0..1439 }
            }
        }
    }

    private data class Session(val seconds: Long, val strict: Boolean)

    private fun publishSession(): Session? {
        val elapsed = SystemClock.elapsedRealtime()
        var scheduledEnd = 0L
        var scheduleStrict = false
        val rows = scheduleRows
        if (rows != null && (pendingFreeEnd > 0L || followingSchedules)) {
            val now = ZonedDateTime.now()
            val local = now.toLocalDateTime()
            for (row in rows) {
                if (!LockScheduleEvaluator.isActive(row.startMinutesOfDay, row.endMinutesOfDay, row.daysOfWeekMask, local)) continue
                val endTime = LocalTime.of(row.endMinutesOfDay / 60, row.endMinutesOfDay % 60)
                val date = if (now.toLocalTime() < endTime) now.toLocalDate() else now.toLocalDate().plusDays(1)
                val end = date.atTime(endTime).atZone(now.zone).withLaterOffsetAtOverlap()
                scheduledEnd = maxOf(scheduledEnd, elapsed + Duration.between(now, end).toMillis())
                scheduleStrict = scheduleStrict || row.strictMode
            }
            followingSchedules = scheduledEnd > elapsed
            if (!followingSchedules) manualEnd = maxOf(manualEnd, pendingFreeEnd)
            pendingFreeEnd = 0L
        }
        val end = maxOf(manualEnd, focusEnd, scheduledEnd, pendingFreeEnd)
        if (end <= elapsed) {
            shutdown()
            return null
        }
        if (notifiedEnd == 0L || abs(end - notifiedEnd) > 1_000L) {
            try {
                enterForeground(end - elapsed)
                notifiedEnd = end
            } catch (_: RuntimeException) {
                shutdown("系统未允许启动锁机提醒")
                return null
            }
        }
        val seconds = (end - elapsed + 999L) / 1_000L
        mutableRemaining.value = seconds
        mutableActive.value = true
        val strict = scheduleStrict || (maxOf(manualEnd, focusEnd) > elapsed && policy.strictMode())
        return Session(seconds, strict)
    }

    private fun startMonitoring() {
        val reader = ForegroundReader(this)
        val manager = FocusOverlayManager(this, scope, onExit = { shutdown() }, onAllow = { pkg ->
            temporaryPackage = pkg
            temporaryEnd = SystemClock.elapsedRealtime() + 60_000L
        }, onNavigate = {
            // Give UsageEvents time to report a user-requested app switch.
            navigatingUntil = SystemClock.elapsedRealtime() + 1_200L
        })
        overlay = manager
        monitor = scope.launch {
            while (isActive) {
                if (!withContext(Dispatchers.IO) { canMonitor(this@FocusLockService) }) {
                    shutdown("锁机权限已关闭，提醒已结束")
                    break
                }
                val target = withContext(Dispatchers.IO) { reader.current() }
                val session = publishSession() ?: break
                val now = SystemClock.elapsedRealtime()
                val allowed = policy.allowedPackages()
                if (session.strict || now >= temporaryEnd) temporaryPackage = null
                if (target == null || target.pkg in allowed || target.pkg == temporaryPackage || now < navigatingUntil) {
                    manager.remove()
                } else if (!manager.showBlocked(target.pkg, target.label, session.seconds, session.strict, allowed, palette)) {
                    shutdown("无法显示锁机提醒，请检查悬浮窗权限")
                    break
                }
                delay(400L)
            }
        }
    }

    private fun enterForeground(remainingMillis: Long) {
        if (notifiedEnd == 0L) {
            requireNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "学霸模式", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val note = notification(remainingMillis)
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, note)
    }

    private fun notification(remainingMillis: Long): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val home = PendingIntent.getActivity(this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val stop = PendingIntent.getService(this, NOTIFICATION_ID,
            Intent(this, FocusLockService::class.java).setAction(ACTION_STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("学霸模式 · 锁机中").setContentText("点按返回香蕉时钟")
            .setWhen(System.currentTimeMillis() + remainingMillis).setUsesChronometer(true).setChronometerCountDown(true)
            .setContentIntent(home).addAction(0, "紧急退出", stop)
            .setOngoing(true).setOnlyAlertOnce(true).build()
    }

    private fun clearSession() {
        monitor?.cancel()
        monitor = null
        scheduleWatch?.cancel()
        scheduleWatch = null
        scheduleRows = null
        followingSchedules = false
        overlay?.remove()
        overlay = null
        manualEnd = 0L
        focusEnd = 0L
        pendingFreeEnd = 0L
        temporaryPackage = null
        navigatingUntil = 0L
        notifiedEnd = 0L
        mutableRemaining.value = 0L
        mutableActive.value = false
    }

    private fun shutdown(message: String? = null) {
        clearSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        clearSession()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_FREE = "com.bananaclock.app.action.LOCK_START"
        const val ACTION_STOP = "com.bananaclock.app.action.LOCK_STOP"
        const val EXTRA_DURATION_MILLIS = "duration_millis"
        private const val ACTION_START_FOCUS = "com.bananaclock.app.action.LOCK_START_FOCUS"
        private const val ACTION_STOP_FOCUS = "com.bananaclock.app.action.LOCK_STOP_FOCUS"
        private const val ACTION_STOP_SCHEDULE = "com.bananaclock.app.action.LOCK_STOP_SCHEDULE"
        private const val EXTRA_MANUAL = "manual"
        private const val CHANNEL_ID = "focus_lock"
        private const val NOTIFICATION_ID = 2035
        private val mutableActive = MutableStateFlow(false)
        val active: StateFlow<Boolean> = mutableActive.asStateFlow()
        private val mutableRemaining = MutableStateFlow(0L)
        internal val remainingSeconds: StateFlow<Long> = mutableRemaining.asStateFlow()

        fun startFree(context: Context, durationMinutes: Int) = start(context, ACTION_START_FREE, durationMinutes)

        internal fun startManual(context: Context, durationMinutes: Int) =
            start(context, ACTION_START_FREE, durationMinutes.coerceIn(5, 240), manual = true)

        fun startForFocus(context: Context, durationMinutes: Int) = start(context, ACTION_START_FOCUS, durationMinutes)

        private fun canMonitor(context: Context) = runCatching {
            LockPermissionHelper.hasUsageAccess(context) && LockPermissionHelper.hasOverlay(context)
        }.getOrDefault(false)

        private fun start(context: Context, action: String, minutes: Int, manual: Boolean = false) {
            if (minutes <= 0 || !canMonitor(context)) return
            val intent = Intent(context, FocusLockService::class.java).setAction(action)
                .putExtra(EXTRA_DURATION_MILLIS, minutes * 60_000L).putExtra(EXTRA_MANUAL, manual)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: RuntimeException) {
                // Alarm delivery doesn't guarantee the OS will allow a background foreground-service start.
                val app = context.applicationContext
                ContextCompat.getMainExecutor(app).execute {
                    Toast.makeText(app, "系统未允许启动锁机提醒，请在应用内重试", Toast.LENGTH_SHORT).show()
                }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FocusLockService::class.java))
        }

        fun stopScheduled(context: Context) {
            try {
                context.startService(Intent(context, FocusLockService::class.java).setAction(ACTION_STOP_SCHEDULE))
            } catch (_: IllegalStateException) {
            } catch (_: SecurityException) {
            }
        }

        fun stopForFocus(context: Context) {
            // Send the command even during startup: testing active.value here would race the start intent.
            try {
                context.startService(Intent(context, FocusLockService::class.java).setAction(ACTION_STOP_FOCUS))
            } catch (_: IllegalStateException) {
                // A background caller without a running foreground service cannot start a new one.
            } catch (_: SecurityException) {
                // Never fall back to stopService: the independent session must survive.
            }
        }
    }
}

private data class ReminderTarget(val pkg: String, val label: String)

/** Read only resume/pause transitions. Never infer a target from usage totals or an unknown system window. */
private class ForegroundReader(private val context: Context) {
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val telecom = context.getSystemService(TelecomManager::class.java)
    private val pm = context.packageManager
    private val essential by lazy { essentialPackages() }
    private var lastQuery = 0L
    private var ignoreBefore = 0L
    private var foreground: ComponentName? = null
    private var target: ReminderTarget? = null

    @Suppress("DEPRECATION")
    fun current(): ReminderTarget? {
        val now = System.currentTimeMillis()
        try {
            if (power?.isInteractive != true || keyguard?.isKeyguardLocked != false || audio?.mode != AudioManager.MODE_NORMAL) {
                return reset(now)
            }
            if (lastQuery != 0L && (now < lastQuery || now - lastQuery > 60_000L)) return reset(now)
            // Events can be committed just after a query. Replay a short overlap without repeating PM work.
            val from = if (lastQuery == 0L) now - 60_000L else maxOf(ignoreBefore, lastQuery - 1_500L)
            val events = usage?.queryEvents(from, now) ?: return reset(now)
            lastQuery = now
            val previous = foreground
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                // These two event ids were renamed ACTIVITY_RESUMED / ACTIVITY_PAUSED in API 29.
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> foreground = ComponentName(pkg, event.className.orEmpty())
                    UsageEvents.Event.MOVE_TO_BACKGROUND, UsageEvents.Event.ACTIVITY_STOPPED -> {
                        // An older activity may stop *after* another activity in the same package resumed.
                        val current = foreground ?: continue
                        if (current.packageName == pkg && (event.className == null || current.className == event.className)) {
                            foreground = null
                        }
                    }
                }
            }
            if (foreground != previous) {
                target = foreground?.takeUnless { isEssentialName(it.className) }?.let { resolve(it.packageName) }
            }
            return target
        } catch (_: Exception) {
            // Permission revocation, locked profiles and OEM query failures must all fail open.
            return reset(now)
        }
    }

    private fun reset(at: Long): ReminderTarget? {
        foreground = null
        target = null
        ignoreBefore = at
        lastQuery = at
        return null
    }

    @Suppress("DEPRECATION")
    private fun essentialPackages(): Set<String> = buildSet {
        add(context.packageName)
        add("android")
        listOf(Intent(Settings.ACTION_SETTINGS), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Intent.ACTION_DIAL), Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)).forEach { intent ->
            pm.queryIntentActivities(intent, 0).forEach { info ->
                info.activityInfo?.packageName?.let { add(it) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolve(pkg: String): ReminderTarget? {
        if (pkg in essential || isEssentialName(pkg) || pkg == telecom?.defaultDialerPackage ||
            pm.getLaunchIntentForPackage(pkg) == null ||
            pm.checkSignatures("android", pkg) == PackageManager.SIGNATURE_MATCH
        ) return null
        val info = pm.getApplicationInfo(pkg, 0)
        return ReminderTarget(pkg, info.loadLabel(pm).toString().trim().ifBlank { pkg })
    }

    private fun isEssentialName(name: String): Boolean = protectedNames.any { name.contains(it, ignoreCase = true) }

    private companion object {
        // Also cover non-launchable and OEM safety surfaces not returned by package visibility queries.
        val protectedNames = listOf("systemui", "keyguard", "inputmethod", "permissioncontroller", "packageinstaller",
            "settings", "securitycenter", "accessibility", "dialer", "incall", "telecom", "telephony", ".phone",
            "contacts", "emergency", "safetyhub", "safetycenter", "personalsafety", ".sos", "cellbroadcast")
    }
}
