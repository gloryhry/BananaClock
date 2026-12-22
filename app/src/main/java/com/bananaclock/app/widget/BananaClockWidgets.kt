package com.bananaclock.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.bananaclock.app.MainActivity
import com.bananaclock.app.core.designsystem.TomatoColors
import com.bananaclock.app.core.designsystem.TomatoThemePresets
import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.core.model.TimingMode
import com.bananaclock.app.feature.focus.clockText
import com.bananaclock.app.service.FocusTimerRuntime
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "BananaClockWidget"
private const val WEEKDAYS = "一二三四五六日"

private fun shortcut(context: Context, configure: Intent.() -> Unit): Action = actionStartActivity(
    Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .apply(configure),
)

@Composable
private fun openTab(tab: String) = shortcut(LocalContext.current) { putExtra(MainActivity.EXTRA_OPEN_TAB, tab) }

private fun duration(seconds: Long): String = when {
    seconds == 0L -> "0 分钟"
    seconds < 60 -> "$seconds 秒"
    seconds < 3600 -> "${seconds / 60} 分钟"
    seconds % 3600 < 60 -> "${seconds / 3600} 小时"
    else -> "${seconds / 3600} 时 ${seconds / 60 % 60} 分"
}

private val TomatoColors.ink: Color get() = if (isDark) accent else lerp(accent, textPrimary, .32f)

@Composable
private fun Line(
    text: String, color: Color, size: Int, bold: Boolean = false, modifier: GlanceModifier = GlanceModifier,
) {
    Text(text, modifier = modifier, maxLines = 1, style = TextStyle(
        color = ColorProvider(color), fontSize = size.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    ))
}

@Composable
private fun Panel(settings: WidgetSettings, action: Action, content: @Composable ColumnScope.() -> Unit) {
    val c = settings.colors
    val surface = lerp(c.cardSurface, c.accent, if (c.isDark) .07f else .045f).copy(alpha = settings.opacity)
    val compact = LocalSize.current.height < 135.dp
    Column(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp).background(surface)
            .clickable(action).padding(horizontal = if (compact) 11.dp else 15.dp, vertical = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically,
        content = content,
    )
}

@Composable
private fun Heading(colors: TomatoColors, title: String, detail: String = "") {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Box(GlanceModifier.width(4.dp).height(14.dp).cornerRadius(2.dp).background(colors.accent)) {}
        Spacer(GlanceModifier.width(6.dp))
        Line(title, colors.textPrimary, 14, true, GlanceModifier.defaultWeight())
        if (detail.isNotEmpty()) Line(detail, colors.ink, 12, true)
    }
    Spacer(GlanceModifier.height(if (LocalSize.current.height < 135.dp) 4.dp else 8.dp))
}

private data class Snapshot<T>(val settings: WidgetSettings, val data: T)

internal abstract class BananaWidget<T>(private val destination: String) : GlanceAppWidget() {
    final override val sizeMode = SizeMode.Exact
    private val revision = MutableStateFlow(0L)

    protected abstract suspend fun load(provider: WidgetDataProvider, settings: WidgetSettings): T

    @Composable
    protected abstract fun Content(settings: WidgetSettings, data: T)

    final override suspend fun provideGlance(context: Context, id: GlanceId) {
        val provider = WidgetDataProvider(context)
        coroutineScope {
            // updateAll wakes a cold widget, but doesn't restart provideGlance in a live session.
            // Share a preloaded snapshot across launcher sizes and reload on explicit invalidation.
            val snapshots = revision.map {
                try {
                    val settings = provider.settings()
                    Snapshot(settings, load(provider, settings))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e(TAG, "Unable to load widget data", error)
                    null
                }
            }.flowOn(Dispatchers.IO).stateIn(this)
            provideContent {
                val snapshot by snapshots.collectAsState()
                val current = snapshot
                if (current != null) {
                    Content(current.settings, current.data)
                } else {
                    val colors = TomatoColors(false, TomatoThemePresets.first())
                    Panel(WidgetSettings(colors, 1f, 25, 0), openTab(destination)) {
                        Heading(colors, "暂时无法读取数据")
                        Line("点按打开香蕉时钟", colors.textSecondary, 13)
                    }
                }
            }
        }
    }

