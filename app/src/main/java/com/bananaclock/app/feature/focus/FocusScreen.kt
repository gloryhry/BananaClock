package com.bananaclock.app.feature.focus

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.model.FocusCompletionSummary
import com.bananaclock.app.core.model.FocusTarget
import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.core.model.TimerState
import com.bananaclock.app.core.model.TimingMode
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.progress
import com.bananaclock.app.core.util.taskDurationText
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.feature.lock.LockPermissionHelper
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private enum class Panel { SOUND, SCENE, NOTE, LOCK, FINISH }
private const val MAX_NOTE_LENGTH = 8_000
private val clockStyles = listOf("RING", "DIGITS", "DIAL")
private val sounds = listOf(
    "white" to "白噪音", "pink" to "粉噪音", "brown" to "棕噪音", "rain" to "雨声",
    "ocean" to "海浪", "fire" to "篝火", "wind" to "微风", "clock" to "滴答",
)

internal fun TimerState.clockText(): String {
    val s = (if (mode == TimingMode.COUNTDOWN) remainingSeconds else elapsedSeconds).coerceAtLeast(0L)
    return if (s >= 3600) String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
}

private fun durationText(seconds: Long) = buildString {
    if (seconds >= 3600) append("${seconds / 3600} 小时 ")
    if (seconds >= 60) append("${seconds / 60 % 60} 分 ")
    append("${seconds % 60} 秒")
}

@Composable
fun FocusScreen(
    initialTarget: FocusTarget? = null,
    quickFreeMinutes: Int? = null,
    onMinimize: () -> Unit,
    onOpenFlipClock: () -> Unit,
    onFinished: () -> Unit,
    initialChain: List<FocusTarget> = emptyList(),
    viewModel: FocusTimerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val finished by rememberUpdatedState(onFinished)
    var requestConsumed by rememberSaveable { mutableStateOf(state.active) }
    var sawSession by rememberSaveable { mutableStateOf(state.active) }
    val context = LocalContext.current

    // Navigation retains the original request while minimizing and while the clock rotates.
    // Only consume it on entry, never in response to an idle tick or a dismissal.
    LaunchedEffect(viewModel) {
        if (!requestConsumed && !sawSession && !viewModel.state.value.active) {
            requestConsumed = true
            when {
                initialChain.isNotEmpty() -> viewModel.startChain(initialChain)
                initialTarget != null -> viewModel.start(initialTarget)
                quickFreeMinutes != null -> viewModel.startFreeFocus(minutes = quickFreeMinutes)
                else -> { finished(); return@LaunchedEffect }
            }
        }
        if (!sawSession) {
            // An item may have been completed or deleted before the service resolves its ID.
            if (withTimeoutOrNull(8_000L) { viewModel.state.first { it.active } } == null) {
                Toast.makeText(context, "未能开始专注，请检查待办状态", Toast.LENGTH_SHORT).show()
                finished()
                return@LaunchedEffect
            }
            sawSession = true
        }
        viewModel.state.first { !it.active }
        finished()
    }
    BackHandler(onBack = onMinimize)
    key(state.startedAtMillis, state.chainIndex) {
        val summary = state.completedSummary
        when {
            state.phase == TimerPhase.BREAK && (state.running || state.paused) ->
                BreakScreen(state, viewModel, onMinimize, onOpenFlipClock)
            summary != null -> FocusCompletionScreen(state, summary, viewModel, onMinimize)
            state.active -> RunningFocus(state, viewModel, onMinimize, onOpenFlipClock)
            !sawSession -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(FocusBackdropPresets.first().colors)),
                contentAlignment = Alignment.Center) { Text("正在准备专注…", color = Color.White) }
            else -> Unit
        }
    }
}

