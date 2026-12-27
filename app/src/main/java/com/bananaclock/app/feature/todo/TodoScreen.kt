package com.bananaclock.app.feature.todo

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.model.FocusTarget
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.TaskProgress
import com.bananaclock.app.core.util.TaskDurations
import com.bananaclock.app.core.util.progress
import com.bananaclock.app.core.util.SubTodoGoalInput
import com.bananaclock.app.core.util.parseSubTodoGoalInput
import com.bananaclock.app.core.util.MAX_SUB_TODO_GOAL_MINUTES
import com.bananaclock.app.core.util.taskDurationText
import com.bananaclock.app.core.util.countTaskUnits
import com.bananaclock.app.core.util.expandPendingFocusTargets
import com.bananaclock.app.core.util.RepeatRuleCalculator
import com.bananaclock.app.data.local.entity.*
import com.bananaclock.app.feature.lock.LockPermissionHelper
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private val types = listOf("NORMAL", "HABIT", "GOAL")
private val modes = listOf("COUNTDOWN", "COUNTUP", "NO_TIMER")
private val filters = listOf("全部", "待完成", "习惯", "目标", "已完成")
private val viewOptions = listOf("CARD" to "彩色卡片", "LIST" to "紧凑列表")
private val sortOptions = listOf("MANUAL" to "手动排序", "CREATED" to "更新顺序", "DURATION" to "专注时长")
private val repeatOptions = listOf("NONE" to "不重复", "DAILY" to "每天", "WEEKLY" to "每周",
    "MONTHLY" to "每月", "EBBINGHAUS" to "艾宾浩斯")

// Only open drafts go in saved state. In particular, permission dialogs must not lose edits.
@Composable
internal inline fun <reified T> rememberTodoDraft(initial: T): MutableState<T> {
    val saver = remember { Saver<T, String>(save = { Json.encodeToString(it) }, restore = { Json.decodeFromString<T>(it) }) }
    return rememberSaveable(stateSaver = saver) { mutableStateOf(initial) }
}

