package com.bananaclock.app.service

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.bananaclock.app.MainActivity
import com.bananaclock.app.core.designsystem.TomatoQuotes
import com.bananaclock.app.core.designsystem.TomatoThemePresets
import com.bananaclock.app.feature.lock.LockAppIcons
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A non-focusable application window: never takes system keys, hides system bars or covers the keyguard. */
internal class FocusOverlayManager(
    private val service: FocusLockService,
    private val scope: CoroutineScope,
    private val onExit: () -> Unit,
    private val onAllow: (String) -> Unit,
    private val onNavigate: () -> Unit,
) {
    private val context: Context by lazy {
        if (Build.VERSION.SDK_INT >= 30) {
            val display = requireNotNull(service.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY))
            service.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else service
    }
    private val windowManager by lazy { requireNotNull(context.getSystemService(WindowManager::class.java)) }
    private val quote = TomatoQuotes.random()
    private var panel: Panel? = null
    private var shortcutJob: Job? = null

    private data class Content(val pkg: String, val strict: Boolean, val allowed: Set<String>, val palette: String)
    private class Panel(val content: Content, val root: View, val timer: TextView) {
        var lastSeconds = -1L
        fun update(seconds: Long) {
            if (seconds == lastSeconds) return
            lastSeconds = seconds
            timer.text = "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
            timer.contentDescription = "剩余 ${seconds / 60} 分 ${seconds % 60} 秒"
        }
    }

    fun showBlocked(
        packageName: String, label: String, remainingSeconds: Long, strict: Boolean, allowed: Set<String>, palette: String,
    ): Boolean {
        val content = Content(packageName, strict, allowed, palette)
        val current = panel
        if (current != null && current.content == content) {
            current.update(remainingSeconds)
            return true
        }
        remove()
        return try {
            val next = createPanel(content, label)
            next.update(remainingSeconds)
            val params = WindowManager.LayoutParams(MATCH_PARENT, MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.CENTER
                setTitle("香蕉时钟 · 锁机提醒")
            }
            windowManager.addView(next.root, params)
            panel = next
            true
        } catch (_: RuntimeException) {
            // The grant or the display can disappear between checking permissions and addView().
            remove()
            false
        }
    }

    fun remove() {
        shortcutJob?.cancel()
        shortcutJob = null
        val view = panel?.root ?: return
        panel = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: RuntimeException) {
            // The window may already have been detached by the system.
        }
    }

    private fun createPanel(content: Content, label: String): Panel {
        val theme = TomatoThemePresets.find { it.key == content.palette } ?: TomatoThemePresets.first()
        val tint = theme.end.toArgb()
        val accent = ColorUtils.blendARGB(tint, Color.WHITE, .40f)
        val ink = Color.rgb(20, 22, 32)
        val muted = Color.rgb(205, 209, 225)
        val root = column().apply {
            background = gradient(ColorUtils.blendARGB(ink, theme.start.toArgb(), .22f), Color.rgb(12, 15, 24))
            setPadding(dp(18), dp(12), dp(18), dp(12))
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(safe.left + dp(18), safe.top + dp(12), safe.right + dp(18), safe.bottom + dp(12))
                insets
            }
        }
        // Keep the exit out of the scroll area, even in landscape or with a large system font.
        val header = row().apply {
            addView(text(if (content.strict) "学霸模式 · 严格" else "学霸模式", 16, Color.WHITE, bold = true).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(action("紧急退出", Color.WHITE, 0x33FFFFFF) {
                remove()
                onExit()
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        root.addView(header, MATCH_PARENT, WRAP_CONTENT)
        val scroll = ScrollView(context).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val body = column().apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(20))
        }
        scroll.addView(body, MATCH_PARENT, WRAP_CONTENT)
        val card = column().apply {
            gravity = Gravity.CENTER
            background = gradient(ColorUtils.blendARGB(ink, tint, .24f), ColorUtils.blendARGB(ink, tint, .08f), 26).apply {
                setStroke(dp(1), 0x32FFFFFF)
            }
            setPadding(dp(18), dp(26), dp(18), dp(26))
        }
        card.addView(text("现在是专注时间", 22, Color.WHITE, bold = true))
        card.addView(text("「$label」不在白名单中", 14, muted).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, fullWidth(8))
        card.addView(text("剩余时间", 13, accent), fullWidth(24))
        val timer = text("", 56, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(20, 56, 2, TypedValue.COMPLEX_UNIT_SP)
        }
        card.addView(timer, fullWidth(2))
        card.addView(text(quote, 15, muted), fullWidth(22))
        body.addView(card, fullWidth())
        if (content.allowed.isNotEmpty()) addShortcuts(body, content.allowed, muted)
        body.addView(action("回到 BananaClock", ink, accent) {
            launchApp(Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }, fullWidth(24))
        if (!content.strict) {
            body.addView(action("临时放行 1 分钟", Color.WHITE, 0x1EFFFFFF) {
                onAllow(content.pkg)
                remove()
            }, fullWidth(10))
        }
        return Panel(content, root, timer)
    }

    private fun addShortcuts(body: LinearLayout, allowed: Set<String>, muted: Int) {
        val heading = text("白名单应用", 13, muted)
        val strip = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val icons = row()
        strip.addView(icons, WRAP_CONTENT, WRAP_CONTENT)
        body.addView(heading, fullWidth(24))
        body.addView(strip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        heading.visibility = View.GONE
        strip.visibility = View.GONE
        // The job belongs to this exact panel. Removing it cancels all outstanding icon and label work.
        shortcutJob = scope.launch {
            val pm = service.packageManager
            for (pkg in allowed.sorted()) {
                if (pkg == service.packageName) continue
                val name = withContext(Dispatchers.IO) {
                    runCatching {
                        val intent = pm.getLaunchIntentForPackage(pkg) ?: return@runCatching null
                        intent.resolveActivityInfo(pm, 0)?.loadLabel(pm)?.toString()?.trim()?.ifBlank { pkg }
                    }.getOrNull()
                } ?: continue
                val icon = LockAppIcons.load(service, pkg) ?: continue
                ensureActive()
                val shortcut = column().apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    background = ripple(0x12FFFFFF)
                    contentDescription = "打开$name"
                    isFocusable = true
                    addView(ImageView(context).apply { setImageBitmap(icon) }, dp(40), dp(40))
                    addView(text(name, 12, Color.WHITE).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, fullWidth(6))
                    setOnClickListener {
                        val intent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
                        if (intent != null) launchApp(intent) else unavailable()
                    }
                }
                icons.addView(shortcut, LinearLayout.LayoutParams(dp(76), WRAP_CONTENT).apply { marginEnd = dp(8) })
                heading.visibility = View.VISIBLE
                strip.visibility = View.VISIBLE
            }
        }
    }

    private fun launchApp(intent: Intent) {
        try {
            service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            onNavigate()
            remove()
        } catch (_: RuntimeException) {
            unavailable()
        }
    }

    private fun unavailable() {
        Toast.makeText(service, "无法打开应用，请检查是否已安装或启用", Toast.LENGTH_SHORT).show()
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun fullWidth(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    private fun gradient(start: Int, end: Int, radius: Int = 0) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end)).apply { cornerRadius = dp(radius).toFloat() }

    private fun ripple(fill: Int) = RippleDrawable(ColorStateList.valueOf(0x36FFFFFF), gradient(fill, fill, 16), null)

    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun action(label: String, ink: Int, fill: Int, onClick: () -> Unit) = Button(context).apply {
        isAllCaps = false
        text = label
        textSize = 15f
        setTextColor(ink)
        minHeight = dp(50)
        minimumHeight = dp(50)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        backgroundTintList = null
        background = ripple(fill)
        setOnClickListener { onClick() }
    }
}
