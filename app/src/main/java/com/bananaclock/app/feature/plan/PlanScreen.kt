package com.bananaclock.app.feature.plan

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.data.local.entity.FuturePlanEntity
import com.bananaclock.app.data.local.entity.SleepCheckinEntity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val categories = listOf("考试", "学习", "工作", "生活", "其他")
private val tabs = listOf("全部", "倒数日", "未来信箱")
private val dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private fun dateText(day: Long) = LocalDate.ofEpochDay(day).format(dateFormat)
private fun localTime(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
private fun paper(key: String) = FuturePaperStyles.find { it.key == key } ?: FuturePaperStyles.first()

@Composable
fun PlanScreen(modifier: Modifier = Modifier, viewModel: PlanViewModel = hiltViewModel()) {
    val entries by viewModel.planItems.collectAsStateWithLifecycle()
    val checkins by viewModel.checkins.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("全部") }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = entries.find { it.id == selectedId }
    val visible = remember(entries, tab, filter) {
        entries.filter {
            when (tab) {
                1 -> it.entryType == COUNTDOWN && (filter == "全部" || filter == it.category)
                2 -> it.entryType == LETTER
                else -> it.entryType == COUNTDOWN || it.entryType == LETTER
            }
        }.sortedBy { it.isCompleted || it.openedAtMillis != null }
    }
    val pinned = visible.firstOrNull { it.entryType == COUNTDOWN && it.isCountdownPinned && !it.isCompleted }
    val ready = entries.count { it.entryType == LETTER && it.openedAtMillis == null && it.targetEpochDay <= today }
    Column(modifier.fillMaxSize()) {
        TomatoHeaderBar("未来纸", if (ready > 0) "有 $ready 封信可以拆开了" else dateText(today)) {
            if (tab != 1) HeaderAction(Icons.Rounded.Edit, "写信") { selectedId = null; editor = LETTER }
            if (tab != 2) HeaderAction(Icons.Rounded.Add, "倒数日") { selectedId = null; editor = COUNTDOWN }
        }
        TomatoSegmentBar(tabs, tab, { tab = it }, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        key(tab) {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (tab == 0) item(key = "checkins") {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        CheckInCard(WAKE, settings.wakeGoalMinutes, checkins, today, viewModel)
                        CheckInCard(SLEEP, settings.sleepGoalMinutes, checkins, today, viewModel)
                    }
                }
                if (tab == 1) item(key = "categories") {
                    ChipStrip {
                        (listOf("全部") + categories).forEach { label ->
                            TomatoTagChip(label, filter == label, { filter = label })
                        }
                    }
                }
                if (visible.isEmpty()) item {
                    when (tab) {
                        1 -> TomatoEmptyState(if (filter == "全部") "还没有倒数日" else "还没有「$filter」倒数日",
                            "点右上角的「倒数日」，记下重要的日子", Icons.Rounded.CalendarMonth)
                        2 -> TomatoEmptyState("信箱还是空的", "点右上角的「写信」，寄给未来的自己", illustrationType = "letter")
                        else -> TomatoEmptyState("给未来留一张纸", "记下一个倒数日，或给未来的自己写封信", illustrationType = "letter")
                    }
                }
                items(visible, key = { "entry-${it.id}" }) { item ->
                    val select = { selectedId = item.id }
                    if (item.entryType == LETTER) EnvelopeCard(item, today, select)
                    else CountdownCard(item, today, item == pinned, select) { viewModel.pin(item) }
                }
            }
        }
    }

    val close = { editor = null; selectedId = null }
    if (editor != null && (selectedId == null || selected?.entryType == COUNTDOWN)) {
        key(editor, selectedId) {
            PlanEditor(selected, editor == LETTER, if (tab == 1) filter else "全部", today, saving, close) {
                    title, content, category, date, style ->
                if (editor == LETTER) viewModel.writeLetter(title, content, date, style, close)
                else viewModel.saveCountdown(selected, title, category, date, content, style) {
                    if (tab == 1 && filter != "全部") filter = category
                    close()
                }
            }
        }
    } else if (selected != null) {
        key(selected.id) {
            EntryDetails(selected, today, viewModel, close) { editor = COUNTDOWN }
        }
    }
    error?.let { message ->
        AlertDialog(onDismissRequest = viewModel::clearError, text = { Text(message) }, confirmButton = {
            TextButton(onClick = viewModel::clearError) { Text("知道了") }
        })
    }
}

