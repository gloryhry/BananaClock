package com.bananaclock.app.core.designsystem

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

data class ThemePreset(val key: String, val label: String, val start: Color, val end: Color)
val TomatoThemePresets = listOf(
    ThemePreset("coral", "番茄红", Color(0xFFEA5A4F), Color(0xFFF47B6A)),
    ThemePreset("banana", "香蕉黄", Color(0xFFE5A11A), Color(0xFFF4BD44)),
    ThemePreset("matcha", "抹茶绿", Color(0xFF5C8D47), Color(0xFF7BAF61)),
    ThemePreset("indigo", "静谧蓝", Color(0xFF4D6BFE), Color(0xFF6F8CFF)),
    ThemePreset("mint", "薄荷青", Color(0xFF249C8B), Color(0xFF44BFA9)),
    ThemePreset("lavender", "香芋紫", Color(0xFF7B61D9), Color(0xFF9E86F0)),
)

data class TomatoColors(val isDark: Boolean, val palette: ThemePreset, val cardOpacity: Float = 1f, val hasWallpaper: Boolean = false) {
    private fun tone(day: Long, night: Long) = Color(if (isDark) night else day)
    // Bright swatches work for artwork, but small white toolbar labels need a deeper tone.
    private val ink = when (palette.key) {
        "banana" -> Color(0xFF895107)
        "matcha", "mint" -> Color(0xFF0C4336)
        else -> Color(0xFF592B45)
    }
    val headerStart = lerp(palette.start, ink, if (palette.key == "banana") .32f else .12f)
    val headerEnd = lerp(palette.end, ink, if (palette.key == "banana") .34f else .19f)
    val headerContent = Color.White
    val accent = if (isDark) lerp(palette.end, Color.White, .22f) else lerp(headerStart, ink, .28f)
    val accentSoft = accent.copy(alpha = if (isDark) .18f else .11f)
    val pageBackground = tone(0xFFF6F7F9, 0xFF111318)
    val cardSurface = tone(0xFFFFFFFF, 0xFF1B1E26).copy(alpha = cardOpacity.coerceIn(.7f, 1f))
    val cardBorder = tone(0xFFECEEF2, 0xFF282C38)
    val subtleFill = tone(0xFFF2F4F7, 0xFF242834)
    val textPrimary = tone(0xFF1E222B, 0xFFF2F4F8)
    val textSecondary = tone(0xFF667085, 0xFF9CA3B5)
    val textMuted = tone(0xFF98A2B3, 0xFF6B7280)
    val bottomBarBg = tone(0xFFFFFFFF, 0xFF161920)
    val danger = tone(0xFFE5484D, 0xFFFF8187)
    val success = tone(0xFF22A06B, 0xFF56C999)
    val warning = tone(0xFFE59500, 0xFFF4BD44)
}
val LocalTomatoColors = staticCompositionLocalOf { TomatoColors(false, TomatoThemePresets.first()) }

data class TodoCardPreset(val key: String, val label: String, val startColor: Color, val endColor: Color)
val TodoCardPresets = listOf(
    TodoCardPreset("coral", "番茄暖橘", Color(0xFFE5574E), Color(0xFFFF9178)),
    TodoCardPreset("sky", "海盐晴蓝", Color(0xFF4381D0), Color(0xFF7FB8F6)),
    TodoCardPreset("avocado", "牛油果绿", Color(0xFF609958), Color(0xFF9BC97A)),
    TodoCardPreset("taro", "香芋柔紫", Color(0xFF8065C3), Color(0xFFBA9BE9)),
    TodoCardPreset("peach", "蜜桃粉霞", Color(0xFFCE5D88), Color(0xFFFF9CAE)),
    TodoCardPreset("amber", "琥珀柠黄", Color(0xFFD78B29), Color(0xFFF5C560)),
    TodoCardPreset("teal", "松石青黛", Color(0xFF259788), Color(0xFF65CABA)),
    TodoCardPreset("caramel", "焦糖奶茶", Color(0xFFA37358), Color(0xFFD8A787)),
)
fun resolveTodoCardPreset(customBackgroundUri: String?, fallbackSeed: String) =
    TodoCardPresets.find { customBackgroundUri == "card:${it.key}" }
        ?: TodoCardPresets[Math.floorMod(fallbackSeed.hashCode(), TodoCardPresets.size)]