@Composable
private fun RunningFocus(
    state: TimerState,
    viewModel: FocusTimerViewModel,
    onMinimize: () -> Unit,
    onOpenFlipClock: () -> Unit,
) {
    val images by viewModel.customImages.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val volumes by viewModel.activeNoiseVolumes.collectAsStateWithLifecycle()
    val audioId by viewModel.activeCustomAudioId.collectAsStateWithLifecycle()
    val quote by viewModel.currentQuote.collectAsStateWithLifecycle()
    val motto by viewModel.studyMotto.collectAsStateWithLifecycle()
    val locked by viewModel.lockActive.collectAsStateWithLifecycle()
    var scene by rememberSaveable { mutableStateOf(viewModel.backdrop) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    val dismiss = { panel = null }
    val backdrop = FocusBackdropPresets.find { it.key == scene } ?: FocusBackdropPresets.first()
    val image = images.find { it.id == scene }
    val style = settings.focusClockStyle
    val context = LocalContext.current
    val timed = state.mode == TimingMode.COUNTDOWN || state.mode == TimingMode.COUNTUP
    val keepOn = settings.focusKeepScreenOn
    val toggleKeepOn = {
        viewModel.setKeepScreenOn(!keepOn)
        Toast.makeText(context, if (keepOn) "已关闭屏幕常亮" else "已开启屏幕常亮", Toast.LENGTH_SHORT).show()
    }
    val soundOn = volumes.any { it.value > 0f } || audioId != null
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(backdrop.colors))) {
            if (image != null) {
                AsyncImage(File(image.localFilePath), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
            Box(Modifier.matchParentSize().background(Color.Black.copy(if (image != null) .49f else .09f)))
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
                val compact = maxWidth < 336.dp || LocalDensity.current.fontScale > 1.25f
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        TomatoIcon(Icons.Rounded.KeyboardArrowDown, "收起专注", onMinimize)
                        Row(Modifier.weight(1f, fill = false).clip(CircleShape).clickable(role = Role.Button) { panel = Panel.LOCK }
                            .padding(vertical = 7.dp).background(Color.White.copy(.14f), CircleShape).padding(14.dp, 7.dp),
                            Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Icon(if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, null, Modifier.size(15.dp))
                            Text(when {
                                !locked -> "学霸模式 · 未开启"
                                state.strictMode -> "严格锁机中"
                                else -> "学霸模式 · 已开启"
                            }, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                        if (timed && compact) {
                            IconToggleButton(keepOn, { toggleKeepOn() }) {
                                Icon(if (keepOn) Icons.Rounded.WbSunny else Icons.Rounded.BrightnessLow,
                                    "屏幕常亮", tint = Color.White.copy(if (keepOn) 1f else .65f))
                            }
                        }
                        TomatoIcon(Icons.Rounded.Palette, "时钟样式与专注背景") { panel = Panel.SCENE }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val diameter = minOf(maxWidth, (maxHeight * .58f).coerceIn(202.dp, 314.dp))
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                            .padding(vertical = 10.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                            Alignment.CenterHorizontally) {
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                PulseDot(Color.White, state.running)
                                Text(if (state.paused) "已暂停" else "专注中", fontSize = 13.sp)
                                ChainPosition(state)
                            }
                            Text(state.taskTitle, Modifier.padding(horizontal = 12.dp), fontSize = 23.sp, lineHeight = 31.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            state.taskId?.let { parentId ->
                                key(state.focusRecordId) { LiveTaskProgress(parentId, state, viewModel) }
                            }
                            TimerFace(state, style, Modifier.size(diameter).clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = "更换时钟样式") { panel = Panel.SCENE })
                            if (motto.isNotBlank() && motto.trimEnd('。') != quote.trimEnd('。')) {
                                Text(motto, Modifier.padding(horizontal = 18.dp), fontSize = 14.sp, textAlign = TextAlign.Center,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White.copy(.85f))
                            }
                            Row(Modifier.widthIn(max = 440.dp).clip(CardShape).clickable(role = Role.Button,
                                onClickLabel = "换一句", onClick = { viewModel.nextQuote() }).padding(14.dp, 12.dp),
                                Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                                Text(quote.ifBlank { motto.ifBlank { TomatoQuotes.first() } }, Modifier.weight(1f, fill = false),
                                    color = Color.White.copy(.93f), fontSize = 14.sp, textAlign = TextAlign.Center,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Rounded.Refresh, "换一句", Modifier.size(16.dp), Color.White.copy(.76f))
                            }
                        }
                    }
                    Row(Modifier.widthIn(max = 470.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp))
                        .background(Color.White.copy(.12f)).border(1.dp, Color.White.copy(.15f), RoundedCornerShape(30.dp))
                        .padding(4.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (timed && !compact) {
                            Control(Icons.Rounded.WbSunny, "常亮", keepOn, isSwitch = true, onClick = toggleKeepOn)
                        }
                        Control(Icons.Rounded.GraphicEq, "白噪音", soundOn) { panel = Panel.SOUND }
                        Control(Icons.Rounded.EditNote, "笔记", state.liveNote.isNotBlank()) { panel = Panel.NOTE }
                        Control(if (state.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            if (state.paused) "继续" else "暂停", selected = true, primary = true) { viewModel.pauseOrResume() }
                        Control(Icons.Rounded.AccessTime, "翻页钟", onClick = onOpenFlipClock)
                        Control(Icons.Rounded.Stop, "结束") { panel = Panel.FINISH }
                    }
                }
            }
        }
    }
    when (panel) {
        Panel.SOUND -> FocusSoundSheet(viewModel, dismiss)
        Panel.SCENE -> Backdrops(images, scene, style, dismiss, { viewModel.setClockStyle(it) }) {
            scene = it
            viewModel.backdrop = it
            dismiss()
        }
        Panel.NOTE -> TomatoBottomSheet("专注笔记", dismiss) {
            NoteField(state.liveNote) { viewModel.updateNote(it) }
            Text("专注过程中可随时补充，结束后随本次记录保存。", color = BananaTheme.colors.textSecondary, fontSize = 13.sp)
            TomatoPrimaryButton("写好了", onClick = dismiss)
        }
        Panel.LOCK -> LockSheet(locked, state.strictMode, dismiss) { viewModel.toggleLock() }
        Panel.FINISH -> FocusFinishSheet(state, viewModel, dismiss)
        null -> Unit
    }
}