@Composable
fun TodoScreen(
    modifier: Modifier = Modifier,
    onStartFocus: (FocusTarget) -> Unit,
    onStartChain: (List<FocusTarget>) -> Unit,
    onQuickFocus: (Int) -> Unit,
    onOpenLock: () -> Unit,
    viewModel: TodoViewModel = hiltViewModel(),
) {
    val tasks by viewModel.items.collectAsStateWithLifecycle()
    val children by viewModel.subTodosMap.collectAsStateWithLifecycle()
    val pendingUnits = remember(tasks, children) { countTaskUnits(tasks, children).pending }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pinned by viewModel.pinnedCountdown.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val visible = remember(tasks, filter) {
        when (filter) {
            1 -> tasks.filterNot { it.isCompleted }
            2 -> tasks.filter { it.type == "HABIT" }
            3 -> tasks.filter { it.type == "GOAL" }
            4 -> tasks.filter { it.isCompleted }
            else -> tasks
        }
    }
    Column(modifier.fillMaxSize()) {
        TodoList(visible, null, viewModel, onStartFocus, onStartChain, completedOnly = filter == 4) { add ->
            TomatoHeaderBar("待办", "今天 · $pendingUnits 项待完成") {
                TomatoIcon(Icons.Rounded.Lock, "快速锁机", onOpenLock)
                TodoViewMenu(viewModel)
                TomatoIcon(Icons.Rounded.Timer, "自由专注 ${settings.defaultFocusMinutes} 分钟") {
                    onQuickFocus(settings.defaultFocusMinutes)
                }
                TomatoIcon(Icons.Rounded.Add, "新增待办", add)
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
                pinned?.let { plan ->
                    val days = plan.targetEpochDay - LocalDate.now().toEpochDay()
                    TomatoSurfaceCard(Modifier.padding(bottom = 8.dp)) {
                        Row(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Event, null, Modifier.size(18.dp), BananaTheme.colors.accent)
                            Text(plan.title, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(when { days > 0 -> "还剩 $days 天"; days == 0L -> "就是今天"; else -> "已过 ${-days} 天" },
                                color = BananaTheme.colors.accent, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                ChipStrip { filters.forEachIndexed { i, name -> TomatoTagChip(name, filter == i, { filter = i }) } }
            }
        }
    }
}

@Composable
internal fun TodoViewMenu(viewModel: TodoViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    Box {
        TomatoIcon(Icons.Rounded.Tune, "视图与排序") { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            viewOptions.forEach { (key, label) ->
                MenuChoice(label, settings.todoViewMode == key) {
                    viewModel.setTodoViewMode(key)
                    expanded = false
                }
            }
            HorizontalDivider()
            sortOptions.forEach { (key, label) ->
                MenuChoice(label, settings.todoSortMode == key) {
                    viewModel.setTodoSortMode(key)
                    expanded = false
                }
            }
        }
    }
}

@Composable
private fun MenuChoice(label: String, active: Boolean, onClick: () -> Unit) {
    val c = BananaTheme.colors
    DropdownMenuItem(text = { Text(label, color = if (active) c.accent else c.textPrimary) },
        modifier = Modifier.semantics { selected = active }, onClick = onClick,
        trailingIcon = { if (active) Icon(Icons.Rounded.Check, null, tint = c.accent) })
}

@Composable
internal fun ColumnScope.TodoList(
    tasks: List<TodoItemEntity>,
    collectionId: String?,
    viewModel: TodoViewModel,
    start: (FocusTarget) -> Unit,
    startChain: (List<FocusTarget>) -> Unit,
    completedOnly: Boolean = false,
    header: @Composable (() -> Unit) -> Unit,
) {
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val children by viewModel.subTodosMap.collectAsStateWithLifecycle()
    val images by viewModel.customImages.collectAsStateWithLifecycle()
    val durations by viewModel.durations.collectAsStateWithLifecycle()
    val photos = remember(images) { images.associateBy { "custom:${it.id}" } }
    val names = remember(collections) { collections.associate { it.id to it.name } }
    val (completed, pending) = remember(tasks) { tasks.partition { it.isCompleted } }
    val completedUnits = remember(completed, children) { countTaskUnits(completed, children).completed }
    var focusPickerId by rememberSaveable { mutableStateOf<String?>(null) }
    var batchToggleId by rememberSaveable { mutableStateOf<String?>(null) }
    fun requestStart(task: TodoItemEntity) {
        if (children[task.id].isNullOrEmpty()) start(FocusTarget(task)) else focusPickerId = task.id
    }
    fun requestToggle(task: TodoItemEntity) {
        if (children[task.id].isNullOrEmpty()) viewModel.toggle(task) else batchToggleId = task.id
    }
    val compact = settings.todoViewMode == "LIST"
    var showCompleted by rememberSaveable(collectionId, completedOnly) { mutableStateOf(completedOnly) }
    var actionId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberTodoDraft<TodoItemEntity?>(null)
    var editingChild by rememberTodoDraft<SubTodoItemEntity?>(null)
    var creating by rememberSaveable { mutableStateOf(false) }
    header {
        creating = true
        editing = TodoItemEntity(title = "", collectionId = collectionId, defaultDurationMinutes = settings.defaultFocusMinutes,
            customBreakMinutes = settings.defaultBreakMinutes)
    }
    fun LazyListScope.taskRows(rows: List<TodoItemEntity>) {
        items(rows, key = { it.id }) { task ->
            SwipeableTodo(task, Modifier.animateItem(), onToggle = { requestToggle(task) }, onOpen = { actionId = task.id }) {
                TodoGradientCard(task, names[task.collectionId], photos[task.customBackgroundUri], compact,
                    children[task.id].orEmpty(), durations, onToggleChild = viewModel::toggleSubTodo,
                    onStartChild = { child -> start(FocusTarget(task, child)) }, onEditChild = { editingChild = it },
                    onToggle = { requestToggle(task) }, open = { actionId = task.id }, start = { requestStart(task) })
            }
        }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp, 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
        if (tasks.isEmpty()) item {
            if (completedOnly) TomatoEmptyState("还没有已完成的待办", "完成一项待办后，就能在这里回顾了")
            else TomatoEmptyState("这里还没有待办", "点右上角的 ＋，安排一件想做的事")
        }
        taskRows(pending)
        if (completed.isNotEmpty()) {
            item {
                TomatoSurfaceCard(onClick = { showCompleted = !showCompleted }) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), BananaTheme.colors.success)
                        Text("已完成 · $completedUnits", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        Icon(if (showCompleted) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            if (showCompleted) "收起已完成" else "展开已完成", tint = BananaTheme.colors.textSecondary)
                    }
                }
            }
            if (showCompleted) taskRows(completed)
        }
    }
    tasks.firstOrNull { it.id == actionId }?.let { task ->
        TodoActions(task, tasks.size, viewModel, dismiss = { actionId = null }, start = { requestStart(task) },
            toggle = { requestToggle(task) }, edit = {
                creating = false
                editing = task
            })
    }
    tasks.firstOrNull { it.id == focusPickerId }?.let { task ->
        val targets = remember(task, children) {
            expandPendingFocusTargets(listOf(task), children).filter { it.subTodo != null }
        }
        TomatoBottomSheet("选择要专注的子任务", { focusPickerId = null }) {
            Text("母任务：${task.title}", style = MaterialTheme.typography.titleMedium)
            if (targets.isEmpty()) {
                Text("暂无待完成的子任务")
            } else {
                TomatoPrimaryButton("按顺序连续专注全部（${targets.size} 项）") {
                    focusPickerId = null
                    startChain(targets)
                }
                targets.forEach { target ->
                    val seconds = durations.seconds(task.id, target.subTodo?.id)
                    TomatoSettingRow(Icons.Rounded.PlayCircle, target.displayTitle, subtitle = "已专注 ${taskDurationText(seconds)}") {
                        focusPickerId = null
                        start(target)
                    }
                }
            }
        }
    }
    tasks.firstOrNull { it.id == batchToggleId }?.let { task ->
        val childIds = children[task.id].orEmpty().map { it.id }.toSet()
        val count = childIds.size
        val newState = if (task.isCompleted) "未完成" else "已完成"
        TomatoBottomSheet(if (task.isCompleted) "取消全部完成？" else "完成全部子任务？", { batchToggleId = null }) {
            Text("将同步把「${task.title}」和它的全部 $count 个子任务标记为$newState。")
            TomatoPrimaryButton("确认标记为$newState", enabled = count > 0) {
                batchToggleId = null
                viewModel.toggleWithChildren(task, childIds)
            }
            TomatoSecondaryButton("取消") { batchToggleId = null }
        }
    }
    editingChild?.let { draft ->
        key(draft.id) {
            val originalGoal: Int? = draft.goalTargetMinutes
            var goalText by rememberSaveable(draft.id) { mutableStateOf(originalGoal?.toString().orEmpty()) }
            val goalInput = parseSubTodoGoalInput(goalText)
            val goalValue = when (goalInput) {
                SubTodoGoalInput.Clear -> null
                is SubTodoGoalInput.Value -> goalInput.minutes
                SubTodoGoalInput.Invalid -> originalGoal
            }
            val goalEdited = goalValue != originalGoal
            val updated = editedSubTodo(draft, children)?.copy(goalTargetMinutes = goalValue)
            TomatoBottomSheet("编辑子任务", { editingChild = null }) {
                TomatoInputField(draft.title, { editingChild = draft.copy(title = it) }, "请输入子任务名称", label = "子任务名称")
                TomatoInputField(goalText, { goalText = it }, "例如 90", "目标时长（分钟，选填）", keyboardType = KeyboardType.Number)
                if (goalInput is SubTodoGoalInput.Invalid) {
                    Text("请输入 1-$MAX_SUB_TODO_GOAL_MINUTES 之间的整数分钟。", color = BananaTheme.colors.danger, fontSize = 12.sp)
                }
                TomatoPrimaryButton("保存", enabled = updated != null && goalInput !is SubTodoGoalInput.Invalid) {
                    viewModel.saveSubTodo(updated ?: return@TomatoPrimaryButton, updateGoal = goalEdited)
                    editingChild = null
                }
            }
        }
    }
    editing?.let { item ->
        key(item.id) {
            TodoEditorBottomSheet(item, creating, collections, children[item.id].orEmpty(), images,
                update = { editing = it }, dismiss = { editing = null }) { updated, editedChildren, goalEditedIds ->
                viewModel.saveTodo(updated, editedChildren, goalEditedIds)
                editing = null
            }
        }
    }
}

internal fun editedSubTodo(
    draft: SubTodoItemEntity, children: Map<String, List<SubTodoItemEntity>>,
): SubTodoItemEntity? {
    val title = draft.title.trim()
    if (title.isEmpty()) return null
    // Keep completion and ordering changes made while the editor was open.
    return children[draft.todoId]?.firstOrNull {
        it.id == draft.id && it.todoId == draft.todoId && !it.isDeleted
    }?.copy(title = title)
}

@Composable
private fun TodoActions(
    task: TodoItemEntity, visibleCount: Int, viewModel: TodoViewModel, dismiss: () -> Unit,
    start: () -> Unit, toggle: () -> Unit, edit: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allTasks by viewModel.items.collectAsStateWithLifecycle()
    var confirming by rememberSaveable(task.id) { mutableStateOf(false) }
    TomatoBottomSheet(task.title, dismiss) {
        if (confirming) {
            Text("确认删除这项待办？已有专注记录会保留。")
            TomatoDangerButton("确认删除") { viewModel.remove(task); dismiss() }
            TomatoSecondaryButton("取消") { confirming = false }
        } else {
            if (task.note.isNotBlank()) Text(task.note, color = BananaTheme.colors.textSecondary)
            if (!task.isCompleted) TomatoPrimaryButton("开始专注") { dismiss(); start() }
            TomatoSettingRow(Icons.Rounded.Edit, "编辑待办") { dismiss(); edit() }
            TomatoSettingRow(Icons.Rounded.CheckCircleOutline, if (task.isCompleted) "取消完成" else "标记完成") {
                dismiss(); toggle()
            }
            TomatoSettingRow(Icons.Rounded.PushPin, if (task.isPinned) "取消置顶" else "置顶") { viewModel.togglePin(task); dismiss() }
            if (settings.todoSortMode == "MANUAL") {
                val peers = allTasks.filter { it.isPinned == task.isPinned && it.isCompleted == task.isCompleted }
                val index = peers.indexOfFirst { it.id == task.id }
                if (visibleCount < allTasks.size) {
                    Text("上移、下移会调整这项待办在「全部」中的顺序。", color = BananaTheme.colors.textSecondary, fontSize = 13.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TomatoSecondaryButton("上移", Modifier.weight(1f), enabled = index > 0) {
                        viewModel.moveTodo(task, true); dismiss()
                    }
                    TomatoSecondaryButton("下移", Modifier.weight(1f), enabled = index in 0 until peers.lastIndex) {
                        viewModel.moveTodo(task, false); dismiss()
                    }
                }
            } else {
                TomatoSettingRow(Icons.Rounded.SwapVert, "切换到手动排序", subtitle = "切换后可以上移、下移待办") {
                    viewModel.setTodoSortMode("MANUAL")
                }
            }
            TomatoDangerButton("删除待办") { confirming = true }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableTodo(
    task: TodoItemEntity, modifier: Modifier, onToggle: () -> Unit, onOpen: () -> Unit, content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * .28f })
    val scope = rememberCoroutineScope()
    val right = if (LocalLayoutDirection.current == LayoutDirection.Ltr) SwipeToDismissBoxValue.StartToEnd
        else SwipeToDismissBoxValue.EndToStart
    SwipeToDismissBox(state = state, modifier = modifier.clip(CardShape), backgroundContent = {
        val direction = state.dismissDirection
        if (direction != SwipeToDismissBoxValue.Settled) {
            val toggle = direction == right
            val c = BananaTheme.colors
            val color = if (toggle) c.success else c.accent
            Row(Modifier.fillMaxSize().background(c.cardSurface).background(color.copy(.14f)).padding(horizontal = 18.dp),
                if (direction == SwipeToDismissBoxValue.StartToEnd) Arrangement.Start else Arrangement.End,
                Alignment.CenterVertically) {
                Icon(if (toggle) Icons.Rounded.CheckCircle else Icons.Rounded.MoreHoriz, null, tint = color)
                Spacer(Modifier.width(6.dp))
                Text(if (!toggle) "更多操作" else if (task.isCompleted) "取消完成" else "完成", color = color)
            }
        }
    }, onDismiss = { direction ->
        // Neither direction removes the row. Reset before a toggle can move it to another section.
        scope.launch {
            state.snapTo(SwipeToDismissBoxValue.Settled)
            if (direction == right) onToggle() else if (direction != SwipeToDismissBoxValue.Settled) onOpen()
        }
    }) { content() }
}

@Composable
internal fun BoxScope.TodoCover(colors: List<Color>, photo: CustomMediaAssetEntity?, completed: Boolean = false) {
    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(colors)))
    if (photo != null) {
        AsyncImage(File(photo.localFilePath), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
    Canvas(Modifier.matchParentSize()) {
        if (photo == null) {
            drawCircle(Color.White.copy(.09f), size.height * .91f, Offset(size.width * .86f, 0f))
            drawCircle(Color.White.copy(.08f), size.height * .74f, Offset(size.width, size.height))
        }
        val ink = Color(0xFF11182A)
        val scrim = if (photo == null) listOf(ink.copy(.27f), ink.copy(.44f)) else listOf(ink.copy(.68f), ink.copy(.61f))
        drawRect(Brush.horizontalGradient(scrim))
        if (completed) drawRect(Color(0xFF384355).copy(.45f))
    }
}

@Composable
internal fun TodoCheck(checked: Boolean, title: String, onCover: Boolean = false, onToggle: () -> Unit) {
    val c = BananaTheme.colors
    val fill = if (onCover) Color.White else c.accent
    val rim = if (onCover) Color.White.copy(.88f) else c.textMuted
    val background by animateColorAsState(if (checked) fill else Color.Transparent, tween(160), label = "完成底色")
    val scale by animateFloatAsState(if (checked) 1f else 0f, label = "完成勾选")
    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = title }
        .toggleable(checked, role = Role.Checkbox) { onToggle() }, Alignment.Center) {
        Box(Modifier.size(23.dp).background(background, CircleShape)
            .border(2.dp, if (checked) fill else rim, CircleShape), Alignment.Center) {
            Icon(Icons.Rounded.Check, null, Modifier.size(18.dp).scale(scale), if (onCover) Color(0xFF354054) else Color.White)
        }
    }
}

@Composable
private fun TodoGradientCard(
    item: TodoItemEntity, collection: String?, photo: CustomMediaAssetEntity?, compact: Boolean,
    children: List<SubTodoItemEntity>, durations: TaskDurations, onToggleChild: (SubTodoItemEntity) -> Unit,
    onStartChild: (SubTodoItemEntity) -> Unit, onEditChild: (SubTodoItemEntity) -> Unit,
    onToggle: () -> Unit, open: () -> Unit, start: () -> Unit,
) {
    val c = BananaTheme.colors
    val preset = resolveTodoCardPreset(item.customBackgroundUri, item.id)
    val main = if (compact) c.textPrimary else Color.White
    val secondary = if (compact) c.textSecondary else Color.White.copy(.94f)
    val accent = if (compact) c.accent else Color.White
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val base = if (compact) Modifier.background(c.cardSurface).border(1.dp, c.cardBorder, CardShape) else Modifier
    Box(Modifier.fillMaxWidth().clip(CardShape).then(base).clickable(onClickLabel = "待办操作", onClick = open)) {
        if (!compact) TodoCover(listOf(preset.startColor, preset.endColor), photo, item.isCompleted)
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 64.dp else 94.dp)
                .padding(start = 4.dp, end = if (compact) 4.dp else 12.dp, top = if (compact) 6.dp else 12.dp,
                    bottom = if (compact) 6.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TodoCheck(item.isCompleted, item.title, !compact, onToggle)
                Column(Modifier.weight(1f).padding(end = 6.dp), Arrangement.spacedBy(if (compact) 2.dp else 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.isPinned) Icon(Icons.Rounded.PushPin, "已置顶", Modifier.padding(end = 4.dp).size(15.dp), accent)
                        Text(item.title, color = main, fontSize = if (compact) 15.sp else 17.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                            textDecoration = if (item.isCompleted) TextDecoration.LineThrough else null)
                    }
                    TodoMetadata(item, collection, compact, secondary, accent, durations.progress(item))
                }
                if (item.isCompleted) {
                    Text("已完成", Modifier.padding(end = 6.dp), color = secondary, fontSize = 12.sp)
                } else if (compact) {
                    IconButton(onClick = start) { Icon(Icons.Rounded.PlayCircle, "开始专注：${item.title}", tint = accent) }
                } else {
                    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button,
                        onClickLabel = "开始专注：${item.title}", onClick = start), Alignment.Center) {
                        Text("开始", Modifier.background(Color.White.copy(.16f), CircleShape)
                            .border(1.dp, Color.White.copy(.75f), CircleShape).padding(16.dp, 6.dp),
                            color = main, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (children.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = main.copy(.17f))
                Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Checklist, null, Modifier.size(18.dp), secondary)
                    Text("子任务 ${children.count { it.isCompleted }}/${children.size}", Modifier.weight(1f),
                        color = secondary, fontSize = 13.sp)
                    Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        if (expanded) "收起子任务" else "展开子任务", tint = secondary)
                }
                AnimatedVisibility(visible = expanded) {
                    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, bottom = 6.dp)) {
                        children.forEach { child ->
                            key(child.id) {
                                Row(Modifier.fillMaxWidth().clickable(onClickLabel = "编辑子任务：${child.title}") {
                                    onEditChild(child)
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    TodoCheck(child.isCompleted, child.title, !compact) { onToggleChild(child) }
                                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                        Text(child.title, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            color = if (child.isCompleted) secondary else main,
                                            textDecoration = if (child.isCompleted) TextDecoration.LineThrough else null)
                                        Text("已专注 ${durations.progress(item.id, child).label()}",
                                            color = secondary, fontSize = 12.sp, lineHeight = 16.sp)
                                    }
                                    if (!child.isCompleted) {
                                        IconButton(onClick = { onStartChild(child) }) {
                                            Icon(Icons.Rounded.PlayCircle, "开始专注：${item.title} · ${child.title}", tint = accent)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodoMetadata(item: TodoItemEntity, collection: String?, compact: Boolean, ink: Color, accent: Color, progress: TaskProgress) {
    val timer = when (item.timingMode) {
        "COUNTUP" -> "正计时"
        "NO_TIMER" -> "不计时"
        else -> if (compact) "${item.defaultDurationMinutes} 分" else "${item.defaultDurationMinutes}分钟 · 倒计时"
    }
    val extra = if (item.type == "HABIT") "习惯连续${item.streakCount}天" else null
    val target = item.targetPomodoros.coerceIn(1, 20)
    val pomodoros = "番茄 ${item.completedPomodoros}/$target"
    Text(listOfNotNull(timer, pomodoros, extra, collection).joinToString(" · "), color = ink,
        fontSize = 12.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    val repeat = item.repeatRuleJson.takeIf { it.isNotBlank() && it != "NONE" }?.let(RepeatRuleCalculator::describe)
    val reminder = item.reminderTimeMinutes?.let { "${clockLabel(it)} 提醒" }
    if (repeat != null || reminder != null) {
        Text(listOfNotNull(repeat, reminder).joinToString(" · "), fontSize = 12.sp, lineHeight = 17.sp, color = ink)
    }
    Text("已专注 ${progress.label()}", color = ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val fraction = progress.fraction
    if (fraction != null) {
        TomatoProgress(fraction, accent)
    } else if (!compact && target > 1) {
        TomatoProgress(item.completedPomodoros.toFloat() / target, accent)
    }
}

private fun clockLabel(minutes: Int) = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)

@Composable
private fun TodoEditorBottomSheet(
    item: TodoItemEntity, creating: Boolean, collections: List<TodoCollectionEntity>,
    storedChildren: List<SubTodoItemEntity>, images: List<CustomMediaAssetEntity>,
    update: (TodoItemEntity) -> Unit, dismiss: () -> Unit,
    save: (TodoItemEntity, List<SubTodoItemEntity>?, Set<String>) -> Unit,
) {
    val initialHours = (item.goalTargetMinutes / 60.0).toString().removeSuffix(".0")
    var goalHours by rememberSaveable { mutableStateOf(initialHours) }
    var habitHours by rememberSaveable { mutableStateOf(if (item.habitGoalEnabled) initialHours else "") }
    val habit = item.type == "HABIT"
    val hours = if (habit) habitHours else goalHours
    val goal = hours.trim().toDoubleOrNull()?.takeIf { it in (1.0 / 60)..100000.0 }?.let { (it * 60).roundToInt() }
    // Layer only edited rows over Room. A late first emission must not erase new input, and
    // adding a child before that emission must not turn existing siblings into deletions.
    var changes by rememberTodoDraft<Map<String, SubTodoItemEntity>>(emptyMap())
    var goalEditedIds by rememberTodoDraft<Set<String>>(emptySet())
    var invalidGoalIds by rememberTodoDraft<Set<String>>(emptySet())
    val children = remember(storedChildren, changes) {
        if (changes.isEmpty()) storedChildren else {
            val rows = storedChildren.associateByTo(linkedMapOf<String, SubTodoItemEntity>()) { it.id }
            rows.putAll(changes)
            rows.values.filterNot { it.isDeleted }
        }
    }
    val needsGoal = item.type == "GOAL" || (habit && hours.isNotBlank())
    val canSave = item.title.isNotBlank() && (!needsGoal || goal != null) &&
        children.none { it.title.isBlank() } && invalidGoalIds.isEmpty()
    val preset = resolveTodoCardPreset(item.customBackgroundUri, item.id)
    val submit = {
        val updated = item.copy(title = item.title.trim(), note = item.note.trim(),
            goalTargetMinutes = if (needsGoal && goal != null) goal else item.goalTargetMinutes,
            habitGoalEnabled = habit && goal != null,
            targetPomodoros = item.targetPomodoros.coerceIn(1, 20),
            customBackgroundUri = item.customBackgroundUri ?: "card:${preset.key}")
        save(updated, if (changes.isEmpty()) null else children.mapIndexed { index, child ->
            child.copy(todoId = item.id, title = child.title.trim(), sortOrder = index)
        }, goalEditedIds)
    }
    TomatoBottomSheet(if (creating) "新增待办" else "编辑待办", dismiss, trailingAction = {
        Row {
            TextButton(onClick = submit, enabled = canSave) { Text("保存") }
            TomatoIcon(Icons.Rounded.Close, "关闭", dismiss)
        }
    }) {
        TomatoInputField(item.title, { update(item.copy(title = it)) }, "待办名称")
        TomatoInputField(item.note, { update(item.copy(note = it)) }, "备注（选填）")
        TomatoSegmentBar(listOf("普通待办", "养成习惯", "定目标"), types.indexOf(item.type), { update(item.copy(type = types[it])) })
        if (item.type == "GOAL" || habit) {
            TomatoInputField(hours, { if (habit) habitHours = it else goalHours = it }, "例如 10",
                if (habit) "目标总时长（小时，选填）" else "目标总时长（小时）", keyboardType = KeyboardType.Decimal)
            if (needsGoal && goal == null) Text("请输入有效时长，至少 1 分钟，最多 100000 小时。", color = BananaTheme.colors.danger, fontSize = 12.sp)
        }
        TomatoSegmentBar(listOf("倒计时", "正计时", "不计时"), modes.indexOf(item.timingMode), {
            update(item.copy(timingMode = modes[it]))
        })
        if (item.timingMode == "COUNTDOWN") {
            Text("专注时长 · ${item.defaultDurationMinutes} 分钟", style = MaterialTheme.typography.labelLarge)
            ChipStrip {
                listOf(15, 25, 35, 45, 60).forEach { n ->
                    TomatoTagChip("$n 分", item.defaultDurationMinutes == n, { update(item.copy(defaultDurationMinutes = n)) })
                }
            }
            TomatoSlider(item.defaultDurationMinutes.toFloat(), { update(item.copy(defaultDurationMinutes = it.roundToInt())) },
                valueRange = 5f..120f)
            Text("休息时长 · ${item.customBreakMinutes} 分钟", style = MaterialTheme.typography.labelLarge)
            TomatoSlider(item.customBreakMinutes.toFloat(), { update(item.copy(customBreakMinutes = it.roundToInt())) }, valueRange = 1f..30f)
        }
        NumberSetting("目标番茄数", item.targetPomodoros.coerceIn(1, 20), 20) { update(item.copy(targetPomodoros = it)) }
        HorizontalDivider()
        ChildEditor(item.id, children, update = { child -> changes = changes + (child.id to child) },
            goalEdited = { goalEditedIds = goalEditedIds + it }, invalidGoal = { id, invalid ->
                invalidGoalIds = if (invalid) invalidGoalIds + id else invalidGoalIds - id
            })
        HorizontalDivider()
        RepeatEditor(item.repeatRuleJson) { update(item.copy(repeatRuleJson = it)) }
        ReminderEditor(item.reminderTimeMinutes) { update(item.copy(reminderTimeMinutes = it)) }
        Text("所属待办集", style = MaterialTheme.typography.labelLarge)
        ChipStrip {
            TomatoTagChip("未分类", item.collectionId == null, { update(item.copy(collectionId = null)) })
            collections.forEach { group ->
                TomatoTagChip(group.name, item.collectionId == group.id, { update(item.copy(collectionId = group.id)) })
            }
        }
        Text("卡片配色", style = MaterialTheme.typography.labelLarge)
        CardSwatches(preset.takeUnless { item.customBackgroundUri?.startsWith("custom:") == true }) {
            update(item.copy(customBackgroundUri = "card:${it.key}"))
        }
        TodoPhotoPicker(images, item.customBackgroundUri) { update(item.copy(customBackgroundUri = it)) }
        TomatoPrimaryButton("保存待办", enabled = canSave, onClick = submit)
    }
}

@Composable
private fun NumberSetting(label: String, value: Int, max: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        IconButton(enabled = value > 1, onClick = { onChange(value - 1) }) { Icon(Icons.Rounded.Remove, "减少$label") }
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = BananaTheme.colors.accent)
        IconButton(enabled = value < max, onClick = { onChange(value + 1) }) { Icon(Icons.Rounded.Add, "增加$label") }
    }
    TomatoSlider(value.toFloat(), { onChange(it.roundToInt().coerceIn(1, max)) }, valueRange = 1f..max.toFloat(), steps = max - 2)
}

@Composable
private fun ChildEditor(
    parentId: String, children: List<SubTodoItemEntity>, update: (SubTodoItemEntity) -> Unit,
    goalEdited: (String) -> Unit, invalidGoal: (String, Boolean) -> Unit,
) {
    var focusId by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("子任务 · ${children.size}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = {
            val child = SubTodoItemEntity(todoId = parentId, title = "", sortOrder = children.size)
            update(child)
            focusId = child.id
        }) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
            Text("添加子任务")
        }
    }
    children.forEachIndexed { index, child ->
        key(child.id) {
            val requester = remember { FocusRequester() }
            var goalText by rememberSaveable(child.id) { mutableStateOf(child.goalTargetMinutes?.toString().orEmpty()) }
            val goalInput = parseSubTodoGoalInput(goalText)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TodoCheck(child.isCompleted, child.title.ifBlank { "子任务 ${index + 1}" }) {
                    update(child.copy(isCompleted = !child.isCompleted))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TomatoInputField(child.title, { update(child.copy(title = it)) }, "子任务 ${index + 1}",
                        modifier = Modifier.focusRequester(requester))
                    TomatoInputField(goalText, {
                        goalText = it
                        when (val parsed = parseSubTodoGoalInput(it)) {
                            SubTodoGoalInput.Clear -> { goalEdited(child.id); invalidGoal(child.id, false); update(child.copy(goalTargetMinutes = null)) }
                            is SubTodoGoalInput.Value -> { goalEdited(child.id); invalidGoal(child.id, false); update(child.copy(goalTargetMinutes = parsed.minutes)) }
                            SubTodoGoalInput.Invalid -> invalidGoal(child.id, true)
                        }
                    }, "目标分钟（选填）", keyboardType = KeyboardType.Number)
                    if (goalInput is SubTodoGoalInput.Invalid) {
                        Text("目标时长必须是 1-$MAX_SUB_TODO_GOAL_MINUTES 分钟。", fontSize = 12.sp, color = BananaTheme.colors.danger)
                    }
                }
                TomatoIcon(Icons.Rounded.Close, "删除子任务 ${index + 1}") {
                    invalidGoal(child.id, false)
                    update(child.copy(isDeleted = true))
                }
            }
            if (focusId == child.id) LaunchedEffect(child.id) {
                requester.requestFocus()
                focusId = null
            }
        }
    }
    if (children.any { it.title.isBlank() }) {
        Text("请填写或删除空白子任务。", fontSize = 12.sp, color = BananaTheme.colors.danger)
    }
}

@Composable
private fun RepeatEditor(rule: String, onChange: (String) -> Unit) {
    val kind = rule.substringBefore(':')
    val today = remember { LocalDate.now() }
    Text("重复 · ${RepeatRuleCalculator.describe(rule)}", style = MaterialTheme.typography.labelLarge)
    ChipStrip {
        repeatOptions.forEach { (key, label) ->
            TomatoTagChip(label, kind == key, {
                if (kind != key) onChange(when (key) {
                    "WEEKLY" -> "WEEKLY:${today.dayOfWeek.value}"
                    "MONTHLY" -> "MONTHLY:${today.dayOfMonth}"
                    else -> key
                })
            })
        }
    }
    when (kind) {
        "WEEKLY" -> {
            val days = rule.substringAfter(':').split(',').mapNotNull { it.toIntOrNull() }.filter { it in 1..7 }.toSet()
            val c = BananaTheme.colors
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                "一二三四五六日".forEachIndexed { index, label ->
                    val day = index + 1
                    val active = day in days
                    Box(Modifier.weight(1f).height(44.dp).clip(CircleShape)
                        .background(if (active) c.accentSoft else c.subtleFill)
                        .semantics { contentDescription = "周$label" }
                        .toggleable(active, enabled = !active || days.size > 1, role = Role.Checkbox) {
                            val next = if (it) days + day else days - day
                            onChange("WEEKLY:${next.sorted().joinToString(",")}")
                        }, Alignment.Center) {
                        Text(label.toString(), color = if (active) c.accent else c.textSecondary)
                    }
                }
            }
        }
        "MONTHLY" -> {
            val day = (rule.substringAfter(':').toIntOrNull() ?: today.dayOfMonth).coerceIn(1, 31)
            NumberSetting("每月几号", day, 31) { onChange("MONTHLY:$it") }
            if (day > 28) Text("当月没有 $day 日时跳过。", fontSize = 12.sp, color = BananaTheme.colors.textSecondary)
        }
        "EBBINGHAUS" -> Text("当天及第 1、2、4、7、15、30 天复习。", fontSize = 13.sp, color = BananaTheme.colors.textSecondary)
    }
}