data class FocusBackdropPreset(val key: String, val label: String, val colors: List<Color>)
val FocusBackdropPresets = listOf(
    FocusBackdropPreset("tomato_dusk", "暮色番茄", listOf(Color(0xFF793641), Color(0xFFCE6556), Color(0xFF522E46))),
    FocusBackdropPreset("deep_ocean", "静谧深海", listOf(Color(0xFF123B66), Color(0xFF357D96), Color(0xFF102138))),
    FocusBackdropPreset("forest_mist", "森林晨雾", listOf(Color(0xFF193734), Color(0xFF51836E), Color(0xFF102A2B))),
    FocusBackdropPreset("midnight_star", "午夜星河", listOf(Color(0xFF151732), Color(0xFF584C87), Color(0xFF14192F))),
    FocusBackdropPreset("charcoal_zen", "极简炭黑", listOf(Color(0xFF101114), Color(0xFF303239), Color(0xFF09090D))),
    FocusBackdropPreset("warm_sand", "暖杏纸感", listOf(Color(0xFF67463E), Color(0xFFB58662), Color(0xFF473433))),
)
val CollectionIconOptions = with(Icons.Rounded) {
    mapOf("book" to (Icons.AutoMirrored.Rounded.MenuBook to "阅读"), "code" to (Code to "编程"),
        "fitness" to (FitnessCenter to "运动"), "language" to (Language to "语言"),
        "music" to (MusicNote to "音乐"), "star" to (Star to "星标"),
        "work" to (Work to "工作"), "banana" to (Spa to "成长"))
}

data class HomeWallpaperPreset(val key: String, val label: String, val colors: List<Color>)
val HomeWallpaperPresets = listOf(
    HomeWallpaperPreset("none", "纯净", listOf(Color(0xFFF6F7F9), Color.White)),
    HomeWallpaperPreset("mist", "晨雾微光", listOf(Color(0xFFCDE5F3), Color(0xFFFFF1DB), Color(0xFFCEE2E5))),
    HomeWallpaperPreset("sakura", "浅樱云朵", listOf(Color(0xFFF9CDDB), Color(0xFFFFF3ED), Color(0xFFE1D9F9))),
    HomeWallpaperPreset("mint", "薄荷清风", listOf(Color(0xFFBAE4D0), Color(0xFFE5F6DF), Color(0xFFB7DCDD))),
    HomeWallpaperPreset("grid", "方格手帐", listOf(Color(0xFFFFEDD0), Color(0xFFFFFDF5))),
    HomeWallpaperPreset("starlight", "星空夜蓝", listOf(Color(0xFF192C58), Color(0xFF51669B), Color(0xFFBCB5DE))),
)

data class FuturePaperStyle(val key: String, val label: String, val paper: Color, val line: Color, val seal: Color)
val FuturePaperStyles = listOf(
    FuturePaperStyle("warm", "暖杏", Color(0xFFFFF5DD), Color(0xFFD9BB90), Color(0xFFBB5142)),
    FuturePaperStyle("sky", "晴空", Color(0xFFEAF5FF), Color(0xFFA6CBE9), Color(0xFF4879B8)),
    FuturePaperStyle("mint", "浅绿", Color(0xFFEBF8ED), Color(0xFFA8D4B5), Color(0xFF327E6C)),
    FuturePaperStyle("sakura", "樱粉", Color(0xFFFFECF2), Color(0xFFEDB8C6), Color(0xFFC65275)),
)

val TomatoQuotes = listOf(
    "把专注的时间，还给自己。", "此刻，只做眼前这一件事。", "先从读完这一页开始。", "慢一点没关系，方向比速度重要。",
    "每一小步，都会留下痕迹。", "给今天留一段安静的时间。", "先写下第一行，再考虑下一行。", "不必等到准备好，开始就是准备。",
    "把大目标，拆成小小的今天。", "让想法落在纸上，让注意力回到此刻。", "迷路的时候，先走好脚下这一步。", "把远方的事交给明天。",
    "停下来呼吸，再继续向前。", "让这段时间，只属于你。", "努力也可以很安静。", "看不见的积累，也在悄悄生长。",
    "今天的练习，是给明天的礼物。", "把好奇心留在难题旁边。", "一件事，一段时间，一点进步。", "从容易的地方重新开始。",
    "把匆忙放下，把这一刻拾起。", "让杂念经过，不必跟着它走。", "给思考多留一点空白。", "专注之后，记得好好休息。",
)
