package com.bananaclock.app.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bananaclock.app.core.theme.BananaTheme
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HomeWallpaperBackdrop(key: String, imagePath: String?, modifier: Modifier = Modifier) {
    val c = BananaTheme.colors
    val preset = HomeWallpaperPresets.find { it.key == key }
    Box(modifier.background(c.pageBackground)) {
        if (key.startsWith("custom:") && imagePath != null) {
            AsyncImage(File(imagePath), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else if (preset != null && key != "none") {
            Canvas(Modifier.matchParentSize()) {
                drawRect(Brush.verticalGradient(preset.colors))
                val grid = 22.dp.toPx()
                if (key == "grid") {
                    for (i in 0..(size.width / grid).toInt()) drawLine(Color(0x16A35D35), Offset(i * grid, 0f), Offset(i * grid, size.height))
                    for (i in 0..(size.height / grid).toInt()) drawLine(Color(0x16A35D35), Offset(0f, i * grid), Offset(size.width, i * grid))
                } else if (key == "starlight") {
                    repeat(97) { i -> drawCircle(Color.White.copy(.65f), (i % 3 + 1) * .55.dp.toPx(), Offset(size.width * ((i * 157) % 101) / 101, size.height * ((i * i + 17) % 103) / 103)) }
                } else {
                    val r = size.minDimension * .66f
                    repeat(4) { i ->
                        val p = Offset(if (i % 2 == 0) 0f else size.width, size.height * (.12f + .24f * i))
                        drawCircle(Brush.radialGradient(listOf(Color.White.copy(.6f), Color.Transparent), p, r), r, p)
                    }
                }
            }
        }
        if (key != "none") Box(Modifier.matchParentSize().background(c.pageBackground.copy(if (c.isDark) .76f else if (key.startsWith("custom:") || key == "starlight") .62f else .12f)))
    }
}

@Composable
private fun EmptyPage(icon: ImageVector) {
    val c = BananaTheme.colors
    Box(Modifier.size(140.dp, 108.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val u = size.height / 100
            drawOval(c.accentSoft, Offset(8*u, 8*u), Size(112*u, 88*u))
            rotate(-10f) { drawRoundRect(c.accent.copy(.4f), Offset(35*u, 14*u), Size(55*u, 70*u), CornerRadius(8*u)) }
            drawRoundRect(c.cardSurface, Offset(38*u, 17*u), Size(54*u, 68*u), CornerRadius(8*u))
            drawRoundRect(c.accent, Offset(54*u, 13*u), Size(22*u, 9*u), CornerRadius(4*u))
            drawCircle(c.accent, 3*u, Offset(108*u, 22*u))
            drawCircle(c.headerEnd, 5*u, Offset(26*u, 78*u), style = Stroke(2*u))
            drawLine(c.headerEnd, Offset(104*u, 66*u), Offset(116*u, 66*u), 2*u, StrokeCap.Round)
            drawLine(c.headerEnd, Offset(110*u, 60*u), Offset(110*u, 72*u), 2*u, StrokeCap.Round)
        }
        Icon(icon, null, Modifier.size(34.dp), c.accent)
    }
}

@Composable fun EmptyTodoIllustration(icon: ImageVector = Icons.Rounded.Checklist) = EmptyPage(icon)
@Composable fun EmptyStatsIllustration() = EmptyPage(Icons.Rounded.Insights)
@Composable fun EmptyTimelineIllustration() = EmptyPage(Icons.Rounded.History)
@Composable fun EmptyLetterIllustration() = SealedEnvelopeIllustration(FuturePaperStyles.first(), true)

@Composable
fun SealedEnvelopeIllustration(paperStyle: FuturePaperStyle, sealed: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.size(110.dp, 82.dp)) {
        val w = size.width; val h = size.height
        val flap = Path().apply {
            moveTo(0f, h*.23f); lineTo(w/2, if (sealed) h*.68f else 0f); lineTo(w, h*.23f); close()
        }
        drawRoundRect(paperStyle.line, Offset(0f,h*.23f), Size(w,h*.77f), CornerRadius(w*.065f))
        if (!sealed) {
            drawPath(flap, paperStyle.line)
            drawRoundRect(Color.White, Offset(w*.08f, h*.1f), Size(w*.84f, h*.7f), CornerRadius(w*.04f))
            repeat(3) { val y = h * (.21f + .1f * it); drawLine(paperStyle.line, Offset(w*.2f,y), Offset(w*.8f,y), 1.dp.toPx()) }
        }
        drawPath(Path().apply {
            moveTo(0f, h*.31f); lineTo(w*.5f,h*.66f); lineTo(w,h*.31f); lineTo(w,h*.93f); lineTo(0f,h*.93f); close()
        }, paperStyle.paper)
        if (sealed) {
            drawPath(flap, lerp(paperStyle.paper, Color.White, .55f))
            val p = Offset(w/2, h*.635f)
            drawCircle(paperStyle.seal, w*.116f, p)
            drawCircle(Color.White.copy(.54f), w*.087f, p, style = Stroke(1.dp.toPx()))
            drawCircle(Color.White.copy(.9f), w*.028f, p)
        }
    }
}

@Composable
fun AchievementEmblem(metric: String, unlocked: Boolean, modifier: Modifier = Modifier) {
    val icon = when (metric) {
        "wake" -> Icons.Rounded.WbSunny
        "sleep" -> Icons.Rounded.Bedtime
        "streak", "habit" -> Icons.Rounded.LocalFireDepartment
        "lock" -> Icons.Rounded.Shield
        "minutes", "daily" -> Icons.Rounded.Timer
        else -> Icons.Rounded.EmojiEvents
    }
    val c = BananaTheme.colors
    val tone = if (unlocked) TodoCardPresets[Math.floorMod(metric.hashCode(), TodoCardPresets.size)].startColor else c.textMuted
    Box(modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val border = if (unlocked) Color(0xFFFFC967) else c.cardBorder
            val shape = Path()
            repeat(32) { i ->
                val a = i * PI / 16
                val len = r * if (i % 2 == 0) .98f else .88f
                val p = center + Offset(cos(a).toFloat(), sin(a).toFloat()) * len
                if (i == 0) shape.moveTo(p.x,p.y) else shape.lineTo(p.x,p.y)
            }
            shape.close(); drawPath(shape, Brush.verticalGradient(listOf(lerp(border, Color.White, .65f), border)))
            drawCircle(Brush.linearGradient(listOf(lerp(tone, Color.White, .38f), tone)), r*.77f)
            drawCircle(Color.White.copy(.76f), r*.68f, style = Stroke(1.dp.toPx()))
        }
        Icon(icon, null, Modifier.size(37.dp), Color.White)
    }
}