@Composable
private fun LiveTaskProgress(parentId: String, state: TimerState, viewModel: FocusTimerViewModel) {
    val history = remember(viewModel, parentId, state.focusRecordId) {
        viewModel.focusHistory(parentId, state.focusRecordId)
    }.collectAsStateWithLifecycle(initialValue = null).value ?: return
    val (task, durations) = history
    val child = state.subTodoId?.let { id ->
        viewModel.observeSubTodo(parentId, id).collectAsStateWithLifecycle(initialValue = null).value
    }
    val progress = durations.progress(task, state.elapsedSeconds)
    val parentLabel = if (state.subTodoId == null) "累计专注" else "母任务进度"
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        child?.let {
            Text("子任务累计 ${durations.progress(parentId, it, state.elapsedSeconds).label()}", fontSize = 14.sp, textAlign = TextAlign.Center)
        }
        Text("$parentLabel ${progress.label()}", fontSize = 14.sp, textAlign = TextAlign.Center,
            color = Color.White.copy(.94f))
    }
}

@Composable
private fun ChainPosition(state: TimerState) {
    if (state.chainQueue.isNotEmpty()) {
        Text("连续专注  ${state.chainIndex + 1} / ${state.chainQueue.size}",
            Modifier.background(LocalContentColor.current.copy(.12f), CircleShape).padding(10.dp, 3.dp),
            fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun TimerFace(state: TimerState, style: String, modifier: Modifier = Modifier) {
    val time = state.clockText()
    val digits = style == "DIGITS" || style == "DIGITAL"
    val dial = style == "DIAL"
    val target = when (state.mode) {
        TimingMode.COUNTDOWN -> state.remainingSeconds.toFloat() / state.plannedDurationSeconds.coerceAtLeast(1L)
        TimingMode.COUNTUP, TimingMode.NO_TIMER -> (state.elapsedSeconds % 60) / 60f
    }.coerceIn(0f, 1f)
    val progress by animateFloatAsState(target, if (target == 0f) snap() else tween(430), label = "timer progress")
    val glow = if (state.running && !digits) rememberInfiniteTransition(label = "breathing ring").animateFloat(
        .04f, .15f, infiniteRepeatable(tween(2300), RepeatMode.Reverse), label = "glow") else null
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val fontSize = with(LocalDensity.current) {
            (maxWidth * (if (digits) .91f else .69f) / (time.length * .61f)).toSp()
        }
        if (!digits) Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension * .44f
            val line = if (dial) 2.dp.toPx() else 4.dp.toPx()
            val arc = 360f * progress
            drawCircle(Color.White.copy(glow?.value ?: .04f), radius, style = Stroke(18.dp.toPx()))
            drawCircle(Color.White.copy(.2f), radius, style = Stroke(line))
            drawArc(Color.White, -90f, arc, false, center - Offset(radius, radius), Size(radius * 2, radius * 2),
                style = Stroke(line, cap = StrokeCap.Round))
            if (dial) {
                repeat(60) { index ->
                    val major = index % 5 == 0
                    val length = if (major) 12.dp.toPx() else 6.dp.toPx()
                    rotate(index * 6f) {
                        val start = center - Offset(0f, radius - 6.dp.toPx())
                        drawLine(Color.White.copy(if (major) .95f else .48f), start, start + Offset(0f, length),
                            if (major) 2.dp.toPx() else 1.dp.toPx(), StrokeCap.Round)
                    }
                }
                rotate(arc) {
                    drawLine(Color.White, center - Offset(0f, radius + 6.dp.toPx()), center - Offset(0f, radius * .76f),
                        3.dp.toPx(), StrokeCap.Round)
                }
            }
            rotate(arc) { drawCircle(Color.White, 5.dp.toPx(), center - Offset(0f, radius)) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(time, fontSize = fontSize, lineHeight = fontSize * 1.12f, fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Light, maxLines = 1, softWrap = false)
            Text(when {
                state.phase == TimerPhase.BREAK -> if (state.paused) "休息已暂停" else "休息倒计时"
                state.mode == TimingMode.COUNTDOWN -> "剩余时间"
                state.mode == TimingMode.COUNTUP -> "已专注"
                else -> "不限时专注"
            }, color = Color.White.copy(.86f), letterSpacing = 2.sp, fontSize = 13.sp)
            if (digits) Box(Modifier.fillMaxWidth(.62f).padding(top = 12.dp)) { TomatoProgress(progress, Color.White) }
        }
    }
}

@Composable
private fun RowScope.Control(
    icon: ImageVector, label: String, selected: Boolean = false, primary: Boolean = false,
    isSwitch: Boolean = false, onClick: () -> Unit,
) {
    val action = if (isSwitch) Modifier.toggleable(selected, role = Role.Switch) { onClick() }
        else Modifier.clickable(role = Role.Button, onClick = onClick)
    Column(Modifier.weight(1f).clip(CardShape).then(action).padding(vertical = 3.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(if (primary) 54.dp else 42.dp).background(if (selected) Color.White else Color.White.copy(.14f), CircleShape),
            Alignment.Center) {
            Icon(icon, null, Modifier.size(if (primary) 30.dp else 23.dp), tint = if (selected) Color(0xFF323344) else Color.White)
        }
        Text(label, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1)
    }
}

@Composable
private fun LockSheet(locked: Boolean, strict: Boolean, dismiss: () -> Unit, toggle: () -> Unit) {
    val context = LocalContext.current
    var usage by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        usage = LockPermissionHelper.hasUsageAccess(context)
        overlay = LockPermissionHelper.hasOverlay(context)
        onPauseOrDispose { }
    }
    TomatoBottomSheet("学霸模式", dismiss) {
        Text(when {
            locked && strict -> "严格锁机中"
            locked -> "锁机提醒已开启"
            else -> "专注时，打开白名单以外的应用会收到返回提醒。"
        }, style = MaterialTheme.typography.titleMedium)
        Text(if (locked) "这里仅关闭本次专注的提醒。自由锁机和定时锁机仍按原设置运行。"
            else "使用情况访问用于识别当前应用，悬浮窗用于显示提醒。可在「学霸模式」中管理白名单。",
            fontSize = 13.sp, color = BananaTheme.colors.textSecondary)
        val ready = locked || (usage && overlay)
        TomatoPrimaryButton(when {
            locked -> "关闭本次专注的锁机提醒"
            !usage -> "允许使用情况访问"
            !overlay -> "允许显示悬浮窗"
            else -> "开启锁机提醒"
        }) {
            runCatching { toggle() }
                .onSuccess { if (ready) dismiss() }
                .onFailure { Toast.makeText(context, "请检查系统权限后重试", Toast.LENGTH_SHORT).show() }
        }
    }
}

@Composable
internal fun FocusSoundSheet(viewModel: FocusTimerViewModel, dismiss: () -> Unit) {
    val levels by viewModel.activeNoiseVolumes.collectAsStateWithLifecycle()
    val audios by viewModel.customAudios.collectAsStateWithLifecycle()
    val audioId by viewModel.activeCustomAudioId.collectAsStateWithLifecycle()
    val volume by viewModel.customVolume.collectAsStateWithLifecycle()
    val c = BananaTheme.colors
    val playing = levels.any { it.value > 0f } || audioId != null
    TomatoBottomSheet("白噪音与本地音乐", dismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("多种声音可以叠加，滑到最左侧关闭。", Modifier.weight(1f), fontSize = 13.sp, color = c.textSecondary)
            TomatoTagChip(if (playing) "全部静音" else "开启声音", playing, { viewModel.toggleSound() })
        }
        TomatoSurfaceCard {
            sounds.forEach { (key, label) ->
                val level = (levels[key] ?: 0f).coerceIn(0f, 1f)
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.width(62.dp).clip(CardShape).clickable(role = Role.Button,
                        onClickLabel = if (level > 0) "关闭$label" else "开启$label") {
                        viewModel.setTrackVolume(key, if (level > 0f) 0f else .35f)
                    }.padding(vertical = 12.dp), color = if (level > 0f) c.accent else c.textSecondary, fontSize = 14.sp)
                    Box(Modifier.weight(1f).semantics { contentDescription = "$label 音量" }) {
                        TomatoSlider(level, { viewModel.setTrackVolume(key, it) })
                    }
                    Text("${(level * 100).roundToInt()}%", Modifier.width(49.dp), textAlign = TextAlign.End,
                        fontSize = 12.sp, color = c.textSecondary)
                }
            }
        }
        Text("本地音乐", style = MaterialTheme.typography.titleMedium)
        if (audios.isEmpty()) {
            Text("在「我的 → 本地媒体库」导入音频后，即可在这里循环播放。", color = c.textSecondary, fontSize = 13.sp)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(audios, key = { it.id }) { audio ->
                    val active = audioId == audio.id
                    Row(Modifier.widthIn(max = 235.dp).clip(CardShape).background(if (active) c.accentSoft else c.subtleFill)
                        .clickable(role = Role.Button) { viewModel.playCustomAudio(if (active) null else audio.id) }
                        .padding(12.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                        Icon(if (active) Icons.Rounded.StopCircle else Icons.Rounded.PlayCircle,
                            if (active) "停止播放" else "播放", tint = if (active) c.accent else c.textSecondary)
                        Text(audio.displayName, fontSize = 14.sp, color = if (active) c.accent else c.textPrimary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Text("音乐音量 · ${(volume * 100).roundToInt()}%", fontSize = 13.sp, color = c.textSecondary)
            TomatoSlider(volume.coerceIn(0f, 1f), { viewModel.setCustomVolume(it) })
        }
    }
}

@Composable
private fun Backdrops(
    images: List<CustomMediaAssetEntity>, selected: String, style: String, dismiss: () -> Unit,
    setStyle: (String) -> Unit, choose: (String) -> Unit,
) {
    TomatoBottomSheet("时钟与背景", dismiss) {
        TomatoSegmentBar(listOf("圆环", "数字", "表盘"), if (style == "DIGITAL") 1 else clockStyles.indexOf(style).coerceAtLeast(0),
            { setStyle(clockStyles[it]) })
        Text("专注背景", style = MaterialTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(FocusBackdropPresets, key = { it.key }) { preset ->
                SceneTile(preset.key == selected, preset.label, { choose(preset.key) }) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(preset.colors)))
                }
            }
            items(images, key = { it.id }) { image ->
                SceneTile(image.id == selected, image.displayName, { choose(image.id) }) {
                    AsyncImage(File(image.localFilePath), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        if (images.isEmpty()) Text("可在「我的 → 本地媒体库」导入背景图片", color = BananaTheme.colors.textSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun SceneTile(selected: Boolean, label: String, choose: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.size(100.dp, 144.dp).clip(CardShape).clickable(role = Role.Button, onClick = choose)) {
        content()
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.56f)))))
        if (selected) Icon(Icons.Rounded.CheckCircle, "已选择", Modifier.align(Alignment.TopEnd).padding(8.dp), Color.White)
        Text(label, Modifier.align(Alignment.BottomCenter).padding(8.dp), color = Color.White, fontSize = 12.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// Echo keystrokes until the service acknowledges them. An untouched field also follows
// changes made in the landscape summary while the portrait screen remains composed.
@Composable
private fun NoteField(saved: String, onChange: (String) -> Unit) {
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(saved) { if (pending == saved) pending = null }
    TomatoInputField(pending ?: saved, {
        val text = it.take(MAX_NOTE_LENGTH)
        pending = text
        onChange(text)
    }, "记下这次专注的心得或灵感…", singleLine = false)
}

@Composable
internal fun FocusFinishSheet(state: TimerState, viewModel: FocusTimerViewModel, dismiss: () -> Unit) {
    val early = state.mode == TimingMode.COUNTDOWN && state.remainingSeconds > 0
    var reason by rememberSaveable { mutableStateOf("临时有事") }
    var other by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    TomatoBottomSheet(if (early) "提前结束" else "完成专注", dismiss) {
        Text("已专注 ${durationText(state.elapsedSeconds)}")
        if (early) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("临时有事", "分心走神", "提前完成", "休息一下", "其他").forEach { item ->
                    TomatoTagChip(item, reason == item, { reason = item })
                }
            }
            if (reason == "其他") TomatoInputField(other, { other = it.take(200) }, "写下打断原因")
        }
        TomatoInputField(note ?: state.liveNote, {
            val text = it.take(MAX_NOTE_LENGTH)
            note = text
            viewModel.updateNote(text)
        }, "记录这次专注的心得（选填）", singleLine = false)
        val save = state.elapsedSeconds >= 5
        if (!save) Text("不足 5 秒的专注不会写入记录", color = BananaTheme.colors.textSecondary)
        TomatoPrimaryButton(if (save) "结束并保存" else "结束专注") {
            val interruption = when {
                !early || reason == "提前完成" -> null
                reason == "其他" -> other.trim().ifBlank { reason }
                else -> reason
            }
            dismiss()
            viewModel.finish(interruption, note?.trim())
        }
        TomatoSecondaryButton("返回专注", onClick = dismiss)
    }
}

@Composable
private fun BreakScreen(state: TimerState, viewModel: FocusTimerViewModel, onMinimize: () -> Unit, onOpenFlipClock: () -> Unit) {
    val next = state.chainQueue.getOrNull(state.chainIndex + 1)
    val mint = Color(0xFF106653)
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF369E87), Color(0xFF248977), mint)))) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(Color.White.copy(.07f), size.width * .56f, Offset(0f, size.height * .1f))
                drawCircle(Color.White.copy(.06f), size.width * .72f, Offset(size.width, size.height))
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    TomatoIcon(Icons.Rounded.KeyboardArrowDown, "收起休息", onMinimize)
                    ChainPosition(state)
                    TomatoIcon(Icons.Rounded.AccessTime, "翻页时钟", onOpenFlipClock)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val diameter = minOf(maxWidth, (maxHeight * .57f).coerceIn(192.dp, 292.dp))
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                        .padding(vertical = 10.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Spa, null, Modifier.size(36.dp))
                        Text("休息一下", style = MaterialTheme.typography.headlineMedium)
                        Text("放松肩颈，抬头看看远处。", color = Color.White.copy(.9f))
                        TimerFace(state, "RING", Modifier.size(diameter))
                        Text(if (next == null) "刚刚完成 · ${state.taskTitle}" else "下一项 · ${next.displayTitle}",
                            Modifier.padding(horizontal = 12.dp), fontSize = 15.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
                Row(Modifier.widthIn(max = 450.dp).fillMaxWidth().padding(vertical = 12.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    OutlinedButton(onClick = { viewModel.extendBreak() }, modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        border = BorderStroke(1.dp, Color.White.copy(.62f)), contentPadding = PaddingValues(6.dp)) {
                        Text("+5 分钟", color = Color.White)
                    }
                    TomatoIcon(if (state.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        if (state.paused) "继续休息" else "暂停休息") { viewModel.pauseOrResume() }
                    Button(onClick = { viewModel.skipBreak() }, modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = mint),
                        contentPadding = PaddingValues(6.dp)) { Text("跳过休息") }
                }
            }
        }
    }
}

