package com.bananaclock.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bananaclock.app.core.theme.BananaClockTheme
import com.bananaclock.app.core.theme.BananaTheme
import com.bananaclock.app.data.local.dao.CustomMediaDao
import com.bananaclock.app.data.local.dao.SubTodoDao
import com.bananaclock.app.data.local.dao.TodoItemDao
import com.bananaclock.app.data.preferences.UserPreferencesDataStore
import com.bananaclock.app.data.preferences.UserSettings
import com.bananaclock.app.feature.navigation.BananaClockApp
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var preferences: UserPreferencesDataStore
    @Inject lateinit var media: CustomMediaDao
    @Inject lateinit var todos: TodoItemDao
    @Inject lateinit var subTodos: SubTodoDao
    private var shortcut by mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shortcut = intent
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) shortcut = intent
        enableEdgeToEdge()
        setContent {
            val settings by preferences.settings.collectAsStateWithLifecycle(initialValue = UserSettings())
            val assets by remember { media.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
            val darkTheme = when (settings.themeMode) {
                "DARK" -> true
                "LIGHT" -> false
                else -> null
            }
            BananaClockTheme(darkTheme, settings.themePalette, settings.cardOpacity / 100f, settings.homeWallpaperPreset != "none") {
                val view = LocalView.current
                val isDark = BananaTheme.colors.isDark
                SideEffect {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = false
                        isAppearanceLightNavigationBars = !isDark
                    }
                }
                val background = assets.firstOrNull { it.type == "IMAGE" && "custom:${it.id}" == settings.homeWallpaperPreset }
                BananaClockApp(settings, background?.localFilePath, shortcut, todos, subTodos, onConsumed = { shortcut = null })
            }
        }
    }

    companion object {
        const val EXTRA_QUICK_FOCUS = "quick_focus"
        const val EXTRA_START_TODO_ID = "start_todo_id"
        const val EXTRA_START_SUB_TODO_ID = "start_sub_todo_id"
        const val EXTRA_OPEN_TAB = "open_tab"
    }
}
