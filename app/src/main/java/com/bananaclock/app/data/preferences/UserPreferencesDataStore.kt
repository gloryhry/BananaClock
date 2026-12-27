package com.bananaclock.app.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.map

private val Context.bananaPreferences by preferencesDataStore(name = "banana_preferences")

@Singleton
class UserPreferencesDataStore @Inject constructor(@param:ApplicationContext private val context: Context) {
    private object Keys {
        val darkTheme = booleanPreferencesKey("dark_theme")
        val themeMode = stringPreferencesKey("theme_mode")
        val themePalette = stringPreferencesKey("theme_palette")
        val defaultFocusMinutes = intPreferencesKey("default_focus_minutes")
        val defaultBreakMinutes = intPreferencesKey("default_break_minutes")
        val autoStartBreak = booleanPreferencesKey("auto_start_break")
        val midnightMode = booleanPreferencesKey("midnight_mode")
        val midnightCutoff = intPreferencesKey("midnight_cutoff")
        val nickname = stringPreferencesKey("nickname")
        val studyMotto = stringPreferencesKey("study_motto")
        val widgetColor = stringPreferencesKey("widget_color")
        val widgetOpacity = intPreferencesKey("widget_opacity")
        val wakeGoal = intPreferencesKey("wake_goal_minutes")
        val sleepGoal = intPreferencesKey("sleep_goal_minutes")
        val webDavUrl = stringPreferencesKey("webdav_url")
        val webDavUsername = stringPreferencesKey("webdav_username")
        val webDavPath = stringPreferencesKey("webdav_path")
        val homeWallpaperPreset = stringPreferencesKey("home_wallpaper_preset")
        val cardOpacity = intPreferencesKey("card_opacity")
        val todoViewMode = stringPreferencesKey("todo_view_mode")
        val todoSortMode = stringPreferencesKey("todo_sort_mode")
        val showFuturePaperTab = booleanPreferencesKey("show_future_paper_tab")
        val showStudyRoomTab = booleanPreferencesKey("show_study_room_tab")
        val focusKeepScreenOn = booleanPreferencesKey("focus_keep_screen_on")
        val focusClockStyle = stringPreferencesKey("focus_clock_style")
        val flipClockPrimaryMode = stringPreferencesKey("flip_clock_primary_mode")
        val flipClockShowSeconds = booleanPreferencesKey("flip_clock_show_seconds")
        val flipClockDarkTheme = booleanPreferencesKey("flip_clock_dark_theme")
        val autoSync = booleanPreferencesKey("auto_sync")
        val updateAutoCheck = booleanPreferencesKey("update_auto_check")
        val updateAutoDownload = booleanPreferencesKey("update_auto_download")
        val updateLastTag = stringPreferencesKey("update_last_tag")
    }
    val settings = context.bananaPreferences.data.map(::decode)

    private fun decode(prefs: Preferences) = UserSettings(
        darkTheme = prefs[Keys.darkTheme] ?: false,
        themeMode = prefs[Keys.themeMode] ?: "SYSTEM",
        themePalette = prefs[Keys.themePalette] ?: "coral",
        defaultFocusMinutes = prefs[Keys.defaultFocusMinutes] ?: 25,
        defaultBreakMinutes = prefs[Keys.defaultBreakMinutes] ?: 5,
        autoStartBreak = prefs[Keys.autoStartBreak] ?: false,
        midnightMode = prefs[Keys.midnightMode] ?: false,
        midnightCutoffMinutes = prefs[Keys.midnightCutoff] ?: 240,
        nickname = prefs[Keys.nickname] ?: "香蕉时钟用户",
        studyMotto = prefs[Keys.studyMotto] ?: "把专注的时间，还给自己",
        widgetColor = prefs[Keys.widgetColor] ?: "coral",
        widgetOpacity = prefs[Keys.widgetOpacity] ?: 100,
        wakeGoalMinutes = prefs[Keys.wakeGoal] ?: 420,
        sleepGoalMinutes = prefs[Keys.sleepGoal] ?: 1380,
        webDavUrl = prefs[Keys.webDavUrl] ?: "",
        webDavUsername = prefs[Keys.webDavUsername] ?: "",
        webDavPath = prefs[Keys.webDavPath] ?: "/BananaClock/",
        homeWallpaperPreset = prefs[Keys.homeWallpaperPreset] ?: "none",
        cardOpacity = prefs[Keys.cardOpacity] ?: 96,
        todoViewMode = prefs[Keys.todoViewMode] ?: "CARD",
        todoSortMode = prefs[Keys.todoSortMode] ?: "MANUAL",
        showFuturePaperTab = prefs[Keys.showFuturePaperTab] ?: true,
        showStudyRoomTab = prefs[Keys.showStudyRoomTab] ?: false,
        focusKeepScreenOn = prefs[Keys.focusKeepScreenOn] ?: true,
        focusClockStyle = prefs[Keys.focusClockStyle] ?: "RING",
        flipClockPrimaryMode = prefs[Keys.flipClockPrimaryMode] ?: "POMODORO",
        flipClockShowSeconds = prefs[Keys.flipClockShowSeconds] ?: false,
        flipClockDarkTheme = prefs[Keys.flipClockDarkTheme] ?: true,
        autoSync = prefs[Keys.autoSync] ?: false,
        updateAutoCheck = prefs[Keys.updateAutoCheck] ?: false,
        updateAutoDownload = prefs[Keys.updateAutoDownload] ?: false,
        updateLastTag = prefs[Keys.updateLastTag] ?: "",
    )