@Composable
private fun ReminderEditor(minutes: Int?, onChange: (Int?) -> Unit) {
    val context = LocalContext.current
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        blocked = !NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        blocked = !granted
        if (!granted) Toast.makeText(context, "未获得通知权限，暂时无法发送待办提醒。", Toast.LENGTH_LONG).show()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            TomatoSettingRow(Icons.Rounded.Notifications, "提醒时间", minutes?.let(::clockLabel) ?: "未设置") { showPicker = true }
        }
        if (minutes != null) TomatoIcon(Icons.Rounded.Close, "清除提醒") { onChange(null) }
    }
    if (minutes != null && blocked) {
        TomatoSettingRow(Icons.Rounded.NotificationsOff, "通知权限未开启", subtitle = "可保存提醒时间，但无法发送通知。点此前往系统设置。",
            tint = BananaTheme.colors.danger) {
            runCatching { LockPermissionHelper.openNotificationSettings(context) }.onFailure {
                Toast.makeText(context, "请在系统设置中允许 BananaClock 发送通知。", Toast.LENGTH_LONG).show()
            }
        }
    }
    if (showPicker) {
        val initial = minutes ?: 9 * 60
        TomatoTimePickerDialog(initial / 60, initial % 60, onDismiss = { showPicker = false }) { hour, minute ->
            onChange(hour * 60 + minute)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                blocked = !NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
    }
}

