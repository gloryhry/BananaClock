package com.bananaclock.app.feature.lock

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.LockScheduleEvaluator
import com.bananaclock.app.data.local.entity.LockScheduleEntity
import com.bananaclock.app.service.FocusLockService
import java.time.DayOfWeek
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun LockScreen(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onFlipClockVisibleChange: (Boolean) -> Unit = {},
    viewModel: LockViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val c = BananaTheme.colors
    val schedules by viewModel.schedules.collectAsStateWithLifecycle()
    val allowed by viewModel.allowed.collectAsStateWithLifecycle()
    val strict by viewModel.strict.collectAsStateWithLifecycle()
    val active by FocusLockService.active.collectAsStateWithLifecycle()
    var duration by rememberSaveable { mutableIntStateOf(30) }
    var showApps by rememberSaveable { mutableStateOf(false) }
    var hideSystem by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var permissions by remember { mutableStateOf(LockPermissions()) }
    LifecycleResumeEffect(context) {
        permissions = LockPermissions.read(context)
        viewModel.onAlarmPermissionChanged(permissions.alarm)
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel, context) {
        viewModel.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    BackHandler(onBack != null) { onBack?.invoke() }
    Column(modifier.fillMaxSize()) {
        TomatoHeaderBar("学霸模式", onBack = onBack) {
            TomatoIcon(Icons.Rounded.AccessTime, "翻页时钟") { onFlipClockVisibleChange(true) }
        }
        LazyColumn(contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                if (active) {
                    ActiveLockCard { FocusLockService.stop(context) }
                } else {
                    FreeLockCard(duration, { duration = it }, strict, viewModel::setStrict, permissions) {
                        val current = LockPermissions.read(context)
                        permissions = current
                        when {
                            !current.usage -> context.openPermission(LockPermissionHelper::openUsageAccess)
                            !current.overlay -> context.openPermission(LockPermissionHelper::openOverlaySettings)
                            else -> FocusLockService.startManual(context, duration)
                        }
                    }
                }
            }
            item {
                LockCard("定时锁机") {
                    if (schedules.isEmpty()) {
                        Hint("选好开始和结束时间，按周重复。结束时间早于开始时间时，会跨到次日。")
                    }
                    schedules.forEach { schedule ->
                        key(schedule.id) {
                            ScheduleRow(schedule, onEdit = { editId = schedule.id },
                                onEnabled = { viewModel.setScheduleEnabled(schedule, it) },
                                onDelete = { deleteId = schedule.id })
                        }
                    }
                    TomatoSecondaryButton("＋ 添加定时锁机") { editId = NEW_SCHEDULE }
                    when {
                        !permissions.ready -> Hint("可以先保存计划。开启使用情况访问和悬浮窗后，才能显示提醒。")
                        !permissions.alarm -> Hint("未开启精确闹钟，系统可能延迟启动提醒。")
                        else -> Unit
                    }
                }
            }
            item {
                TomatoSurfaceCard {
                    TomatoSettingRow(Icons.Rounded.Apps, "应用白名单", "${allowed.size} 个",
                        "锁机时可直接打开这些应用") { showApps = true }
                }
            }
            item { PermissionsCard(permissions) }
            item { Hint("使用记录仅在本机用于识别前台应用。电话、紧急服务和系统设置始终可用，任何模式下都可以紧急退出。") }
        }
    }
    if (showApps) {
        WhitelistSheet(viewModel, allowed, hideSystem, { hideSystem = it }, { showApps = false })
    }
    editId?.let { id ->
        val existing = schedules.find { it.id == id }
        if (id == NEW_SCHEDULE || existing != null) {
            ScheduleEditor(existing, strict, onDismiss = { editId = null }) {
                viewModel.saveSchedule(it)
                editId = null
            }
        }
    }
    schedules.find { it.id == deleteId }?.let { item ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("删除定时锁机？") },
            text = { Text("删除后，“${item.name}”将不再自动启动。") },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteSchedule(item); deleteId = null }) { Text("删除", color = c.danger) }
            }, dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } })
    }
}

