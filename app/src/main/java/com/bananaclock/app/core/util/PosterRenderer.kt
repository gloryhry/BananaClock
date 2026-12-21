package com.bananaclock.app.core.util

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Paint.Align
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.WorkerThread
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils.blendARGB
import com.bananaclock.app.core.designsystem.ThemePreset
import com.bananaclock.app.core.designsystem.TodoCardPresets
import com.bananaclock.app.core.designsystem.TomatoColors
import com.bananaclock.app.feature.achievement.AchievementProgress
import com.bananaclock.app.feature.stats.FocusStats
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Renders a snapshot locally. PNG encoding and cache I/O belong on a worker thread. */
object PosterRenderer {
    private val dateFormatter = DateTimeFormatter.ofPattern("uuuu 年 M 月 d 日", Locale.CHINA)

    @WorkerThread
    fun renderDailyPoster(context: Context, palette: ThemePreset, date: LocalDate, stats: FocusStats): File =
        renderPng(context, palette, "daily") { daily(date, stats) }

    @WorkerThread
    fun renderAnnualPoster(context: Context, palette: ThemePreset, year: Int, stats: FocusStats): File =
        renderPng(context, palette, "annual") { annual(year, stats) }

    @WorkerThread
    fun renderAchievementPoster(
        context: Context,
        palette: ThemePreset,
        badge: AchievementProgress,
        unlockedCount: Int,
        totalCount: Int,
    ): File {
        val unlockedAt = requireNotNull(badge.unlockedAtMillis) { "尚未记录徽章解锁时间" }
        return renderPng(context, palette, "achievement") {
            achievement(badge, unlockDate(unlockedAt), unlockedCount, totalCount)
        }
    }

    internal fun unlockDate(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dateFormatter)