    suspend fun update(transform: (UserSettings) -> UserSettings) {
        context.bananaPreferences.edit { prefs ->
            val current = decode(prefs)
            transform(current).also { next ->
                prefs[Keys.darkTheme] = next.darkTheme
                prefs[Keys.themeMode] = next.themeMode
                prefs[Keys.themePalette] = next.themePalette
                prefs[Keys.defaultFocusMinutes] = next.defaultFocusMinutes.coerceIn(1, 180)
                prefs[Keys.defaultBreakMinutes] = next.defaultBreakMinutes.coerceIn(1, 60)
                prefs[Keys.autoStartBreak] = next.autoStartBreak
                prefs[Keys.midnightMode] = next.midnightMode
                prefs[Keys.midnightCutoff] = next.midnightCutoffMinutes.coerceIn(0, 300)
                prefs[Keys.nickname] = next.nickname.take(50)
                prefs[Keys.studyMotto] = next.studyMotto.take(120)
                prefs[Keys.widgetColor] = next.widgetColor
                prefs[Keys.widgetOpacity] = next.widgetOpacity.coerceIn(10, 100)
                prefs[Keys.wakeGoal] = next.wakeGoalMinutes.coerceIn(0, 1439)
                prefs[Keys.sleepGoal] = next.sleepGoalMinutes.coerceIn(0, 1439)
                prefs[Keys.webDavUrl] = next.webDavUrl
                prefs[Keys.webDavUsername] = next.webDavUsername
                prefs[Keys.webDavPath] = next.webDavPath
                prefs[Keys.homeWallpaperPreset] = next.homeWallpaperPreset
                prefs[Keys.cardOpacity] = next.cardOpacity.coerceIn(70, 100)
                prefs[Keys.todoViewMode] = next.todoViewMode
                prefs[Keys.todoSortMode] = next.todoSortMode
                prefs[Keys.showFuturePaperTab] = next.showFuturePaperTab
                prefs[Keys.showStudyRoomTab] = next.showStudyRoomTab
                prefs[Keys.focusKeepScreenOn] = next.focusKeepScreenOn
                prefs[Keys.focusClockStyle] = next.focusClockStyle
                prefs[Keys.flipClockPrimaryMode] = next.flipClockPrimaryMode
                prefs[Keys.flipClockShowSeconds] = next.flipClockShowSeconds
                prefs[Keys.flipClockDarkTheme] = next.flipClockDarkTheme
                prefs[Keys.autoSync] = next.autoSync
                prefs[Keys.updateAutoCheck] = next.updateAutoCheck
                prefs[Keys.updateAutoDownload] = next.updateAutoDownload
                prefs[Keys.updateLastTag] = next.updateLastTag
            }
        }
    }
}

data class UserSettings(
    val darkTheme: Boolean = false,
    val themeMode: String = "SYSTEM",
    val themePalette: String = "coral",
    val defaultFocusMinutes: Int = 25,
    val defaultBreakMinutes: Int = 5,
    val autoStartBreak: Boolean = false,
    val midnightMode: Boolean = false,
    val midnightCutoffMinutes: Int = 240,
    val nickname: String = "香蕉时钟用户",
    val studyMotto: String = "把专注的时间，还给自己",
    val widgetColor: String = "coral",
    val widgetOpacity: Int = 100,
    val wakeGoalMinutes: Int = 420,
    val sleepGoalMinutes: Int = 1380,
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavPath: String = "/BananaClock/",
    val autoSync: Boolean = false,
    val homeWallpaperPreset: String = "none",
    val cardOpacity: Int = 96,
    val todoViewMode: String = "CARD",
    val todoSortMode: String = "MANUAL",
    val showFuturePaperTab: Boolean = true,
    val showStudyRoomTab: Boolean = false,
    val focusKeepScreenOn: Boolean = true,
    val focusClockStyle: String = "RING",
    val flipClockPrimaryMode: String = "POMODORO",
    val flipClockShowSeconds: Boolean = false,
    val flipClockDarkTheme: Boolean = true,
    val updateAutoCheck: Boolean = false,
    val updateAutoDownload: Boolean = false,
    val updateLastTag: String = "",
)
