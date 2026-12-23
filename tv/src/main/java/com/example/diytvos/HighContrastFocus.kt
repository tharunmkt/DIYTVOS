package com.example.diytvos

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared optional accessibility helper for High-Contrast D-pad Focus Mode.
 * Default state is OFF so standard DIYTVOS focus visuals remain unchanged unless explicitly enabled.
 * Does not modify the user's active theme, wallpaper, or navigation order.
 */
object HighContrastFocus {

    private const val PREFS_NAME = "diytvos_layout_prefs"
    private const val KEY_ENABLED = "high_contrast_focus_enabled"

    const val FOCUS_BORDER_COLOR = 0xFFFFD600.toInt() // High-visibility amber/yellow
    const val FOCUS_FILL_TINT = 0x26FFD600            // Subtle translucent tint for busy backgrounds
    const val FOCUS_BORDER_DP = 3.5f

    @Volatile
    private var cachedEnabled: Boolean? = null

    @JvmStatic
    fun isEnabled(c: Context): Boolean {
        cachedEnabled?.let { return it }
        val value = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
        cachedEnabled = value
        return value
    }

    @JvmStatic
    fun setEnabled(c: Context, enabled: Boolean) {
        cachedEnabled = enabled
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    /**
     * Applies or removes a high-contrast foreground focus border on an Android [View].
     * When High-Contrast Focus Mode is disabled, clears only the foreground border so normal visuals stay intact.
     */
    @JvmStatic
    fun applyViewForeground(v: View, cornerRadiusPx: Float, hasFocus: Boolean) {
        if (!hasFocus || !isEnabled(v.context)) {
            v.foreground = null
            return
        }
        val d = v.resources.displayMetrics.density
        v.foreground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(FOCUS_FILL_TINT)
            setStroke((FOCUS_BORDER_DP * d).toInt().coerceAtLeast(3), FOCUS_BORDER_COLOR)
        }
    }

    /**
     * Builds a focus ring drawable honoring High-Contrast Focus Mode.
     * Falls back to [defaultColor] and [defaultStrokeDp] when the accessibility setting is OFF.
     */
    @JvmStatic
    fun createFocusRing(
        c: Context,
        cornerRadiusPx: Float,
        defaultColor: Int = Color.WHITE,
        defaultStrokeDp: Float = 2f
    ): GradientDrawable {
        val d = c.resources.displayMetrics.density
        val hc = isEnabled(c)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(if (hc) FOCUS_FILL_TINT else Color.TRANSPARENT)
            setStroke(
                ((if (hc) FOCUS_BORDER_DP else defaultStrokeDp) * d).toInt().coerceAtLeast(2),
                if (hc) FOCUS_BORDER_COLOR else defaultColor
            )
        }
    }

    /**
     * Jetpack Compose modifier helper that adds a high-contrast focus border only when enabled and focused.
     */
    fun Modifier.highContrastFocusBorder(
        context: Context,
        isFocused: Boolean,
        cornerRadius: Dp = 12.dp
    ): Modifier {
        return if (isFocused && isEnabled(context)) {
            this.border(
                width = FOCUS_BORDER_DP.dp,
                color = androidx.compose.ui.graphics.Color(FOCUS_BORDER_COLOR),
                shape = RoundedCornerShape(cornerRadius)
            )
        } else {
            this
        }
    }
}
