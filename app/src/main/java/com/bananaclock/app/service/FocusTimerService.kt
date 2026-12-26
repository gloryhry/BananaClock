package com.bananaclock.app.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.bananaclock.app.MainActivity
import com.bananaclock.app.core.model.*
import com.bananaclock.app.core.util.FocusDayCalculator
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.feature.lock.LockPolicyStore
import com.bananaclock.app.widget.WidgetRefreshHelper
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@AndroidEntryPoint
class FocusTimerService : Service() {
    @Inject lateinit var database: BananaClockDatabase
    @Inject lateinit var preferences: UserPreferencesDataStore
    @Inject lateinit var lockPolicy: LockPolicyStore
    private val current get() = FocusTimerRuntime.state.value
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Serialize ticks and commands across suspending Room writes. A notification tap at zero
    // must not commit the same session twice, or send a command to the next item in a chain.
    private val commands = Mutex()
    private var ticker: Job? = null
    private var anchorMillis = 0L
    private var baseMillis = 0L
    private var sound: String? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "专注计时", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_START || intent?.action == ACTION_START_CHAIN) enterForeground()
        scope.launch {
            commands.withLock {
                val state = current
                if (intent != null && intent.getLongExtra(EXTRA_SESSION, state.startedAtMillis) == state.startedAtMillis) {
                    when (intent.action) {
                        ACTION_START, ACTION_START_CHAIN -> if (!state.active) startSession(intent)
                        ACTION_PAUSE -> if (state.running) {
                            baseMillis = elapsedMillis()
                            ticker?.cancel()
                            val stopped = withElapsed(state, baseMillis / 1000)
                            when {
                                stopped.mode != TimingMode.COUNTDOWN || stopped.remainingSeconds > 0 ->
                                    publish(stopped.copy(running = false, paused = true))
                                stopped.phase == TimerPhase.BREAK -> advance(stopped)
                                else -> finishFocus(stopped, null, stopped.liveNote, natural = true)
                            }
                        }
                        ACTION_RESUME -> if (state.paused) runTimer(state)
                        ACTION_FINISH -> if (state.phase == TimerPhase.FOCUS && (state.running || state.paused)) {
                            val fromNotification = !intent.hasExtra(EXTRA_REASON)
                            val reason = if (fromNotification && state.mode == TimingMode.COUNTDOWN && state.remainingSeconds > 0)
                                "从通知结束" else intent.getStringExtra(EXTRA_REASON)
                            finishFocus(state, reason, intent.getStringExtra(EXTRA_NOTE) ?: state.liveNote, natural = false)
                        }
                        ACTION_NOISE -> sound = intent.getStringExtra(EXTRA_NOISE)
                        ACTION_UPDATE_NOTE -> if (state.active && state.phase == TimerPhase.FOCUS) {
                            val note = intent.getStringExtra(EXTRA_NOTE).orEmpty()
                            state.completedSummary?.recordId?.let { database.focusRecordDao().updateNote(it, note) }
                            FocusTimerRuntime.update(state.copy(liveNote = note))
                        }
                        ACTION_START_BREAK -> if (state.completedSummary != null) startBreak(state)
                        ACTION_SKIP_BREAK -> if (state.phase == TimerPhase.BREAK) advance(state)
                        ACTION_EXTEND_BREAK -> if (state.phase == TimerPhase.BREAK && state.active) {
                            publish(state.copy(plannedDurationSeconds = state.plannedDurationSeconds + 300,
                                remainingSeconds = state.remainingSeconds + 300))
                        }
                        ACTION_NEXT_IN_CHAIN -> if (state.completedSummary != null || state.phase == TimerPhase.BREAK) advance(state)
                        ACTION_DISMISS_SUMMARY -> if (state.completedSummary != null) clear()
                        ACTION_LOCK_STATE -> if (state.phase == TimerPhase.FOCUS && state.active) {
                            FocusTimerRuntime.update(state.copy(strictMode = intent.getBooleanExtra(EXTRA_STRICT, false)))
                        }
                    }
                }
                stopIfIdle(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun TodoItemEntity.chainItem(sub: SubTodoItemEntity? = null) = FocusChainItem(id, title, collectionId,
        runCatching { TimingMode.valueOf(timingMode) }.getOrDefault(TimingMode.COUNTDOWN),
        defaultDurationMinutes.coerceIn(1, 180) * 60L, customBreakMinutes.coerceIn(1, 60) * 60L,
        subTodoId = sub?.id, subTodoTitle = sub?.title)

    // An explicit child that disappeared must never fall back to a sibling or its parent.
    private fun TodoItemEntity.resolveTargets(subId: String?, children: List<SubTodoItemEntity>): List<FocusChainItem> {
        if (isCompleted || isDeleted) return emptyList()
        if (children.isEmpty() && subId.isNullOrBlank()) return listOf(chainItem())
        return children.mapNotNull { child ->
            if (child.todoId == id && !child.isCompleted && !child.isDeleted && (subId.isNullOrBlank() || child.id == subId))
                chainItem(child) else null
        }
    }

    private suspend fun startSession(intent: Intent) {
        val ids = intent.getStringArrayListExtra(EXTRA_CHAIN_IDS)
        if (ids != null) {
            val subIds = intent.getStringArrayListExtra(EXTRA_CHAIN_SUB_IDS)
            if (subIds != null && subIds.size != ids.size) { clear(); return }
            val queue = database.withTransaction {
                val tasks = database.todoItemDao().getActiveTodosSnapshot().associateBy { it.id }
                val children = database.subTodoDao().getActiveSubTodosSnapshot().groupBy { it.todoId }
                ids.flatMapIndexed { index, id ->
                    tasks[id]?.resolveTargets(subIds?.get(index), children[id].orEmpty()).orEmpty()
                }.distinctBy { it.taskId to it.subTodoId }
            }
            if (queue.isNotEmpty()) startItem(queue.first(), queue, 0) else clear()
            return
        }
        val id = intent.getStringExtra(EXTRA_TASK_ID)
        if (id != null) {
            val subId = intent.getStringExtra(EXTRA_SUB_TODO_ID)
            val targets = database.withTransaction {
                val task = database.todoItemDao().getById(id) ?: return@withTransaction emptyList<FocusChainItem>()
                task.resolveTargets(subId, database.subTodoDao().getActiveForTodo(id))
            }
            val first = targets.firstOrNull() ?: return clear()
            val expandParent = subId.isNullOrBlank() && first.subTodoId != null
            startItem(first, if (expandParent) targets else emptyList(), 0)
        } else {
            val settings = preferences.settings.first()
            val mode = runCatching { TimingMode.valueOf(intent.getStringExtra(EXTRA_MODE).orEmpty()) }.getOrDefault(TimingMode.COUNTDOWN)
            startItem(FocusChainItem("", intent.getStringExtra(EXTRA_TITLE) ?: "自由专注", null, mode,
                intent.getLongExtra(EXTRA_DURATION, settings.defaultFocusMinutes * 60L).coerceIn(1L, 10800L),
                settings.defaultBreakMinutes * 60L), emptyList(), 0)
        }
    }

    private fun startItem(item: FocusChainItem, queue: List<FocusChainItem>, index: Int) {
        sound = null
        baseMillis = 0
        runTimer(TimerState(focusRecordId = UUID.randomUUID().toString(),
            taskId = item.taskId.ifEmpty { null }, taskTitle = item.displayTitle, collectionId = item.collectionId,
            parentTaskTitle = item.title, subTodoId = item.subTodoId, subTodoTitle = item.subTodoTitle,
            mode = item.mode, plannedDurationSeconds = item.durationSeconds, breakDurationSeconds = item.breakSeconds,
            remainingSeconds = if (item.mode == TimingMode.COUNTDOWN) item.durationSeconds else 0L,
            chainQueue = queue, chainIndex = index, startedAtMillis = System.currentTimeMillis(),
            strictMode = FocusLockService.active.value && lockPolicy.strictMode()))
    }

    private fun startBreak(state: TimerState) {
        baseMillis = 0
        runTimer(state.copy(phase = TimerPhase.BREAK, mode = TimingMode.COUNTDOWN, elapsedSeconds = 0,
            remainingSeconds = state.breakDurationSeconds, plannedDurationSeconds = state.breakDurationSeconds,
            completedSummary = null, liveNote = "", strictMode = false, startedAtMillis = System.currentTimeMillis()))
    }

    private suspend fun advance(state: TimerState) {
        for (index in state.chainIndex + 1 until state.chainQueue.size) {
            val queued = state.chainQueue[index]
            val item = database.withTransaction {
                val task = database.todoItemDao().getById(queued.taskId) ?: return@withTransaction null
                if (task.isCompleted) return@withTransaction null
                if (queued.subTodoId == null) {
                    // Do not record a parent-only session if a checklist was added since launch.
                    if (database.subTodoDao().getActiveForTodo(task.id).isEmpty()) task.chainItem() else null
                } else {
                    val child = database.subTodoDao().getById(queued.subTodoId)
                    if (child != null && child.todoId == task.id && !child.isCompleted) task.chainItem(child) else null
                }
            } ?: continue
            startItem(item, state.chainQueue, index)
            return
        }
        clear()
    }

    private fun elapsedMillis() = baseMillis + (SystemClock.elapsedRealtime() - anchorMillis).coerceAtLeast(0)
    private fun withElapsed(state: TimerState, seconds: Long): TimerState {
        val countdown = state.mode == TimingMode.COUNTDOWN
        return state.copy(elapsedSeconds = if (countdown) seconds.coerceAtMost(state.plannedDurationSeconds) else seconds,
            remainingSeconds = if (countdown) (state.plannedDurationSeconds - seconds).coerceAtLeast(0) else 0)
    }

    private fun runTimer(state: TimerState) {
        ticker?.cancel()
        anchorMillis = SystemClock.elapsedRealtime()
        FocusTimerRuntime.update(state.copy(running = true, paused = false))
        enterForeground()
        WidgetRefreshHelper.refreshTimer(this)
        ticker = scope.launch {
            while (isActive) {
                delay(1000L - elapsedMillis() % 1000L)
                commands.withLock {
                    val old = current
                    if (!old.running || old.startedAtMillis != state.startedAtMillis) return@launch
                    val next = withElapsed(old, elapsedMillis() / 1000L)
                    if (old.mode == TimingMode.COUNTDOWN && next.remainingSeconds == 0L) {
                        // Don't cancel our own coroutine while saving the result.
                        ticker = null
                        val id = lastStartId
                        if (old.phase == TimerPhase.BREAK) advance(old)
                        else finishFocus(next, null, old.liveNote, natural = true)
                        stopIfIdle(id)
                        return@launch
                    }
                    FocusTimerRuntime.update(next)
                    notifyTimer()
                }
            }
        }
    }

    private suspend fun finishFocus(state: TimerState, reason: String?, note: String, natural: Boolean) {
        ticker?.cancel()
        val final = if (state.running) withElapsed(state, elapsedMillis() / 1000) else state
        val elapsed = final.elapsedSeconds
        val end = System.currentTimeMillis()
        if (FocusLockService.active.value) FocusLockService.stopForFocus(this)
        val settings = preferences.settings.first()
        val completed = reason.isNullOrBlank()
        val record = if (elapsed >= 5L) {
            val cutoff = if (settings.midnightMode) settings.midnightCutoffMinutes else 0
            val name = state.collectionId?.let { database.todoCollectionDao().get(it)?.name }
            FocusRecordEntity(id = state.focusRecordId, todoId = state.taskId, todoTitleSnapshot = state.parentTaskTitle,
                subTodoId = state.subTodoId, subTodoTitleSnapshot = state.subTodoTitle,
                collectionId = state.collectionId, collectionNameSnapshot = name ?: "未分类",
                timingMode = state.mode.name, startTimeMillis = state.startedAtMillis, endTimeMillis = end,
                plannedDurationSec = state.plannedDurationSeconds, actualDurationSec = elapsed,
                focusDayEpochDay = FocusDayCalculator.focusDayEpochDay(state.startedAtMillis, cutoff),
                status = if (completed) "COMPLETED" else "INTERRUPTED", interruptionReason = reason,
                insightNote = note, isStrictMode = state.strictMode, whiteNoiseKey = sound)
        } else null
        if (record != null) {
            database.withTransaction {
                database.focusRecordDao().upsert(record)
                state.taskId?.let { id ->
                    if (completed) database.todoItemDao().incrementCompletedPomodoros(id)
                    if (elapsed >= 60L) database.todoItemDao().addAccumulatedMinutes(id, (elapsed / 60).toInt())
                }
            }
            WidgetRefreshHelper.refreshAll(this)
        }
        val next = state.chainQueue.getOrNull(state.chainIndex + 1)
        when {
            !completed || record == null -> clear()
            settings.autoStartBreak && (natural || next != null) -> startBreak(final)
            natural || next != null -> publish(final.copy(running = false, paused = false, liveNote = note,
                completedSummary = FocusCompletionSummary(state.taskTitle, elapsed, (state.breakDurationSeconds / 60).toInt(),
                    next != null, next?.displayTitle, record.id, state.taskId, state.subTodoId, state.subTodoTitle)))
            else -> clear()
        }
    }

    private fun publish(state: TimerState) {
        FocusTimerRuntime.update(state)
        notifyTimer()
        WidgetRefreshHelper.refreshTimer(this)
    }

    private fun clear() {
        ticker?.cancel()
        FocusTimerRuntime.update(TimerState())
        WidgetRefreshHelper.refreshTimer(this)
    }

    private fun stopIfIdle(id: Int) {
        if (id != lastStartId || current.running || current.paused) return
        if (current.completedSummary == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        } else stopForeground(STOP_FOREGROUND_DETACH)
        stopSelfResult(id)
    }

    private fun enterForeground() {
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, notification())
    }

    private fun notifyTimer() {
        if (com.bananaclock.app.feature.lock.LockPermissionHelper.hasNotifications(this)) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        }
    }

    private fun notification(): Notification {
        val state = current
        val seconds = if (state.mode == TimingMode.COUNTDOWN) state.remainingSeconds else state.elapsedSeconds
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val launch = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, "FOCUS"), flags)
        fun action(name: String): PendingIntent = PendingIntent.getService(this, state.startedAtMillis.hashCode(),
            Intent(this, FocusTimerService::class.java).setAction(name).putExtra(EXTRA_SESSION, state.startedAtMillis), flags)
        val rest = state.phase == TimerPhase.BREAK
        val label = when {
            state.completedSummary != null -> "专注完成"
            state.paused -> "已暂停"
            rest -> "休息中"
            else -> "专注中"
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("$label · ${state.taskTitle}").setContentIntent(launch).setOnlyAlertOnce(true)
            .setOngoing(state.running || state.paused).setAutoCancel(state.completedSummary != null)
        if (state.completedSummary != null) {
            builder.setContentText("本次专注 ${state.elapsedSeconds / 60} 分钟 · 查看成果")
        } else {
            builder.setContentText("%02d:%02d".format(seconds / 60, seconds % 60))
                .addAction(0, if (state.running) "暂停" else "继续", action(if (state.running) ACTION_PAUSE else ACTION_RESUME))
                .addAction(0, if (rest) "跳过休息" else "结束", action(if (rest) ACTION_SKIP_BREAK else ACTION_FINISH))
        }
        return builder.build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        const val ACTION_START = "com.bananaclock.app.action.START_TIMER"
        const val ACTION_PAUSE = "com.bananaclock.app.action.PAUSE_TIMER"
        const val ACTION_RESUME = "com.bananaclock.app.action.RESUME_TIMER"
        const val ACTION_FINISH = "com.bananaclock.app.action.FINISH_TIMER"
        const val ACTION_NOISE = "com.bananaclock.app.action.NOISE"
        const val ACTION_START_BREAK = "com.bananaclock.app.action.START_BREAK"
        const val ACTION_SKIP_BREAK = "com.bananaclock.app.action.SKIP_BREAK"
        const val ACTION_EXTEND_BREAK = "com.bananaclock.app.action.EXTEND_BREAK"
        const val ACTION_START_CHAIN = "com.bananaclock.app.action.START_CHAIN"
        const val ACTION_NEXT_IN_CHAIN = "com.bananaclock.app.action.NEXT_IN_CHAIN"
        const val ACTION_UPDATE_NOTE = "com.bananaclock.app.action.UPDATE_NOTE"
        const val ACTION_DISMISS_SUMMARY = "com.bananaclock.app.action.DISMISS_SUMMARY"
        const val ACTION_LOCK_STATE = "com.bananaclock.app.action.LOCK_STATE"
        const val EXTRA_NOISE = "noise"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_SUB_TODO_ID = "sub_todo_id"
        const val EXTRA_MODE = "mode"
        const val EXTRA_DURATION = "duration"
        const val EXTRA_REASON = "reason"
        const val EXTRA_NOTE = "note"
        const val EXTRA_SESSION = "session"
        const val EXTRA_CHAIN_IDS = "chain_ids"
        const val EXTRA_CHAIN_SUB_IDS = "chain_sub_ids"
        const val EXTRA_STRICT = "strict"
        private const val CHANNEL_ID = "focus_timer"
        private const val NOTIFICATION_ID = 1025
        fun start(context: Context, intent: Intent) { ContextCompat.startForegroundService(context, intent) }
    }
}