@Composable
private fun ActiveLockCard(onStop: () -> Unit) {
    val seconds by FocusLockService.remainingSeconds.collectAsStateWithLifecycle()
    val c = BananaTheme.colors
    LockCard("锁机进行中") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PulseDot(c.success)
            Text("剩余时间", Modifier.weight(1f), color = c.textSecondary)
            Text("%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60),
                style = MaterialTheme.typography.headlineMedium, color = c.accent)
        }
        TomatoDangerButton("结束当前锁机", onStop)
    }
}

@Composable
private fun FreeLockCard(
    minutes: Int, onDuration: (Int) -> Unit, strict: Boolean, onStrict: (Boolean) -> Unit,
    permissions: LockPermissions, onStart: () -> Unit,
) {
    val c = BananaTheme.colors
    LockCard("自由锁机") {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton(onClick = { onDuration((minutes - 1).coerceAtLeast(5)) }, enabled = minutes > 5) {
                Icon(Icons.Rounded.Remove, "减少 1 分钟")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(minutes.toString(), color = c.accent, style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold)
                Text(" 分钟", color = c.textSecondary)
            }
            IconButton(onClick = { onDuration((minutes + 1).coerceAtMost(240)) }, enabled = minutes < 240) {
                Icon(Icons.Rounded.Add, "增加 1 分钟")
            }
        }
        Column {
            Box(Modifier.semantics(mergeDescendants = true) {
                contentDescription = "自由锁机时长"
                stateDescription = "$minutes 分钟"
            }) {
                TomatoSlider(minutes.toFloat(), { onDuration(it.roundToInt().coerceIn(5, 240)) },
                    valueRange = 5f..240f, steps = 234)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Hint("5 分钟")
                Hint("240 分钟")
            }
        }
        ChipStrip {
            listOf(15, 25, 30, 45, 60, 90, 120).forEach { n ->
                TomatoTagChip("$n 分钟", minutes == n, { onDuration(n) })
            }
        }
        StrictRow(strict, onStrict)
        val label = when {
            !permissions.usage -> "开启使用情况访问"
            !permissions.overlay -> "开启悬浮窗权限"
            else -> "开始自由锁机"
        }
        TomatoPrimaryButton(label, onClick = onStart)
    }
}

@Composable
private fun StrictRow(strict: Boolean, onStrict: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("严格模式")
            Hint(if (strict) "不提供临时放行，仍可紧急退出" else "可临时放行当前应用 1 分钟")
        }
        TomatoSwitch(strict, "严格模式", onStrict)
    }
}

private const val NEW_SCHEDULE = ""
private const val EVERY_DAY = 0b1111111
private const val WORK_DAYS = 0b0011111
private const val WEEKEND = 0b1100000
private val isoDays = DayOfWeek.values()
private val weekdayNames = listOf("一", "二", "三", "四", "五", "六", "日")
private fun clock(minutes: Int) = "%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60)
private fun dayLabel(day: DayOfWeek) = weekdayNames[day.value - 1]
private fun repeatLabel(mask: Int) = when (mask) {
    EVERY_DAY -> "每天"
    WORK_DAYS -> "周一至周五"
    WEEKEND -> "周末"
    0 -> "未选择日期"
    else -> "周" + isoDays.filter { mask and LockScheduleEvaluator.dayBit(it) != 0 }.joinToString("、", transform = ::dayLabel)
}

@Composable
private fun ScheduleRow(
    item: LockScheduleEntity, onEdit: () -> Unit, onEnabled: (Boolean) -> Unit, onDelete: () -> Unit,
) {
    val c = BananaTheme.colors
    val nextDay = if (item.endMinutesOfDay < item.startMinutesOfDay) "次日 " else ""
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clip(CardShape).clickable(role = Role.Button, onClickLabel = "编辑定时锁机", onClick = onEdit)
            .padding(vertical = 8.dp), Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.Edit, null, Modifier.padding(start = 6.dp).size(14.dp), tint = c.textSecondary)
            }
            Text("${clock(item.startMinutesOfDay)} – $nextDay${clock(item.endMinutesOfDay)}",
                color = if (item.isEnabled) c.accent else c.textSecondary, style = MaterialTheme.typography.titleMedium)
            Hint(repeatLabel(item.daysOfWeekMask) + if (item.strictMode) " · 严格" else "")
        }
        TomatoSwitch(item.isEnabled, "启用${item.name}", onEnabled)
        TomatoIcon(Icons.Rounded.DeleteOutline, "删除${item.name}", onDelete)
    }
}

