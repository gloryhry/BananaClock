package com.bananaclock.app.feature.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bananaclock.app.BuildConfig
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.data.preferences.WebDavDestination
import com.bananaclock.app.data.preferences.webDavDestination
import com.bananaclock.app.data.preferences.webDavRequest
import com.bananaclock.app.feature.achievement.AchievementScreen
import com.bananaclock.app.feature.lock.LockScreen
import com.bananaclock.app.feature.studyroom.StudyRoomScreen
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class Page { HOME, STUDY_ROOM, LOCK, ACHIEVEMENTS, WEBDAV, MEDIA }
private enum class Sheet(val title: String) {
    ACCOUNT("编辑个人名片"), THEME("外观与导航"), WIDGET("桌面小组件"),
    FOCUS("专注与休息偏好"), BACKUP("本地备份与导出"), ABOUT("关于 BananaClock")
}
private data class Tool(val name: String, val icon: ImageVector, val color: Color, val page: Page?)
private val tools = listOf(
    Tool("自习室", Icons.Rounded.Groups, Color(0xFFE9754F), Page.STUDY_ROOM),
    Tool("学霸模式", Icons.Rounded.Lock, Color(0xFF6378DA), Page.LOCK),
    Tool("翻页时钟", Icons.Rounded.AccessTime, Color(0xFF2AA694), null),
    Tool("成就徽章", Icons.Rounded.EmojiEvents, Color(0xFFE6A33D), Page.ACHIEVEMENTS),
)
private val modes = listOf("SYSTEM", "LIGHT", "DARK")
private val modeNames = listOf("跟随系统", "浅色", "深色")

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onFlipClockVisibleChange: (Boolean) -> Unit = {},
    onStartFocus: () -> Unit = {},
    onOpenPlan: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var panel by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var csv by rememberSaveable { mutableStateOf("focus") }
    var returnToAppearance by rememberSaveable { mutableStateOf(false) }
    val exportArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(viewModel::exportArchive) }
    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(viewModel::importArchive) }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(viewModel::exportJson) }
    val importJson = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(viewModel::importJson) }
    val exportCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { uri -> viewModel.exportCsv(uri, csv) } }
    val importAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> viewModel.importMedia(uri, "AUDIO") } }
    val importImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> viewModel.importMedia(uri, "IMAGE") } }
    val back = {
        if (page == Page.MEDIA && returnToAppearance) panel = Sheet.THEME
        returnToAppearance = false
        page = Page.HOME
    }
    BackHandler(page != Page.HOME, back)
    LaunchedEffect(status) {
        if (status.isNotBlank()) {
            delay(3600)
            viewModel.clearStatus(status)
        }
    }
    Box(modifier.fillMaxSize()) {
        when (page) {
            Page.STUDY_ROOM -> StudyRoomScreen(onBack = back, onStartFocus = onStartFocus)
            Page.LOCK -> LockScreen(onBack = back, onFlipClockVisibleChange = onFlipClockVisibleChange)
            Page.ACHIEVEMENTS -> AchievementScreen(back)
            Page.WEBDAV -> WebDav(settings, viewModel, back)
            Page.MEDIA -> MediaLibrary(
                settings, viewModel, back,
                importImage = { importImage.launch(arrayOf("image/*")) },
                importAudio = { importAudio.launch(arrayOf("audio/*")) },
            )
            Page.HOME -> ProfileHome(settings, { panel = it }, { page = it }, { onFlipClockVisibleChange(true) }, onOpenPlan)
        }
        if (panel == null && status.isNotBlank()) {
            TomatoToastBanner(status, Modifier.align(Alignment.BottomCenter).padding(16.dp))
        }
    }
    TransferDialog(viewModel)
    panel?.let { sheet ->
        TomatoBottomSheet(sheet.title, { panel = null }) {
            if (status.isNotBlank()) TomatoToastBanner(status)
            when (sheet) {
                Sheet.ACCOUNT -> {
                    var name by rememberSaveable { mutableStateOf(settings.nickname) }
                    var motto by rememberSaveable { mutableStateOf(settings.studyMotto) }
                    TomatoInputField(name, { name = it.take(50) }, "昵称", "昵称")
                    TomatoInputField(motto, { motto = it.take(120) }, "学习宣言", "学习宣言", singleLine = false)
                    TomatoPrimaryButton("保存名片", enabled = name.isNotBlank()) {
                        viewModel.setNickname(name.trim()); viewModel.setMotto(motto.trim()); panel = null
                    }
                }
                Sheet.THEME -> AppearanceSettings(settings, viewModel) {
                    panel = null
                    returnToAppearance = true
                    page = Page.MEDIA
                }
                Sheet.WIDGET -> WidgetSettings(settings, viewModel) { panel = null }
                Sheet.FOCUS -> {
                    SettingSlider("默认专注", settings.defaultFocusMinutes, 5..120, 5, "分钟", viewModel::setFocusMinutes)
                    SettingSlider("默认休息", settings.defaultBreakMinutes, 1..30, 1, "分钟", viewModel::setBreakMinutes)
                    SwitchRow("自动开始休息", settings.autoStartBreak, viewModel::setAutoBreak)
                    SwitchRow("午夜模式", settings.midnightMode, viewModel::setMidnightMode)
                    if (settings.midnightMode) {
                        Text("新一天的起点", color = BananaTheme.colors.textSecondary)
                        ChipStrip {
                            listOf(180, 240, 300).forEach { minutes ->
                                TomatoTagChip("${minutes / 60}:00", settings.midnightCutoffMinutes == minutes, { viewModel.setMidnightCutoff(minutes) })
                            }
                        }
                    }
                }
                Sheet.BACKUP -> {
                    var confirmExport by rememberSaveable { mutableStateOf(false) }
                    Text("完整备份 · ZIP", style = MaterialTheme.typography.titleMedium)
                    Text("合并业务数据和媒体库，保留较新的编辑和删除。仅恢复可信备份；账号密码、设备偏好和播放状态不会迁移。",
                        color = BananaTheme.colors.textSecondary)
                    TomatoPrimaryButton("导出完整备份（含图片和音频）") { confirmExport = true }
                    if (confirmExport) MediaConfirmation(viewModel, onDismiss = { confirmExport = false }) {
                        confirmExport = false
                        panel = null
                        exportArchive.launch("BananaClock-backup-${LocalDate.now()}.zip")
                    }
                    TomatoSecondaryButton("从完整备份恢复") {
                        panel = null
                        importArchive.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                    }
                    HorizontalDivider()
                    Text("纯数据备份 · JSON（不含媒体）", style = MaterialTheme.typography.titleMedium)
                    TomatoSecondaryButton("导出 JSON 数据备份") { panel = null; exportJson.launch("BananaClock-backup.json") }
                    TomatoSecondaryButton("从 JSON 数据备份合并恢复") { panel = null; importJson.launch(arrayOf("application/json", "text/*")) }
                    HorizontalDivider()
                    TomatoSegmentBar(listOf("专注记录", "待办列表"), if (csv == "focus") 0 else 1, { csv = if (it == 0) "focus" else "todo" })
                    TomatoSecondaryButton("导出 CSV") { panel = null; exportCsv.launch("BananaClock-$csv.csv") }
                }
                Sheet.ABOUT -> {
                    Text("香蕉时钟  ·  ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
                    Text("所有功能免费开放，无广告。自习室使用本地模拟数据，不连接真实同桌。")
                    Text("学霸模式依赖使用情况访问和悬浮窗权限，仅用于提醒，并非系统级强制锁机。", color = BananaTheme.colors.textSecondary)
                    HorizontalDivider()
                    Text("应用更新", style = MaterialTheme.typography.titleMedium)
                    Text("从 BananaClock 官方 GitHub Releases 检查并下载；安装由 Android 系统确认。", color = BananaTheme.colors.textSecondary)
                    SwitchRow("每日自动检查更新", settings.updateAutoCheck, viewModel::setUpdateAutoCheck)
                    SwitchRow("仅非计费网络自动下载", settings.updateAutoDownload, viewModel::setUpdateAutoDownload)
                    if (settings.updateLastTag.isNotBlank()) {
                        Text("后台发现 ${settings.updateLastTag}。打开后可检查并继续安装。", color = BananaTheme.colors.accent)
                    }
                    val update by viewModel.update.collectAsStateWithLifecycle()
                    val updateBusy by viewModel.updateBusy.collectAsStateWithLifecycle()
                    TomatoSecondaryButton(if (updateBusy) "正在检查/下载…" else "检查更新", enabled = !updateBusy) { viewModel.checkForUpdate() }
                    if (update != null) {
                        Text("发现版本 ${update!!.tag}", color = BananaTheme.colors.accent)
                        TomatoPrimaryButton("下载并安装", enabled = !updateBusy) { viewModel.downloadAndInstall() }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHome(
    settings: UserSettings, open: (Sheet) -> Unit, navigate: (Page) -> Unit,
    clock: () -> Unit, onOpenPlan: () -> Unit,
) {
    val c = BananaTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(c.headerStart, c.headerEnd)))
            .statusBarsPadding().clickable { open(Sheet.ACCOUNT) }.padding(22.dp, 18.dp, 22.dp, 36.dp), Arrangement.spacedBy(18.dp)) {
            Text("我的", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(62.dp).background(Color.White.copy(.2f), CircleShape).border(1.dp, Color.White.copy(.65f), CircleShape), Alignment.Center) {
                    Text(settings.nickname.take(1).ifBlank { "蕉" }, color = Color.White, style = MaterialTheme.typography.headlineMedium)
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Text(settings.nickname, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(settings.studyMotto, color = Color.White.copy(.9f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Rounded.Edit, "编辑个人名片", Modifier.size(19.dp), Color.White)
            }
        }
        Column(Modifier.offset(y = (-17).dp).padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp)) {
            TomatoSurfaceCard {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    tools.forEach { tool ->
                        Column(Modifier.weight(1f).clickable { tool.page?.let(navigate) ?: clock() }.padding(vertical = 10.dp),
                            Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally) {
                            Box(Modifier.size(44.dp).background(tool.color.copy(.13f), CardShape), Alignment.Center) {
                                Icon(tool.icon, null, tint = tool.color)
                            }
                            Text(tool.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                if (!settings.showFuturePaperTab) {
                    HorizontalDivider(color = c.cardBorder)
                    TomatoSettingRow(Icons.Rounded.CalendarMonth, "未来纸", tint = c.accent, onClick = onOpenPlan)
                }
            }
            TomatoSurfaceCard {
                val theme = c.palette.label + " · " + modeNames.getOrElse(modes.indexOf(settings.themeMode)) { "跟随系统" }
                TomatoSettingRow(Icons.Rounded.Palette, Sheet.THEME.title, theme) { open(Sheet.THEME) }
                DividerLine()
                val widget = TomatoThemePresets.find { it.key == settings.widgetColor }
                TomatoSettingRow(Icons.Rounded.Widgets, Sheet.WIDGET.title,
                    "${widget?.label ?: "跟随主题"} · ${settings.widgetOpacity}%", tint = widget?.start ?: c.accent) { open(Sheet.WIDGET) }
                DividerLine()
                TomatoSettingRow(Icons.Rounded.PhotoLibrary, "本地媒体库", "图片与音频", tint = Color(0xFF29A692)) { navigate(Page.MEDIA) }
            }
            TomatoSurfaceCard {
                TomatoSettingRow(Icons.Rounded.Timer, Sheet.FOCUS.title, "${settings.defaultFocusMinutes}分 / ${settings.defaultBreakMinutes}分") { open(Sheet.FOCUS) }
            }
            TomatoSurfaceCard {
                TomatoSettingRow(Icons.Rounded.SettingsBackupRestore, Sheet.BACKUP.title, tint = Color(0xFF29A692)) { open(Sheet.BACKUP) }
                DividerLine()
                val syncStatus = when {
                    settings.webDavSyncError.isNotBlank() -> "同步异常，点此查看"
                    settings.webDavRequest == null -> "已暂停"
                    settings.autoSync -> "自动同步中"
                    else -> null
                }
                TomatoSettingRow(Icons.Rounded.Sync, "WebDAV 云同步", syncStatus, tint = Color(0xFF6378DA)) { navigate(Page.WEBDAV) }
            }
            TomatoSurfaceCard { TomatoSettingRow(Icons.Rounded.Info, Sheet.ABOUT.title, BuildConfig.VERSION_NAME, tint = c.textSecondary) { open(Sheet.ABOUT) } }
        }
    }
}

@Composable
private fun AppearanceSettings(settings: UserSettings, vm: SettingsViewModel, openLibrary: () -> Unit) {
    val c = BananaTheme.colors
    val media by vm.media.collectAsStateWithLifecycle()
    val images = remember(media) { media.filter { it.asset.type == "IMAGE" && it.file != null } }
    val selectedImage = images.find { it.wallpaperKey == settings.homeWallpaperPreset }
    val wallpaper = settings.homeWallpaperPreset.takeUnless { it.startsWith("custom:") && selectedImage == null } ?: "none"
    TomatoSegmentBar(modeNames, modes.indexOf(settings.themeMode).coerceAtLeast(0), { vm.setThemeMode(modes[it]) })
    PalettePicker(settings.themePalette, vm::setPalette)

    HorizontalDivider(color = c.cardBorder)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("首页壁纸", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = openLibrary) {
            Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp))
            Spacer(Modifier.width(5.dp))
            Text(if (images.isEmpty()) "导入本地图片" else "管理本地图片")
        }
    }
    LazyRow(Modifier.fillMaxWidth().selectableGroup(),
        state = rememberLazyListState(HomeWallpaperPresets.indexOfFirst { it.key == wallpaper }.coerceAtLeast(0)),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(HomeWallpaperPresets, key = { it.key }) { preset ->
            WallpaperChoice(preset.label, wallpaper == preset.key, { vm.setHomeWallpaper(preset.key) }) {
                HomeWallpaperBackdrop(preset.key, null, Modifier.fillMaxSize())
            }
        }
    }
    if (images.isNotEmpty()) {
        LazyRow(Modifier.fillMaxWidth().selectableGroup(),
            state = rememberLazyListState(images.indexOfFirst { it.wallpaperKey == wallpaper }.coerceAtLeast(0)),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(images, key = { it.asset.id }) { image ->
                WallpaperChoice(image.asset.displayName, wallpaper == image.wallpaperKey, { vm.setHomeWallpaper(image.wallpaperKey) }) {
                    MediaThumbnail(image, Modifier.fillMaxSize())
                }
            }
        }
    }
    SettingSlider("卡片不透明度", settings.cardOpacity, 70..100, 1, "%", vm::setCardOpacity) { opacity ->
        Box(Modifier.fillMaxWidth().clip(CardShape).border(1.dp, c.cardBorder, CardShape)) {
            HomeWallpaperBackdrop(wallpaper, selectedImage?.file, Modifier.matchParentSize())
            Row(Modifier.fillMaxWidth().padding(16.dp).background(c.cardSurface.copy(alpha = opacity / 100f), CardShape)
                .padding(14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(Icons.Rounded.Timer, null, tint = c.accent)
                Text("默认专注", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Text("${settings.defaultFocusMinutes} 分钟", color = c.accent)
            }
        }
    }
    HorizontalDivider(color = c.cardBorder)
    Text("底部导航", style = MaterialTheme.typography.titleMedium)
    SwitchRow("未来纸", settings.showFuturePaperTab, vm::setShowFuturePaperTab)
    SwitchRow("自习室", settings.showStudyRoomTab, vm::setShowStudyRoomTab)
    Text("隐藏后仍可从「我的」进入，不影响已有数据。", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
}

@Composable
private fun PalettePicker(selectedKey: String, onSelect: (String) -> Unit) {
    val c = BananaTheme.colors
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TomatoThemePresets.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { preset ->
                    val chosen = selectedKey == preset.key
                    Column(Modifier.weight(1f).clip(CardShape)
                        .background(if (chosen) preset.start.copy(alpha = if (c.isDark) .18f else .11f) else Color.Transparent)
                        .selectable(chosen, role = Role.RadioButton) { onSelect(preset.key) }
                        .padding(vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                        Box(Modifier.size(36.dp).background(Brush.linearGradient(listOf(preset.start, preset.end)), CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (chosen) Icon(Icons.Rounded.Check, null, Modifier.size(22.dp), Color.White)
                        }
                        Text(preset.label, fontSize = 13.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

@Composable
private fun WallpaperChoice(label: String, chosen: Boolean, onSelect: () -> Unit, content: @Composable () -> Unit) {
    val c = BananaTheme.colors
    Column(Modifier.width(92.dp).clip(CardShape).selectable(chosen, role = Role.RadioButton, onClick = onSelect),
        Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(76.dp).clip(CardShape)
            .border(if (chosen) 2.dp else 1.dp, if (chosen) c.accent else c.cardBorder, CardShape)) {
            content()
            if (chosen) Icon(Icons.Rounded.Check, null, Modifier.align(Alignment.TopEnd).padding(6.dp)
                .background(c.accent, CircleShape).size(21.dp).padding(3.dp), tint = Color.White)
        }
        Text(label, fontSize = 12.sp, color = if (chosen) c.accent else c.textSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun WidgetSettings(settings: UserSettings, vm: SettingsViewModel, dismiss: () -> Unit) {
    val c = BananaTheme.colors
    val independent = TomatoThemePresets.find { it.key == settings.widgetColor }
    val palette = independent ?: c.palette
    TomatoSegmentBar(listOf("跟随主题", "独立配色"), if (independent == null) 0 else 1, { index ->
        vm.setWidgetColor(if (index == 0) "follow" else palette.key)
    })
    if (independent != null) PalettePicker(independent.key, vm::setWidgetColor)
    else Text("当前使用${palette.label}，更换应用主题时会一起更新。", color = c.textSecondary, fontSize = 13.sp)
    Text("小组件预览 · ${palette.label}", style = MaterialTheme.typography.titleMedium)
    val colors = remember(c.isDark, palette) { TomatoColors(c.isDark, palette) }
    val ink = if (colors.isDark) colors.accent else lerp(colors.accent, colors.textPrimary, .32f)
    val surface = lerp(colors.cardSurface, colors.accent, if (colors.isDark) .07f else .045f)
    val minutes = settings.defaultFocusMinutes.coerceIn(1, 180)
    SettingSlider("背景不透明度", settings.widgetOpacity, 10..100, 1, "%", vm::setWidgetOpacity) { opacity ->
        Box(Modifier.fillMaxWidth().clip(CardShape).background(Brush.linearGradient(listOf(
            lerp(c.pageBackground, palette.start, .38f), c.subtleFill, lerp(c.pageBackground, palette.end, .55f),
        ))).padding(18.dp)) {
            Column(Modifier.fillMaxWidth().background(surface.copy(alpha = opacity / 100f), RoundedCornerShape(20.dp))
                .padding(horizontal = 15.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(4.dp, 14.dp).background(colors.accent, CircleShape))
                    Text("快捷番茄", Modifier.weight(1f), color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("▶ 开始", color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Text("${minutes.toString().padStart(2, '0')}:00", color = ink, style = MaterialTheme.typography.headlineMedium)
                Text("自由专注 · $minutes 分钟", color = colors.textSecondary, fontSize = 13.sp)
            }
        }
    }
    TomatoPrimaryButton("刷新小组件") { vm.refreshWidgets(); dismiss() }
}

@Composable
private fun MediaLibrary(
    settings: UserSettings, vm: SettingsViewModel, back: () -> Unit,
    importImage: () -> Unit, importAudio: () -> Unit,
) {
    val c = BananaTheme.colors
    val media by vm.media.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val images = remember(media) { media.filter { it.asset.type == "IMAGE" } }
    val audio = remember(media) { media.filter { it.asset.type == "AUDIO" } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val showingImages = tab == 0
    val entries = if (showingImages) images else audio
    Column(Modifier.fillMaxSize()) {
        TomatoHeaderBar("本地媒体库", "只管理应用内副本，不会改动原文件", back)
        TomatoSegmentBar(listOf("图片 · ${images.size}", "音频 · ${audio.size}"), tab, { tab = it },
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        key(tab) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    TomatoPrimaryButton(
                        label = when {
                            importing -> "正在导入…"
                            showingImages -> "导入背景图片"
                            else -> "导入本地音频"
                        },
                        enabled = !importing, onClick = if (showingImages) importImage else importAudio,
                    )
                }
                if (entries.isEmpty()) {
                    item {
                        if (showingImages) TomatoEmptyState("还没有图片", "导入后可设为首页壁纸，也可在专注页切换背景。", Icons.Rounded.PhotoLibrary)
                        else TomatoEmptyState("还没有音频", "从设备中选择音频，保存一份本地副本。", Icons.Rounded.MusicNote)
                    }
                }
                items(entries, key = { it.asset.id }) { item ->
                    MediaRow(item, settings.homeWallpaperPreset == item.wallpaperKey,
                        setWallpaper = vm::setHomeWallpaper, remove = { deleteId = item.asset.id })
                }
            }
        }
    }
    media.find { it.asset.id == deleteId }?.let { target ->
        val active = settings.homeWallpaperPreset == target.wallpaperKey
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("从媒体库删除？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(target.asset.displayName, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (target.file == null) "本机副本缺失，仅移除这条记录。" else "仅移除应用内的副本，设备中的原文件会保留。")
                    Text("媒体同步会传递删除标记，但不会擦除 WebDAV 服务器上的原件。")
                    if (active) Text("首页壁纸将恢复为「纯净」。", color = c.accent)
                }
            },
            confirmButton = {
                TextButton(onClick = { deleteId = null; vm.deleteMedia(target.asset.id) }) { Text("删除", color = c.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun MediaRow(item: LibraryItem, active: Boolean, setWallpaper: (String) -> Unit, remove: () -> Unit) {
    val c = BananaTheme.colors
    val asset = item.asset
    TomatoSurfaceCard {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            MediaThumbnail(item, Modifier.size(60.dp).clip(RoundedCornerShape(12.dp)))
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(asset.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                when {
                    item.file == null -> Text("本机副本缺失，可删除记录或重新导入", color = c.textSecondary, fontSize = 12.sp)
                    asset.type == "IMAGE" -> TomatoTagChip(if (active) "取消首页壁纸" else "设为首页壁纸", active, {
                        setWallpaper(if (active) "none" else item.wallpaperKey)
                    })
                    else -> {
                        val duration = asset.durationMillis?.let { millis ->
                            val seconds = millis.coerceAtLeast(0L) / 1000
                            " · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
                        }.orEmpty()
                        Text("本地音频$duration", color = c.textSecondary, fontSize = 12.sp)
                    }
                }
            }
            CompositionLocalProvider(LocalContentColor provides c.danger) {
                TomatoIcon(Icons.Rounded.DeleteOutline, "删除${asset.displayName}", remove)
            }
        }
    }
}

@Composable
private fun MediaThumbnail(item: LibraryItem, modifier: Modifier) {
    val c = BananaTheme.colors
    val audio = item.asset.type == "AUDIO"
    val model: Any? = if (audio) {
        val cover by produceState<ByteArray?>(null, item.file) { value = item.audioCover() }
        cover
    } else item.file
    var failed by remember(model) { mutableStateOf(false) }
    Box(modifier.background(c.subtleFill), contentAlignment = Alignment.Center) {
        if (model == null || failed) {
            Icon(if (audio) Icons.Rounded.MusicNote else Icons.Rounded.BrokenImage, null, tint = c.accent)
        } else {
            AsyncImage(model, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, onError = { failed = true })
        }
    }
}

@Composable
private fun DividerLine() = HorizontalDivider(Modifier.padding(start = 58.dp, end = 14.dp), thickness = .5.dp)

@Composable
private fun SwitchRow(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); TomatoSwitch(value, label, change)
    }
}

@Composable
private fun SettingSlider(
    label: String, current: Int, range: IntRange, step: Int, suffix: String, save: (Int) -> Unit,
    preview: (@Composable (Int) -> Unit)? = null,
) {
    var value by remember(current) { mutableIntStateOf(current.coerceIn(range)) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        preview?.invoke(value)
        Text("$label · $value $suffix", style = MaterialTheme.typography.titleMedium)
        TomatoSlider(value.toFloat(), { value = it.roundToInt() }, valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first) / step - 1, onValueChangeFinished = { save(value) })
    }
}

@Composable
private fun WebDav(settings: UserSettings, vm: SettingsViewModel, back: () -> Unit) {
    var password by remember { mutableStateOf("") }
    val target = settings.webDavDestination
    val request = settings.webDavRequest
    var confirmMedia by remember(target) { mutableStateOf(false) }
    if (confirmMedia) MediaConfirmation(vm, target, onDismiss = { confirmMedia = false }) {
        confirmMedia = false
        vm.setMediaSync(target, enabled = true)
    }
    Column(Modifier.fillMaxSize()) {
        TomatoHeaderBar("WebDAV 云同步", onBack = back)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(PagePadding)) {
            TomatoSurfaceCard {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    Text("请填写最终 HTTPS 地址。服务器须支持强 ETag 和条件写入。修改地址、账号或目录会关闭自动同步并清除媒体授权。",
                        style = MaterialTheme.typography.bodySmall, color = BananaTheme.colors.textSecondary)
                    TomatoInputField(settings.webDavUrl, vm::setWebDavUrl, "https://", "服务器 URL")
                    TomatoInputField(settings.webDavUsername, vm::setWebDavUsername, "用户名", "账号")
                    TomatoInputField(password, { password = it }, "输入应用密码", "应用密码", password = true)
                    TomatoSecondaryButton("加密保存密码", enabled = password.isNotEmpty()) { vm.savePassword(password); password = "" }
                    TomatoInputField(settings.webDavPath, vm::setWebDavPath, "/BananaClock/", "同步目录")
                    SwitchRow("同步图片和音频", request?.includeMedia == true) { enabled ->
                        if (enabled) confirmMedia = true else vm.setMediaSync(target, enabled = false)
                    }
                    val modeHint = when (request?.includeMedia) {
                        true -> "已授权同步原件。关闭后会暂停该目录同步，不删除远端文件。"
                        false -> "仅同步业务数据。若目录已包含媒体，请先开启媒体同步。"
                        null -> "此目录同步已暂停，不会降级或删除远端文件。请重新授权，或改用新的纯数据目录。"
                    }
                    Text(modeHint, style = MaterialTheme.typography.bodySmall, color = BananaTheme.colors.textSecondary)
                    if (request != null) SwitchRow("每 15 分钟自动同步", settings.autoSync, vm::setAutoSync)
                    if (settings.webDavSyncError.isNotBlank()) {
                        Text("自动同步已暂停：${settings.webDavSyncError}。请修正后点「立即同步」重试。", color = BananaTheme.colors.danger)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TomatoSecondaryButton("测试连接", Modifier.weight(1f), onClick = vm::testWebDav)
                        TomatoPrimaryButton("立即同步", Modifier.weight(1f), enabled = request != null) {
                            request?.let(vm::syncNow)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaConfirmation(
    vm: SettingsViewModel,
    target: WebDavDestination? = null,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val summary by vm.mediaSummary.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (target == null) "导出完整备份？" else "允许同步媒体原件？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                if (target != null) Text("服务器：${target.url}\n账号：${target.username}\n目录：${target.path}")
                Text(summary ?: "正在统计媒体…", fontWeight = FontWeight.Medium)
                Text("包含图片、音频原件和内嵌信息（如拍摄位置），应用不另加密。单个文件上限 100 MiB，去重后媒体总量上限 1 GiB。")
                if (target == null) {
                    Text("请妥善保管 ZIP，预留暂存空间，并选择新文件以免覆盖旧备份。")
                } else {
                    Text("手动和自动同步均可上传原件。HTTPS 只保护传输，不保证服务器存储加密。删除媒体后，服务器仍可能保留原件并占用空间。")
                    Text("该目录将升级为 v2，v0.2.3 等旧版无法继续同步。请先升级其他设备。关闭媒体同步将暂停此目录，不会降级。")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = summary != null, onClick = onConfirm) { Text(if (target == null) "选择保存位置" else "同意并开启") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun TransferDialog(vm: SettingsViewModel) {
    val progress by vm.transferProgress.collectAsStateWithLifecycle()
    val result by vm.transferResult.collectAsStateWithLifecycle()
    val message = progress ?: result ?: return
    val busy = progress != null
    AlertDialog(
        onDismissRequest = { if (!busy) vm.dismissTransferResult() },
        title = { Text(if (busy) "正在处理" else "操作结果") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(message)
            }
        },
        confirmButton = {
            if (busy) TextButton(onClick = vm::cancelTransfer) { Text("取消") }
            else TextButton(onClick = vm::dismissTransferResult) { Text("知道了") }
        },
    )
}
