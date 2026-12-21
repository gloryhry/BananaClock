package com.bananaclock.app.feature.studyroom

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.data.local.entity.StudyRoomMemberEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val wallTime = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
private val roomTabs = listOf("自习座位", "留言墙", "今日榜", "总榜")

@Composable
fun StudyRoomScreen(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onStartFocus: () -> Unit,
    viewModel: StudyRoomViewModel = hiltViewModel(),
) {
    val rooms by viewModel.rooms.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedId.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val selected = rooms.find { it.room.id == selectedId && it.room.isJoined }
    var category by rememberSaveable { mutableStateOf("全部") }
    val plazaState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val back: () -> Unit = { if (selectedId != null) viewModel.clearSelection() else onBack?.invoke() }
    BackHandler(selectedId != null || onBack != null, back)
    Column(modifier.fillMaxSize()) {
        if (selected == null) {
            var panel by rememberSaveable { mutableStateOf<String?>(null) }
            val visible = rooms.filter { category == "全部" || it.category == category }
            TomatoHeaderBar("自习室广场", "本地模拟 · 同桌均为虚拟成员", onBack) {
                TomatoIcon(Icons.Rounded.Key, "输入加入码") { panel = "加入自习室" }
                TomatoIcon(Icons.Rounded.Add, "创建自习室") { panel = "创建自习室" }
            }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                ChipStrip {
                    roomCategories.forEach { label ->
                        val count = if (label == "全部") rooms.size else rooms.count { it.category == label }
                        TomatoTagChip("$label $count", category == label, {
                            category = label
                            scope.launch { plazaState.scrollToItem(0) }
                        })
                    }
                }
            }
            LazyColumn(state = plazaState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    PlazaWelcome(rooms.count { it.room.isJoined }, { panel = "加入自习室" }, { panel = "创建自习室" })
                }
                if (visible.isEmpty() && rooms.isNotEmpty()) item {
                    TomatoEmptyState("还没有自定义自习室", "为自己建一间教室，定个每天的小目标。", Icons.Rounded.Groups)
                }
                items(visible, key = { it.room.id }) { classroom ->
                    RoomCard(classroom) { if (!saving) viewModel.select(classroom.room) }
                }
            }
            panel?.let { title ->
                RoomForm(title, rooms, saving, { panel = null }, viewModel)
            }
        } else {
            key(selected.room.id) { RoomDetail(selected, viewModel, saving, back, onStartFocus) }
        }
    }
    error?.let { message ->
        AlertDialog(onDismissRequest = viewModel::clearError, text = { Text(message) }, confirmButton = {
            TextButton(onClick = viewModel::clearError) { Text("知道了") }
        })
    }
}