@Composable
private fun HeaderAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 9.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CountdownCard(item: FuturePlanEntity, today: Long, featured: Boolean, select: () -> Unit, pin: () -> Unit) {
    val c = BananaTheme.colors
    val style = paper(item.paperStyle)
    val days = item.targetEpochDay - today
    val remaining = when {
        item.isCompleted -> "已完成"
        days == 0L -> "就是今天"
        days < 0 -> "已过 ${-days} 天"
        else -> "还剩 $days 天"
    }
    val ink = if (featured) Color(0xFF393332) else c.textPrimary
    val accent = if (featured) lerp(style.seal, Color.Black, .15f) else if (c.isDark) lerp(style.seal, Color.White, .4f) else style.seal
    val background = if (featured) Brush.linearGradient(listOf(style.paper, lerp(style.paper, style.line, .45f)))
        else Brush.horizontalGradient(listOf(c.cardSurface, c.cardSurface))
    Row(Modifier.fillMaxWidth().clip(CardShape).background(background)
        .border(1.dp, if (featured) style.line else c.cardBorder, CardShape).clickable(onClick = select)
        .padding(start = 15.dp, top = 13.dp, bottom = 13.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            if (featured) Text("置顶倒数日", color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(item.title, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(remaining, color = accent, style = if (featured) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
            Text("${item.category}  ·  ${dateText(item.targetEpochDay)}", color = if (featured) ink.copy(.78f) else c.textSecondary, fontSize = 12.sp)
        }
        CompositionLocalProvider(LocalContentColor provides if (item.isCountdownPinned) accent else c.textMuted) {
            TomatoIcon(Icons.Rounded.PushPin, if (item.isCountdownPinned) "取消置顶" else "置顶倒数日", pin)
        }
    }
}

@Composable
private fun EnvelopeCard(item: FuturePlanEntity, today: Long, select: () -> Unit) {
    val style = paper(item.paperStyle)
    val c = BananaTheme.colors
    val days = item.targetEpochDay - today
    val opened = days <= 0 && item.openedAtMillis != null
    TomatoSurfaceCard(onClick = select) {
        Row(Modifier.fillMaxWidth().padding(15.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            SealedEnvelopeIllustration(style, !opened, Modifier.size(78.dp, 60.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${dateText(item.targetEpochDay)} 拆封", color = c.textSecondary, fontSize = 12.sp)
                Text(when {
                    opened -> "已读 · 再读一遍"
                    days > 0 -> "已封存 · $days 天后可拆"
                    else -> "已送达 · 拆信"
                }, color = if (days > 0 || opened) c.textSecondary else c.accent, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            }
            Icon(if (days > 0) Icons.Rounded.Lock else Icons.Rounded.ChevronRight, null, Modifier.size(19.dp), c.textMuted)
        }
    }
}

@Composable
private fun EntryDetails(item: FuturePlanEntity, today: Long, vm: PlanViewModel, dismiss: () -> Unit, edit: () -> Unit) {
    val c = BananaTheme.colors
    val letter = item.entryType == LETTER
    val kind = if (letter) "信件" else "倒数日"
    var deleting by rememberSaveable { mutableStateOf(false) }
    TomatoBottomSheet(if (letter) "未来信箱" else "倒数日", dismiss) {
        if (letter) {
            val style = paper(item.paperStyle)
            val due = item.targetEpochDay <= today && item.targetEpochDay <= LocalDate.now().toEpochDay()
            val opened = item.openedAtMillis
            if (due && opened != null) {
                LetterPaper(item.title, item.letterContent, style, localTime(opened).format(dateFormat))
            } else {
                SealedEnvelopeIllustration(style, true, Modifier.align(Alignment.CenterHorizontally))
                Text(item.title, style = MaterialTheme.typography.titleLarge)
                Text("${style.label}信纸 · ${dateText(item.targetEpochDay)} 拆封", color = c.textSecondary)
                if (due) TomatoPrimaryButton("拆开这封信") { vm.openLetter(item) }
                else Text("这封信还在路上，到拆信日就能读到它了。", color = c.textSecondary)
            }
        } else {
            Text(item.title, style = MaterialTheme.typography.titleLarge)
            Text("${item.category} · ${dateText(item.targetEpochDay)}", color = c.textSecondary)
            if (item.note.isNotBlank()) Text(item.note)
            TomatoPrimaryButton(if (item.isCompleted) "取消完成" else "标记完成") { vm.toggle(item); dismiss() }
            TomatoSecondaryButton("编辑倒数日", onClick = edit)
            TomatoSecondaryButton(if (item.isCountdownPinned) "取消置顶" else "置顶倒数日") { vm.pin(item); dismiss() }
        }
        TomatoDangerButton("删除$kind") { deleting = true }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("删除这${if (letter) "封信" else "个倒数日"}？") },
        text = { Text("删除后无法恢复。") }, confirmButton = {
            TextButton(onClick = { vm.remove(item); dismiss() }) { Text("确认删除", color = c.danger) }
        }, dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } })
}

@Composable
private fun LetterPaper(title: String, content: String, style: FuturePaperStyle, openedDate: String) {
    val ink = Color(0xFF403A37)
    Column(Modifier.fillMaxWidth().clip(CardShape).background(Brush.linearGradient(listOf(style.paper, lerp(style.paper, Color.White, .45f))))
        .border(1.dp, style.line, CardShape).padding(18.dp), Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = ink)
        SelectionContainer {
            Text(content, Modifier.fillMaxWidth().heightIn(min = 150.dp).drawBehind {
                val spacing = 30.sp.toPx()
                var y = spacing - 1.dp.toPx()
                while (y < size.height) {
                    drawLine(style.line.copy(.65f), Offset(0f, y), Offset(size.width, y), .7.dp.toPx())
                    y += spacing
                }
            }, color = ink, fontSize = 16.sp, lineHeight = 30.sp)
        }
        Text("初次拆封于 $openedDate", Modifier.align(Alignment.End), color = lerp(style.seal, Color.Black, .2f), fontSize = 12.sp)
    }
}

@Composable
private fun PlanEditor(
    item: FuturePlanEntity?, letter: Boolean, filter: String, today: Long, saving: Boolean, dismiss: () -> Unit,
    save: (String, String, String, LocalDate, String) -> Unit,
) {
    val c = BananaTheme.colors
    var title by rememberSaveable { mutableStateOf(item?.title.orEmpty()) }
    var content by rememberSaveable { mutableStateOf(item?.note.orEmpty()) }
    val initialCategory = item?.category ?: filter.takeIf { it in categories } ?: "学习"
    val initialDate = rememberSaveable { item?.targetEpochDay ?: today + 30 }
    val initialStyle = paper(item?.paperStyle.orEmpty()).key
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var date by rememberSaveable { mutableLongStateOf(initialDate) }
    var style by rememberSaveable { mutableStateOf(initialStyle) }
    var choosingDate by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val invalidDate = letter && date < today
    val changed = title != item?.title.orEmpty() || content != item?.note.orEmpty() ||
        category != initialCategory || date != initialDate || style != initialStyle
    val close: () -> Unit = {
        if (!saving) {
            if (changed) confirmDiscard = true else dismiss()
        }
    }
    // A swipe dismissal hides the sheet. Recreate it with the retained draft when editing continues.
    if (confirmDiscard) {
        AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("放弃未保存的内容？") },
            confirmButton = { TextButton(onClick = dismiss) { Text("放弃", color = c.danger) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } })
        return
    }
    TomatoBottomSheet(when { letter -> "写给未来的自己"; item == null -> "新建倒数日"; else -> "编辑倒数日" }, close) {
        TomatoInputField(title, { title = it }, if (letter) "信封标题（拆信前可见）" else "倒数日名称")
        if (!letter) ChipStrip {
            categories.forEach { label -> TomatoTagChip(label, label == category, { category = label }) }
        }
        TomatoSurfaceCard {
            TomatoSettingRow(Icons.Rounded.CalendarMonth, if (letter) "拆信日期" else "目标日期", dateText(date)) { choosingDate = true }
        }
        if (invalidDate) Text("拆信日期不能早于今天", color = c.danger)
        ChipStrip {
            listOf(7L, 30L, 100L, 180L).forEach { days ->
                TomatoTagChip("+$days 天", date == today + days, { date = today + days })
            }
        }
        Text(if (letter) "选择信纸" else "纸张颜色", style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(7.dp)) {
            FuturePaperStyles.forEach { option ->
                val chosen = option.key == style
                val shape = RoundedCornerShape(12.dp)
                Column(Modifier.weight(1f).clip(shape).background(option.paper)
                    .border(if (chosen) 2.dp else 1.dp, if (chosen) option.seal else option.line, shape)
                    .selectable(chosen, role = Role.RadioButton) { style = option.key }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (letter) SealedEnvelopeIllustration(option, true, Modifier.size(38.dp, 29.dp))
                    Text(option.label, fontSize = 13.sp, color = lerp(option.seal, Color.Black, .25f),
                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                    if (!letter) Box(Modifier.padding(top = 4.dp).size(24.dp, 3.dp).background(if (chosen) option.seal else option.line, CircleShape))
                }
            }
        }
        TomatoInputField(content, { content = it }, if (letter) "亲爱的未来的我……" else "备注（选填）", singleLine = false)
        if (letter) Text("封存后不能修改，拆信日前不显示正文。", color = c.textSecondary, fontSize = 13.sp)
        TomatoPrimaryButton(if (saving) "正在保存…" else if (letter) "封存信件" else "保存倒数日",
            enabled = !saving && title.isNotBlank() && !invalidDate && (!letter || content.isNotBlank())) {
            save(title, content, category, LocalDate.ofEpochDay(date), style)
        }
    }
    if (choosingDate) TomatoDatePickerDialog(LocalDate.ofEpochDay(date), { choosingDate = false }) { date = it.toEpochDay() }
}

@Composable
private fun RowScope.CheckInCard(type: String, goal: Int, checkins: List<SleepCheckinEntity>, today: Long, vm: PlanViewModel) {
    val morning = type == WAKE
    val label = if (morning) "早起" else "晚安"
    val days = remember(type, checkins, today) { checkins.filter { it.type == type && it.epochDay in today - 6..today }.associateBy { it.epochDay } }
    val done = days[today]
    val ink = if (morning) Color(0xFF673610) else Color.White
    val shades = if (morning) listOf(Color(0xFFFFDF9F), Color(0xFFFFBB83)) else listOf(Color(0xFF303461), Color(0xFF6566A1))
    val goalText = LocalTime.of(goal / 60, goal % 60).format(clockFormat)
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.weight(1f).clip(CardShape).background(Brush.linearGradient(shades)).padding(horizontal = 12.dp, vertical = 13.dp),
        Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (morning) Icons.Rounded.WbSunny else Icons.Rounded.Bedtime, null, Modifier.size(19.dp), ink)
            Text("${label}打卡", color = ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = "修改${label}目标") { editing = true },
            Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Text("目标", color = ink, fontSize = 12.sp)
            Text(goalText, color = ink, style = MaterialTheme.typography.titleLarge)
            Icon(Icons.Rounded.Edit, "修改${label}目标", Modifier.size(15.dp), ink)
        }
        Text("近 7 天 · ${days.size} 天", color = ink, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 7.dp), Arrangement.SpaceBetween) {
            for (day in today - 6..today) {
                val checked = day in days
                Box(Modifier.size(10.dp).semantics { contentDescription = "${dateText(day)}${if (checked) "已打卡" else "未打卡"}" }
                    .background(if (checked) ink else Color.Transparent, CircleShape)
                    .border(1.dp, ink.copy(if (day == today) 1f else .5f), CircleShape))
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(CircleShape).background(Color.White.copy(if (morning) .48f else .16f))
            .clickable(enabled = done == null, role = Role.Button, onClickLabel = "${label}打卡") { vm.checkIn(type) }, Alignment.Center) {
            Text(if (done == null) "立即打卡" else "${localTime(done.actualTimeMillis).format(clockFormat)} 已打卡",
                color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    if (editing) TomatoTimePickerDialog(goal / 60, goal % 60, { editing = false }) { hour, minute ->
        vm.setGoal(type, hour * 60 + minute)
    }
}