    suspend fun refresh(context: Context) {
        revision.update { it + 1 }
        try {
            updateAll(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A removed or unavailable host must not prevent the remaining widgets from updating.
            Log.w(TAG, "Unable to refresh ${javaClass.simpleName}", error)
        }
    }
}

internal object TodoListWidget : BananaWidget<WidgetTodos>("TODO") {
    override suspend fun load(provider: WidgetDataProvider, settings: WidgetSettings) = provider.todos()

    @Composable
    override fun Content(settings: WidgetSettings, data: WidgetTodos) {
        val c = settings.colors
        val context = LocalContext.current
        Panel(settings, openTab("TODO")) {
            Heading(c, "待办清单", "${data.pending} 项待办")
            if (data.rows.isEmpty()) {
                Line("没有待完成的任务", c.textPrimary, 16, true)
                Line("点按添加待办", c.textSecondary, 12)
            } else {
                LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    data.rows.forEach { task ->
                        item {
                            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
                                val parent = CompleteTodoAction.TodoId to task.todoId
                                val params = if (task.subTodoId == null) actionParametersOf(parent) else
                                    actionParametersOf(parent, CompleteTodoAction.SubTodoId to task.subTodoId)
                                CheckBox(
                                    checked = false,
                                    onCheckedChange = actionRunCallback<CompleteTodoAction>(params),
                                    text = task.title,
                                    maxLines = 1,
                                    style = TextStyle(color = ColorProvider(c.textPrimary), fontSize = 14.sp),
                                    modifier = GlanceModifier.defaultWeight().height(48.dp),
                                )
                                val start = shortcut(context) {
                                    putExtra(MainActivity.EXTRA_START_TODO_ID, task.todoId)
                                    task.subTodoId?.let { putExtra(MainActivity.EXTRA_START_SUB_TODO_ID, it) }
                                }
                                Box(
                                    GlanceModifier.size(48.dp).clickable(start).semantics {
                                        contentDescription = "开始专注：${task.title}"
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Line("▶ 开始", c.ink, 12, true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal object QuickTimerWidget : BananaWidget<Int>("TODO") {
    override suspend fun load(provider: WidgetDataProvider, settings: WidgetSettings) = settings.focusMinutes

    @Composable
    override fun Content(settings: WidgetSettings, data: Int) {
        val context = LocalContext.current
        val timer by FocusTimerRuntime.state.collectAsState()
        LaunchedEffect(timer.running) {
            if (timer.running) WidgetRefreshHelper.watchTimer(context)
        }
        val c = settings.colors
        val summary = timer.completedSummary
        val title = when {
            summary != null -> "专注完成"
            timer.paused -> if (timer.phase == TimerPhase.BREAK) "休息已暂停" else "专注已暂停"
            !timer.active -> "快捷番茄"
            timer.phase == TimerPhase.BREAK -> "休息中"
            timer.mode == TimingMode.COUNTUP -> "正计时"
            else -> "专注中"
        }
        val clock = when {
            summary != null -> duration(summary.elapsedSeconds)
            timer.active -> timer.clockText()
            else -> String.format(Locale.ROOT, "%02d:00", data)
        }
        // The navigation host resumes an active timer instead of starting a second session.
        val launch = shortcut(context) { putExtra(MainActivity.EXTRA_QUICK_FOCUS, data) }
        Panel(settings, launch) {
            Heading(c, title, if (timer.active) "查看 ›" else "▶ 开始")
            val large = LocalSize.current.height >= 140.dp && LocalSize.current.width >= 210.dp
            Line(clock, c.ink, when { clock.length > 6 -> 24; large -> 38; else -> 29 }, true)
            Line(if (timer.active) timer.taskTitle else "自由专注 · $data 分钟", c.textSecondary, 13)
        }
    }
}

internal object CountdownWidget : BananaWidget<WidgetCountdown?>("PLAN") {
    override suspend fun load(provider: WidgetDataProvider, settings: WidgetSettings) = provider.countdown()

    @Composable
    override fun Content(settings: WidgetSettings, data: WidgetCountdown?) {
        val c = settings.colors
        Panel(settings, openTab("PLAN")) {
            if (data == null) {
                Heading(c, "置顶倒数日")
                Line("还没有置顶倒数日", c.textPrimary, 16, true)
                Line("前往计划置顶 ›", c.ink, 13)
            } else {
                val days = data.daysLeft
                Heading(c, "置顶倒数日", "${data.target.monthValue}月${data.target.dayOfMonth}日")
                val label = when {
                    days > 0 -> "还剩 $days 天"
                    days < 0 -> "已过 ${-days} 天"
                    else -> "就是今天"
                }
                Line(label, c.ink, if (label.length > 8) 19 else 23, true)
                Line(data.title, c.textPrimary, 14)
            }
        }
    }
}

internal abstract class StatsWidget(private val period: WidgetPeriod) : BananaWidget<WidgetStats>("STATS") {
    final override suspend fun load(provider: WidgetDataProvider, settings: WidgetSettings) =
        provider.stats(period, settings.cutoffMinutes)
}

internal object TodayStatsWidget : StatsWidget(WidgetPeriod.TODAY) {
    @Composable
    override fun Content(settings: WidgetSettings, data: WidgetStats) {
        val c = settings.colors
        Panel(settings, openTab("STATS")) {
            Heading(c, "今日专注", "${data.count} 次")
            Line(duration(data.totalSeconds), c.ink, if (data.totalSeconds >= 3600) 22 else 26, true)
            val subtitle = if (data.count == 0) "今天还没有专注记录" else "平均每次 ${duration(data.totalSeconds / data.count)}"
            Line(subtitle, c.textSecondary, 12)
        }
    }
}

private fun heatGrade(seconds: Long) = when {
    seconds <= 0 -> 0
    seconds < 25 * 60 -> 1
    seconds < 60 * 60 -> 2
    seconds < 120 * 60 -> 3
    else -> 4
}

internal object MonthlyHeatmapWidget : StatsWidget(WidgetPeriod.MONTH) {
    @Composable
    override fun Content(settings: WidgetSettings, data: WidgetStats) {
        val c = settings.colors
        val height = LocalSize.current.height
        val offset = data.start.dayOfWeek.value - 1
        val weeks = (offset + data.dailySeconds.size + 6) / 7
        val showDates = height >= (92 + weeks * 19).dp
        val grades = List(5) { lerp(c.cardBorder, c.accent, it / 4f) }
        Panel(settings, openTab("STATS")) {
            Heading(c, "${data.start.monthValue} 月热力图", "${data.dailySeconds.count { it > 0 }} 天")
            if (height >= 130.dp) {
                Row(GlanceModifier.fillMaxWidth()) {
                    WEEKDAYS.forEach { day ->
                        Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
                            Line(day.toString(), c.textSecondary, 10)
                        }
                    }
                }
            }
            repeat(weeks) { week ->
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    repeat(7) { column ->
                        val index = week * 7 + column - offset
                        Box(GlanceModifier.defaultWeight().fillMaxHeight().padding(1.dp)) {
                            if (index in data.dailySeconds.indices) {
                                val grade = heatGrade(data.dailySeconds[index])
                                val today = index + 1 == data.today.dayOfMonth
                                val ink = if (grades[grade].luminance() > .18f) Color.Black else Color.White
                                Box(
                                    GlanceModifier.fillMaxSize().cornerRadius(3.dp).background(grades[grade]).semantics {
                                        contentDescription = "${index + 1} 日，${duration(data.dailySeconds[index])}"
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (showDates) Line((index + 1).toString(), ink, 10, today)
                                    else if (today) Box(GlanceModifier.size(4.dp).cornerRadius(2.dp).background(ink)) {}
                                }
                            }
                        }
                    }
                }
            }
            if (height >= 155.dp) {
                Row(GlanceModifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Vertical.CenterVertically) {
                    Line(duration(data.totalSeconds), c.textSecondary, 11, modifier = GlanceModifier.defaultWeight())
                    Line("少", c.textSecondary, 10)
                    // Keep the legend within Glance's ten direct children per Row.
                    grades.forEach { grade ->
                        Box(GlanceModifier.padding(horizontal = 1.dp)) {
                            Box(GlanceModifier.size(8.dp).cornerRadius(2.dp).background(grade)) {}
                        }
                    }
                    Line("多", c.textSecondary, 10)
                }
            }
        }
    }
}

internal object WeeklyOverviewWidget : StatsWidget(WidgetPeriod.WEEK) {
    @Composable
    override fun Content(settings: WidgetSettings, data: WidgetStats) {
        val c = settings.colors
        val size = LocalSize.current
        val peak = (data.dailySeconds.maxOrNull() ?: 0L).coerceAtLeast(1)
        val available = (size.height.value - 74f).coerceIn(12f, 150f)
        val width = (size.width.value / 16f).coerceIn(7f, 22f).dp
        Panel(settings, openTab("STATS")) {
            Heading(c, "本周专注", duration(data.totalSeconds))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.Bottom) {
                data.dailySeconds.forEachIndexed { index, seconds ->
                    val today = index + 1 == data.today.dayOfWeek.value
                    val height = if (seconds == 0L) 3f else (available * seconds / peak).coerceAtLeast(5f)
                    val color = when {
                        seconds == 0L -> c.cardBorder
                        seconds == peak || today -> c.accent
                        else -> lerp(c.cardSurface, c.accent, .62f)
                    }
                    Column(
                        GlanceModifier.defaultWeight().semantics {
                            contentDescription = "周${WEEKDAYS[index]}，${duration(seconds)}"
                        },
                        horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
                    ) {
                        Box(GlanceModifier.width(width).height(height.dp).cornerRadius(4.dp).background(color)) {}
                        Spacer(GlanceModifier.height(3.dp))
                        Line(if (today) "今" else WEEKDAYS[index].toString(), if (today) c.ink else c.textSecondary, 11, today)
                    }
                }
            }
        }
    }
}

class TodoListWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TodoListWidget }
class QuickTimerWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = QuickTimerWidget }
class CountdownWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = CountdownWidget }
class TodayStatsWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TodayStatsWidget }
class MonthlyHeatmapWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = MonthlyHeatmapWidget }
class WeeklyOverviewWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = WeeklyOverviewWidget }

object WidgetRefreshHelper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timerWatch: Job? = null

