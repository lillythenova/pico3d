package com.example.launcher

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight zero-SQLite SharedPreferences persistence for Vita3D Launcher pins,
 * custom category overrides, and user preferences.
 */
class LauncherPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasSeededFavorites(): Boolean = prefs.getBoolean(KEY_SEEDED, false)

    fun markFavoritesSeeded() {
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
    }

    /** One-time clean Home reset so previously auto-seeded apps clear cleanly on startup. */
    fun ensureCleanDefaultHomeV2() {
        if (!prefs.getBoolean(KEY_CLEAN_HOME_V2, false)) {
            prefs.edit()
                .putString(KEY_PINNED_LIST, "")
                .putBoolean(KEY_SEEDED, true)
                .putBoolean(KEY_CLEAN_HOME_V2, true)
                .apply()
        }
    }

    fun getPinnedKeys(): List<String> {
        val raw = prefs.getString(KEY_PINNED_LIST, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').filter { it.isNotBlank() }
    }

    fun setPinnedKeys(keys: List<String>) {
        prefs.edit().putString(KEY_PINNED_LIST, keys.distinct().joinToString("\n")).apply()
    }

    fun isPinned(key: String): Boolean = getPinnedKeys().contains(key)

    /** Toggles pin status and returns true if now pinned, false if unpinned. */
    fun togglePin(key: String): Boolean {
        val list = getPinnedKeys().toMutableList()
        val added = if (list.remove(key)) {
            false
        } else {
            list.add(key)
            true
        }
        setPinnedKeys(list)
        return added
    }

    fun setCategoryOverride(key: String, category: LauncherCategory) {
        prefs.edit().putString(KEY_CAT_PREFIX + key, category.name).apply()
    }

    fun getCategoryOverride(key: String): LauncherCategory? {
        return LauncherCategory.byNameOrNull(prefs.getString(KEY_CAT_PREFIX + key, null))
    }

    fun pruneMissingKeys(validKeys: Set<String>) {
        val currentPins = getPinnedKeys()
        val keptPins = currentPins.filter { validKeys.contains(it) }
        val editor = prefs.edit()
        var dirty = false
        if (keptPins.size != currentPins.size) {
            editor.putString(KEY_PINNED_LIST, keptPins.joinToString("\n"))
            dirty = true
        }
        for (prefKey in prefs.all.keys) {
            if (prefKey.startsWith(KEY_CAT_PREFIX)) {
                val appKey = prefKey.substring(KEY_CAT_PREFIX.length)
                if (!validKeys.contains(appKey)) {
                    editor.remove(prefKey)
                    dirty = true
                }
            }
        }
        if (dirty) editor.apply()
    }

    /** -2 = Custom Color Picker color, -1 = Auto shift wave theme per category, 0..7 = locked VitaWaveTheme preset id. */
    var waveThemeMode: Int
        get() = prefs.getInt(KEY_WAVE_THEME_MODE, -1)
        set(value) = prefs.edit().putInt(KEY_WAVE_THEME_MODE, value).apply()

    /** Custom ARGB color selected via the live HSV Wave Color Picker (used when waveThemeMode == WAVE_THEME_CUSTOM). */
    var customWaveColorArgb: Int
        get() = prefs.getInt(KEY_CUSTOM_WAVE_COLOR, 0xFF288CFF.toInt())
        set(value) = prefs.edit().putInt(KEY_CUSTOM_WAVE_COLOR, value).apply()

    /** 0 = PS Vita Silk Wave, 1 = Phone System Wallpaper (Transparent), 2 = Custom Photo Wallpaper. */
    var wallpaperMode: Int
        get() = prefs.getInt(KEY_WALLPAPER_MODE, WALLPAPER_VITA_WAVE)
        set(value) = prefs.edit().putInt(KEY_WALLPAPER_MODE, value).apply()

    var showSparkles: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SPARKLES, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_SPARKLES, value).apply()

    var showHomeLabels: Boolean
        get() = prefs.getBoolean(KEY_SHOW_LABELS, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_LABELS, value).apply()

    var tiltEnabled: Boolean
        get() = prefs.getBoolean(KEY_TILT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TILT_ENABLED, value).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTICS_ENABLED, value).apply()

    var poolSoundsEnabled: Boolean
        get() = prefs.getBoolean(KEY_POOL_SOUNDS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_POOL_SOUNDS_ENABLED, value).apply()

    /** 0.0 = Matte, 0.35 = Soft, 0.65 = PS Vita Gloss (default), 1.0 = High Crystal Gloss. */
    var iconSpecular: Float
        get() = prefs.getFloat(KEY_ICON_SPECULAR, 0.65f).coerceIn(0f, 1f)
        set(value) = prefs.edit().putFloat(KEY_ICON_SPECULAR, value.coerceIn(0f, 1f)).apply()

    companion object {
        private const val PREFS_NAME = "vita3d_launcher_prefs"
        private const val KEY_SEEDED = "seeded_favorites_v1"
        private const val KEY_CLEAN_HOME_V2 = "clean_home_v2"
        private const val KEY_PINNED_LIST = "pinned_keys_v1"
        private const val KEY_CAT_PREFIX = "cat_override_"
        private const val KEY_WAVE_THEME_MODE = "wave_theme_mode"
        private const val KEY_CUSTOM_WAVE_COLOR = "custom_wave_color"
        private const val KEY_WALLPAPER_MODE = "wallpaper_mode"
        private const val KEY_SHOW_SPARKLES = "show_sparkles"
        private const val KEY_SHOW_LABELS = "show_home_labels"
        private const val KEY_TILT_ENABLED = "tilt_enabled"
        private const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val KEY_POOL_SOUNDS_ENABLED = "pool_sounds_enabled"
        private const val KEY_ICON_SPECULAR = "icon_specular"

        const val WAVE_THEME_CUSTOM = -2
        const val WAVE_THEME_AUTO = -1
        const val WALLPAPER_VITA_WAVE = 0
        const val WALLPAPER_SYSTEM = 1
        const val WALLPAPER_CUSTOM_PHOTO = 2
    }
}
