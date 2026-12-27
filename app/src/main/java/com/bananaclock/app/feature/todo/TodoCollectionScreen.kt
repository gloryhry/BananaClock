package com.bananaclock.app.feature.todo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.model.FocusTarget
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.TaskDurations
import com.bananaclock.app.core.util.progress
import com.bananaclock.app.core.util.countTaskUnits
import com.bananaclock.app.core.util.expandPendingFocusTargets
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.local.entity.SubTodoItemEntity
import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import java.util.Locale

private const val UNFILED = ""
private const val PREVIEW_LIMIT = 3

private fun TodoCardPreset.hex() = String.format(Locale.ROOT, "#%06X", startColor.toArgb() and 0xFFFFFF)

private fun TodoCollectionEntity.colors(): List<Color> {
    val preset = TodoCardPresets.find { it.hex().equals(colorHex, true) }
    if (preset != null) return listOf(preset.startColor, preset.endColor)
    val start = runCatching { Color(android.graphics.Color.parseColor(colorHex)) }.getOrDefault(Color(0xFF63768E))
    return listOf(start, lerp(start, Color.White, .24f))
}

@Composable
fun TodoCollectionScreen(
    modifier: Modifier = Modifier,
    onStartFocus: (FocusTarget) -> Unit,
    onStartChain: (List<FocusTarget>) -> Unit,
    viewModel: TodoViewModel = hiltViewModel(),
) {
    val groups by viewModel.collections.collectAsStateWithLifecycle()
    val tasks by viewModel.items.collectAsStateWithLifecycle()
    val children by viewModel.subTodosMap.collectAsStateWithLifecycle()
    val images by viewModel.customImages.collectAsStateWithLifecycle()
    val durations by viewModel.durations.collectAsStateWithLifecycle()
    val photos = remember(images) { images.associateBy { "custom:${it.id}" } }
    val unfiled = remember { TodoCollectionEntity(id = UNFILED, name = "未分类待办", colorHex = "#65788F", iconKey = "star") }
    val all = remember(groups) { listOf(unfiled) + groups }
    val byGroup = remember(tasks, groups) {
        val ids = groups.map { it.id }.toSet()
        tasks.groupBy { it.collectionId?.takeIf(ids::contains) ?: UNFILED }
    }
    val boardState = rememberLazyListState()
    var collapsed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberTodoDraft<TodoCollectionEntity?>(null)
    var creating by rememberSaveable { mutableStateOf(false) }
    val current = all.find { it.id == selectedId }
    fun manage(group: TodoCollectionEntity) {
        creating = false
        editing = group
    }
    BackHandler(enabled = current != null) { selectedId = null }
    Column(modifier.fillMaxSize()) {
        if (current != null) {
            val list = byGroup[current.id].orEmpty()
            val counts = remember(list, children) { countTaskUnits(list, children) }
            val pending = remember(list, children) { expandPendingFocusTargets(list, children) }
            TodoList(list, current.id.takeUnless { it == UNFILED }, viewModel, onStartFocus, onStartChain) { add ->
                Box {
                    TodoCover(current.colors(), photos[current.backgroundPosterKey])
                    TomatoHeaderBar(current.name, "${counts.pending} 项待完成 · 共 ${counts.total} 项",
                        onBack = { selectedId = null }, gradient = listOf(Color.Transparent, Color.Transparent)) {
                        TodoViewMenu(viewModel)
                        if (current.id != UNFILED) TomatoIcon(Icons.Rounded.MoreHoriz, "管理待办集") { manage(current) }
                        TomatoIcon(Icons.Rounded.Add, "在此集新增待办", add)
                    }
                }
                if (pending.isNotEmpty()) {
                    TomatoSurfaceCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                        onClick = { onStartChain(pending) }) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp),
                            Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Icon(Icons.Rounded.PlayCircle, null, tint = BananaTheme.colors.accent)
                            Text("连续专注", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Text("全部 ${pending.size} 项待办", fontSize = 13.sp, color = BananaTheme.colors.textSecondary)
                            Icon(Icons.Rounded.ChevronRight, null, tint = BananaTheme.colors.textMuted)
                        }
                    }
                }
            }
        } else {
            TomatoHeaderBar("待办集", "${groups.size} 个自建待办集") {
                TomatoIcon(Icons.Rounded.Add, "新建待办集") {
                    creating = true
                    editing = TodoCollectionEntity(name = "", colorHex = TodoCardPresets[groups.size % TodoCardPresets.size].hex(),
                        iconKey = "book")
                }
            }
            LazyColumn(state = boardState, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(all, key = { it.id }) { group ->
                    val list = byGroup[group.id].orEmpty()
                    val counts = remember(list, children) { countTaskUnits(list, children) }
                    val pending = remember(list, children) { expandPendingFocusTargets(list, children) }
                    val expanded = group.id !in collapsed
                    CollectionBoardCard(group, photos[group.backgroundPosterKey], counts.total, pending, children, durations, expanded,
                        open = { selectedId = group.id }, manage = { manage(group) },
                        togglePreview = { collapsed = if (expanded) collapsed + group.id else collapsed - group.id },
                        toggleTask = { target ->
                            if (target.subTodo != null) viewModel.toggleSubTodo(target.subTodo) else viewModel.toggle(target.task)
                        }, start = onStartFocus, startChain = { onStartChain(pending) })
                }
            }
        }
    }
    editing?.let { item ->
        key(item.id) {
            CollectionEditor(item, creating, images, update = { editing = it }, dismiss = { editing = null },
                save = {
                    viewModel.saveCollection(item.copy(name = item.name.trim()))
                    editing = null
                }, remove = {
                    viewModel.removeCollection(item)
                    if (selectedId == item.id) selectedId = null
                    collapsed = collapsed - item.id
                    editing = null
                })
        }
    }
}

