package com.example.tsmuxerandroid.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import com.example.tsmuxerandroid.model.OutputFormat

class PreferencesManager(context: Context) {

    private val prefs: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

    var themeMode: String
        get() = prefs.getString(KEY_THEME, "system") ?: "system"
        set(value) = prefs.edit().putString(KEY_THEME, value).apply()

    var defaultFormat: OutputFormat
        get() = OutputFormat.fromKey(prefs.getString(KEY_DEFAULT_FORMAT, "TS"))
        set(value) = prefs.edit().putString(KEY_DEFAULT_FORMAT, value.key).apply()

    var defaultLanguage: String
        get() = prefs.getString(KEY_DEFAULT_LANG, "und") ?: "und"
        set(value) = prefs.edit().putString(KEY_DEFAULT_LANG, value).apply()

    var defaultOutputDirUri: String?
        get() = prefs.getString(KEY_DEFAULT_OUTPUT_DIR, null)
        set(value) = prefs.edit().putString(KEY_DEFAULT_OUTPUT_DIR, value).apply()

    val autoDetectTracks: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DETECT, true)

    val autoFpsDetection: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FPS, true)

    val keepTempFiles: Boolean
        get() = prefs.getBoolean(KEY_KEEP_TEMP, false)

    val showLiveLogs: Boolean
        get() = prefs.getBoolean(KEY_SHOW_LOGS, true)

    fun applyTheme() {
        applyTheme(themeMode)
    }

    companion object {
        const val KEY_THEME = "pref_theme"
        const val KEY_DEFAULT_FORMAT = "pref_default_format"
        const val KEY_DEFAULT_LANG = "pref_default_lang"
        const val KEY_DEFAULT_OUTPUT_DIR = "pref_default_output_dir"
        const val KEY_AUTO_DETECT = "pref_auto_detect"
        const val KEY_AUTO_FPS = "pref_auto_fps"
        const val KEY_KEEP_TEMP = "pref_keep_temp"
        const val KEY_SHOW_LOGS = "pref_show_logs"

        fun applyTheme(mode: String?) {
            val nightMode = when (mode) {
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }
    }
}