@Composable
private fun PlazaWelcome(joined: Int, join: () -> Unit, create: () -> Unit) {
    val start = Color(0xFF993F38)
    val end = Color(0xFFBE6345)
    Column(Modifier.fillMaxWidth().clip(CardShape).background(Brush.linearGradient(listOf(start, end))).padding(17.dp),
        Arrangement.spacedBy(8.dp)) {
        Text("找个座位，一起自习", color = Color.White, style = MaterialTheme.typography.titleLarge)
        Text("已加入 $joined 间 · 专注记录来自本机计时器", color = Color.White, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            listOf("输入加入码" to join, "创建自习室" to create).forEach { (label, action) ->
                Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(Color.White.copy(.16f))
                    .clickable(role = Role.Button, onClick = action).padding(6.dp), Alignment.Center) {
                    Text(label, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun RoomCard(classroom: Classroom, enter: () -> Unit) {
    val room = classroom.room
    val c = BananaTheme.colors
    val color = TodoCardPresets[roomCategories.indexOf(classroom.category).coerceAtLeast(0)].startColor
    val ink = lerp(color, if (c.isDark) Color.White else Color.Black, if (c.isDark) .35f else .2f)
    TomatoSurfaceCard(onClick = enter) {
        Column(Modifier.padding(15.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Text(classroom.category, Modifier.background(color.copy(.14f), CircleShape).padding(10.dp, 4.dp),
                    color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(room.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.ChevronRight, if (room.isJoined) "进入教室" else "加入教室", Modifier.size(20.dp), c.textMuted)
            }
            Text(room.slogan, color = c.textSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                PulseDot(c.success, classroom.focusing > 0)
                Text("${classroom.focusing} 人专注 · ${classroom.members.size}/${room.maxMembers} 人在座", Modifier.weight(1f), fontSize = 13.sp)
                Text(if (room.isJoined) "已加入" else "加入自习", color = if (room.isJoined) c.textSecondary else c.accent,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("每日目标 ${room.targetDailyMinutes} 分钟  ·  加入码 ${room.joinCode}", fontSize = 12.sp, color = c.textSecondary)
        }
    }
}

@Composable
private fun RoomForm(title: String, rooms: List<Classroom>, saving: Boolean, dismiss: () -> Unit, vm: StudyRoomViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var slogan by rememberSaveable { mutableStateOf("今天也要专注一点") }
    var target by rememberSaveable { mutableStateOf("120") }
    val c = BananaTheme.colors
    TomatoBottomSheet(title, dismiss) {
        if (title == "加入自习室") {
            TomatoInputField(name, { name = it.trim().uppercase().take(6) }, "6 位加入码")
            val found = rooms.find { it.room.joinCode.equals(name, ignoreCase = true) }
            if (found != null) Text(found.room.name, color = c.success)
            else if (name.length == 6) Text("未找到对应的本地自习室", color = c.danger)
            else Text("仅支持这台设备上已有的自习室。", color = c.textSecondary, fontSize = 13.sp)
            TomatoPrimaryButton("加入", enabled = !saving && found != null) { vm.join(name) }
        } else {
            TomatoInputField(name, { if (it.length <= 30) name = it }, "房间名称（最多 30 字）")
            TomatoInputField(slogan, { if (it.length <= 80) slogan = it }, "学习宣言（最多 80 字）", singleLine = false)
            TomatoInputField(target, { if (it.length <= 4 && it.all(Char::isDigit)) target = it },
                "1 至 1440", label = "每日目标（分钟）", keyboardType = KeyboardType.Number)
            ChipStrip {
                listOf(45, 60, 90, 120, 180, 240).forEach { n ->
                    TomatoTagChip("$n 分钟", target == n.toString(), { target = n.toString() })
                }
            }
            val minutes = target.toIntOrNull() ?: 0
            if (minutes !in 1..1440) Text("请输入 1 至 1440 分钟", color = c.danger, fontSize = 13.sp)
            Text("房间仅保存在本机，同桌由本地模拟生成。", color = c.textSecondary, fontSize = 13.sp)
            TomatoPrimaryButton("创建并入座", enabled = !saving && name.isNotBlank() && minutes in 1..1440) {
                vm.create(name, slogan, "自定义", minutes)
            }
        }
    }
}

@Composable
private fun RoomDetail(classroom: Classroom, vm: StudyRoomViewModel, saving: Boolean, back: () -> Unit, onStartFocus: () -> Unit) {
    val room = classroom.room
    val members = classroom.members
    val currentWall by vm.wall.collectAsStateWithLifecycle()
    val wall = currentWall?.takeIf { it.roomId == room.id }
    var tab by rememberSaveable(room.id) { mutableIntStateOf(0) }
    var writing by rememberSaveable(room.id) { mutableStateOf(false) }
    val ranked = remember(members, tab) { if (tab >= 2) vm.ranking(members, total = tab == 3) else emptyList() }
    val c = BananaTheme.colors
    TomatoHeaderBar(room.name, "本地模拟 · 加入码 ${room.joinCode}", back)
    TomatoSegmentBar(roomTabs, tab, { tab = it }, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    key(tab) {
        LazyVerticalGrid(columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { RoomSummary(classroom) }
            when (tab) {
                0 -> items(members, key = { it.id }) { member ->
                    Seat(member, wall?.cheers?.get(member.id) ?: 0, saving, onStartFocus) { vm.encourage(member) }
                }
                1 -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            TomatoPrimaryButton("写留言") { writing = true }
                            Text("只有本机可见，保留最近 100 条留言和加油记录。", color = c.textSecondary, fontSize = 12.sp)
                        }
                    }
                    if (wall != null && wall.posts.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        TomatoEmptyState("留言墙还是空的", "留下今天的学习目标，或给虚拟同桌加油。", Icons.Rounded.Edit)
                    }
                    items(wall?.posts.orEmpty(), span = { GridItemSpan(maxLineSpan) }) { post -> WallCard(post) }
                }
                else -> itemsIndexed(ranked, key = { _, member -> member.id }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, member ->
                    RankingCard(index + 1, member, total = tab == 3)
                }
            }
        }
    }
    if (writing) {
        var draft by rememberSaveable { mutableStateOf("") }
        TomatoBottomSheet("写留言", { writing = false }) {
            TomatoInputField(draft, { if (it.length <= 200) draft = it }, "今天想完成什么？", singleLine = false)
            Text("${draft.length} / 200", Modifier.align(Alignment.End), color = c.textSecondary, fontSize = 12.sp)
            TomatoPrimaryButton("贴到留言墙", enabled = draft.isNotBlank() && !saving) {
                vm.post(draft) { writing = false }
            }
        }
    }
}

@Composable
private fun RoomSummary(classroom: Classroom) {
    val c = BananaTheme.colors
    val target = classroom.room.targetDailyMinutes.coerceAtLeast(1)
    val minutes = classroom.members.firstOrNull { it.isSelf }?.todayFocusMinutes ?: 0
    TomatoSurfaceCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(8.dp)) {
            Text(classroom.room.slogan, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${classroom.members.size} 人在座 · ${classroom.focusing} 人专注 · 我的今日目标 $minutes/$target 分钟",
                color = c.textSecondary, fontSize = 12.sp)
            TomatoProgress(minutes.toFloat() / target, if (minutes >= target) c.success else c.accent)
        }
    }
}

@Composable
private fun Seat(member: StudyRoomMemberEntity, cheers: Int, saving: Boolean, onStartFocus: () -> Unit, encourage: () -> Unit) {
    val c = BananaTheme.colors
    val self = member.isSelf
    val (status, color) = when (member.status) {
        "FOCUSING" -> "专注中" to c.success
        "RESTING" -> "休息中" to c.warning
        "PAUSED" -> "已暂停" to c.warning
        "FINISHED" -> "已完成" to c.success
        else -> "空闲" to c.textMuted
    }
    val action = when {
        !self -> if (cheers == 0) "加油" else "加油 $cheers"
        member.status == "IDLE" -> "开始专注"
        member.status == "FINISHED" -> "查看成果"
        member.status == "RESTING" -> "查看休息"
        else -> "返回计时"
    }
    TomatoSurfaceCard(modifier = if (self) Modifier.border(1.5.dp, c.accent, CardShape) else Modifier,
        onClick = if (self) onStartFocus else null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 7.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Desk(member)
            Text(if (self) "我的座位" else member.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                PulseDot(color, member.status == "FOCUSING")
                Text(status, color = c.textSecondary, fontSize = 12.sp, maxLines = 1)
            }
            Text(member.currentTaskTitle, Modifier.background(c.subtleFill, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
                color = c.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${member.todayFocusMinutes} 分钟", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                .background(if (self) c.headerStart else c.accentSoft)
                .then(if (self) Modifier else Modifier.clickable(enabled = !saving, role = Role.Button,
                    onClickLabel = "给${member.displayName}加油", onClick = encourage)), Alignment.Center) {
                Text(action, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (self) Color.White else c.accent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Desk(member: StudyRoomMemberEntity) {
    val active = member.status == "FOCUSING"
    val c = BananaTheme.colors
    val lamp = if (active) Color(0xFFDF9231) else c.textMuted
    Box(Modifier.fillMaxWidth().height(58.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val base = Offset(w * .15f, h * .82f)
            val elbow = Offset(w * .09f, h * .42f)
            val head = Offset(w * .23f, h * .24f)
            if (active) {
                val beam = Path().apply {
                    moveTo(head.x, head.y); lineTo(w * .55f, h * .84f); lineTo(w * .11f, h * .84f); close()
                }
                drawPath(beam, Brush.verticalGradient(listOf(Color(0xA6FFCF60), Color(0x24FFCF60))))
            }
            drawLine(lamp, base, elbow, 2.dp.toPx(), StrokeCap.Round)
            drawLine(lamp, elbow, head, 2.dp.toPx(), StrokeCap.Round)
            drawCircle(lamp, 3.dp.toPx(), elbow)
            drawRoundRect(lamp, Offset(w * .16f, h * .19f), Size(w * .19f, h * .16f), CornerRadius(3.dp.toPx()))
            drawLine(lamp, Offset(w * .08f, base.y), Offset(w * .23f, base.y), 3.dp.toPx(), StrokeCap.Round)
            drawRoundRect(if (active) Color(0xFFDAA36B) else Color(0xFFB89373), Offset(w * .02f, h * .84f),
                Size(w * .96f, h * .10f), CornerRadius(3.dp.toPx()))
        }
        Box(Modifier.padding(start = 16.dp, bottom = 5.dp)) { Avatar(member) }
    }
}

@Composable
private fun Avatar(member: StudyRoomMemberEntity) {
    val tint = if (member.isSelf) BananaTheme.colors.headerStart else TodoCardPresets[Math.floorMod(member.avatarSeed, TodoCardPresets.size)].startColor
    Box(Modifier.size(34.dp).background(lerp(tint, Color.Black, .2f), CircleShape), Alignment.Center) {
        Text(if (member.isSelf) "我" else member.displayName.take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun WallCard(post: WallPost) {
    val c = BananaTheme.colors
    TomatoSurfaceCard {
        Column(Modifier.padding(15.dp), Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(if (post.isCheer) Icons.Rounded.Favorite else Icons.Rounded.Edit, null, Modifier.size(16.dp), c.accent)
                Text(if (post.isCheer) "我的加油" else "我的留言", Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Text(Instant.ofEpochMilli(post.atMillis).atZone(ZoneId.systemDefault()).format(wallTime), color = c.textSecondary, fontSize = 12.sp)
            }
            Text(post.text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun RankingCard(rank: Int, member: StudyRoomMemberEntity, total: Boolean) {
    val c = BananaTheme.colors
    val medal = when (rank) {
        1 -> Color(0xFFAE731A)
        2 -> Color(0xFF68798F)
        3 -> Color(0xFF9E613E)
        else -> null
    }
    TomatoSurfaceCard {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(medal ?: c.subtleFill, CircleShape), Alignment.Center) {
                Text("$rank", color = if (medal != null) Color.White else c.textSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Avatar(member)
            Text(if (member.isSelf && member.displayName != "我") "我 · ${member.displayName}" else member.displayName, Modifier.weight(1f),
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${if (total) member.totalFocusMinutes else member.todayFocusMinutes} 分钟", color = c.accent, fontSize = 14.sp)
        }
    }
}
