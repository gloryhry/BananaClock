package com.bananaclock.app.feature.achievement

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.designsystem.*
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.core.util.PosterRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AchievementScreen(onBack: () -> Unit, viewModel: AchievementViewModel = hiltViewModel()) {
    val badges by viewModel.progress.collectAsStateWithLifecycle()
    val unlocked = badges.count { it.unlocked }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        TomatoHeaderBar("成就徽章", onBack = onBack)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 136.dp),
            contentPadding = PagePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { CollectionSummary(unlocked, badges.size) }
            items(badges, key = { it.definition.id }) { badge ->
                AchievementCard(badge) { selectedId = badge.definition.id }
            }
        }
    }
    // Keep observing the selected badge: the DAO may publish its timestamp after the first unlock frame.
    badges.firstOrNull { it.definition.id == selectedId && it.unlocked }?.let { badge ->
        AchievementDetails(badge, unlocked, badges.size, onDismiss = { selectedId = null })
    }
}

@Composable
private fun CollectionSummary(unlocked: Int, total: Int) {
    val c = BananaTheme.colors
    val background = Brush.horizontalGradient(
        listOf(lerp(c.headerStart, Color.Black, .24f), lerp(c.headerEnd, Color.Black, .19f)),
    )
    Column(
        Modifier.fillMaxWidth().background(background, CardShape).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("已收集 $unlocked / $total 枚徽章", color = c.headerContent, style = MaterialTheme.typography.titleLarge)
        TomatoProgress(unlocked.toFloat() / total.coerceAtLeast(1), c.headerContent)
        val hint = when (unlocked) {
            0 -> "完成第一次专注，点亮第一枚徽章。"
            total -> "全部点亮啦！点按徽章，分享你的成就。"
            else -> "点按已解锁的徽章，查看详情和分享海报。"
        }
        Text(hint, color = c.headerContent, fontSize = 13.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun AchievementCard(badge: AchievementProgress, onOpen: () -> Unit) {
    val c = BananaTheme.colors
    val definition = badge.definition
    TomatoSurfaceCard(onClick = if (badge.unlocked) onOpen else null) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AchievementEmblem(metric = definition.metric, unlocked = badge.unlocked)
            Text(definition.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                definition.description, minLines = 2, fontSize = 12.sp, lineHeight = 18.sp,
                textAlign = TextAlign.Center, color = c.textSecondary,
            )
            TomatoProgress(if (badge.unlocked) 1f else badge.fraction, if (badge.unlocked) c.warning else c.accent)
            if (badge.unlocked) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("已解锁", color = c.textSecondary, fontSize = 12.sp)
                    Icon(Icons.Rounded.Share, null, Modifier.size(14.dp), tint = c.accent)
                }
            } else {
                val unit = when (definition.metric) {
                    "minutes", "daily" -> "分钟"
                    "streak", "habit" -> "天"
                    else -> "次"
                }
                Text("${badge.current} / ${definition.target} $unit", fontSize = 12.sp, color = c.textSecondary,
                    textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun AchievementDetails(badge: AchievementProgress, unlocked: Int, total: Int, onDismiss: () -> Unit) {
    val c = BananaTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val date = badge.unlockedAtMillis?.let(PosterRenderer::unlockDate)

    TomatoBottomSheet("徽章详情", onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(c.accentSoft, Color.Transparent)), CardShape)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AchievementEmblem(metric = badge.definition.metric, unlocked = badge.unlocked, modifier = Modifier.size(124.dp))
            Text(badge.definition.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(badge.definition.description, color = c.textSecondary, textAlign = TextAlign.Center)
            Text(
                if (date == null) "正在记录解锁日期…" else "$date 解锁",
                modifier = Modifier.background(c.accentSoft, CardShape).padding(horizontal = 14.dp, vertical = 6.dp),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary, textAlign = TextAlign.Center,
            )
        }
        Column(
            Modifier.fillMaxWidth().background(c.subtleFill, CardShape).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("徽章收集进度", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("$unlocked / $total 枚", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
            }
            TomatoProgress(unlocked.toFloat() / total.coerceAtLeast(1))
        }
        error?.let { Text(it, color = c.danger, style = MaterialTheme.typography.bodyMedium) }
        TomatoPrimaryButton(if (sharing) "正在生成海报…" else "分享成就海报", enabled = date != null && !sharing) {
            if (sharing) return@TomatoPrimaryButton
            sharing = true
            error = null
            scope.launch {
                try {
                    val file = withContext(Dispatchers.IO) {
                        PosterRenderer.renderAchievementPoster(context.applicationContext, c.palette, badge, unlocked, total)
                    }
                    PosterRenderer.share(context, file, "分享成就海报")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: ActivityNotFoundException) {
                    error = "没有找到可以分享图片的应用。"
                } catch (_: Exception) {
                    error = "未能生成或分享海报，请稍后重试。"
                } finally {
                    sharing = false
                }
            }
        }
    }
}
