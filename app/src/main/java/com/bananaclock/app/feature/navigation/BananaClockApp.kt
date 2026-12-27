package com.bananaclock.app.feature.navigation

import android.content.Intent
import androidx.activity.compose.BackHandler
import com.bananaclock.app.MainActivity
import com.bananaclock.app.core.model.TimerPhase
import com.bananaclock.app.data.local.dao.SubTodoDao
import com.bananaclock.app.data.local.dao.TodoItemDao
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.feature.lock.LockScreen
import com.bananaclock.app.feature.studyroom.StudyRoomScreen
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.bananaclock.app.feature.focus.shouldKeepScreenOn
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.model.TimerState
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.model.FocusTarget
import com.bananaclock.app.feature.focus.FocusScreen
import com.bananaclock.app.feature.focus.clockText
import com.bananaclock.app.feature.plan.PlanScreen
import com.bananaclock.app.feature.settings.SettingsScreen
import com.bananaclock.app.feature.stats.StatsScreen
import com.bananaclock.app.feature.todo.TodoCollectionScreen
import com.bananaclock.app.feature.todo.TodoScreen
import com.bananaclock.app.service.FocusTimerRuntime
import java.io.File

private enum class Destination(val tab: TomatoTab) {
    TODO(TomatoTab("待办", Icons.Rounded.CheckCircleOutline, Icons.Rounded.CheckCircle)),
    COLLECTION(TomatoTab("待办集", Icons.Rounded.FolderOpen, Icons.Rounded.Folder)),
    STATS(TomatoTab("数据统计", Icons.Rounded.PieChartOutline, Icons.Rounded.PieChart)),
    PLAN(TomatoTab("未来纸", Icons.Rounded.CalendarMonth)),
    STUDY(TomatoTab("自习室", Icons.Rounded.Groups)),
    ME(TomatoTab("我的", Icons.Rounded.PersonOutline, Icons.Rounded.Person)),
}

private sealed interface FocusLaunchRequest {
    data class Target(val target: FocusTarget) : FocusLaunchRequest
    data class Chain(val targets: List<FocusTarget>) : FocusLaunchRequest
    data class Free(val minutes: Int) : FocusLaunchRequest
    data object Resume : FocusLaunchRequest
}

