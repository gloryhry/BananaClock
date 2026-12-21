package com.bananaclock.app.core.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.bananaclock.app.core.designsystem.*

object BananaTheme {
    val colors: TomatoColors @Composable get() = LocalTomatoColors.current
}

private val type = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        displayMedium = displayMedium.copy(fontFeatureSettings = "tnum"),
        titleLarge = titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        bodyLarge = bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(letterSpacing = 0.sp),
    )
}

@Composable
fun BananaClockTheme(darkTheme: Boolean? = null, palette: String = "coral", cardOpacity: Float = 1f, hasWallpaper: Boolean = false, content: @Composable () -> Unit) {
    val dark = darkTheme ?: isSystemInDarkTheme()
    val colors = remember(dark, palette, cardOpacity, hasWallpaper) {
        TomatoColors(dark, TomatoThemePresets.find { it.key == palette } ?: TomatoThemePresets.first(), cardOpacity, hasWallpaper)
    }
    val scheme = remember(colors) {
        with(colors) {
            (if (dark) darkColorScheme() else lightColorScheme()).copy(
                primary = accent, onPrimary = if (dark) pageBackground else Color.White,
                primaryContainer = accentSoft, onPrimaryContainer = accent,
                background = pageBackground, onBackground = textPrimary,
                surface = cardSurface.copy(alpha = 1f), onSurface = textPrimary, surfaceVariant = subtleFill,
                onSurfaceVariant = textSecondary, surfaceContainer = subtleFill,
                outlineVariant = cardBorder, outline = textMuted, error = danger,
            )
        }
    }
    CompositionLocalProvider(LocalTomatoColors provides colors, LocalContentColor provides colors.textPrimary) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}