@Composable
internal fun FocusCompletionScreen(
    state: TimerState, summary: FocusCompletionSummary, viewModel: FocusTimerViewModel, onMinimize: () -> Unit,
) {
    val c = BananaTheme.colors
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(lerp(c.pageBackground, c.accent, .14f), c.pageBackground)))) {
        Celebration(Modifier.matchParentSize())
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp),
            contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth >= 600.dp
            val hero: @Composable () -> Unit = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    AchievementEmblem("focus", true)
                    Text("专注完成", style = MaterialTheme.typography.headlineMedium, color = c.textPrimary)
                    Text(summary.taskTitle, maxLines = 2, overflow = TextOverflow.Ellipsis, color = c.textSecondary,
                        textAlign = TextAlign.Center, fontSize = 16.sp)
                    Text(durationText(summary.elapsedSeconds), style = MaterialTheme.typography.headlineSmall, color = c.accent)
                    ChainPosition(state)
                }
            }
            val actions: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    TomatoSurfaceCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("专注心得", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                            NoteField(state.liveNote) { viewModel.updateNote(it) }
                        }
                    }
                    if (summary.subTodoId != null) {
                        val current by viewModel.summarySubTodo.collectAsStateWithLifecycle()
                        current?.takeIf { it.id == summary.subTodoId && it.todoId == summary.todoId }?.let { child ->
                            TomatoSurfaceCard(onClick = viewModel::toggleSummarySubTodo) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                                        Text(if (child.isCompleted) "子任务已完成" else "标记子任务完成", fontWeight = FontWeight.Medium)
                                        Text(child.title, color = c.textSecondary, fontSize = 14.sp)
                                    }
                                    Checkbox(checked = child.isCompleted, onCheckedChange = { viewModel.toggleSummarySubTodo() })
                                }
                            }
                        }
                    }
                    if (summary.hasNextInChain) {
                        summary.nextTaskTitle?.let {
                            Text("下一项 · $it", color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TomatoPrimaryButton("开始下一项") { viewModel.nextInChain() }
                        TomatoSecondaryButton("先休息 ${summary.breakMinutes} 分钟") { viewModel.startBreak() }
                    } else {
                        TomatoPrimaryButton("休息 ${summary.breakMinutes} 分钟") { viewModel.startBreak() }
                    }
                    TomatoSecondaryButton(if (summary.hasNextInChain) "结束连续专注" else "完成并返回") { viewModel.dismissSummary() }
                }
            }
            Column(Modifier.widthIn(max = if (wide) 900.dp else 460.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight).padding(vertical = 18.dp), Arrangement.spacedBy(23.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally) {
                if (wide) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
                        Box(Modifier.weight(.9f), contentAlignment = Alignment.Center) { hero() }
                        Box(Modifier.weight(1.1f)) { actions() }
                    }
                } else {
                    hero()
                    actions()
                }
            }
            Box(Modifier.align(Alignment.TopStart)) { TomatoIcon(Icons.Rounded.KeyboardArrowDown, "收起总结", onMinimize) }
        }
    }
}