@Composable
fun BananaClockApp(settings: UserSettings, wallpaper: File?, shortcut: Intent?, todos: TodoItemDao,
                   subTodos: SubTodoDao, onConsumed: () -> Unit) {
    val timer by FocusTimerRuntime.state.collectAsStateWithLifecycle()
    val tabs = Destination.entries.filter {
        when (it) {
            Destination.PLAN -> settings.showFuturePaperTab
            Destination.STUDY -> settings.showStudyRoomTab
            else -> true
        }
    }
    var selected by rememberSaveable { mutableStateOf(Destination.TODO) }
    var focusRequest by remember { mutableStateOf<FocusLaunchRequest?>(null) }
    var isFocusOpen by rememberSaveable { mutableStateOf(false) }
    var isFlipClockOpen by rememberSaveable { mutableStateOf(false) }
    var showLock by rememberSaveable { mutableStateOf(false) }
    // Both screens can be composed at once. Only the topmost one owns the display request.
    if (shouldKeepScreenOn(timer, isFocusOpen, isFlipClockOpen, settings.focusKeepScreenOn)) {
        val view = LocalView.current
        LifecycleResumeEffect(view) {
            val previous = view.keepScreenOn
            view.keepScreenOn = true
            onPauseOrDispose { view.keepScreenOn = previous }
        }
    }
    val holder = rememberSaveableStateHolder()
    fun showFocus(request: FocusLaunchRequest) {
        val active = FocusTimerRuntime.state.value.active
        if (request == FocusLaunchRequest.Resume && !active) return
        focusRequest = if (active) FocusLaunchRequest.Resume else request
        isFlipClockOpen = false
        isFocusOpen = true
    }
    val start: (FocusTarget) -> Unit = { showFocus(FocusLaunchRequest.Target(it)) }
    val startChain: (List<FocusTarget>) -> Unit = { targets ->
        if (targets.isNotEmpty()) showFocus(FocusLaunchRequest.Chain(targets))
    }
    val quick: (Int) -> Unit = { showFocus(FocusLaunchRequest.Free(it)) }
    val study: () -> Unit = { quick(settings.defaultFocusMinutes) }
    val flip: (Boolean) -> Unit = { isFlipClockOpen = it }
    LaunchedEffect(shortcut) {
        val intent = shortcut ?: return@LaunchedEffect
        val target = intent.getStringExtra(MainActivity.EXTRA_OPEN_TAB)?.uppercase()
        val taskId = intent.getStringExtra(MainActivity.EXTRA_START_TODO_ID)
        val subId = intent.getStringExtra(MainActivity.EXTRA_START_SUB_TODO_ID)
        val minutes = intent.getIntExtra(MainActivity.EXTRA_QUICK_FOCUS, 0)
        when {
            taskId != null -> todos.getById(taskId)?.takeUnless { it.isCompleted }?.let { task ->
                if (subId == null) start(FocusTarget(task))
                else subTodos.getById(subId)?.takeIf { it.todoId == task.id && !it.isCompleted }?.let { child ->
                    start(FocusTarget(task, child))
                }
            }
            minutes in 1..180 -> quick(minutes)
            target == "FOCUS" && timer.active -> showFocus(FocusLaunchRequest.Resume)
            target != null -> Destination.entries.firstOrNull { it.name == target }?.let {
                selected = it; showLock = false; isFlipClockOpen = false; isFocusOpen = false
            }
        }
        onConsumed()
    }
    BackHandler(selected != Destination.TODO) { selected = Destination.TODO }
    Box(Modifier.fillMaxSize()) {
        HomeWallpaperBackdrop(settings.homeWallpaperPreset, wallpaper, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (isFocusOpen || isFlipClockOpen || showLock) Modifier.clearAndSetSemantics {} else Modifier)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                holder.SaveableStateProvider(selected.name) {
                    when (selected) {
                        Destination.TODO -> TodoScreen(onStartFocus = start, onStartChain = startChain,
                            onQuickFocus = quick, onOpenLock = { showLock = true })
                        Destination.COLLECTION -> TodoCollectionScreen(onStartFocus = start, onStartChain = startChain)
                        Destination.STATS -> StatsScreen()
                        Destination.PLAN -> PlanScreen()
                        Destination.STUDY -> StudyRoomScreen(onStartFocus = study)
                        Destination.ME -> SettingsScreen(onFlipClockVisibleChange = flip, onStartFocus = study,
                            onOpenPlan = { selected = Destination.PLAN })
                    }
                }
            }
            if (timer.active && !isFocusOpen && !isFlipClockOpen) MiniTimer(timer) { showFocus(FocusLaunchRequest.Resume) }
            TomatoBottomBar(tabs.map { it.tab }, tabs.indexOf(selected)) { selected = tabs[it] }
        }
        if (showLock) {
            Box(Modifier.fillMaxSize().background(BananaTheme.colors.pageBackground).pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            }) { LockScreen(onBack = { showLock = false }, onFlipClockVisibleChange = flip) }
        }
        AnimatedVisibility(isFocusOpen, enter = fadeIn() + slideInVertically { it / 6 }, exit = fadeOut()) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                FocusScreen(initialTarget = (focusRequest as? FocusLaunchRequest.Target)?.target,
                    initialChain = (focusRequest as? FocusLaunchRequest.Chain)?.targets.orEmpty(),
                    quickFreeMinutes = (focusRequest as? FocusLaunchRequest.Free)?.minutes,
                    onMinimize = { isFocusOpen = false }, onOpenFlipClock = { isFlipClockOpen = true },
                    onFinished = { isFocusOpen = false; isFlipClockOpen = false })
            }
        }
        if (isFlipClockOpen) FlipClockScreen { isFlipClockOpen = false }
    }
}

@Composable
private fun MiniTimer(timer: TimerState, onClick: () -> Unit) {
    val c = BananaTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(CircleShape)
        .background(Brush.horizontalGradient(listOf(c.headerStart, c.headerEnd))).clickable(onClick = onClick)
        .padding(start = 16.dp, top = 9.dp, end = 10.dp, bottom = 9.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        PulseDot(Color.White, timer.running)
        val label = when {
            timer.phase == TimerPhase.BREAK -> "休息中"
            timer.completedSummary != null -> "已完成 · ${timer.taskTitle}"
            timer.paused -> "暂停 · ${timer.taskTitle}"
            else -> "专注中 · ${timer.taskTitle}"
        }
        Text(label, Modifier.weight(1f), color = Color.White,
            fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(timer.clockText(), color = Color.White, fontFamily = FontFamily.Monospace)
        Text(if (timer.completedSummary != null) "查看成果" else if (timer.phase == TimerPhase.BREAK) "查看休息" else "回到专注", Modifier.background(Color.White.copy(.22f), CircleShape).padding(10.dp, 4.dp), color = Color.White, fontSize = 12.sp)
    }
}