    fun refreshAll(context: Context) {
        val app = context.applicationContext
        scope.launch {
            TodoListWidget.refresh(app)
            QuickTimerWidget.refresh(app)
            refreshDates(app)
        }
    }

    internal suspend fun refreshDates(context: Context) {
        CountdownWidget.refresh(context)
        TodayStatsWidget.refresh(context)
        MonthlyHeatmapWidget.refresh(context)
        WeeklyOverviewWidget.refresh(context)
    }

    fun refreshTimer(context: Context) {
        val app = context.applicationContext
        scope.launch { QuickTimerWidget.refresh(app) }
    }

    // Glance compositions are time-limited. Use the service's existing ticks while composed,
    // and wake only the timer widget on minute boundaries after the session expires.
    @Synchronized
    internal fun watchTimer(context: Context) {
        if (timerWatch?.isActive == true) return
        val app = context.applicationContext
        timerWatch = scope.launch {
            val manager = AppWidgetManager.getInstance(app)
            val receiver = ComponentName(app, QuickTimerWidgetReceiver::class.java)
            val power = app.getSystemService(PowerManager::class.java)
            FocusTimerRuntime.state.takeWhile { it.running }.map { it.elapsedSeconds / 60 }
                .distinctUntilChanged().drop(1)
                .takeWhile { manager.getAppWidgetIds(receiver).isNotEmpty() }
                .collect { if (power?.isInteractive != false) QuickTimerWidget.refresh(app) }
        }
    }
}