@Composable
private fun CollectionBoardCard(
    group: TodoCollectionEntity, photo: CustomMediaAssetEntity?, total: Int, pending: List<FocusTarget>,
    children: Map<String, List<SubTodoItemEntity>>, durations: TaskDurations, expanded: Boolean,
    open: () -> Unit, manage: () -> Unit, togglePreview: () -> Unit,
    toggleTask: (FocusTarget) -> Unit, start: (FocusTarget) -> Unit, startChain: () -> Unit,
) {
    val c = BananaTheme.colors
    val summary = when {
        total == 0 -> "暂无待办 · 进入后点 ＋ 添加"
        pending.isEmpty() -> "全部完成 · 共 $total 项"
        else -> "${pending.size} 项待完成 · 共 $total 项"
    }
    TomatoSurfaceCard {
        Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "查看待办集详情", onClick = open)) {
            TodoCover(group.colors(), photo)
            Row(Modifier.fillMaxWidth().heightIn(min = 98.dp).padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                CollectionIcon(group.iconKey)
                Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(group.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Rounded.ChevronRight, "查看全部", Modifier.size(20.dp), Color.White)
                    }
                    Text(summary, fontSize = 12.sp, color = Color.White.copy(.95f))
                }
                if (group.id != UNFILED) CompositionLocalProvider(LocalContentColor provides Color.White) {
                    TomatoIcon(Icons.Rounded.MoreHoriz, "管理${group.name}", manage)
                }
            }
        }
        if (pending.isNotEmpty()) {
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    pending.take(PREVIEW_LIMIT).forEach { target ->
                        key(target.key) {
                            val task = target.task
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                                TodoCheck(false, target.displayTitle) { toggleTask(target) }
                                if (task.isPinned) Icon(Icons.Rounded.PushPin, "已置顶", Modifier.padding(end = 4.dp).size(15.dp), c.accent)
                                val timer = when (task.timingMode) {
                                    "COUNTUP" -> "正计时"
                                    "NO_TIMER" -> "不计时"
                                    else -> "${task.defaultDurationMinutes} 分钟"
                                }
                                val elapsed = target.subTodo?.let { durations.progress(task.id, it).label() }
                                    ?: durations.progress(task, children[task.id].orEmpty()).label()
                                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                    Text(target.displayTitle, color = c.textPrimary, fontSize = 15.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("$timer · 已专注 $elapsed", color = c.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                                }
                                IconButton(onClick = { start(target) }) {
                                    Icon(Icons.Rounded.PlayCircle, "开始专注：${target.displayTitle}", tint = c.accent)
                                }
                            }
                        }
                    }
                    if (pending.size > PREVIEW_LIMIT) {
                        TextButton(onClick = open, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text("还有 ${pending.size - PREVIEW_LIMIT} 项待完成 · 查看全部")
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = c.cardBorder)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = togglePreview) {
                    Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null,
                        Modifier.size(20.dp), c.textSecondary)
                    Text(if (expanded) "收起预览" else "展开预览", color = c.textSecondary, fontSize = 13.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = startChain) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                    Text("连续专注 · ${pending.size} 项", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun CollectionIcon(iconKey: String) {
    Box(Modifier.size(44.dp).background(Color.White.copy(.18f), CircleShape), Alignment.Center) {
        Icon(CollectionIconOptions[iconKey]?.first ?: Icons.Rounded.Folder, null, tint = Color.White)
    }
}

@Composable
private fun CollectionEditor(
    item: TodoCollectionEntity, creating: Boolean, images: List<CustomMediaAssetEntity>, update: (TodoCollectionEntity) -> Unit,
    dismiss: () -> Unit, save: () -> Unit, remove: () -> Unit,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val c = BananaTheme.colors
    val originalName = rememberSaveable { item.name }
    TomatoBottomSheet(if (creating) "新建待办集" else "管理待办集", dismiss) {
        if (confirming) {
            Text("删除「$originalName」后，里面的待办会移到「未分类待办」。")
            TomatoDangerButton("确认删除待办集", remove)
            TomatoSecondaryButton("取消") { confirming = false }
        } else {
            Box(Modifier.fillMaxWidth().clip(CardShape)) {
                TodoCover(item.colors(), images.firstOrNull { "custom:${it.id}" == item.backgroundPosterKey })
                Row(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    CollectionIcon(item.iconKey)
                    Text(item.name.ifBlank { "待办集封面" }, color = Color.White, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            TomatoInputField(item.name, { update(item.copy(name = it)) }, "待办集名称")
            Text("封面颜色", color = c.textSecondary)
            val selected = TodoCardPresets.find { it.hex().equals(item.colorHex, true) }
            CardSwatches(selected.takeUnless { item.backgroundPosterKey?.startsWith("custom:") == true }) {
                update(item.copy(colorHex = it.hex(), backgroundPosterKey = null))
            }
            TodoPhotoPicker(images, item.backgroundPosterKey) { update(item.copy(backgroundPosterKey = it)) }
            Text("图标", color = c.textSecondary)
            CollectionIconOptions.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                    row.forEach { (key, option) ->
                        val active = key == item.iconKey
                        Box(Modifier.size(48.dp).clip(CircleShape).background(if (active) c.accentSoft else c.subtleFill)
                            .selectable(active) { update(item.copy(iconKey = key)) }, Alignment.Center) {
                            Icon(option.first, option.second, tint = if (active) c.accent else c.textSecondary)
                        }
                    }
                }
            }
            TomatoPrimaryButton("保存待办集", enabled = item.name.isNotBlank(), onClick = save)
            if (!creating) TomatoDangerButton("删除待办集") { confirming = true }
        }
    }
}
