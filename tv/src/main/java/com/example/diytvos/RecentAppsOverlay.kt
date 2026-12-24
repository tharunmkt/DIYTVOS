package com.example.diytvos

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Lightweight local Recent Apps store and native View overlay.
 *
 * Uses the existing SharedPreferences("clean", MODE_PRIVATE) / key "recent"
 * comma-separated package list (max 12, most-recent-first, deduplicated)
 * with a single lock protecting every read-modify-write mutation.
 */
object RecentAppsOverlay {

    private const val PREFS_NAME = "clean"
    private const val KEY_RECENT = "recent"
    private const val MAX_RECENT = 12
    private const val FOCUS_ANIM_DURATION_MS = 150L
    private const val OVERLAY_ANIM_DURATION_MS = 160L

    private val historyLock = Any()

    @Volatile
    private var showing: Boolean = false

    private var overlayRef: WeakReference<View>? = null
    private var hostRef: WeakReference<MainActivity>? = null
    private var previousFocusRef: WeakReference<View>? = null

    private data class RecentAppEntry(
        val pkg: String,
        val label: String,
        val icon: Drawable?
    )

    @JvmStatic
    fun isShowing(): Boolean {
        if (!showing) return false
        val overlay = overlayRef?.get()
        return overlay != null && overlay.parent != null
    }

    @JvmStatic
    fun clearCaches() {
        if (!isShowing()) {
            overlayRef = null
            hostRef = null
            previousFocusRef = null
            showing = false
        }
    }

    @JvmStatic
    fun markPackagesCleaned(context: Context, apps: Any?, arg: Any?) {
        // Preserved for caller compatibility with MainActivity.cleanMemory()
        // and ControlPanelOverlay.cleanMemoryWithCallback().
    }

    /**
     * Records a recently used launchable package into the shared history store.
     * Launch-intent validation runs before acquiring [historyLock] so no
     * PackageManager IPC occurs while the lock is held.
     */
    @JvmStatic
    fun recordAppUsed(context: Context, pkg: String?) {
        val cleaned = pkg?.trim() ?: return
        if (cleaned.isEmpty() || cleaned == context.packageName) return
        if (cleaned.contains(',')) return

        val appCtx = context.applicationContext ?: context
        if (resolveLaunchIntent(appCtx, cleaned) == null) return

        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(historyLock) {
            val raw = prefs.getString(KEY_RECENT, "") ?: ""
            val current = parseLocked(raw)
            val alreadyFirst = current.firstOrNull() == cleaned
            val normalizedRaw = current.joinToString(",")
            if (alreadyFirst && raw == normalizedRaw) {
                return
            }
            current.remove(cleaned)
            current.add(0, cleaned)
            while (current.size > MAX_RECENT) {
                current.removeAt(current.size - 1)
            }
            val updated = current.joinToString(",")
            if (updated != raw) {
                prefs.edit().putString(KEY_RECENT, updated).apply()
            }
        }
    }

    /**
     * Returns a consistent snapshot of stored package names (most-recent-first).
     */
    internal fun readStoredPackages(context: Context): List<String> {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(historyLock) {
            val raw = prefs.getString(KEY_RECENT, "") ?: ""
            return parseLocked(raw).toList()
        }
    }

    /**
     * Returns stored recent packages that remain installed.
     * Preserves existing memory-cleaning semantics for MainActivity.recentApps().
     */
    internal fun getInstalledRecentPackages(context: Context): List<String> {
        val appCtx = context.applicationContext ?: context
        val snapshot = readStoredPackages(appCtx)
        val result = ArrayList<String>(snapshot.size)
        for (pkg in snapshot) {
            if (pkg.isNotEmpty() && pkg != appCtx.packageName && Suggestions.installed(appCtx, pkg)) {
                result.add(pkg)
            }
        }
        return result
    }

    @JvmStatic
    fun showInActivity(context: Context) {
        val host = context as? MainActivity ?: return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            host.runOnUiThread { showInActivity(host) }
            return
        }
        if (host.isFinishing || host.isDestroyed) return