@Composable
private fun ScheduleEditor(
    existing: LockScheduleEntity?, defaultStrict: Boolean, onDismiss: () -> Unit, onSave: (LockScheduleEntity) -> Unit,
) {
    val c = BananaTheme.colors
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "夜间专注") }
    var start by rememberSaveable { mutableIntStateOf(existing?.startMinutesOfDay?.coerceIn(0, 1439) ?: 22 * 60) }
    var end by rememberSaveable { mutableIntStateOf(existing?.endMinutesOfDay?.coerceIn(0, 1439) ?: 7 * 60) }
    var days by rememberSaveable { mutableIntStateOf((existing?.daysOfWeekMask ?: EVERY_DAY) and EVERY_DAY) }
    var strict by rememberSaveable { mutableStateOf(existing?.strictMode ?: defaultStrict) }
    var enabled by rememberSaveable { mutableStateOf(existing?.isEnabled ?: true) }
    var pickingStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val error = when {
        name.isBlank() -> "请填写计划名称"
        start == end -> "开始和结束时间不能相同"
        days == 0 -> "请至少选择一天"
        else -> null
    }
    TomatoBottomSheet(if (existing == null) "添加定时锁机" else "编辑定时锁机", onDismiss) {
        TomatoInputField(name, { name = it.take(40) }, "例如：晚间自习", "计划名称")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TimeTile("开始时间", start, Modifier.weight(1f)) { pickingStart = true }
            TimeTile(if (end < start) "次日结束" else "结束时间", end, Modifier.weight(1f)) { pickingStart = false }
        }
        Text("重复 · ${repeatLabel(days)}", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            isoDays.forEach { day ->
                val bit = LockScheduleEvaluator.dayBit(day)
                val selected = days and bit != 0
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                    .semantics { contentDescription = "星期${dayLabel(day)}" }
                    .toggleable(selected, role = Role.Checkbox) { days = days xor bit }, Alignment.Center) {
                    Box(Modifier.size(36.dp).background(if (selected) c.accentSoft else c.subtleFill, CircleShape), Alignment.Center) {
                        Text(dayLabel(day), color = if (selected) c.accent else c.textSecondary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        ChipStrip {
            listOf(EVERY_DAY, WORK_DAYS, WEEKEND).forEach { mask ->
                TomatoTagChip(repeatLabel(mask), days == mask, { days = mask })
            }
        }
        StrictRow(strict) { strict = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("启用计划", Modifier.weight(1f))
            TomatoSwitch(enabled, "启用计划") { enabled = it }
        }
        if (error != null) Text(error, color = c.danger, fontSize = 13.sp)
        TomatoPrimaryButton("保存", enabled = error == null) {
            val item = existing ?: LockScheduleEntity(name = name, startMinutesOfDay = start,
                endMinutesOfDay = end, daysOfWeekMask = days)
            onSave(item.copy(name = name.trim(), startMinutesOfDay = start, endMinutesOfDay = end,
                daysOfWeekMask = days, strictMode = strict, isEnabled = enabled))
        }
    }
    pickingStart?.let { from ->
        val minutes = if (from) start else end
        TomatoTimePickerDialog(minutes / 60, minutes % 60, { pickingStart = null }) { hour, minute ->
            if (from) start = hour * 60 + minute else end = hour * 60 + minute
        }
    }
}

@Composable
private fun TimeTile(label: String, minutes: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = BananaTheme.colors
    Column(modifier.clip(CardShape).background(c.subtleFill).clickable(role = Role.Button, onClick = onClick)
        .padding(14.dp), Arrangement.spacedBy(6.dp)) {
        Hint(label)
        Text(clock(minutes), style = MaterialTheme.typography.headlineSmall, color = c.accent)
    }
}

@Composable
private fun WhitelistSheet(
    viewModel: LockViewModel, allowed: Set<String>, hideSystem: Boolean,
    onHideSystem: (Boolean) -> Unit, onDismiss: () -> Unit,
) {
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val loading by viewModel.loadingApps.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    LifecycleResumeEffect(viewModel) {
        viewModel.loadApps()
        onPauseOrDispose { }
    }
    val result = remember(apps, allowed, search, hideSystem) {
        val query = search.trim()
        // Keep removed / no longer visible apps revocable without discarding saved selections.
        val missing = allowed - apps.map { it.packageName }.toSet()
        (apps + missing.map { LaunchableApp(it, it) }).filter { app ->
            (!hideSystem || !app.isSystem) &&
                (app.label.contains(query, true) || app.packageName.contains(query, true))
        }
    }
    TomatoBottomSheet("应用白名单 · ${allowed.size}", onDismiss) {
        TomatoInputField(search, { search = it }, "搜索应用名称或包名")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("隐藏系统应用", Modifier.weight(1f))
            TomatoSwitch(hideSystem, "隐藏系统应用", onHideSystem)
        }
        when {
            loading && apps.isEmpty() -> Hint("正在读取本机应用…")
            result.isEmpty() -> Hint(if (hideSystem) "没有匹配的应用，可尝试显示系统应用" else "没有匹配的应用")
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                items(result, key = { it.packageName }) { app ->
                    AppRow(app, app.packageName in allowed) { viewModel.setAllowed(app.packageName, it) }
                }
            }
        }
        TomatoPrimaryButton("完成", onClick = onDismiss)
    }
}

