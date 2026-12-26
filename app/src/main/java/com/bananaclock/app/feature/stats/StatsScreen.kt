package com.bananaclock.app.feature.stats

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.PosterRenderer
import com.bananaclock.app.core.util.formatTaskWithSubtask
import com.bananaclock.app.data.local.entity.FocusRecordEntity
import com.bananaclock.app.data.local.entity.SleepCheckinEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import com.bananaclock.app.feature.achievement.AchievementScreen
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class StatsPage { OVERVIEW, TIMELINE, ANNUAL, ACHIEVEMENTS }
private enum class Period(val label: String) {
    DAY("日"), WEEK("周"), MONTH("月"), YEAR("年");

    fun start(date: LocalDate): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.minusDays(date.dayOfWeek.value - 1L)
        MONTH -> date.withDayOfMonth(1)
        YEAR -> date.withDayOfYear(1)
    }

    fun shift(start: LocalDate, amount: Long): LocalDate = when (this) {
        DAY -> start.plusDays(amount)
        WEEK -> start.plusWeeks(amount)
        MONTH -> start.plusMonths(amount)
        YEAR -> start.plusYears(amount)
    }
}
private enum class Chart(val title: String, val initial: Period) {
    TASKS("任务分布", Period.WEEK), TREND("专注趋势", Period.WEEK), HEAT("专注热力图", Period.MONTH),
    HOURS("高效时段", Period.WEEK), REASONS("打断原因", Period.WEEK),
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val fullDate = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
private val shortDate = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
private val weekdays = "一二三四五六日"
private val chartColors = TodoCardPresets.take(6).map { it.startColor }
private fun two(value: Int) = value.toString().padStart(2, '0')
private fun clock(minutes: Int) = "${two(minutes / 60)}:${two(minutes % 60)}"
private fun duration(seconds: Long): String = when {
    seconds in 1L..59L -> "$seconds 秒"
    seconds < 3600 -> "${seconds / 60} 分钟"
    seconds % 3600 < 60 -> "${seconds / 3600} 小时"
    else -> "${seconds / 3600} 小时 ${seconds / 60 % 60} 分"
}
private fun percentage(value: Long, total: Long) = String.format(Locale.CHINA, "%.1f%%", value * 100.0 / total.coerceAtLeast(1))
private fun sound(key: String?) = when (key) {
    "white" -> "白噪音"; "pink" -> "粉噪音"; "brown" -> "棕噪音"; "rain" -> "雨声"
    "ocean" -> "海浪"; "fire" -> "篝火"; "wind" -> "微风"; "clock" -> "滴答"; null -> "无"; else -> "自定义声音"
}

@Composable
fun StatsScreen(modifier: Modifier = Modifier, viewModel: StatsViewModel = hiltViewModel()) {
    var page by rememberSaveable { mutableStateOf(StatsPage.OVERVIEW) }
    val state by viewModel.snapshot.collectAsStateWithLifecycle()
    val holder = rememberSaveableStateHolder()
    val back = { page = StatsPage.OVERVIEW }
    BackHandler(page != StatsPage.OVERVIEW, back)
    Column(modifier.fillMaxSize()) {
        val data = state
        if (data == null) {
            TomatoHeaderBar("数据统计")
            Loading()
            return@Column
        }
        holder.SaveableStateProvider(page.name) {
            when (page) {
                StatsPage.TIMELINE -> TimelineScreen(data, viewModel, back)
                StatsPage.ANNUAL -> AnnualReport(data, back)
                StatsPage.ACHIEVEMENTS -> AchievementScreen(back)
                StatsPage.OVERVIEW -> {
                    TomatoHeaderBar("数据统计", data.filterName) {
                        TomatoIcon(Icons.Rounded.History, "专注时间轴") { page = StatsPage.TIMELINE }
                        TomatoIcon(Icons.Rounded.EmojiEvents, "成就徽章") { page = StatsPage.ACHIEVEMENTS }
                        TomatoIcon(Icons.Rounded.AutoAwesome, "年度报告") { page = StatsPage.ANNUAL }
                    }
                    LazyColumn(contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        item("filter") {
                            ChipStrip {
                                TomatoTagChip("全部待办集", data.filter == null, { viewModel.selectCollection(null) })
                                data.collections.forEach { (id, name) ->
                                    TomatoTagChip(name, data.filter == id, { viewModel.selectCollection(id) }, Modifier.widthIn(max = 200.dp))
                                }
                            }
                        }
                        item("overview") { Overview(data) { page = StatsPage.TIMELINE } }
                        items(Chart.entries, key = { it.name }) { chart -> ChartPanel(data, chart) }
                        item("report") {
                            val c = BananaTheme.colors
                            Row(Modifier.fillMaxWidth().clip(CardShape).background(Brush.horizontalGradient(listOf(c.headerStart, c.headerEnd)))
                                .clickable(role = Role.Button) { page = StatsPage.ANNUAL }.padding(21.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
                                    Text("${data.today.year} 年度专注报告", color = Color.White, style = MaterialTheme.typography.titleMedium)
                                    Text("回顾全年投入与任务排行", color = Color.White.copy(.9f), fontSize = 12.sp)
                                }
                                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Caption(label: String) = Text(label, style = MaterialTheme.typography.bodySmall, color = BananaTheme.colors.textSecondary)

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().height(156.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
}

@Composable
private fun PeriodStats(data: StatsSnapshot, start: LocalDate, end: LocalDate, content: @Composable (FocusStats) -> Unit) {
    // Never show the previous range's figures under a newly selected date or collection.
    var stats by remember(data, start, end) { mutableStateOf(data.cachedStats(start, end)) }
    LaunchedEffect(data, start, end) { if (stats == null) stats = data.stats(start, end) }
    val current = stats
    if (current == null) Loading() else content(current)
}

@Composable
private fun Overview(data: StatsSnapshot, timeline: () -> Unit) {
    val c = BananaTheme.colors
    val overview = data.overview
    TomatoSurfaceCard {
        Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(c.headerStart, c.headerEnd)))
            .padding(horizontal = 18.dp, vertical = 16.dp), Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("今日专注 · ${data.today.format(shortDate)}", Modifier.weight(1f), color = Color.White, fontSize = 14.sp)
                Text("时间轴  ›", Modifier.clip(CircleShape).background(Color.White.copy(.18f)).clickable(role = Role.Button, onClick = timeline)
                    .padding(horizontal = 14.dp, vertical = 9.dp), color = Color.White, fontSize = 13.sp)
            }
            Text(duration(overview.todaySeconds), color = Color.White, style = MaterialTheme.typography.headlineLarge)
            Text("今日 ${overview.todayCount} 次    ·    连续专注 ${overview.streakDays} 天", color = Color.White, fontSize = 13.sp)
        }
        val metrics = listOf("累计专注" to duration(overview.totalSeconds), "累计次数" to "${overview.totalCount} 次",
            "日均时长" to duration(overview.averageDailyMinutes * 60), "专注天数" to "${overview.focusDays} 天")
        metrics.chunked(2).forEachIndexed { row, values ->
            if (row > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            Row(Modifier.height(IntrinsicSize.Min)) {
                values.forEachIndexed { index, (label, value) ->
                    if (index > 0) VerticalDivider(Modifier.padding(vertical = 12.dp))
                    Column(Modifier.weight(1f).padding(16.dp), Arrangement.spacedBy(5.dp)) {
                        Caption(label)
                        Text(value, style = MaterialTheme.typography.titleMedium, color = c.accent)
                    }
                }
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
            if (data.cutoff > 0) Caption("每日 ${clock(data.cutoff)} 切换专注日，按开始时间统计")
            PosterButton(data, data.today)
        }
    }
}

@Composable
private fun DateNavigator(period: Period, date: LocalDate, today: LocalDate, onDate: (LocalDate) -> Unit) {
    val start = period.start(date)
    val next = period.shift(start, 1)
    val last = next.minusDays(1)
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    val label = when (period) {
        Period.DAY -> "${start.format(fullDate)} 周${weekdays[start.dayOfWeek.value - 1]}"
        Period.WEEK -> "${start.format(fullDate)} – ${last.format(if (last.year == start.year) shortDate else fullDate)}"
        Period.MONTH -> "${start.year}年${start.monthValue}月"
        Period.YEAR -> "${start.year}年"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onDate(period.shift(start, -1)) }, enabled = start > LocalDate.of(1900, 1, 1)) {
            Icon(Icons.Rounded.ChevronLeft, "上一${period.label}")
        }
        Column(Modifier.weight(1f).clip(CardShape).clickable(role = Role.Button) { picking = true }.padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp, textAlign = TextAlign.Center)
            if (next <= today) {
                Text(if (period == Period.DAY) "回到今天" else "回到本${period.label}", Modifier.clickable(role = Role.Button) { onDate(today) }.padding(6.dp),
                    color = BananaTheme.colors.accent, fontSize = 12.sp)
            }
        }
        IconButton(onClick = { onDate(next) }, enabled = next <= today) {
            Icon(Icons.Rounded.ChevronRight, "下一${period.label}")
        }
    }
    if (picking) TomatoDatePickerDialog(date, { picking = false }) { picked ->
        if (picked <= today) onDate(picked) else Toast.makeText(context, "请选择今天或之前的专注日", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun ChartPanel(data: StatsSnapshot, chart: Chart) {
    var period by rememberSaveable { mutableStateOf(chart.initial) }
    var fixedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var bars by rememberSaveable { mutableStateOf(false) }
    var groupByParent by rememberSaveable { mutableStateOf(false) }
    val anchor = fixedDay?.let { LocalDate.ofEpochDay(it).coerceAtMost(data.today) } ?: data.today
    val start = period.start(anchor)
    val end = period.shift(start, 1).minusDays(1).coerceAtMost(data.today)
    TomatoSurfaceCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(chart.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (chart == Chart.TASKS) {
                    TomatoTagChip("按子任务", !groupByParent, { groupByParent = false })
                    TomatoTagChip("按母任务", groupByParent, { groupByParent = true })
                }
                if (chart == Chart.TREND) {
                    TomatoTagChip("折线", !bars, { bars = false })
                    TomatoTagChip("柱状", bars, { bars = true })
                }
            }
            TomatoSegmentBar(Period.entries.map { it.label }, period.ordinal, { period = Period.entries[it] })
            DateNavigator(period, anchor, data.today) { fixedDay = if (it == data.today) null else it.toEpochDay() }
            PeriodStats(data, start, end) { stats ->
                when (chart) {
                    Chart.TASKS -> Distribution(stats, groupByParent)
                    Chart.TREND -> TrendChart(stats, period, bars)
                    Chart.HEAT -> HeatMap(stats, period, start)
                    Chart.HOURS -> HourChart(stats)
                    Chart.REASONS -> ReasonsChart(stats)
                }
            }
        }
    }
}

private data class Point(val label: String, val tick: String, val seconds: Long)

/** A persistent tooltip and alternative to hitting small canvas targets precisely. */
@Composable
private fun Inspector(label: String, value: String, index: Int, count: Int, onSelect: (Int) -> Unit) {
    val c = BananaTheme.colors
    Row(Modifier.fillMaxWidth().clip(CardShape).background(c.accentSoft), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onSelect(index - 1) }, enabled = index > 0) { Icon(Icons.Rounded.ChevronLeft, "上一项") }
        Column(Modifier.weight(1f).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            Text(value, color = c.accent, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, fontSize = 14.sp)
        }
        IconButton({ onSelect(index + 1) }, enabled = index + 1 < count) { Icon(Icons.Rounded.ChevronRight, "下一项") }
    }
}

@Composable
private fun Distribution(stats: FocusStats, groupByParent: Boolean) {
    if (stats.totalSeconds == 0L) {
        Caption("这段时间还没有专注记录")
        return
    }
    val slices = remember(stats, groupByParent) {
        val tasks = if (groupByParent) stats.parentTaskSeconds else stats.taskSeconds
        val top = tasks.entries.take(5).map { it.key to it.value }
        val rest = stats.totalSeconds - top.sumOf { it.second }
        if (rest > 0) top + ("其余任务" to rest) else top
    }
    var selected by remember(slices, groupByParent) { mutableIntStateOf(0) }
    val total = stats.totalSeconds
    val (title, seconds) = slices[selected]
    val c = BananaTheme.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(170.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "任务分布，当前选中$title" }
                .pointerInput(slices) {
                    detectTapGestures { tap ->
                        val offset = tap - Offset(size.width / 2f, size.height / 2f)
                        val radius = minOf(size.width, size.height) / 2f
                        if (offset.getDistance() !in radius * .55f..radius) return@detectTapGestures
                        val angle = (Math.toDegrees(atan2(offset.y, offset.x).toDouble()) + 450.0) % 360.0
                        var cumulative = 0L
                        selected = slices.indexOfFirst {
                            cumulative += it.second
                            angle < cumulative * 360.0 / total
                        }.takeIf { it >= 0 } ?: slices.lastIndex
                    }
                }) {
                var angle = -90f
                slices.forEachIndexed { i, (_, value) ->
                    val sweep = 360f * value / total
                    val gap = if (slices.size == 1) 0f else minOf(2f, sweep * .12f)
                    val inset = (if (i == selected) 15.dp else 18.dp).toPx()
                    drawArc(chartColors[i].copy(alpha = if (i == selected) 1f else .55f), angle + gap / 2, sweep - gap,
                        useCenter = false, topLeft = Offset(inset, inset), size = Size(size.width - 2 * inset, size.height - 2 * inset),
                        style = Stroke((if (i == selected) 25.dp else 16.dp).toPx()))
                    angle += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(percentage(seconds, total), color = chartColors[selected], style = MaterialTheme.typography.titleLarge)
                Caption("时长占比")
            }
        }
    }
    Inspector(title, "${duration(seconds)} / ${duration(total)}", selected, slices.size) { selected = it }
    slices.forEachIndexed { index, (name, amount) ->
        val color = chartColors[index]
        val active = index == selected
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (active) color.copy(.13f) else Color.Transparent)
            .selectable(active, role = Role.RadioButton) { selected = index }.heightIn(min = 40.dp).padding(horizontal = 10.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Text(name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
            Caption(duration(amount))
            Text(percentage(amount, total), color = if (active) color else c.textSecondary, fontSize = 12.sp)
        }
    }
}

private fun hours(stats: FocusStats) = List(24) { hour ->
    Point("${two(hour)}:00 – ${two(hour + 1)}:00", two(hour), stats.hourlySeconds[hour] ?: 0L)
}

private fun days(stats: FocusStats, week: Boolean) = stats.dailyTrend.keys.map { day ->
    val date = LocalDate.ofEpochDay(day)
    val weekday = "周${weekdays[date.dayOfWeek.value - 1]}"
    Point("${date.format(shortDate)} $weekday", if (week) weekday else date.dayOfMonth.toString(), stats.dailySeconds[day] ?: 0L)
}

@Composable
private fun TrendChart(stats: FocusStats, period: Period, bars: Boolean) {
    val points = remember(stats, period) {
        when (period) {
            Period.DAY -> hours(stats)
            Period.WEEK, Period.MONTH -> days(stats, period == Period.WEEK)
            Period.YEAR -> stats.dailyTrend.keys.groupBy { LocalDate.ofEpochDay(it).monthValue }.map { (month, dates) ->
                Point("${month}月合计", "${month}月", dates.sumOf { stats.dailySeconds[it] ?: 0L })
            }
        }
    }
    Caption("共 ${duration(stats.totalSeconds)} · 日均 ${duration(stats.averageDailyMinutes * 60)}")
    TimeSeries(points, bars, period == Period.DAY)
}

@Composable
private fun HourChart(stats: FocusStats) {
    val points = remember(stats) { hours(stats) }
    val peak = points.maxByOrNull { it.seconds }?.takeIf { it.seconds > 0 }
    Caption(if (peak == null) "按专注开始时段统计" else "高峰 ${peak.label} · 按专注开始时段统计")
    TimeSeries(points, bars = true, hourly = true)
}

@Composable
private fun TimeSeries(points: List<Point>, bars: Boolean, hourly: Boolean) {
    val c = BananaTheme.colors
    val peak = points.maxOf { it.seconds }
    var selected by remember(points) { mutableIntStateOf(if (peak == 0L) points.lastIndex else points.indexOfFirst { it.seconds == peak }) }
    val current = points[selected]
    Inspector(current.label, duration(current.seconds), selected, points.size) { selected = it }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Caption("峰值 ${duration(peak)}")
        Caption("点按图表查看明细")
    }
    Canvas(Modifier.fillMaxWidth().height(144.dp).semantics { contentDescription = "${current.label}，${duration(current.seconds)}" }
        .pointerInput(points) {
            detectTapGestures { tap -> selected = (tap.x / size.width * points.size).toInt().coerceIn(points.indices) }
        }) {
        val step = size.width / points.size
        val inset = 6.dp.toPx()
        val baseline = size.height - inset
        val height = baseline - inset
        val positions = points.mapIndexed { index, point ->
            Offset(step * (index + .5f), baseline - height * point.seconds / peak.coerceAtLeast(1L))
        }
        repeat(5) { i ->
            val y = inset + height * i / 4
            drawLine(c.cardBorder, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        val focus = positions[selected]
        if (bars) {
            val width = minOf(step * .65f, 24.dp.toPx())
            positions.forEachIndexed { index, pos ->
                val fill = when {
                    index == selected -> c.accent
                    points[index].seconds == 0L -> c.cardBorder
                    else -> c.accent.copy(.47f)
                }
                val h = maxOf(3.dp.toPx(), baseline - pos.y)
                drawRoundRect(fill, Offset(pos.x - width / 2, baseline - h), Size(width, h), CornerRadius(3.dp.toPx()))
            }
        } else {
            val line = Path().apply {
                moveTo(positions.first().x, positions.first().y)
                positions.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val area = Path().apply {
                addPath(line)
                lineTo(positions.last().x, baseline)
                lineTo(positions.first().x, baseline)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(c.accent.copy(.35f), c.accent.copy(.02f))))
            drawPath(line, c.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(c.accent.copy(.5f), Offset(focus.x, inset), Offset(focus.x, baseline), 1.dp.toPx())
            positions.forEach { drawCircle(c.accent, 2.dp.toPx(), it) }
            drawCircle(c.accent, 5.dp.toPx(), focus)
            drawCircle(c.cardSurface.copy(alpha = 1f), 2.5.dp.toPx(), focus)
        }
    }
    val ticks = when {
        hourly -> listOf("00", "06", "12", "18", "24")
        points.size <= 7 -> points.map { it.tick }
        else -> List(5) { points[(points.lastIndex * it / 4f).roundToInt()].tick }
    }
    Row(Modifier.fillMaxWidth(), if (ticks.size == 1) Arrangement.Center else Arrangement.SpaceBetween) {
        ticks.forEach { Caption(it) }
    }
}

@Composable
private fun HeatMap(stats: FocusStats, period: Period, start: LocalDate) {
    val c = BananaTheme.colors
    val hourly = period == Period.DAY
    val points = remember(stats, hourly) { if (hourly) hours(stats) else days(stats, week = false) }
    val peak = points.maxOf { it.seconds }.coerceAtLeast(1L)
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    val current = points[selected]
    Inspector(current.label, duration(current.seconds), selected, points.size) { selected = it }
    val colors = remember(points, c) {
        points.map { if (it.seconds == 0L) c.subtleFill else c.accent.copy(.22f + .78f * it.seconds / peak) }
    }
    if (period == Period.YEAR) {
        YearHeatMap(start, colors, selected) { selected = it }
    } else {
        val columns = if (hourly) 6 else 7
        val leading = if (hourly) 0 else start.dayOfWeek.value - 1
        val slots = when (period) {
            Period.DAY -> 24
            Period.WEEK -> 7
            else -> start.lengthOfMonth()
        }
        if (!hourly) Row(Modifier.fillMaxWidth()) {
            weekdays.forEach { Box(Modifier.weight(1f), Alignment.Center) { Caption(it.toString()) } }
        }
        repeat((slots + leading + columns - 1) / columns) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(columns) { col ->
                    val index = row * columns + col - leading
                    val point = points.getOrNull(index)
                    val shape = RoundedCornerShape(8.dp)
                    Box(Modifier.weight(1f).padding(horizontal = 2.dp).height(36.dp).clip(shape)
                        .background(colors.getOrNull(index) ?: Color.Transparent)
                        .then(if (selected == index) Modifier.border(2.dp, c.textPrimary, shape) else Modifier)
                        .then(if (point == null) Modifier else Modifier.semantics {
                            contentDescription = "${point.label}，${duration(point.seconds)}"
                        }.selectable(index == selected) { selected = index }), Alignment.Center) {
                        if (point != null) {
                            Text(point.tick, color = if (point.seconds > peak * .55f && !c.isDark) Color.White else c.textPrimary, fontSize = 12.sp)
                        } else if (index in 0 until slots) {
                            Text(start.plusDays(index.toLong()).dayOfMonth.toString(), fontSize = 12.sp, color = c.textMuted)
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Caption(if (hourly) "按开始小时" else "${stats.dailyMinutes.size} 天有专注")
        Spacer(Modifier.weight(1f))
        Caption("少")
        repeat(5) { i -> Box(Modifier.size(11.dp).background(if (i == 0) c.subtleFill else c.accent.copy(.1f + .225f * i), RoundedCornerShape(2.dp))) }
        Caption("多")
    }
}

@Composable
private fun YearHeatMap(start: LocalDate, colors: List<Color>, selected: Int, onSelect: (Int) -> Unit) {
    val c = BananaTheme.colors
    val leading = start.dayOfWeek.value - 1
    val weeks = (start.lengthOfYear() + leading + 6) / 7
    val cell = 20.dp
    val scroll = rememberScrollState()
    val cellPixels = with(LocalDensity.current) { cell.toPx() }
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(selected, cellPixels, scroll.viewportSize) {
        val x = ((leading + selected) / 7 * cellPixels).roundToInt()
        if (x < scroll.value || x + cellPixels > scroll.value + scroll.viewportSize) {
            scroll.scrollTo((x - scroll.viewportSize / 2).coerceAtLeast(0))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 24.dp)) {
            weekdays.forEach { Box(Modifier.size(cell), Alignment.Center) { Caption(it.toString()) } }
        }
        Column(Modifier.weight(1f).horizontalScroll(scroll)) {
            Box(Modifier.width(cell * weeks).height(24.dp)) {
                repeat(12) { i ->
                    val offset = (start.withMonth(i + 1).dayOfYear - 1 + leading) / 7
                    Box(Modifier.offset(x = cell * offset)) { Caption("${i + 1}月") }
                }
            }
            Canvas(Modifier.size(cell * weeks, cell * 7).semantics { contentDescription = "年度专注热力图，横向滑动查看各月" }
                .pointerInput(leading, colors.size) {
                    detectTapGestures { tap ->
                        val index = (tap.x * weeks / size.width).toInt() * 7 + (tap.y * 7 / size.height).toInt() - leading
                        if (index in colors.indices) select(index)
                    }
                }) {
                val w = size.width / weeks
                val h = size.height / 7
                val inset = 2.dp.toPx()
                colors.forEachIndexed { index, color ->
                    val day = index + leading
                    val top = Offset(day / 7 * w + inset, day % 7 * h + inset)
                    val block = Size(w - 2 * inset, h - 2 * inset)
                    val radius = CornerRadius(3.dp.toPx())
                    drawRoundRect(color, top, block, radius)
                    if (index == selected) drawRoundRect(c.textPrimary, top, block, radius, style = Stroke(2.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun ReasonsChart(stats: FocusStats) {
    val reasons = remember(stats) { stats.interruptionCounts.entries.toList() }
    if (reasons.isEmpty()) {
        Caption("本周期没有中断记录")
        return
    }
    val total = reasons.sumOf { it.value }.toLong()
    var selected by remember(reasons) { mutableIntStateOf(0) }
    var expanded by remember(reasons) { mutableStateOf(false) }
    val visible = if (expanded) reasons else reasons.take(5)
    val reason = reasons[selected]
    Inspector(reason.key, "${reason.value} / $total 次 · ${percentage(reason.value.toLong(), total)}", selected, reasons.size) {
        selected = it
        if (it >= 5) expanded = true
    }
    visible.forEachIndexed { index, (name, count) ->
        val color = chartColors[index % chartColors.size]
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (index == selected) color.copy(.1f) else Color.Transparent)
            .selectable(selected == index) { selected = index }.padding(9.dp), Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Caption("$count 次")
            }
            TomatoProgress(count.toFloat() / total, color)
        }
    }
    if (reasons.size > 5) TextButton(onClick = {
        expanded = !expanded
        if (!expanded && selected >= 5) selected = 0
    }) { Text(if (expanded) "收起" else "查看全部 ${reasons.size} 个原因") }
}

private enum class TimelinePanel { ADD, EDIT, RENAME, DELETE }

private sealed class TimelineEvent(val key: String, val title: String, val time: ZonedDateTime, val color: Color) {
    class Session(val record: FocusRecordEntity, zone: ZoneId, color: Color) : TimelineEvent(
        "focus:${record.id}", formatTaskWithSubtask(record.todoTitleSnapshot, record.subTodoTitleSnapshot),
        Instant.ofEpochMilli(record.startTimeMillis).atZone(zone), color,
    ) {
        val end: ZonedDateTime = Instant.ofEpochMilli(record.endTimeMillis).atZone(zone)
    }

    class Checkin(val record: SleepCheckinEntity, zone: ZoneId) : TimelineEvent(
        "checkin:${record.id}", if (record.type == "WAKE") "起床打卡" else "睡前打卡",
        Instant.ofEpochMilli(record.actualTimeMillis).atZone(zone), if (record.type == "WAKE") chartColors[5] else chartColors[3],
    )

    fun timeLabel(day: LocalDate): String {
        fun stamp(t: ZonedDateTime) = when (t.toLocalDate()) {
            day -> t.format(timeFormat)
            day.plusDays(1) -> "次日 ${t.format(timeFormat)}"
            else -> "${t.format(shortDate)} ${t.format(timeFormat)}"
        }
        return if (this is Session) "${stamp(time)} – ${stamp(end)}" else stamp(time)
    }
}

@Composable
private fun TimelineScreen(data: StatsSnapshot, vm: StatsViewModel, back: () -> Unit) {
    var fixedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val day = fixedDay?.let { LocalDate.ofEpochDay(it).coerceAtMost(data.today) } ?: data.today
    val epochDay = day.toEpochDay()
    val records = data.recordsByDay[epochDay].orEmpty()
    val checkins = data.checkinsByDay[epochDay].orEmpty()
    val events = remember(data, day) {
        val sessions = records.mapIndexed { index, record -> TimelineEvent.Session(record, data.zone, chartColors[index % chartColors.size]) }
        (sessions + checkins.map { TimelineEvent.Checkin(it, data.zone) }).sortedBy { it.time.toInstant() }
    }
    val context = LocalContext.current
    val saving by vm.saving.collectAsStateWithLifecycle()
    var panel by rememberSaveable { mutableStateOf<TimelinePanel?>(null) }
    var recordId by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable(epochDay) { mutableStateOf(false) }
    var selected by rememberSaveable(epochDay) { mutableStateOf(listOf<String>()) }
    val visibleIds = remember(records) { records.map { it.id }.toSet() }
    val chosen = selected.intersect(visibleIds)
    val current = records.firstOrNull { it.id == recordId }
    val dismiss = { if (!saving) { panel = null; recordId = null } }
    val endSelection = { selecting = false; selected = emptyList<String>() }
    val latestToday by rememberUpdatedState(data.today.toEpochDay())
    fun toggle(id: String) { selected = if (id in selected) selected - id else selected + id }
    BackHandler(selecting, endSelection)
    LaunchedEffect(vm, epochDay) {
        vm.edits.collect { result ->
            Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
            if (result.success) {
                panel = null
                recordId = null
                endSelection()
                result.focusDay?.let { fixedDay = it.takeUnless { dayId -> dayId == latestToday } }
            }
        }
    }
    TomatoHeaderBar(if (selecting) "已选 ${chosen.size} 条" else "专注时间轴", data.filterName, if (selecting) endSelection else back) {
        if (selecting) {
            TimelineAction(if (chosen.size == records.size) "取消全选" else "全选") {
                selected = if (chosen.size == records.size) emptyList() else visibleIds.toList()
            }
            IconButton({ panel = TimelinePanel.DELETE }, enabled = chosen.isNotEmpty()) { Icon(Icons.Rounded.DeleteOutline, "删除所选记录") }
        } else {
            TimelineAction("补记") { panel = TimelinePanel.ADD }
            TimelineAction("改名") { panel = TimelinePanel.RENAME }
            if (records.isNotEmpty()) TomatoIcon(Icons.Rounded.Checklist, "批量选择") { selecting = true }
        }
    }
    LazyColumn(contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("date") {
            TomatoSurfaceCard {
                if (selecting) {
                    Text(day.format(fullDate), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                } else DateNavigator(Period.DAY, day, data.today) { fixedDay = if (it == data.today) null else it.toEpochDay() }
            }
        }
        item("scale") {
            TomatoSurfaceCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    Text("${duration(records.sumOf { it.actualDurationSec })} · ${records.size} 次专注", style = MaterialTheme.typography.titleMedium)
                    if (data.cutoff > 0) Caption("按开始时间归属，00:00 至 ${clock(data.cutoff)} 前为次日时段")
                    TimelineScale(day, data.cutoff, events)
                    if (!selecting) PosterButton(data, day)
                }
            }
        }
        if (events.isEmpty()) item("empty") {
            TomatoEmptyState("当天还没有记录", "完成专注、作息打卡，或点击右上角补记", illustrationType = "timeline")
        }
        items(events, key = { it.key }) { event ->
            when (event) {
                is TimelineEvent.Checkin -> CheckinRow(event, day)
                is TimelineEvent.Session -> {
                    val id = event.record.id
                    SessionRow(event, day, selecting, id in chosen,
                        collectionName = data.collections[event.record.collectionId.orEmpty()] ?: event.record.collectionNameSnapshot,
                        onEdit = {
                            if (selecting) toggle(id) else { recordId = id; panel = TimelinePanel.EDIT }
                        },
                        onDelete = { recordId = id; panel = TimelinePanel.DELETE },
                    )
                }
            }
        }
    }
    when (panel) {
        TimelinePanel.ADD -> RecordEditor(data, day, null, vm, saving, dismiss)
        TimelinePanel.EDIT -> if (current != null) {
            key(current.id) { RecordEditor(data, day, current, vm, saving, dismiss) }
        }
        TimelinePanel.RENAME -> RenameSheet(data.titleCounts, vm, saving, dismiss)
        TimelinePanel.DELETE -> {
            val ids = if (selecting) chosen else setOfNotNull(current?.id)
            TomatoBottomSheet("删除 ${ids.size} 条专注记录？", dismiss) {
                if (current != null) Text(formatTaskWithSubtask(current.todoTitleSnapshot, current.subTodoTitleSnapshot))
                Caption("删除后将从统计和时间轴移除，无法撤销。")
                if (saving) Caption("正在删除…") else if (ids.isNotEmpty()) TomatoDangerButton("确认删除") { vm.delete(ids) }
            }
        }
        null -> Unit
    }
}

@Composable
private fun TimelineAction(text: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        Alignment.Center) { Text(text, fontSize = 14.sp) }
}

/** Normalized wall-clock spans. Wrap midnight and pack overlaps into separate tracks. */
private data class Span(val index: Int, val start: Float, val end: Float, val track: Int = 0)

private fun timelineSpans(events: List<TimelineEvent>): List<Span> {
    val spans = mutableListOf<Span>()
    events.forEachIndexed { index, event ->
        if (event !is TimelineEvent.Session) return@forEachIndexed
        val start = event.time.toLocalTime().toSecondOfDay() / 86_400f
        val wallSeconds = Duration.between(event.time.toLocalDateTime(), event.end.toLocalDateTime()).seconds
        val length = (wallSeconds.takeIf { it > 0 } ?: event.record.actualDurationSec).coerceAtLeast(1) / 86_400f
        if (length >= 1f) spans += Span(index, 0f, 1f) else {
            spans += Span(index, start, minOf(1f, start + length))
            if (start + length > 1f) spans += Span(index, 0f, start + length - 1f)
        }
    }
    val ends = mutableListOf<Float>()
    return spans.sortedBy { it.start }.map { span ->
        val free = ends.indexOfFirst { it <= span.start }
        val track = if (free < 0) ends.size.also { ends.add(span.end) } else free.also { ends[it] = span.end }
        span.copy(track = track)
    }
}

@Composable
private fun TimelineScale(day: LocalDate, cutoff: Int, events: List<TimelineEvent>) {
    val c = BananaTheme.colors
    val spans = remember(events) { timelineSpans(events) }
    val tracks = (spans.maxOfOrNull { it.track } ?: 0) + 1
    val checkins = events.withIndex().filter { it.value is TimelineEvent.Checkin }
    var selected by remember(events) { mutableIntStateOf(0) }
    val trackHeight = 30.dp
    val pinHeight = 38.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        Canvas(Modifier.fillMaxWidth().height(pinHeight + trackHeight * tracks)
            .semantics { contentDescription = "00:00 到 24:00 专注与作息时间轴" }
            .pointerInput(events) {
                detectTapGestures { tap ->
                    val position = tap.x / size.width
                    val track = ((tap.y - pinHeight.toPx()) / trackHeight.toPx()).toInt()
                    if (tap.y < pinHeight.toPx()) {
                        checkins.minByOrNull { kotlin.math.abs(it.value.time.toLocalTime().toSecondOfDay() / 86_400f - position) }
                            ?.let { selected = it.index }
                    } else {
                        spans.filter { it.track == track }.minByOrNull { span ->
                            kotlin.math.abs(position.coerceIn(span.start, span.end) - position)
                        }?.let { selected = it.index }
                    }
                }
            }) {
            val top = pinHeight.toPx()
            val row = trackHeight.toPx()
            drawRoundRect(c.subtleFill, Offset(0f, top), Size(size.width, size.height - top), CornerRadius(6.dp.toPx()))
            if (cutoff > 0) drawRect(c.accentSoft, Offset(0f, top), Size(size.width * cutoff / 1440f, size.height - top))
            for (hour in 0..24) {
                val x = hour * size.width / 24f
                val major = hour % 6 == 0
                drawLine(if (major) c.textMuted else c.cardBorder, Offset(x, top), Offset(x, size.height), 1.dp.toPx())
            }
            spans.forEach { span ->
                val event = events[span.index]
                val blockWidth = maxOf(3.dp.toPx(), (span.end - span.start) * size.width)
                val x = minOf(span.start * size.width, size.width - blockWidth)
                val origin = Offset(x, top + span.track * row + 4.dp.toPx())
                val block = Size(blockWidth, row - 8.dp.toPx())
                val radius = CornerRadius(3.dp.toPx())
                drawRoundRect(event.color, origin, block, radius)
                if (selected == span.index) drawRoundRect(c.textPrimary, origin, block, radius, style = Stroke(1.5.dp.toPx()))
            }
            checkins.forEach { (i, event) ->
                val x = size.width * event.time.toLocalTime().toSecondOfDay() / 86_400f
                drawLine(event.color, Offset(x, 26.dp.toPx()), Offset(x, size.height), if (selected == i) 3.dp.toPx() else 1.5.dp.toPx())
            }
        }
        checkins.forEach { (i, event) ->
            val fraction = event.time.toLocalTime().toSecondOfDay() / 86_400f
            val x = (width * fraction - 14.dp).coerceIn(0.dp, (width - 28.dp).coerceAtLeast(0.dp))
            val morning = (event as TimelineEvent.Checkin).record.type == "WAKE"
            Box(Modifier.offset(x = x).size(28.dp).clip(CircleShape).background(event.color.copy(if (selected == i) 1f else .15f))
                .clickable { selected = i }, Alignment.Center) {
                Icon(if (morning) Icons.Rounded.WbSunny else Icons.Rounded.Bedtime, event.title, Modifier.size(17.dp),
                    if (selected == i) Color.White else event.color)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach { Caption(it) } }
    events.getOrNull(selected)?.let { event ->
        Inspector(event.title, event.timeLabel(day), selected, events.size) { selected = it }
    }
}

@Composable
private fun CheckinRow(event: TimelineEvent.Checkin, day: LocalDate) {
    val record = event.record
    TomatoSurfaceCard {
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(if (record.type == "WAKE") Icons.Rounded.WbSunny else Icons.Rounded.Bedtime, null, tint = event.color)
            Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
                Text("${event.title} · ${event.timeLabel(day)}", fontWeight = FontWeight.Medium)
                Caption("目标 ${clock(record.targetMinutesOfDay)}" + if (record.isBackfilled) " · 补记" else "")
                if (record.note.isNotBlank()) Text(record.note, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun SessionRow(
    event: TimelineEvent.Session, day: LocalDate, selecting: Boolean, selected: Boolean, collectionName: String,
    onEdit: () -> Unit, onDelete: () -> Unit,
) {
    val record = event.record
    val c = BananaTheme.colors
    TomatoSurfaceCard(onClick = onEdit) {
        Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).background(event.color, CircleShape))
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Caption(event.timeLabel(day))
                    Text(event.title, style = MaterialTheme.typography.titleMedium)
                }
                if (selecting) Checkbox(selected, { onEdit() }) else {
                    TomatoIcon(Icons.Rounded.Edit, "编辑记录", onEdit)
                    TomatoIcon(Icons.Rounded.DeleteOutline, "删除记录", onDelete)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(duration(record.actualDurationSec), Modifier.background(c.accentSoft, CircleShape).padding(9.dp, 4.dp),
                    color = c.accent, fontSize = 12.sp)
                val status = when (record.status) { "INTERRUPTED" -> "已中断"; "MANUAL_BACKFILL" -> "补记"; else -> "已完成" }
                if (!record.subTodoTitleSnapshot.isNullOrBlank()) {
                    Text("子任务", Modifier.background(c.subtleFill, CircleShape).padding(8.dp, 4.dp),
                        color = c.textSecondary, fontSize = 12.sp)
                }
                Caption("$status · $collectionName")
            }
            record.interruptionReason?.takeIf { it.isNotBlank() }?.let { Caption("打断原因 · $it") }
            if (record.insightNote.isNotBlank()) Text(record.insightNote, fontSize = 14.sp)
        }
    }
}

@Composable
private fun RecordEditor(
    data: StatsSnapshot, day: LocalDate, record: FocusRecordEntity?, vm: StatsViewModel, saving: Boolean, dismiss: () -> Unit,
) {
    // Keep the original revision until save; an incoming sync must not silently replace the draft's base.
    val original = remember { record }
    val initial = remember {
        val now = ZonedDateTime.now(data.zone).withSecond(0).withNano(0)
        val boundary = day.atTime(LocalTime.ofSecondOfDay(data.cutoff * 60L)).atZone(data.zone)
        val end = if (day == data.today) now else day.atTime(9, 25).atZone(data.zone)
        end.minusMinutes(25).coerceAtLeast(boundary).toInstant().toEpochMilli() to end.toInstant().toEpochMilli()
    }
    var name by rememberSaveable { mutableStateOf(original?.todoTitleSnapshot.orEmpty()) }
    var subName by rememberSaveable { mutableStateOf(original?.subTodoTitleSnapshot.orEmpty()) }
    var start by rememberSaveable { mutableLongStateOf(original?.startTimeMillis ?: initial.first) }
    var end by rememberSaveable { mutableLongStateOf(original?.endTimeMillis ?: initial.second) }
    var endPicked by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf(original?.insightNote.orEmpty()) }
    var reason by rememberSaveable { mutableStateOf(original?.interruptionReason.orEmpty()) }
    var collection by rememberSaveable { mutableStateOf(original?.collectionId ?: data.filter.orEmpty()) }
    val collectionName = data.collections[collection] ?: original?.collectionNameSnapshot ?: "默认待办集"
    var linking by rememberSaveable { mutableStateOf(false) }
    var parentId by rememberSaveable { mutableStateOf<String?>(null) }
    var childId by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionKey by rememberSaveable { mutableStateOf("") }
    fun chooseParent(task: TodoItemEntity?) {
        parentId = task?.id
        collectionKey = task?.collectionId.orEmpty()
        childId = null
    }
    val tasks = if (linking) vm.backfillTasks.collectAsStateWithLifecycle().value else null
    val parent = tasks?.byId?.get(parentId.orEmpty())?.takeIf {
        it.collectionId.orEmpty() == collectionKey && (data.filter == null || data.filter == collectionKey)
    }
    val children = tasks?.byParent?.get(parent?.id.orEmpty()).orEmpty()
    // A disappeared child must not implicitly become a parent-only backfill.
    val childMissing = childId != null && children.none { it.id == childId }
    val link = if (parent != null && !childMissing) BackfillLink(parent.id, childId, collectionKey) else null
    val span = end - start
    val unchangedSpan = original != null && span == original.endTimeMillis - original.startTimeMillis
    val seconds = if (original != null && unchangedSpan) original.actualDurationSec else span / 1_000L
    val error = when {
        span < 1_000L -> "结束时间须晚于开始时间"
        end > System.currentTimeMillis() -> "结束时间不能晚于现在"
        else -> null
    }
    TomatoBottomSheet(if (original == null) "补记专注" else "编辑专注记录", dismiss) {
        if (original == null) {
            TomatoSegmentBar(listOf("手动填写", "关联已有任务"), if (linking) 1 else 0, { index ->
                linking = index == 1
                if (!linking) chooseParent(null)
            })
        }
        if (!linking) {
            TomatoInputField(name, { name = it }, "任务名称（母任务）")
            TomatoInputField(subName, { subName = it }, "子任务名称（选填）")
            if (original == null && data.filter == null) {
                Caption("所属待办集")
                ChipStrip {
                    data.activeCollections.forEach { (id, title) ->
                        TomatoTagChip(title, collection == id, { collection = id }, Modifier.widthIn(max = 200.dp))
                    }
                }
            } else Caption("待办集 · $collectionName")
        } else if (tasks == null) {
            Caption("正在加载任务…")
        } else if (parent == null) {
            if (parentId != null) Text("母任务已变更，请重新选择", color = BananaTheme.colors.danger)
            BackfillParentPicker(data, tasks, ::chooseParent)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(parent.title, style = MaterialTheme.typography.titleMedium)
                    Caption(parent.backfillDetail(data, tasks))
                }
                TextButton({ chooseParent(null) }) { Text("更换母任务") }
            }
            if (childMissing) Text("子任务已变更，请重新选择", color = BananaTheme.colors.danger)
            if (children.isNotEmpty() || childMissing) {
                Caption("子任务（选填）")
                val counts = remember(children) { children.groupingBy { it.title }.eachCount() }
                LazyColumn(Modifier.heightIn(max = 208.dp)) {
                    item { BackfillOption("仅记给母任务", selected = childId == null) { childId = null } }
                    items(children, key = { it.id }) { child ->
                        val label = buildString {
                            if (counts.getValue(child.title) > 1) append("#${child.id.takeLast(6)} · ")
                            append(child.title)
                            if (child.isCompleted) append(" · 已完成")
                        }
                        BackfillOption(label, selected = childId == child.id) { childId = child.id }
                    }
                }
            }
        }
        DateTimeField("开始", start, data.zone) { next ->
            if (!endPicked) end += next - start
            start = next
        }
        DateTimeField("结束", end, data.zone) { next -> end = next; endPicked = true }
        if (error != null) Text(error, color = BananaTheme.colors.danger, fontSize = 13.sp) else {
            Caption("专注时长 · ${duration(seconds)}")
            if (original != null && !unchangedSpan && original.status != "MANUAL_BACKFILL") Caption("起止间隔已更改，将按新间隔重算专注时长。")
        }
        if (original?.status == "INTERRUPTED") TomatoInputField(reason, { reason = it }, "打断原因（选填）")
        TomatoInputField(note, { note = it }, "写下心得（选填）", singleLine = false)
        TomatoPrimaryButton(if (saving) "正在保存…" else if (original == null) "保存补记" else "保存更改",
            enabled = !saving && error == null && (if (linking) link != null else name.isNotBlank())) {
            if (original != null) vm.edit(original, name, start, end, note, reason, subName)
            else if (!linking || link != null) vm.backfill(name, start, end, note, collection, collectionName, subName, link)
        }
    }
}

private fun TodoItemEntity.backfillDetail(data: StatsSnapshot, tasks: BackfillTasks) = buildString {
    val duplicate = title in tasks.duplicateTitles
    if (duplicate) append("#${id.takeLast(6)} · ")
    append(data.collections[collectionId.orEmpty()] ?: "历史待办集")
    if (isCompleted) append(" · 已完成")
    if (duplicate && note.isNotBlank()) append(" · $note")
}

@Composable
private fun BackfillParentPicker(data: StatsSnapshot, tasks: BackfillTasks, onChoose: (TodoItemEntity) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = data.filter ?: folder
    val matches = remember(tasks, query, scope) { tasks.search(query, scope) }
    TomatoInputField(query, { query = it }, "搜索母任务")
    if (data.filter == null) {
        ChipStrip {
            TomatoTagChip("全部待办集", folder == null, { folder = null })
            data.activeCollections.forEach { (id, name) ->
                TomatoTagChip(name, folder == id, { folder = id }, Modifier.widthIn(max = 200.dp))
            }
        }
    } else Caption("待办集 · ${data.filterName}")
    if (matches.isEmpty()) Caption("没有匹配的任务")
    else LazyColumn(Modifier.heightIn(max = 216.dp)) {
        items(matches, key = { it.id }) { task ->
            BackfillOption(task.title, task.backfillDetail(data, tasks)) { onChoose(task) }
        }
    }
}

@Composable
private fun BackfillOption(title: String, detail: String? = null, selected: Boolean = false, choose: () -> Unit) {
    val c = BananaTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .background(if (selected) c.accentSoft else Color.Transparent)
        .selectable(selected, role = Role.RadioButton, onClick = choose).padding(12.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (selected) c.accent else c.textPrimary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, null, tint = c.accent)
    }
}

@Composable
private fun DateTimeField(label: String, millis: Long, zone: ZoneId, onChange: (Long) -> Unit) {
    val context = LocalContext.current
    val current = Instant.ofEpochMilli(millis).atZone(zone)
    var dateOpen by rememberSaveable { mutableStateOf(false) }
    var timeOpen by rememberSaveable { mutableStateOf(false) }
    fun applyLocal(local: LocalDateTime) {
        if (zone.rules.getValidOffsets(local).isEmpty()) {
            Toast.makeText(context, "该时间因夏令时切换不存在，请重新选择", Toast.LENGTH_SHORT).show()
        } else {
            onChange(ZonedDateTime.ofLocal(local, zone, current.offset).toInstant().toEpochMilli())
        }
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BananaTheme.colors.subtleFill).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp)
        TextButton({ dateOpen = true }, Modifier.weight(1f)) { Text(current.format(fullDate), textAlign = TextAlign.Center) }
        TextButton({ timeOpen = true }) { Text(current.format(timeFormat)) }
    }
    if (dateOpen) TomatoDatePickerDialog(current.toLocalDate(), { dateOpen = false }) { date ->
        applyLocal(date.atTime(current.toLocalTime()))
    }
    if (timeOpen) TomatoTimePickerDialog(current.hour, current.minute, { timeOpen = false }) { hour, minute ->
        if (hour != current.hour || minute != current.minute) applyLocal(current.toLocalDate().atTime(hour, minute))
    }
}

@Composable
private fun RenameSheet(counts: Map<RecordTitleKey, Int>, vm: StatsViewModel, saving: Boolean, dismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var oldParent by rememberSaveable { mutableStateOf<String?>(null) }
    var oldChild by rememberSaveable { mutableStateOf<String?>(null) }
    var parent by rememberSaveable { mutableStateOf("") }
    var child by rememberSaveable { mutableStateOf("") }
    val selected = oldParent?.let { RecordTitleKey(it, oldChild) }
    val matches = selected?.let { counts[it] } ?: 0
    val suggestions = remember(query, counts) {
        counts.keys.asSequence().filter { it.display.contains(query, ignoreCase = true) }
            .sortedByDescending { it.display.equals(query, ignoreCase = true) }.take(8).toList()
    }
    TomatoBottomSheet("批量改名历史任务", dismiss) {
        TomatoInputField(query, { query = it; oldParent = null }, "搜索母任务或子任务，点选原名称")
        if (suggestions.isNotEmpty()) ChipStrip {
            suggestions.forEach { key ->
                TomatoTagChip(key.display, key == selected, {
                    oldParent = key.parentTitle
                    oldChild = key.subTitle
                    parent = key.parentTitle
                    child = key.subTitle.orEmpty()
                }, Modifier.widthIn(max = 240.dp))
            }
        } else Caption("没有匹配的历史记录")
        if (selected != null) {
            Caption("原名称：${selected.display}")
            TomatoInputField(parent, { parent = it }, "新任务名称（母任务）")
            if (selected.subTitle != null) TomatoInputField(child, { child = it }, "新子任务名称（留空则移除子任务归属）")
            val updated = RecordTitleKey(parent.trim(), child.trim().ifEmpty { null })
            Caption("全部待办集中有 $matches 条同名历史记录。只修改选中名称的历史记录，不修改待办任务。")
            TomatoPrimaryButton(if (saving) "正在更新…" else "更新全部同名记录",
                enabled = !saving && matches > 0 && parent.isNotBlank() && selected != updated) {
                vm.rename(selected, updated.parentTitle, updated.subTitle)
            }
        }
    }
}

@Composable
private fun AnnualReport(data: StatsSnapshot, back: () -> Unit) {
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    val start = LocalDate.of((year ?: data.today.year).coerceAtMost(data.today.year), 1, 1)
    val end = start.plusYears(1).minusDays(1).coerceAtMost(data.today)
    val c = BananaTheme.colors
    TomatoHeaderBar("${start.year} 专注年报", data.filterName, back)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(PagePadding), Arrangement.spacedBy(16.dp)) {
        TomatoSurfaceCard {
            DateNavigator(Period.YEAR, end, data.today) { year = it.year.takeUnless { selected -> selected == data.today.year } }
        }
        PeriodStats(data, start, end) { stats ->
            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(c.headerStart, c.headerEnd)), CardShape)
                .padding(24.dp), Arrangement.spacedBy(12.dp)) {
                Text("BANANA CLOCK     /     ${start.year}", color = Color.White.copy(.9f), fontSize = 12.sp, letterSpacing = 2.sp)
                Text(duration(stats.totalSeconds), color = Color.White, style = MaterialTheme.typography.headlineLarge)
                Text("专注 ${stats.count} 次 · ${stats.dailyMinutes.size} 天", color = Color.White)
                Text("最近连续 ${stats.streakDays} 天 · 常用声音 ${sound(stats.favoriteNoise)}", color = Color.White)
                stats.bestDay?.let { best ->
                    Text("最佳专注日 ${LocalDate.ofEpochDay(best).format(shortDate)} · ${duration(stats.dailySeconds.getValue(best))}", color = Color.White)
                }
            }
            TomatoSurfaceCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(14.dp)) {
                    Text("年度任务排行", style = MaterialTheme.typography.titleMedium)
                    if (stats.count == 0) Caption("这一年还没有专注记录")
                    stats.taskSeconds.entries.take(3).forEachIndexed { index, task ->
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(25.dp).background(listOf(Color(0xFFCB913F), Color(0xFF8895A3), Color(0xFFAB7252))[index], CircleShape),
                                Alignment.Center) { Text("${index + 1}", color = Color.White, fontWeight = FontWeight.Bold) }
                            Text(task.key, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Caption(duration(task.value))
                        }
                    }
                }
            }
            PosterButton(data, start, annualStats = stats)
        }
    }
}

@Composable
private fun PosterButton(data: StatsSnapshot, date: LocalDate, annualStats: FocusStats? = null) {
    val context = LocalContext.current
    val palette = BananaTheme.colors.palette
    val scope = rememberCoroutineScope()
    var rendering by remember { mutableStateOf(false) }
    val label = if (annualStats == null) "分享当日专注海报" else "分享年度专注海报"
    TomatoPrimaryButton(if (rendering) "正在生成海报…" else label, enabled = !rendering) {
        rendering = true
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    if (annualStats != null) PosterRenderer.renderAnnualPoster(context.applicationContext, palette, date.year, annualStats)
                    else PosterRenderer.renderDailyPoster(context.applicationContext, palette, date, data.stats(date, date))
                }
                PosterRenderer.share(context, file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, "无法生成或分享海报，请稍后重试", Toast.LENGTH_SHORT).show()
            } finally {
                rendering = false
            }
        }
    }
}
