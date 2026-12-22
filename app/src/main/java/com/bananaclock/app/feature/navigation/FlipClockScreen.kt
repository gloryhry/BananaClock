package com.bananaclock.app.feature.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.bananaclock.app.core.designsystem.TomatoIcon
import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.core.model.TimerState
import com.bananaclock.app.core.model.TimingMode
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.feature.focus.FocusCompletionScreen
import com.bananaclock.app.feature.focus.FocusFinishSheet
import com.bananaclock.app.feature.focus.FocusSoundSheet
import com.bananaclock.app.feature.focus.FocusTimerViewModel
import com.bananaclock.app.feature.focus.clockText
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class ClockPanel { MIX, FINISH }
private val dateFormat = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日  EEEE", Locale.CHINA)
private val minuteFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val secondFormat = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

@Composable
fun FlipClockScreen(onBack: () -> Unit) {
    val viewModel = hiltViewModel<FocusTimerViewModel>()
    val timer by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var followingSession by rememberSaveable { mutableStateOf(timer.active) }
    BackHandler(onBack = onBack)
    LandscapeClockWindow()
    // The clock is also accessible independently, with no focus screen underneath it.
    LaunchedEffect(timer.active) {
        if (timer.active) followingSession = true else if (followingSession) onBack()
    }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        key(timer.startedAtMillis, timer.phase) {
            val summary = timer.completedSummary
            if (summary != null && !(timer.phase == TimerPhase.BREAK && (timer.running || timer.paused))) {
                FocusCompletionScreen(timer, summary, viewModel, onBack)
            } else if (timer.active || !followingSession) {
                ClockFace(timer, settings, viewModel, onBack)
            }
        }
    }
}

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