private data class Confetti(val x: Float, val delay: Float, val sway: Float, val turns: Float, val tint: Color)

@Composable
private fun Celebration(modifier: Modifier) {
    val progress = remember { Animatable(0f) }
    val pieces = remember {
        val random = Random(1729)
        val colors = listOf(Color(0xFFFFC557), Color(0xFFFA786C), Color(0xFF41B99E), Color(0xFF8F89ED))
        List(64) { Confetti(random.nextFloat(), random.nextFloat() * .3f, random.nextFloat() * .12f,
            1f + random.nextFloat() * 3f, colors[it % colors.size]) }
    }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(3200, easing = LinearEasing)) }
    Canvas(modifier) {
        val phase = progress.value
        if (phase >= 1f) return@Canvas
        pieces.forEach { piece ->
            val t = (phase - piece.delay) / (1f - piece.delay)
            if (t <= 0f) return@forEach
            val x = piece.x + piece.sway * sin(2 * PI * t * piece.turns).toFloat()
            val point = Offset(x * size.width, (t * t * 1.1f - .02f) * size.height)
            rotate(360f * piece.turns * t, point) {
                drawRect(piece.tint.copy(alpha = .9f * (1f - t)), point, Size(5.dp.toPx(), 11.dp.toPx()))
            }
        }
    }
}