@Composable
internal fun CardSwatches(chosen: TodoCardPreset?, choose: (TodoCardPreset) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        TodoCardPresets.forEach { preset ->
            Box(Modifier.weight(1f).height(44.dp).semantics { contentDescription = preset.label }
                .clip(CircleShape).selectable(preset == chosen) { choose(preset) }, Alignment.Center) {
                Box(Modifier.sizeIn(maxWidth = 38.dp).fillMaxWidth().aspectRatio(1f)
                    .background(Brush.linearGradient(listOf(preset.startColor, preset.endColor)), CircleShape), Alignment.Center) {
                    if (preset == chosen) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
internal fun TodoPhotoPicker(images: List<CustomMediaAssetEntity>, selectedKey: String?, choose: (String) -> Unit) {
    val c = BananaTheme.colors
    Text("本地图片", style = MaterialTheme.typography.labelLarge)
    if (selectedKey?.startsWith("custom:") == true && images.none { "custom:${it.id}" == selectedKey }) {
        Text("原图不可用，暂时显示渐变色。", color = c.textSecondary, fontSize = 13.sp)
    }
    if (images.isEmpty()) {
        Text("可在「我的 → 本地媒体库」导入背景图片。", color = c.textSecondary, fontSize = 13.sp)
    } else {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(images, key = { it.id }) { image ->
                val key = "custom:${image.id}"
                val active = key == selectedKey
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.size(96.dp, 64.dp).clip(shape).background(c.subtleFill)
                    .border(2.dp, if (active) c.accent else Color.Transparent, shape)
                    .selectable(active) { choose(key) }, Alignment.Center) {
                    Icon(Icons.Rounded.Image, null, tint = c.textMuted)
                    AsyncImage(File(image.localFilePath), image.displayName, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    if (active) Icon(Icons.Rounded.Check, "已选中", Modifier.background(c.accent, CircleShape).padding(4.dp), Color.White)
                }
            }
        }
    }
}