@Composable
private fun LandscapeClockWindow() {
    val activity = LocalContext.current.hostActivity()
    val view = LocalView.current
    // Preserve the pre-clock value across activity recreation, not the requested landscape value.
    val originalOrientation = rememberSaveable { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    DisposableEffect(activity, view) {
        val keepOn = view.keepScreenOn
        view.keepScreenOn = true
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        onDispose {
            view.keepScreenOn = keepOn
            if (activity != null && !activity.isChangingConfigurations) activity.requestedOrientation = originalOrientation
        }
    }
}

@Composable
private fun ClockFace(timer: TimerState, settings: UserSettings, viewModel: FocusTimerViewModel, onBack: () -> Unit) {
    val active = timer.running || timer.paused
    val resting = timer.phase == TimerPhase.BREAK
    val dark = settings.flipClockDarkTheme
    val seconds = settings.flipClockShowSeconds
    val showTimer = active && settings.flipClockPrimaryMode == "POMODORO"
    val palette = remember(dark, resting) { ClockPalette(dark, resting) }
    var controls by rememberSaveable { mutableStateOf(true) }
    var panel by rememberSaveable { mutableStateOf<ClockPanel?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(LocalDateTime.now(), lifecycle, seconds) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val time = LocalDateTime.now()
                value = time
                val untilNext = if (seconds) 1 else 60 - time.second
                delay(untilNext * 1000L - time.nano / 1_000_000L)
            }
        }
    }
    val shift by animateFloatAsState((now.minute % 5 - 2).toFloat(), tween(1100), label = "clock drift")
    val date = now.format(dateFormat)
    val wallTime = now.format(if (seconds) secondFormat else minuteFormat)
    // A pomodoro always needs its last two digits. The seconds switch applies to civil time,
    // whether it is on the flip tiles or on the secondary line below them.
    val primary = if (showTimer) timer.clockText() else wallTime
    val timerLabel = when {
        resting -> "休息倒计时"
        timer.mode == TimingMode.COUNTDOWN -> "剩余时间"
        else -> "已专注"
    }
    val secondary = when {
        showTimer -> "$date    $wallTime"
        active -> "$timerLabel  ${timer.clockText()}    $date"
        else -> date
    }
    val title = buildString {
        when {
            !active -> append("翻页时钟")
            resting -> append(if (timer.paused) "休息已暂停" else "休息中")
            timer.paused -> append("已暂停")
            else -> append("专注中")
        }
        if (timer.chainQueue.isNotEmpty()) append("  ${timer.chainIndex + 1}/${timer.chainQueue.size}")
        if (resting) timer.chainQueue.getOrNull(timer.chainIndex + 1)?.let { append("  ·  下一项 ${it.displayTitle}") }
        else if (active) append("  ·  ${timer.taskTitle}")
    }
    CompositionLocalProvider(LocalContentColor provides palette.ink) {
        Column(Modifier.fillMaxSize().background(palette.base).clickable(
            onClickLabel = if (controls) "隐藏控制栏" else "显示控制栏"
        ) { controls = !controls }.safeDrawingPadding().padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (controls) 50.dp else 36.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (controls) TomatoIcon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack)
                Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 15.sp, lineHeight = 20.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = palette.muted,
                    textAlign = if (controls) TextAlign.Start else TextAlign.Center)
                if (controls) {
                    if (active) {
                        TomatoIcon(if (showTimer) Icons.Rounded.AccessTime else Icons.Rounded.Timer,
                            if (showTimer) "切换到当前时间" else "切换到计时器") {
                            viewModel.setFlipMode(if (showTimer) "CLOCK" else "POMODORO")
                        }
                    }
                    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "显示时钟秒数" }
                        .toggleable(value = seconds, role = Role.Switch, onValueChange = { viewModel.setFlipSeconds(it) }),
                        Alignment.Center) {
                        Text("秒", Modifier.background(if (seconds) palette.ink else palette.ink.copy(.1f), CircleShape)
                            .padding(8.dp, 5.dp), color = if (seconds) palette.base else palette.ink,
                            fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TomatoIcon(if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        if (dark) "切换到浅色" else "切换到深色") { viewModel.setFlipDark(!dark) }
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(5.dp), contentAlignment = Alignment.Center) {
                val groups = primary.split(':')
                val scale = minOf(maxHeight / 1.24f, maxWidth / (groups.size * 1.47f + (groups.size - 1) * .28f), 275.dp)
                key(showTimer, groups.size) {
                    Row(Modifier.offset(shift.dp, shift.dp).clearAndSetSemantics {
                        contentDescription = "${if (showTimer) timerLabel else "当前时间"} $primary"
                    }, verticalAlignment = Alignment.CenterVertically) {
                        groups.forEachIndexed { index, number ->
                            if (index > 0) ClockColon(scale, palette.muted)
                            FlipTile(number, scale, palette)
                        }
                    }
                }
            }
            Text(secondary, Modifier.padding(vertical = 8.dp), fontSize = 15.sp, lineHeight = 20.sp,
                letterSpacing = 1.sp, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (controls && active) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (resting) {
                        ClockAction(Icons.Rounded.Add, "5 分钟", palette) { viewModel.extendBreak() }
                    } else {
                        val tracks by viewModel.activeNoiseVolumes.collectAsStateWithLifecycle()
                        val audio by viewModel.activeCustomAudioId.collectAsStateWithLifecycle()
                        val soundOn = tracks.any { it.value > 0f } || audio != null
                        ClockAction(if (soundOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                            if (soundOn) "静音" else "开启声音", palette) { viewModel.toggleSound() }
                        ClockAction(Icons.Rounded.GraphicEq, "混音", palette) { panel = ClockPanel.MIX }
                    }
                    ClockAction(if (timer.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        if (timer.paused) "继续" else "暂停", palette, primary = true) { viewModel.pauseOrResume() }
                    if (resting) {
                        ClockAction(Icons.Rounded.SkipNext, "跳过休息", palette) { viewModel.skipBreak() }
                    } else {
                        ClockAction(Icons.Rounded.Stop, "结束", palette) { panel = ClockPanel.FINISH }
                    }
                }
            }
        }
    }
    when (panel) {
        ClockPanel.MIX -> FocusSoundSheet(viewModel) { panel = null }
        ClockPanel.FINISH -> FocusFinishSheet(timer, viewModel) { panel = null }
        null -> Unit
    }
}

