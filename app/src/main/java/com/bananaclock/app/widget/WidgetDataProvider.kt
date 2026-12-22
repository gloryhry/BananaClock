package com.bananaclock.app.widget

import android.content.Context
import android.content.res.Configuration
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bananaclock.app.core.designsystem.TomatoColors
import com.bananaclock.app.core.designsystem.TomatoThemePresets
import com.bananaclock.app.core.util.FocusDayCalculator
import com.bananaclock.app.core.util.expandPendingFocusTargets
import com.bananaclock.app.data.local.dao.FocusRecordDao
import com.bananaclock.app.data.local.dao.FuturePlanDao
import com.bananaclock.app.data.local.dao.SubTodoDao
import com.bananaclock.app.data.local.dao.TodoItemDao
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.repository.TodoRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface WidgetEntryPoint {
    fun widgetPreferences(): UserPreferencesDataStore
    fun widgetTodos(): TodoItemDao
    fun widgetSubTodos(): SubTodoDao
    fun widgetTodoRepository(): TodoRepository
    fun widgetPlans(): FuturePlanDao
    fun widgetRecords(): FocusRecordDao
}

internal data class WidgetSettings(
    val colors: TomatoColors,
    val opacity: Float,
    val focusMinutes: Int,
    val cutoffMinutes: Int,
)

internal data class WidgetTodo(val todoId: String, val subTodoId: String?, val title: String)
internal data class WidgetTodos(val rows: List<WidgetTodo>, val pending: Int)
internal data class WidgetCountdown(val title: String, val target: LocalDate, val daysLeft: Long)
internal enum class WidgetPeriod { TODAY, WEEK, MONTH }
internal data class WidgetStats(
    val start: LocalDate,
    val today: LocalDate,
    val dailySeconds: List<Long>,
    val count: Int,
) {
    val totalSeconds = dailySeconds.sum()
}

/** Read just the data required by the placed widget, never a full app or sync snapshot. */
internal class WidgetDataProvider(context: Context) {
    private val app = context.applicationContext
    private val entry = EntryPointAccessors.fromApplication(app, WidgetEntryPoint::class.java)

    suspend fun settings(): WidgetSettings {
        val settings = entry.widgetPreferences().settings.first()
        val key = if (settings.widgetColor == "follow") settings.themePalette else settings.widgetColor
        val preset = TomatoThemePresets.find { it.key == key }
            ?: TomatoThemePresets.find { it.key == settings.themePalette }
            ?: TomatoThemePresets.first()
        val dark = when (settings.themeMode) {
            "DARK" -> true
            "LIGHT" -> false
            else -> (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        return WidgetSettings(
            colors = TomatoColors(dark, preset),
            opacity = settings.widgetOpacity.coerceIn(10, 100) / 100f,
            focusMinutes = settings.defaultFocusMinutes.coerceIn(1, 180),
            cutoffMinutes = if (settings.midnightMode) settings.midnightCutoffMinutes.coerceIn(0, 300) else 0,
        )
    }

    suspend fun todos(): WidgetTodos {
        // The DAO orders pinned items first, then manual position and last edit.
        val tasks = entry.widgetTodos().getActiveTodosSnapshot()
        val children = entry.widgetSubTodos().getActiveSubTodosSnapshot().groupBy { it.todoId }
        val targets = expandPendingFocusTargets(tasks, children)
        val rows = targets.take(5).map { WidgetTodo(it.task.id, it.subTodo?.id, it.displayTitle) }
        return WidgetTodos(rows, targets.size)
    }

    suspend fun complete(todoId: String, subTodoId: String?) {
        if (subTodoId != null) {
            entry.widgetTodoRepository().completeSubTodo(todoId, subTodoId)
            return
        }
        // A stale standalone row must not silently check off a new checklist.
        val item = entry.widgetTodos().getById(todoId) ?: return
        if (!item.isCompleted && entry.widgetSubTodos().getActiveForTodo(todoId).isEmpty()) {
            entry.widgetTodoRepository().toggle(item)
        }
    }

    suspend fun countdown(): WidgetCountdown? {
        // The DAO can fall back to an unpinned entry. Only a pinned countdown belongs here.
        val plan = entry.widgetPlans().getPinnedCountdownSnapshot()?.takeIf {
            it.entryType == "COUNTDOWN" && it.isCountdownPinned && !it.isCompleted && !it.isDeleted
        } ?: return null
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        scheduleRollover(today, zone, 0) // Plans use calendar dates, not focus days.
        return WidgetCountdown(
            plan.title, LocalDate.ofEpochDay(plan.targetEpochDay), plan.targetEpochDay - today.toEpochDay(),
        )
    }

    suspend fun stats(period: WidgetPeriod, cutoff: Int): WidgetStats {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val todayDay = FocusDayCalculator.focusDayEpochDay(now, cutoff, zone)
        val today = LocalDate.ofEpochDay(todayDay)
        val start = when (period) {
            WidgetPeriod.TODAY -> today
            WidgetPeriod.WEEK -> today.minusDays(today.dayOfWeek.value - 1L)
            WidgetPeriod.MONTH -> today.withDayOfMonth(1)
        }
        val size = when (period) {
            WidgetPeriod.TODAY -> 1
            WidgetPeriod.WEEK -> 7
            WidgetPeriod.MONTH -> today.lengthOfMonth()
        }
        val seconds = MutableList(size) { 0L }
        val firstDay = start.toEpochDay()
        var count = 0
        // Keep Room reads bounded. Re-evaluate historical sessions if the user changed cutoff
        // or time zone, and sum seconds before rounding so short sessions aren't lost.
        val since = start.atStartOfDay(zone).toInstant().toEpochMilli()
        for (record in entry.widgetRecords().getRecordsSince(since)) {
            if (record.actualDurationSec <= 0 || record.startTimeMillis > now) continue
            val day = FocusDayCalculator.focusDayEpochDay(record.startTimeMillis, cutoff, zone)
            if (day !in firstDay..todayDay) continue
            val index = (day - firstDay).toInt()
            seconds[index] += record.actualDurationSec
            count++
        }
        scheduleRollover(today, zone, cutoff)
        return WidgetStats(start, today, seconds, count)
    }

    // The providers have no periodic polling. Share one deferrable job per local boundary;
    // only rendering a placed, date-sensitive widget schedules the following day's refresh.
    private fun scheduleRollover(today: LocalDate, zone: ZoneId, cutoff: Int) {
        val local = today.plusDays(1).atTime(cutoff / 60, cutoff % 60)
        // A cutoff inside a spring-forward gap is reached at the first valid local minute.
        val transition = zone.rules.getTransition(local)
        val boundary = if (transition?.isGap == true) transition.instant else local.atZone(zone).toInstant()
        val next = boundary.toEpochMilli()
        val request = OneTimeWorkRequestBuilder<WidgetDayWorker>()
            .setInitialDelay((next - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork("widget-day-$next", ExistingWorkPolicy.KEEP, request)
    }
}

class WidgetDayWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WidgetRefreshHelper.refreshDates(applicationContext)
        return Result.success()
    }
}

class CompleteTodoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[TodoId] ?: return
        try {
            completionLock.withLock { WidgetDataProvider(context).complete(id, parameters[SubTodoId]) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("BananaClockWidget", "Could not complete task", error)
        }
        // Await the refresh before the receiver finishes, including on failure to reset the box.
        TodoListWidget.refresh(context.applicationContext)
    }

    companion object {
        private val completionLock = Mutex()
        internal val TodoId = ActionParameters.Key<String>("todo_id")
        internal val SubTodoId = ActionParameters.Key<String>("sub_todo_id")
    }
}