    fun share(context: Context, file: File, chooserTitle: String = "分享 BananaClock 海报") {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("BananaClock", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, chooserTitle)
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private fun renderPng(context: Context, palette: ThemePreset, kind: String, draw: Poster.() -> Unit): File {
        val dir = File(context.cacheDir, "shared_posters")
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建海报目录")
        // A recipient can still be reading an earlier share while the next one is rendered.
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        dir.listFiles()?.forEach {
            if (it.name.startsWith("banana_") && it.extension == "png" && it.lastModified() < cutoff) it.delete()
        }
        val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        try {
            Poster(Canvas(bitmap), palette).draw()
            val file = File.createTempFile("banana_${kind}_", ".png", dir)
            try {
                file.outputStream().buffered().use { stream ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException("无法编码海报")
                }
                return file
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        } finally {
            bitmap.recycle()
        }
    }
}

/** All coordinates are in export pixels, independent of screen density and font scale. */
private class Poster(private val canvas: Canvas, palette: ThemePreset) {
    private val colors = TomatoColors(isDark = false, palette = palette)
    private val ink = colors.textPrimary.toArgb()
    private val muted = colors.textSecondary.toArgb()
    private val accent = palette.start.toArgb()
    private val end = palette.end.toArgb()
    private val deep = blendARGB(accent, ink, .42f)
    private val pale = blendARGB(end, Color.WHITE, .88f)
    private val light = blendARGB(end, Color.WHITE, .48f)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val type = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    private fun paint(tint: Int, stroke: Float = 0f, gradient: Shader? = null): Paint = pen.apply {
        shader = gradient
        color = tint
        style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = stroke
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private fun gradient(top: Float, bottom: Float, from: Int, to: Int) =
        LinearGradient(0f, top, 0f, bottom, from, to, Shader.TileMode.CLAMP)

    private fun text(
        value: String, x: Float, y: Float, size: Float, tint: Int,
        align: Align = Align.LEFT, bold: Boolean = false, width: Float = 940f,
    ) {
        type.textSize = size
        type.color = tint
        type.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        type.textAlign = align
        val line = value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        val measured = type.measureText(line)
        val fitted = if (measured <= width) line else {
            type.textSize = size * (width / measured).coerceAtLeast(.8f)
            TextUtils.ellipsize(line, type, width, TextUtils.TruncateAt.END).toString()
        }
        canvas.drawText(fitted, x, y, type)
    }

    private fun panel(top: Float, bottom: Float, tint: Int = Color.WHITE) {
        canvas.drawRoundRect(60f, top, 1020f, bottom, 42f, 42f, paint(tint))
    }

    private fun track(left: Float, y: Float, right: Float, ratio: Float, tint: Int, base: Int) {
        canvas.drawRoundRect(left, y, right, y + 14f, 7f, 7f, paint(base))
        val edge = left + (right - left) * ratio.coerceIn(0f, 1f)
        if (edge > left) canvas.drawRoundRect(left, y, edge, y + 14f, 7f, 7f, paint(tint))
    }

    private fun footer(quote: String, dark: Boolean = false) {
        val mark = if (dark) light else deep
        val caption = if (dark) Color.WHITE else ink
        text(quote, 540f, 1692f, 42f, caption, Align.CENTER, bold = true, width = 850f)
        canvas.drawCircle(382f, 1814f, 28f, paint(mark, 5f))
        canvas.drawLine(382f, 1814f, 382f, 1798f, paint(mark, 5f))
        canvas.drawLine(382f, 1814f, 395f, 1821f, paint(mark, 5f))
        text("BananaClock", 431f, 1829f, 44f, mark, bold = true)
    }

    fun daily(date: LocalDate, stats: FocusStats) {
        canvas.drawColor(blendARGB(pale, colors.pageBackground.toArgb(), .6f))
        val sky = LinearGradient(0f, 0f, 1080f, 580f, deep, blendARGB(end, ink, .25f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1080f, 690f, paint(Color.WHITE, gradient = sky))
        // An oversized clock face frames the date without implying a daily goal.
        canvas.save()
        canvas.translate(944f, 130f)
        canvas.drawCircle(0f, 0f, 262f, paint(0x18FFFFFF, 78f))
        repeat(60) { tick ->
            val major = tick % 5 == 0
            canvas.drawLine(0f, 226f, 0f, if (major) 274f else 244f, paint(0x54FFFFFF, if (major) 8f else 3f))
            canvas.rotate(6f)
        }
        canvas.restore()
        text(date.format(DateTimeFormatter.ofPattern("uuuu 年 M 月 d 日    EEEE", Locale.CHINA)),
            86f, 112f, 36f, Color.WHITE)
        text("专注日报", 82f, 218f, 74f, Color.WHITE, bold = true)
        text(duration(stats.totalSeconds), 78f, 370f, 100f, Color.WHITE, bold = true, width = 890f)
        val average = if (stats.count > 0) duration(stats.totalSeconds / stats.count) else "—"
        text("专注 ${stats.count} 次     ·     平均每次 $average", 86f, 453f, 36f, Color.WHITE, width = 901f)

        panel(520f, 1010f)
        hourlyChart(stats)
        panel(1044f, 1554f)
        distribution(stats)
        footer("把这一小段时间，留给一件事。")
    }

    private fun hourlyChart(stats: FocusStats) {
        val hours = List(24) { stats.hourlySeconds[it] ?: 0L }
        val peak = hours.maxOrNull() ?: 0L
        text("时段分布", 112f, 610f, 43f, ink, bold = true)
        if (peak > 0) {
            text("高峰 ${hours.indexOf(peak)} 时  ·  ${duration(peak)}", 968f, 607f, 32f, deep, Align.RIGHT, width = 600f)
        }
        val step = 852f / 24
        repeat(4) { index ->
            val y = 914f - 76f * index
            canvas.drawLine(114f, y, 966f, y, paint(colors.cardBorder.toArgb(), 2f))
        }
        for (hour in 0..24 step 4) {
            text(hour.toString().padStart(2, '0'), 114f + hour * step, 966f, 27f, muted, Align.CENTER)
        }
        if (peak <= 0) {
            text(emptyChart(stats), 540f, 812f, 34f, muted, Align.CENTER)
            return
        }
        hours.forEachIndexed { hour, seconds ->
            if (seconds > 0) {
                val x = 114f + (hour + .5f) * step
                val height = 228f * seconds / peak
                val tint = if (seconds == peak) deep else accent
                canvas.drawRoundRect(x - 11f, 914f - height, x + 11f, 914f, 10f, 10f, paint(tint))
            }
        }
    }

    private fun distribution(stats: FocusStats) {
        text("任务分布", 112f, 1134f, 43f, ink, bold = true)
        val tasks = rankedTasks(stats).filter { it.value > 0 }
        val seconds = tasks.sumOf { it.value }
        if (seconds == 0L) {
            text(emptyChart(stats), 540f, 1352f, 34f, muted, Align.CENTER)
            return
        }
        text("专注时长占比", 968f, 1131f, 30f, muted, Align.RIGHT)
        val slices = if (tasks.size <= 4) tasks.map { it.toPair() } else {
            tasks.take(3).map { it.toPair() } + ("其他 ${tasks.size - 3} 项" to tasks.drop(3).sumOf { it.value })
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(accent, hsv)
        val hues = intArrayOf(
            accent, blendARGB(accent, ink, .67f),
            Color.HSVToColor(floatArrayOf((hsv[0] + 125f) % 360f, .53f, .76f)),
            Color.HSVToColor(floatArrayOf((hsv[0] + 235f) % 360f, .45f, .93f)),
        )
        val ring = RectF(161f, 1210f, 429f, 1478f)
        var start = -90f
        slices.forEachIndexed { index, (name, value) ->
            val fraction = value.toFloat() / seconds
            val sweep = 360f * fraction
            val arc = paint(hues[index], 46f).apply { strokeCap = Paint.Cap.BUTT }
            canvas.drawArc(ring, start, sweep, false, arc)
            start += sweep
            val rowY = 1344f + (index - (slices.size - 1) / 2f) * 81f
            canvas.drawCircle(516f, rowY, 12f, paint(hues[index]))
            text(name.ifBlank { "自由专注" }, 548f, rowY + 12f, 34f, ink, width = 277f)
            val percent = (fraction * 100).roundToInt()
            val label = when {
                percent == 0 -> "<1%"
                percent == 100 && value < seconds -> ">99%"
                else -> "$percent%"
            }
            text(label, 968f, rowY + 12f, 35f, deep, Align.RIGHT, bold = true)
        }
        text(tasks.size.toString(), 295f, 1341f, 56f, ink, Align.CENTER, bold = true, width = 182f)
        text("项任务", 295f, 1394f, 30f, muted, Align.CENTER)
    }

    fun annual(year: Int, stats: FocusStats) {
        val dusk = blendARGB(ink, accent, .38f)
        canvas.drawPaint(paint(Color.WHITE, gradient = gradient(0f, 1920f, dusk, ink)))
        repeat(6) { index ->
            canvas.drawCircle(960f, -88f, 338f + index * 41f, paint(0x20FFFFFF, 3f))
        }
        text(year.toString(), 70f, 222f, 172f, light, bold = true, width = 480f)
        text("年度专注报告", 994f, 207f, 54f, Color.WHITE, Align.RIGHT, bold = true, width = 428f)
        text("累计专注", 84f, 331f, 33f, light)
        text(duration(stats.totalSeconds), 78f, 443f, 100f, Color.WHITE, bold = true, width = 920f)

        // Aggregate seconds before rounding so short sessions still contribute to the monthly trend.
        val first = LocalDate.of(year, 1, 1)
        val range = first.toEpochDay() until first.toEpochDay() + first.lengthOfYear()
        val months = LongArray(12)
        var activeDays = 0
        stats.dailySeconds.forEach { (day, seconds) ->
            if (day in range && seconds > 0) {
                months[LocalDate.ofEpochDay(day).monthValue - 1] += seconds
                activeDays++
            }
        }
        val metrics = listOf("专注天数" to "$activeDays 天", "专注次数" to "${stats.count} 次", "连续专注" to "${stats.streakDays} 天")
        metrics.forEachIndexed { index, (label, value) ->
            val x = 84f + index * 316f
            text(label, x, 544f, 32f, light)
            text(value, x, 613f, 48f, Color.WHITE, bold = true, width = 274f)
        }
        panel(680f, 1106f, 0x12FFFFFF)
        monthlyChart(year, months, stats)
        rankings(stats)
        footer("每一个平凡的日子，都算数。", dark = true)
    }

    private fun monthlyChart(year: Int, months: LongArray, stats: FocusStats) {
        text("月度趋势", 112f, 766f, 43f, Color.WHITE, bold = true)
        val peak = months.maxOrNull() ?: 0L
        val now = LocalDate.now()
        val elapsed = when {
            year < now.year -> 12
            year == now.year -> now.monthValue
            else -> 0
        }
        val visible = maxOf(elapsed, months.indexOfLast { it > 0 } + 1)
        fun x(index: Int) = 132f + index * (816f / 11)
        fun y(index: Int) = 988f - 152f * months[index] / peak.coerceAtLeast(1L)
        months.indices.forEach { i ->
            text("${i + 1}", x(i), 1051f, 29f, if (i < visible) Color.WHITE else 0x66FFFFFF, Align.CENTER)
        }
        if (peak <= 0) {
            text(emptyChart(stats), 540f, 927f, 34f, Color.WHITE, Align.CENTER)
            return
        }
        repeat(3) { index ->
            val lineY = 988f - index * 76f
            canvas.drawLine(132f, lineY, 948f, lineY, paint(0x29FFFFFF, 2f))
        }
        val best = months.indexOf(peak)
        text("${best + 1} 月最高  ·  ${duration(peak)}", 968f, 764f, 32f, light, Align.RIGHT, width = 607f)
        val curve = Path().apply {
            moveTo(x(0), y(0))
            for (i in 1 until visible) lineTo(x(i), y(i))
        }
        val area = Path(curve).apply {
            lineTo(x(visible - 1), 988f)
            lineTo(x(0), 988f)
            close()
        }
        canvas.drawPath(area, paint(Color.WHITE, gradient = gradient(836f, 988f, 0x55FFFFFF, 0x00FFFFFF)))
        canvas.drawPath(curve, paint(light, 7f))
        repeat(visible) { i ->
            canvas.drawCircle(x(i), y(i), if (i == best) 15f else 8f, paint(Color.WHITE))
            if (i == best) canvas.drawCircle(x(i), y(i), 9f, paint(accent))
        }
    }

    private fun rankings(stats: FocusStats) {
        text("年度任务排行", 84f, 1215f, 44f, Color.WHITE, bold = true)
        val top = rankedTasks(stats).take(3)
        if (top.isEmpty()) {
            text("这一年还没有专注记录", 540f, 1414f, 35f, light, Align.CENTER)
            return
        }
        val best = top.first().value.coerceAtLeast(1L)
        top.forEachIndexed { index, entry ->
            val y = 1410f + (index - (top.size - 1) / 2f) * 116f
            text("0${index + 1}", 84f, y, 40f, light, bold = true)
            text(entry.key.ifBlank { "自由专注" }, 174f, y, 37f, Color.WHITE, width = 472f)
            val value = if (entry.value > 0) duration(entry.value) else "不足 1 分钟"
            text(value, 994f, y, 34f, Color.WHITE, Align.RIGHT, bold = true, width = 324f)
            track(174f, y + 25f, 994f, entry.value.toFloat() / best, light, 0x22FFFFFF)
        }
    }

    fun achievement(badge: AchievementProgress, date: String, unlocked: Int, total: Int) {
        canvas.drawPaint(paint(Color.WHITE, gradient = gradient(0f, 1920f, pale, Color.WHITE)))
        canvas.drawRoundRect(38f, 38f, 1042f, 1882f, 54f, 54f, paint(blendARGB(end, Color.WHITE, .55f), 4f))
        canvas.drawLine(176f, 164f, 326f, 164f, paint(end, 3f))
        canvas.drawLine(754f, 164f, 904f, 164f, paint(end, 3f))
        text("成 就 纪 念 卡", 540f, 181f, 48f, deep, Align.CENTER, bold = true)
        emblem(badge.definition.metric)
        text(badge.definition.title, 540f, 1045f, 84f, ink, Align.CENTER, bold = true, width = 860f)
        text(badge.definition.description, 540f, 1134f, 43f, muted, Align.CENTER, width = 842f)
        text("$date  解锁", 540f, 1238f, 36f, deep, Align.CENTER, bold = true)

        // A streak can reset after earning a badge. Show permanent collection progress instead.
        canvas.drawRoundRect(126f, 1332f, 954f, 1548f, 36f, 36f, paint(pale))
        text("徽章收集进度", 180f, 1423f, 36f, ink, bold = true)
        text("$unlocked / $total 枚", 900f, 1423f, 40f, deep, Align.RIGHT, bold = true, width = 377f)
        track(180f, 1470f, 900f, unlocked.toFloat() / total.coerceAtLeast(1), accent, Color.WHITE)
        footer("这一枚徽章，送给坚持的自己。")
    }

    // Match AchievementEmblem's 16-point seal and per-metric color at print resolution.
    private fun emblem(metric: String) {
        val tone = TodoCardPresets[Math.floorMod(metric.hashCode(), TodoCardPresets.size)].startColor.toArgb()
        val gold = 0xFFFFC967.toInt()
        canvas.save()
        canvas.translate(540f, 570f)
        canvas.drawCircle(0f, 0f, 326f, paint(Color.WHITE, 3f))
        repeat(48) {
            canvas.drawLine(0f, 301f, 0f, if (it % 4 == 0) 352f else 318f, paint(Color.WHITE, 6f))
            canvas.rotate(7.5f)
        }
        for (side in listOf(-1f, 1f)) {
            canvas.save()
            canvas.scale(side, 1f)
            val ribbon = Path().apply {
                moveTo(0f, 170f); lineTo(79f, 371f); lineTo(139f, 302f)
                lineTo(227f, 319f); lineTo(152f, 129f); close()
            }
            canvas.drawPath(ribbon, paint(Color.WHITE, gradient = gradient(160f, 370f, deep, end)))
            canvas.restore()
        }
        val seal = Path().apply {
            repeat(32) { i ->
                val angle = i * PI / 16
                val radius = if (i % 2 == 0) 276f else 248f
                val x = cos(angle).toFloat() * radius
                val y = sin(angle).toFloat() * radius
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        canvas.drawPath(seal, paint(Color.WHITE, gradient = gradient(-276f, 276f, 0xFFFFF1CA.toInt(), gold)))
        canvas.drawCircle(0f, 0f, 218f, paint(Color.WHITE, gradient = gradient(-218f, 218f, blendARGB(tone, Color.WHITE, .38f), tone)))
        canvas.drawCircle(0f, 0f, 192f, paint(0xCCFFFFFF.toInt(), 5f))
        badgeSymbol(metric)
        canvas.restore()
    }

    private fun badgeSymbol(metric: String) {
        val white = Color.WHITE
        when (metric) {
            "wake" -> {
                canvas.drawCircle(0f, 0f, 64f, paint(white))
                repeat(8) {
                    canvas.drawLine(0f, 94f, 0f, 119f, paint(white, 18f))
                    canvas.rotate(45f)
                }
            }
            "sleep" -> canvas.drawPath(Path().apply {
                moveTo(105f, 18f)
                cubicTo(68f, 156f, -112f, 124f, -107f, -7f)
                cubicTo(-105f, -70f, -51f, -112f, -5f, -109f)
                cubicTo(-64f, -21f, 23f, 65f, 105f, 18f); close()
            }, paint(white))
            "streak", "habit" -> canvas.drawPath(Path().apply {
                moveTo(-22f, -128f)
                cubicTo(35f, -99f, 54f, -42f, 42f, -11f)
                quadTo(70f, -20f, 74f, -55f)
                cubicTo(134f, 40f, 76f, 110f, 16f, 115f)
                quadTo(66f, 60f, 0f, 6f)
                quadTo(9f, 30f, -23f, 58f)
                quadTo(-41f, 81f, -16f, 115f)
                cubicTo(-105f, 100f, -115f, 9f, -74f, -37f)
                quadTo(-30f, -80f, -22f, -128f); close()
            }, paint(white))
            "lock" -> {
                canvas.drawPath(Path().apply {
                    moveTo(0f, -108f); lineTo(92f, -72f); lineTo(92f, -5f)
                    quadTo(87f, 72f, 0f, 117f); quadTo(-87f, 72f, -92f, -5f)
                    lineTo(-92f, -72f); close()
                }, paint(white, 18f))
                canvas.drawLine(-41f, -1f, -10f, 30f, paint(white, 18f))
                canvas.drawLine(-10f, 30f, 45f, -31f, paint(white, 18f))
            }
            "minutes", "daily" -> {
                canvas.drawCircle(0f, 16f, 93f, paint(white, 19f))
                canvas.drawLine(-25f, -111f, 25f, -111f, paint(white, 19f))
                canvas.drawLine(67f, -54f, 85f, -72f, paint(white, 18f))
                canvas.drawLine(0f, 16f, 0f, -37f, paint(white, 18f))
            }
            else -> {
                canvas.drawPath(Path().apply {
                    moveTo(-70f, -95f); lineTo(70f, -95f); lineTo(70f, -28f)
                    cubicTo(70f, 76f, -70f, 76f, -70f, -28f); close()
                }, paint(white))
                canvas.drawPath(Path().apply {
                    moveTo(-64f, -70f); lineTo(-114f, -70f); quadTo(-112f, 4f, -55f, 5f)
                    moveTo(64f, -70f); lineTo(114f, -70f); quadTo(112f, 4f, 55f, 5f)
                }, paint(white, 17f))
                canvas.drawLine(0f, 32f, 0f, 93f, paint(white, 22f))
                canvas.drawLine(-53f, 98f, 53f, 98f, paint(white, 20f))
            }
        }
    }

    private fun emptyChart(stats: FocusStats) = if (stats.count == 0) "暂无专注记录" else "暂无可统计的专注时长"

    private fun rankedTasks(stats: FocusStats) = stats.taskSeconds.entries
        .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })

    private fun duration(seconds: Long) = if (seconds in 1L..59L) "$seconds 秒" else minutes(seconds / 60)

    private fun minutes(value: Long) = when {
        value < 60 -> "$value 分钟"
        value % 60 == 0L -> "${value / 60} 小时"
        else -> "${value / 60} 小时 ${value % 60} 分钟"
    }
}