private class ClockPalette(dark: Boolean, rest: Boolean) {
    val base = when {
        rest && dark -> Color(0xFF0B261F)
        rest -> Color(0xFFD8F4EB)
        dark -> Color(0xFF0D0E12)
        else -> Color(0xFFE7E9EE)
    }
    val ink = when {
        rest && dark -> Color(0xFFB8FAE5)
        rest -> Color(0xFF145E4C)
        dark -> Color(0xFFF2F2F5)
        else -> Color(0xFF22242B)
    }
    val muted = ink.copy(.74f)
    val face = Brush.verticalGradient(when {
        rest && dark -> listOf(Color(0xFF225148), Color(0xFF143C33))
        dark -> listOf(Color(0xFF35363B), Color(0xFF25262B))
        else -> listOf(Color.White, Color(0xFFF3F4F6))
    })
}

@Composable
private fun ClockAction(icon: ImageVector, label: String, palette: ClockPalette, primary: Boolean = false, onClick: () -> Unit) {
    val tint = if (primary) palette.base else palette.ink
    Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (primary) palette.ink else palette.ink.copy(.1f))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint)
        Text(label, fontSize = 14.sp, lineHeight = 19.sp, color = tint)
    }
}

@Composable
private fun ClockColon(scale: Dp, color: Color) {
    Canvas(Modifier.size(scale * .28f, scale)) {
        val offset = Offset(0f, size.height * .18f)
        drawCircle(color, size.width * .17f, center - offset)
        drawCircle(color, size.width * .17f, center + offset)
    }
}

@Composable
private fun FlipTile(number: String, scale: Dp, palette: ClockPalette) {
    var settled by remember { mutableStateOf(number) }
    val progress = remember(number) { Animatable(0f) }
    val fontSize = with(LocalDensity.current) { (scale * (2f / number.length)).toSp() }
    Box(Modifier.size(scale * 1.47f, scale * 1.24f).clip(RoundedCornerShape(scale * .09f))) {
        // Each leaf uses the same full-size glyph layout, clipped before rotation. The center
        // of this layout is the lower edge of the upper leaf and the upper edge of the lower.
        @Composable
        fun Leaf(text: String, top: Boolean, moving: Boolean = false) {
            val transform = if (moving) Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(.5f, .5f)
                cameraDistance = 18f * density
                rotationX = if (top) -90f * (progress.value * 2f).coerceIn(0f, 1f)
                else 90f * (2f - progress.value * 2f).coerceIn(0f, 1f)
                alpha = if (abs(rotationX) >= 90f) 0f else 1f
            } else Modifier
            Box(Modifier.fillMaxSize().then(transform).drawWithContent {
                val hinge = size.height / 2f
                clipRect(top = if (top) 0f else hinge, bottom = if (top) hinge else size.height) {
                    this@drawWithContent.drawContent()
                    val shade = if (!moving) 0f else if (top) progress.value else 1f - progress.value
                    drawRect(Color.Black.copy(alpha = (if (top) 0f else .055f) + shade * .36f))
                }
            }.background(palette.face), contentAlignment = Alignment.Center) {
                Text(text, fontSize = fontSize, lineHeight = fontSize * 1.12f, letterSpacing = 0.sp,
                    fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = palette.ink,
                    softWrap = false, maxLines = 1)
            }
        }
        // The new upper and old lower leaves remain still behind the turning page.
        Leaf(number, top = true)
        Leaf(settled, top = false)
        if (settled != number) {
            Leaf(settled, top = true, moving = true)
            Leaf(number, top = false, moving = true)
            LaunchedEffect(number) {
                progress.animateTo(1f, tween(440, easing = FastOutSlowInEasing))
                settled = number
            }
        }
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height((scale * .014f).coerceIn(1.dp, 4.dp)).background(palette.base))
    }
}
