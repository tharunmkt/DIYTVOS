package com.example.diytvos

import android.content.Context
import android.graphics.Color
import android.util.Log

object AdaptiveLayoutEngine {

    private const val TAG = "DIYTVOS_AdaptiveLayout"
    private const val PREFS_NAME = "diytvos_layout_prefs"
    private const val KEY_PRESET = "active_preset"
    private const val KEY_THEME = "active_theme_preset"
    private const val KEY_HIGH_CONTRAST = "high_contrast_enabled"
    private const val KEY_REDUCED_MOTION = "reduced_motion_enabled"
    private const val KEY_TEXT_SCALE = "text_scale_factor"

    enum class LayoutPreset {
        CLASSIC, MINIMAL, CINEMATIC, INFO_RICH, PRODUCTIVITY
    }

    enum class ThemePreset {
        DIYTVOS_DEFAULT, MIDNIGHT, GLASS, MINIMAL, CINEMA, HIGH_CONTRAST
    }

    data class ThemeConfig(
        val name: String,
        val backgroundColor: Int,
        val accentColor: Int,
        val surfaceColor: Int,
        val textColor: Int,
        val cardRadiusDp: Float = 16f
    )

    fun getActivePreset(c: Context): LayoutPreset {
        val name = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_PRESET, LayoutPreset.CLASSIC.name)
        return try { LayoutPreset.valueOf(name ?: LayoutPreset.CLASSIC.name) } catch (_: Exception) { LayoutPreset.CLASSIC }
    }

    fun setActivePreset(c: Context, preset: LayoutPreset) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_PRESET, preset.name).apply()
        applyPresetSettings(c, preset)
    }

    private fun applyPresetSettings(c: Context, preset: LayoutPreset) {
        val hp = c.getSharedPreferences("home_dashboard_prefs", Context.MODE_PRIVATE).edit()
        val dp = c.getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE).edit()

        when (preset) {
            LayoutPreset.CLASSIC -> {
                hp.putBoolean("dashboard_enabled", true)
                hp.putBoolean("widget_prayer", true)
                hp.putBoolean("widget_weather", true)
                Scenes.setDockRows(c, 1)
            }
            LayoutPreset.MINIMAL -> {
                hp.putBoolean("dashboard_enabled", false)
                Scenes.setDockRows(c, 1)
            }
            LayoutPreset.CINEMATIC -> {
                hp.putBoolean("dashboard_enabled", true)
                hp.putBoolean("widget_weather", false)
                hp.putBoolean("widget_prayer", false)
                Scenes.setDockRows(c, 1)
            }
            LayoutPreset.INFO_RICH -> {
                hp.putBoolean("dashboard_enabled", true)
                hp.putBoolean("widget_prayer", true)
                hp.putBoolean("widget_football", true)
                hp.putBoolean("widget_weather", true)
                hp.putBoolean("widget_news", true)
                Scenes.setDockRows(c, 2)
            }
            LayoutPreset.PRODUCTIVITY -> {
                hp.putBoolean("dashboard_enabled", true)
                hp.putBoolean("widget_notes", true)
                hp.putBoolean("widget_weather", true)
                Scenes.setDockRows(c, 2)
            }
        }
        hp.apply()
        dp.apply()
    }

    fun getActiveTheme(c: Context): ThemePreset {
        val name = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_THEME, ThemePreset.DIYTVOS_DEFAULT.name)
        return try { ThemePreset.valueOf(name ?: ThemePreset.DIYTVOS_DEFAULT.name) } catch (_: Exception) { ThemePreset.DIYTVOS_DEFAULT }
    }

    fun setActiveTheme(c: Context, theme: ThemePreset) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_THEME, theme.name).apply()
    }

    fun getThemeConfig(theme: ThemePreset): ThemeConfig {
        return when (theme) {
            ThemePreset.DIYTVOS_DEFAULT -> ThemeConfig("DIYTVOS Default", Color.argb(248, 15, 23, 42), Color.argb(255, 37, 99, 235), Color.argb(45, 255, 255, 255), Color.WHITE, 16f)
            ThemePreset.MIDNIGHT -> ThemeConfig("Midnight", Color.argb(252, 9, 14, 26), Color.argb(255, 59, 130, 246), Color.argb(35, 255, 255, 255), Color.WHITE, 18f)
            ThemePreset.GLASS -> ThemeConfig("Glass", Color.argb(200, 20, 25, 38), Color.argb(255, 96, 165, 250), Color.argb(55, 255, 255, 255), Color.WHITE, 20f)
            ThemePreset.MINIMAL -> ThemeConfig("Minimal", Color.argb(255, 5, 5, 5), Color.argb(255, 156, 163, 175), Color.argb(30, 255, 255, 255), Color.WHITE, 12f)
            ThemePreset.CINEMA -> ThemeConfig("Cinema", Color.argb(255, 10, 10, 15), Color.argb(255, 225, 29, 72), Color.argb(40, 255, 255, 255), Color.WHITE, 16f)
            ThemePreset.HIGH_CONTRAST -> ThemeConfig("High Contrast", Color.BLACK, Color.YELLOW, Color.argb(120, 255, 255, 255), Color.WHITE, 8f)
        }
    }

    fun isHighContrast(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_HIGH_CONTRAST, false)
    }

    fun setHighContrast(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIGH_CONTRAST, enabled).apply()
        if (enabled) setActiveTheme(c, ThemePreset.HIGH_CONTRAST)
    }

    fun isReducedMotion(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REDUCED_MOTION, false)
    }

    fun setReducedMotion(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_REDUCED_MOTION, enabled).apply()
    }

    fun getTextScaleFactor(c: Context): Float {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat(KEY_TEXT_SCALE, 1.0f)
    }

    fun setTextScaleFactor(c: Context, factor: Float) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putFloat(KEY_TEXT_SCALE, factor).apply()
    }
}