@Composable
private fun AppRow(app: LaunchableApp, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = BananaTheme.colors
    val context = LocalContext.current.applicationContext
    val icon by produceState<android.graphics.Bitmap?>(null, app.packageName, context) {
        value = LockAppIcons.load(context, app.packageName)
    }
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
        .padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val bitmap = icon
        if (bitmap == null) Icon(Icons.Rounded.Apps, null, Modifier.size(40.dp), tint = c.textMuted)
        else Image(bitmap.asImageBitmap(), null, Modifier.size(40.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (app.label != app.packageName) Text(app.packageName, fontSize = 11.sp, color = c.textSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(24.dp).background(if (checked) c.accent else Color.Transparent, CircleShape)
            .border(1.dp, if (checked) c.accent else c.textMuted, CircleShape), Alignment.Center) {
            if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint = Color.White)
        }
    }
}

private data class LockPermissions(
    val usage: Boolean = false, val overlay: Boolean = false, val alarm: Boolean = false,
    val notifications: Boolean = false,
) {
    val ready get() = usage && overlay

    companion object {
        fun read(context: Context) = LockPermissions(
            usage = LockPermissionHelper.hasUsageAccess(context),
            overlay = runCatching { LockPermissionHelper.hasOverlay(context) }.getOrDefault(false),
            alarm = runCatching { LockPermissionHelper.hasExactAlarm(context) }.getOrDefault(false),
            notifications = runCatching {
                LockPermissionHelper.hasNotifications(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()
            }.getOrDefault(false),
        )
    }
}

private fun Context.openPermission(open: (Context) -> Unit) {
    try {
        open(this)
    } catch (_: RuntimeException) {
        Toast.makeText(this, "无法打开此页面，请在系统设置中手动授权", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun PermissionsCard(permissions: LockPermissions) {
    val context = LocalContext.current
    LockCard("权限检查") {
        PermissionRow("使用情况访问", "识别当前应用", permissions.usage) {
            context.openPermission(LockPermissionHelper::openUsageAccess)
        }
        PermissionRow("悬浮窗", "显示锁机提醒和紧急退出按钮", permissions.overlay) {
            context.openPermission(LockPermissionHelper::openOverlaySettings)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            PermissionRow("精确闹钟", "可选 · 让定时锁机准时启动", permissions.alarm) {
                context.openPermission(LockPermissionHelper::openExactAlarmSettings)
            }
        }
        PermissionRow("通知", "可选 · 从通知栏快捷结束锁机", permissions.notifications) {
            context.openPermission(LockPermissionHelper::openNotificationSettings)
        }
    }
}

@Composable
private fun LockCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    TomatoSurfaceCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = BananaTheme.colors.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
}

@Composable
private fun PermissionRow(title: String, hint: String, granted: Boolean, onClick: () -> Unit) {
    val c = BananaTheme.colors
    val color = if (granted) c.success else c.accent
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); Hint(hint) }
        Text(if (granted) "已开启" else "去开启", Modifier.background(color.copy(.12f), CircleShape).padding(12.dp, 6.dp),
            color = color, fontSize = 13.sp)
    }
}