        // Capture launcher focus before dismissing any prior overlay instance.
        val capturedFocus = host.currentFocus
        dismissInternal(restoreFocus = false)
        if (capturedFocus != null) {
            previousFocusRef = WeakReference(capturedFocus)
        }

        val entries = loadLaunchableEntries(host)

        val density = host.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).roundToInt()

        val highContrastTheme = AdaptiveLayoutEngine.isHighContrast(host)
        val reducedMotion = AdaptiveLayoutEngine.isReducedMotion(host)

        val scrim = FrameLayout(host).apply {
            setBackgroundColor(if (highContrastTheme) 0xE6000000.toInt() else 0xB8000000.toInt())
            isClickable = true
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }

        val backKeyListener = View.OnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismiss()
                true
            } else {
                false
            }
        }
        scrim.setOnKeyListener(backKeyListener)
        scrim.setOnClickListener { dismiss() }

        val panelRadius = dp(18f).toFloat()
        val panelBg = GradientDrawable().apply {
            cornerRadius = panelRadius
            if (highContrastTheme) {
                setColor(Color.BLACK)
                setStroke(dp(2f).coerceAtLeast(1), Color.WHITE)
            } else {
                val base = host.themeSurfaceColorInt()
                setColor(Color.argb(245, Color.red(base), Color.green(base), Color.blue(base)))
                setStroke(dp(1f).coerceAtLeast(1), Color.argb(60, 255, 255, 255))
            }
        }

        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg
            setPadding(dp(28f), dp(24f), dp(28f), dp(22f))
            isClickable = true
            setOnKeyListener(backKeyListener)
        }

        val titleTv = TextView(host).apply {
            text = "Recent Apps"
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            ControlPanelOverlay.applyScaledTextSp(this, 22f)
        }
        panel.addView(
            titleTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val subtitleTv = TextView(host).apply {
            text = if (entries.isEmpty()) {
                "Launch apps from Home to see them here"
            } else {
                "${entries.size} recently used ${if (entries.size == 1) "app" else "apps"}"
            }
            setTextColor(if (highContrastTheme) 0xFFE5E7EB.toInt() else 0xB8FFFFFF.toInt())
            ControlPanelOverlay.applyScaledTextSp(this, 13f)
        }
        panel.addView(
            subtitleTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4f)
                bottomMargin = dp(18f)
            }
        )

        var initialFocusTarget: View? = null

        if (entries.isEmpty()) {
            val emptyTv = TextView(host).apply {
                text = "No recent apps yet."
                setTextColor(if (highContrastTheme) Color.WHITE else 0xCCFFFFFF.toInt())
                gravity = Gravity.CENTER
                ControlPanelOverlay.applyScaledTextSp(this, 15f)
                setPadding(dp(16f), dp(28f), dp(16f), dp(28f))
            }
            panel.addView(
                emptyTv,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            val scroll = HorizontalScrollView(host).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
            }
            val row = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            entries.forEachIndexed { index, entry ->
                val tile = buildAppTile(
                    host = host,
                    entry = entry,
                    density = density,
                    highContrastTheme = highContrastTheme,
                    reducedMotion = reducedMotion,
                    backKeyListener = backKeyListener
                )
                row.addView(
                    tile,
                    LinearLayout.LayoutParams(dp(136f), dp(148f)).apply {
                        if (index > 0) marginStart = dp(14f)
                    }
                )
                if (index == 0) {
                    initialFocusTarget = tile
                }
            }

            scroll.addView(
                row,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            panel.addView(
                scroll,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val closeBtn = buildCloseButton(
            host = host,
            density = density,
            highContrastTheme = highContrastTheme,
            reducedMotion = reducedMotion,
            backKeyListener = backKeyListener
        )
        panel.addView(
            closeBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.END
                topMargin = dp(18f)
            }
        )

        if (initialFocusTarget == null) {
            initialFocusTarget = closeBtn
        }

        val maxPanelWidth = (host.resources.displayMetrics.widthPixels * 0.86f).roundToInt()
            .coerceAtMost(dp(960f))
            .coerceAtLeast(dp(360f))
        val panelLp = FrameLayout.LayoutParams(
            maxPanelWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        scrim.addView(panel, panelLp)

        val root = host.root
        root.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        overlayRef = WeakReference(scrim)
        hostRef = WeakReference(host)
        showing = true

        if (reducedMotion) {
            scrim.alpha = 1f
        } else {
            scrim.alpha = 0f
            scrim.animate().alpha(1f).setDuration(OVERLAY_ANIM_DURATION_MS).start()
        }

        val target = initialFocusTarget
        scrim.post {
            if (showing && overlayRef?.get() === scrim) {
                target.requestFocus()
            }
        }
    }

    @JvmStatic
    fun dismiss() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val host = hostRef?.get()
            if (host != null) {
                host.runOnUiThread { dismissInternal(restoreFocus = true) }
                return
            }
        }
        dismissInternal(restoreFocus = true)
    }

    private fun dismissInternal(restoreFocus: Boolean) {
        val overlay = overlayRef?.get()
        val host = hostRef?.get()
        val prevFocus = previousFocusRef?.get()

        showing = false
        overlayRef = null
        hostRef = null
        previousFocusRef = null

        if (overlay != null) {
            overlay.animate().cancel()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }

        if (restoreFocus && host != null && !host.isFinishing && !host.isDestroyed) {
            if (prevFocus != null &&
                prevFocus.isAttachedToWindow &&
                prevFocus.visibility == View.VISIBLE &&
                prevFocus.isFocusable &&
                prevFocus.requestFocus()
            ) {
                return
            }
            host.root.requestFocus()
        }
    }

    private fun buildAppTile(
        host: MainActivity,
        entry: RecentAppEntry,
        density: Float,
        highContrastTheme: Boolean,
        reducedMotion: Boolean,
        backKeyListener: View.OnKeyListener
    ): LinearLayout {
        fun dp(v: Float): Int = (v * density).roundToInt()
        val radius = dp(14f).toFloat()

        val unfocusedBg = GradientDrawable().apply {
            cornerRadius = radius
            if (highContrastTheme) {
                setColor(0xFF111111.toInt())
                setStroke(dp(1.5f).coerceAtLeast(1), 0xFFB0B0B0.toInt())
            } else {
                setColor(0x22FFFFFF)
                setStroke(dp(1f).coerceAtLeast(1), 0x33FFFFFF)
            }
        }
        val focusedBg = GradientDrawable().apply {
            cornerRadius = radius
            if (highContrastTheme) {
                setColor(0xFF1F1F1F.toInt())
                setStroke(dp(2.5f).coerceAtLeast(2), Color.WHITE)
            } else {
                setColor(0x44FFFFFF)
                setStroke(dp(2f).coerceAtLeast(2), Color.WHITE)
            }
        }

        val tile = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = unfocusedBg
            setPadding(dp(12f), dp(14f), dp(12f), dp(12f))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            contentDescription = entry.label
        }

        val iconView = ImageView(host).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (entry.icon != null) {
                setImageDrawable(entry.icon)
            } else {
                setImageResource(android.R.drawable.sym_def_app_icon)
            }
        }
        tile.addView(iconView, LinearLayout.LayoutParams(dp(58f), dp(58f)))

        val labelTv = TextView(host).apply {
            text = entry.label
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            ControlPanelOverlay.applyScaledTextSp(this, 13f)
        }
        tile.addView(
            labelTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10f)
            }
        )

        tile.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) focusedBg else unfocusedBg
            HighContrastFocus.applyViewForeground(v, radius, hasFocus)
            val targetScale = if (hasFocus) 1.06f else 1.0f
            applyFocusScale(host, v, targetScale, reducedMotion)
        }

        val activate = {
            dismissInternal(restoreFocus = false)
            host.launchPackageDirect(entry.pkg, entry.label)
        }

        tile.setOnClickListener { activate() }
        tile.setOnKeyListener { v, keyCode, event ->
            if (backKeyListener.onKey(v, keyCode, event)) return@setOnKeyListener true
            if (event.action == KeyEvent.ACTION_UP &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                activate()
                true
            } else {
                false
            }
        }

        return tile
    }

    private fun buildCloseButton(
        host: MainActivity,
        density: Float,
        highContrastTheme: Boolean,
        reducedMotion: Boolean,
        backKeyListener: View.OnKeyListener
    ): TextView {
        fun dp(v: Float): Int = (v * density).roundToInt()
        val radius = dp(10f).toFloat()

        val unfocusedBg = GradientDrawable().apply {
            cornerRadius = radius
            if (highContrastTheme) {
                setColor(Color.BLACK)
                setStroke(dp(1.5f).coerceAtLeast(1), Color.WHITE)
            } else {
                setColor(0x28FFFFFF)
                setStroke(dp(1f).coerceAtLeast(1), 0x44FFFFFF)
            }
        }
        val focusedBg = GradientDrawable().apply {
            cornerRadius = radius
            setColor(if (highContrastTheme) Color.WHITE else 0xFFFFFFFF.toInt())
        }

        return TextView(host).apply {
            text = "Close"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = unfocusedBg
            setPadding(dp(22f), dp(9f), dp(22f), dp(9f))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            ControlPanelOverlay.applyScaledTextSp(this, 14f)
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) focusedBg else unfocusedBg
                setTextColor(if (hasFocus) Color.BLACK else Color.WHITE)
                HighContrastFocus.applyViewForeground(v, radius, hasFocus)
                applyFocusScale(host, v, if (hasFocus) 1.05f else 1.0f, reducedMotion)
            }
            setOnClickListener { dismiss() }
            setOnKeyListener { v, keyCode, event ->
                if (backKeyListener.onKey(v, keyCode, event)) return@setOnKeyListener true
                if (event.action == KeyEvent.ACTION_UP &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    dismiss()
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun applyFocusScale(context: Context, view: View, targetScale: Float, reducedMotion: Boolean) {
        if (reducedMotion || AdaptiveLayoutEngine.isReducedMotion(context)) {
            view.animate().cancel()
            view.scaleX = targetScale
            view.scaleY = targetScale
        } else {
            view.animate().scaleX(targetScale).scaleY(targetScale).setDuration(FOCUS_ANIM_DURATION_MS).start()
        }
    }

    private fun parseLocked(raw: String?): MutableList<String> {
        val result = ArrayList<String>()
        if (raw.isNullOrEmpty()) return result
        val seen = HashSet<String>()
        for (part in raw.split(",")) {
            val pkg = part.trim()
            if (pkg.isEmpty()) continue
            if (seen.add(pkg)) {
                result.add(pkg)
                if (result.size >= MAX_RECENT) break
            }
        }
        return result
    }

    private fun resolveLaunchIntent(context: Context, pkg: String): Intent? {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(pkg, 0)
            if (!appInfo.enabled) return null
            pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        } catch (_: Exception) {
            null
        }
    }

    private fun loadLaunchableEntries(context: Context): List<RecentAppEntry> {
        val appCtx = context.applicationContext ?: context
        val pm = appCtx.packageManager
        val snapshot = readStoredPackages(appCtx)
        val entries = ArrayList<RecentAppEntry>(snapshot.size)

        for (pkg in snapshot) {
            if (pkg.isEmpty() || pkg == appCtx.packageName) continue
            val appInfo = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                continue
            }
            if (!appInfo.enabled) continue
            val launchIntent = try {
                pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
            } catch (_: Exception) {
                null
            }
            if (launchIntent == null) continue
            val (label, icon) = try {
                val resolvedLabel = pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() } ?: pkg
                val resolvedIcon = try {
                    pm.getApplicationBanner(appInfo) ?: pm.getApplicationIcon(appInfo)
                } catch (_: Exception) {
                    null
                }
                resolvedLabel to resolvedIcon
            } catch (_: Exception) {
                continue
            }
            entries.add(RecentAppEntry(pkg = pkg, label = label, icon = icon))
        }
        return entries
    }
}
