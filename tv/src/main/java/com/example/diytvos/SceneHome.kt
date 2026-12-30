package com.example.diytvos

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.View.OnAttachStateChangeListener
import android.view.View.OnFocusChangeListener
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import com.example.diytvos.CustomMedia.getCustomAppIcon
import com.example.diytvos.CustomMedia.hasCustomAppIcon
import com.example.diytvos.CustomMedia.isRedditWallpaperActiveOnCurrentLook
import com.example.diytvos.CustomMedia.prepareFullBleedAppIcon
import com.example.diytvos.CustomMedia.skipToNextRedditWallpaperOnCurrentLook
import com.example.diytvos.Glyphs.get
import com.example.diytvos.I18n.locale
import com.example.diytvos.I18n.profileName
import com.example.diytvos.Profiles.current
import com.example.diytvos.Profiles.homePrefs
import com.example.diytvos.Profiles.list
import com.example.diytvos.Scenes.SceneView
import com.example.diytvos.Scenes.clearAllAppDockRows
import com.example.diytvos.Scenes.getAppDockRow
import com.example.diytvos.Scenes.getDockRows
import com.example.diytvos.Scenes.getDockScaleFactor
import com.example.diytvos.Scenes.isDockNamesShown
import com.example.diytvos.Scenes.isScenesLook
import com.example.diytvos.Scenes.loadAssetBitmap
import com.example.diytvos.Scenes.setAppDockRow
import com.example.diytvos.Ui.font
import com.example.diytvos.Ui.glassBackdrop
import com.example.diytvos.Ui.screen
import com.example.diytvos.Ui.textSize
import com.example.diytvos.Ui.unit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt


/**
 * Couch-TV "Night scenes" Home Screen layout and interactions:
 * - Multi-layer scene background with giant refractive glass clock & foreground depth cutouts
 * - Top-left profile pill switcher ("Person 1 | Person 2")
 * - Top-right frosted glass Moon sleep timer / quick controls button
 * - "Keep watching" horizontal frosted glass notification cards with artwork & progress bars
 * - Bottom frosted glass dock with rounded-square app icons, Settings gear popup, and More (...)
 */
@Suppress("unused")
internal class SceneHome(val host: MainActivity) {
    val sceneView: SceneView
    val overlay: FrameLayout

    /** Continue-watching / QR-login popups shown above the Nuvio and Stremio dock tiles.  */
    val watchPopups: MutableList<WatchPopup> = ArrayList()

    var whoBar: LinearLayout? = null
    var weatherBtn: LinearLayout? = null
    var weatherIcon: ImageView? = null
    var searchBtn: LinearLayout? = null
    var searchIcon: ImageView? = null
    var moonBtn: LinearLayout? = null
    var moonIcon: ImageView? = null
    var moonText: TextView? = null

    var shelfBox: LinearLayout? = null
    var shelfHeader: TextView? = null
    var shelfScroll: HorizontalScrollView? = null
    var shelfRow: LinearLayout? = null
    val shelfCards: MutableList<View> = ArrayList()
    var dashboardBox: FrameLayout? = null
    val dashboardCards: MutableList<View> = ArrayList()
    private var focusedDashboardIdx = 0
    private var dashboardHiding = false
    private val pkgWatchCache: MutableMap<String, MutableList<WatchCardData>> =
        ConcurrentHashMap()
    private val shelfThumbs = LruCache<String?, Bitmap?>(32)
    private var activeShelfTile: View? = null
    private var activeShelfPkg: String? = null
    private var shelfLoadGen = 0
    val nuvioCloud: NuvioCloud?
    val stremioCloud: StremioCloud?

    var dockContainer: LinearLayout? = null
    var dockBox: LinearLayout? = null
    var dockLabel: TextView? = null
    val dockTiles: MutableList<View> = ArrayList()
    val dockEntries: MutableList<MainActivity.AppEntry> = ArrayList()
    private val dockRowTileIndices: MutableList<MutableList<Int?>> = ArrayList()
    private val dockTileRowOf: MutableList<Int?> = ArrayList()
    private val dockVisualToBucketRow: MutableList<Int?> = ArrayList()
    private var cwSourceDockIdx = -1
    private var cwSourceDockRow = -1

    private val logoCache: MutableMap<String?, Bitmap?> = HashMap()
    private val demoArt1: Bitmap? = null
    private val demoArt2: Bitmap? = null
    private val demoArt3: Bitmap? = null

    var moreExpanded: Boolean = false
    var backDownInHome: Boolean = false
    var focusedDockIdx: Int = 0
    var focusedShelfIdx: Int = 0
    var moveDockIdx: Int = -1
    var currentDockCols: Int = 12
    var currentMaxSingleRowApps: Int = 10
    var moveWiggle: ObjectAnimator? = null
    var sheetLayer: FrameLayout? = null
    var sheetReturnFocus: View? = null

    internal class WatchCardData {
        var key: String? = null
        var pkg: String? = null
        var appName: String? = null
        var title: String? = null
        var subtitle: String? = null
        var progress: Float = 0f
        var thumb: Bitmap? = null
        var backdropUrl: String? = null
        var sourceItem: Any? = null
        var removable: Boolean = false
    }

    /** The continue-watching popup for a dock tile's app, or null when it has none.  */
    fun watchPopupFor(pkg: String?): WatchPopup? {
        for (p in watchPopups) if (p.owns(pkg)) return p
        return null
    }

    /** DPAD Up on a dock tile: moves into that tile's popup row, if one is open.  */
    private fun focusWatchPopupRow(tile: View?): Boolean {
        for (p in watchPopups) if (p.focusRow(tile)) return true
        return false
    }

    /** @param returnedFrom package of the app the launcher opened before this resume, or null.
     */
    fun onWatchPopupsResume(returnedFrom: String?) {
        // Home pressed / launcher resumed: rows reappear in place, without the entrance slide.
        suppressCwAnimUntil = SystemClock.uptimeMillis() + 700L
        for (p in watchPopups) p.onLauncherResume(returnedFrom != null && p.owns(returnedFrom))
    }

    /** Uptime until which Continue Watching rows show/hide instantly (set on resume).  */
    private var suppressCwAnimUntil: Long = 0

    fun cwAnimSuppressed(): Boolean {
        return SystemClock.uptimeMillis() < suppressCwAnimUntil
    }

    fun onWatchPopupsPause() {
        if (pendingDockFocusSync != null) {
            cancelPendingDockFocusSync()
            host.prefs.edit { putInt("last_dock_idx", focusedDockIdx) }
        }
        for (p in watchPopups) p.onLauncherPause()
        // Keep the shelf exactly as it is: on Home / return the focused tile is usually the same,
        // and Android won't re-fire its focus listener, so hiding here made the row slide in again.
        if (shelfBox != null && shelfBox!!.isVisible) {
            shelfBox!!.animate().cancel()
            if (shelfHiding) {
                hideShelfImmediate()
            } else {
                shelfBox!!.alpha = 1f
                shelfBox!!.translationY = 0f
            }
        }
    }

    fun invalidateSceneGlass() {
        if (whoBar != null) whoBar!!.invalidate()
        if (weatherBtn != null) weatherBtn!!.invalidate()
        if (searchBtn != null) searchBtn!!.invalidate()
        if (moonBtn != null) moonBtn!!.invalidate()
        if (dockBox != null) dockBox!!.invalidate()
        for (c in shelfCards) c.invalidate()
        for (c in dashboardCards) c.invalidate()
        for (p in watchPopups) p.invalidateGlass()
    }

    fun clearTransientMemory() {
        shelfThumbs.evictAll()
        for (p in watchPopups) p.clearTransientMemory()
        if (dashboardBox != null && !dashboardBox!!.isVisible) {
            dashboardBox!!.removeAllViews()
            dashboardCards.clear()
        }
    }

    fun release() {
        cancelPendingDockFocusSync()
        stopDockWiggle()
        clearTransientMemory()
        for (p in watchPopups) p.release()
    }

    private fun dp(u: Float): Int {
        return host.dp(u)
    }

    // ---------------------------------------------------------------- Top Bar (Profile pill & Control Panel in top-right)
    private fun buildTopBar() {
        val topRightRow = LinearLayout(host)
        topRightRow.orientation = LinearLayout.HORIZONTAL
        topRightRow.gravity = Gravity.CENTER_VERTICAL
        topRightRow.clipChildren = false
        topRightRow.clipToPadding = false
        val grow = dp(6f)
        topRightRow.setPadding(grow, grow, grow, grow)

        // Top-right Profile Switcher Pill (next to Control Panel button; hidden if only 1 person)
        whoBar = LinearLayout(host)
        whoBar!!.orientation = LinearLayout.HORIZONTAL
        whoBar!!.gravity = Gravity.CENTER_VERTICAL
        val pad = dp(3f)
        whoBar!!.setPadding(pad, pad, pad, pad)
        val whoGlass = MainActivity.LiquidGlass(
            dp(22f).toFloat(), 0x6614161C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        whoGlass.lens = dp(5f).toFloat()
        whoGlass.rimStrength = 0.45f
        whoBar!!.background = whoGlass
        whoBar!!.isFocusable = true
        whoBar!!.isClickable = true
        whoBar!!.isLongClickable = true

        val whoFocusRing = HighContrastFocus.createFocusRing(host, dp(22f).toFloat(), Color.WHITE, 2f)

        whoBar!!.setOnFocusChangeListener { v, has ->
            v.foreground = if (has) whoFocusRing else null
            v.animate().scaleX(if (has) 1.05f else 1f).scaleY(if (has) 1.05f else 1f)
                .setDuration(180).setInterpolator(MainActivity.LIFT).start()
            if (has) {
                hideShelf()
                showDashboard()
            } else {
                overlay.post { this.syncDashboardIfFocusChanged() }
            }
        }
        whoBar!!.setOnClickListener {
            val ps = list(host)
            if (ps.size == 2) {
                val cur = current(host).id
                val next = if (ps[0].id == cur) ps[1].id else ps[0].id
                host.switchProfile(next)
                refreshWhoBar()
                refreshKeepWatching()
                rebuildDock()
                whoBar!!.requestFocus()
            } else {
                host.showProfilePicker(false)
            }
        }
        whoBar!!.setOnLongClickListener {
            host.showProfilePicker(false)
            true
        }

        val wlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        wlp.rightMargin = dp(10f)
        topRightRow.addView(whoBar, wlp)
        refreshWhoBar()

        // Top-right Weather Shortcut Button (icon only; opens 5-day forecast UI like Classic Home)
        val mSize = dp(42f)
        weatherBtn = LinearLayout(host)
        weatherBtn!!.orientation = LinearLayout.HORIZONTAL
        weatherBtn!!.gravity = Gravity.CENTER
        val weatherGlass = MainActivity.LiquidGlass(
            mSize / 2f, 0x6614161C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        weatherGlass.lens = dp(5f).toFloat()
        weatherGlass.rimStrength = 0.45f
        weatherBtn!!.background = weatherGlass
        weatherBtn!!.isFocusable = true
        weatherBtn!!.isClickable = true
        weatherBtn!!.isLongClickable = true

        weatherIcon = ImageView(host)
        weatherIcon!!.setImageBitmap(get("cloud", dp(19f), -0xb0b0a))
        weatherBtn!!.addView(weatherIcon, LinearLayout.LayoutParams(dp(19f), dp(19f)))

        val weatherFocusRing = HighContrastFocus.createFocusRing(host, mSize / 2f, Color.WHITE, 2f)

        weatherBtn!!.setOnFocusChangeListener { v, has ->
            v.foreground = if (has) weatherFocusRing else null
            v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f)
                .setDuration(180).setInterpolator(MainActivity.LIFT).start()
            if (has) {
                hideShelf()
                showDashboard()
            } else {
                overlay.post { this.syncDashboardIfFocusChanged() }
            }
        }
        weatherBtn!!.setOnClickListener { host.showWeather() }
        weatherBtn!!.setOnLongClickListener {
            host.showWeather()
            true
        }

        val wxlp = LinearLayout.LayoutParams(mSize, mSize)
        wxlp.rightMargin = dp(10f)
        topRightRow.addView(weatherBtn, wxlp)
        refreshWeatherBtn()

        // Top-right Search Shortcut Button (next to Weather, beside Control Panel)
        searchBtn = LinearLayout(host)
        searchBtn!!.orientation = LinearLayout.HORIZONTAL
        searchBtn!!.gravity = Gravity.CENTER
        val searchGlass = MainActivity.LiquidGlass(
            mSize / 2f, 0x6614161C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        searchGlass.lens = dp(5f).toFloat()
        searchGlass.rimStrength = 0.45f
        searchBtn!!.background = searchGlass
        searchBtn!!.isFocusable = true
        searchBtn!!.isClickable = true
        searchBtn!!.isLongClickable = true

        searchIcon = ImageView(host)
        searchIcon!!.setImageBitmap(get("search", dp(19f), -0xb0b0a))
        searchBtn!!.addView(searchIcon, LinearLayout.LayoutParams(dp(19f), dp(19f)))

        val searchFocusRing = HighContrastFocus.createFocusRing(host, mSize / 2f, Color.WHITE, 2f)

        searchBtn!!.setOnFocusChangeListener { v, has ->
            v.foreground = if (has) searchFocusRing else null
            v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f)
                .setDuration(180).setInterpolator(MainActivity.LIFT).start()
            if (has) {
                hideShelf()
                showDashboard()
            } else {
                overlay.post { this.syncDashboardIfFocusChanged() }
            }
        }
        searchBtn!!.setOnClickListener { host.showSearch(null) }
        searchBtn!!.setOnLongClickListener {
            host.showSearch(null)
            true
        }

        val sxlp = LinearLayout.LayoutParams(mSize, mSize)
        sxlp.rightMargin = dp(10f)
        topRightRow.addView(searchBtn, sxlp)
        refreshSearchBtn()

        // Top-right Control Panel Button
        moonBtn = LinearLayout(host)
        moonBtn!!.orientation = LinearLayout.HORIZONTAL
        moonBtn!!.gravity = Gravity.CENTER
        val moonGlass = MainActivity.LiquidGlass(
            mSize / 2f, 0x6614161C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        moonGlass.lens = dp(5f).toFloat()
        moonGlass.rimStrength = 0.45f
        moonBtn!!.background = moonGlass
        moonBtn!!.isFocusable = true
        moonBtn!!.isClickable = true
        moonBtn!!.isLongClickable = true

        moonIcon = ImageView(host)
        moonIcon!!.setImageBitmap(get("controls", dp(19f), -0xb0b0a))
        moonBtn!!.addView(moonIcon, LinearLayout.LayoutParams(dp(19f), dp(19f)))

        moonText = TextView(host)
        textSize(moonText!!, 11f)
        moonText!!.typeface = font(host, "semibold")
        moonText!!.setTextColor(-0xb0b0a)
        moonText!!.isVisible = false
        val mtlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        mtlp.leftMargin = dp(6f)
        moonBtn!!.addView(moonText, mtlp)

        val moonFocusRing = HighContrastFocus.createFocusRing(host, mSize / 2f, Color.WHITE, 2f)

        moonBtn!!.setOnFocusChangeListener { v, has ->
            v.foreground = if (has) moonFocusRing else null
            v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f)
                .setDuration(180).setInterpolator(MainActivity.LIFT).start()
            if (has) {
                hideShelf()
                showDashboard()
            } else {
                overlay.post { this.syncDashboardIfFocusChanged() }
            }
        }
        moonBtn!!.setOnClickListener { host.showControlCenter() }
        moonBtn!!.setOnLongClickListener {
            host.showControlCenter()
            true
        }

        val mlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, mSize
        )
        topRightRow.addView(moonBtn, mlp)
        refreshMoonBtn()

        val trlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        )
        trlp.rightMargin = dp(40f) - grow
        trlp.topMargin = dp(28f) - grow
        overlay.addView(topRightRow, trlp)
    }

    fun refreshWhoBar() {
        if (whoBar == null) return
        whoBar!!.removeAllViews()
        val ps: MutableList<Profiles.Profile> = list(host)
        if (ps.size <= 1) {
            whoBar!!.visibility = View.GONE
            return
        }
        whoBar!!.visibility = View.VISIBLE
        val curId = current(host).id
        for (p in ps) {
            val active = p.id == curId
            val pill = TextView(host)
            textSize(pill, 11f)
            pill.typeface = font(host, "semibold")
            pill.text = profileName(host, p.name)
            pill.setPadding(dp(13f), dp(6f), dp(13f), dp(6f))
            pill.setSingleLine(true)
            if (active) {
                val abg = GradientDrawable()
                abg.cornerRadius = dp(18f).toFloat()
                abg.setColor(-0xd000001)
                pill.background = abg
                pill.setTextColor(-0xeeeeec)
            } else {
                pill.setTextColor(-0x470b0b0a)
            }
            whoBar!!.addView(
                pill, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    fun refreshWeatherBtn() {
        if (weatherBtn == null) return
        val show = isWeatherShortcutEnabled(host) && Weather.enabled(host)
        weatherBtn!!.isVisible = show
    }

    fun refreshSearchBtn() {
        if (searchBtn == null) return
        val show = isSearchShortcutEnabled(host)
        searchBtn!!.isVisible = show
    }

    fun refreshMoonBtn() {
        if (moonBtn == null) return
        val left: Int = SleepReceiver.timerLeft(host)
        val mSize = dp(42f)
        if (left > 0) {
            val moonLabel = "$left${I18n.resourceString(host, R.string.text_m)}"
            moonText!!.text = moonLabel
            moonText!!.isVisible = true
            moonBtn!!.setPadding(dp(13f), 0, dp(14f), 0)
        } else {
            moonText!!.isVisible = false
            moonBtn!!.setPadding(dp(11.5f), 0, dp(11.5f), 0)
        }
        moonBtn!!.minimumWidth = mSize
    }

    internal val dockClearTopPx: Int
        get() {
            var rows =
                if (dockRowTileIndices.isEmpty()) getDockRows(host) else dockRowTileIndices.size
            rows = max(1, min(3, rows))
            val scale = getDockScaleFactor(host)
            val tileSize = max(dp(26f), (dp(54f) * scale).roundToInt())
            val tileGap = max(dp(4f), (dp(10f) * scale).roundToInt())
            val padV = max(dp(6f), (dp(10f) * scale).roundToInt())
            val dockBoxH = 2 * padV + rows * tileSize + max(0, rows - 1) * tileGap
            val tooltipH = if (isDockNamesShown(host)) (dp(26f) + dp(5f) + dp(5f)) else 0
            return host.screenH - dp(14f) - dockBoxH - tooltipH
        }

    val shelfTopPx: Int
        get() {
            val dockClearTop = this.dockClearTopPx
            val cardAreaH = dp(96f)
            val dockPadAbove = dp(4f)
            return max(dp(176f), min(dp(SHELF_TOP_DP), dockClearTop - dockPadAbove - cardAreaH))
        }

    val dashboardTopPx: Int
        get() {
            val dockClearTop = this.dockClearTopPx
            // Widget cards are taller than CW cards (6dp top pad + 96dp card height = 102dp visual bottom).
            // Reserve 14dp clean breathing space above the dock (and above the app title tooltip when shown).
            val widgetVisualH = dp(102f)
            val desiredGap = dp(14f)
            val defaultTop = dp(SHELF_TOP_DP) - dp(2f)
            return max(dp(166f), min(defaultTop, dockClearTop - desiredGap - widgetVisualH))
        }

    fun updateShelfAndDashboardTopMargin() {
        val topPx = this.shelfTopPx
        if (shelfBox != null && shelfBox!!.layoutParams is FrameLayout.LayoutParams) {
            val slp = shelfBox!!.layoutParams as FrameLayout.LayoutParams
            if (slp.topMargin != topPx) {
                slp.topMargin = topPx
                shelfBox!!.layoutParams = slp
            }
        }
        if (dashboardBox != null && dashboardBox!!.layoutParams is FrameLayout.LayoutParams) {
            val dlp = dashboardBox!!.layoutParams as FrameLayout.LayoutParams
            val dbTop = this.dashboardTopPx
            if (dlp.topMargin != dbTop) {
                dlp.topMargin = dbTop
                dashboardBox!!.layoutParams = dlp
            }
        }
    }

    private fun buildKeepWatchingShelf() {
        val pad = dp(SHELF_HEADER_GAP_DP)
        shelfBox = object : LinearLayout(host) {
            override fun hasOverlappingRendering(): Boolean {
                return false
            }
        }
        shelfBox!!.orientation = LinearLayout.VERTICAL
        shelfBox!!.clipChildren = false
        shelfBox!!.clipToPadding = false
        shelfBox!!.visibility = View.GONE

        shelfHeader = TextView(host)
        textSize(shelfHeader!!, 11.5f)
        shelfHeader!!.typeface = font(host, "semibold")
        shelfHeader!!.setTextColor(-0x380b0b0a)
        shelfHeader!!.setShadowLayer(dp(6f).toFloat(), 0f, dp(1f).toFloat(), -0x80000000)
        shelfHeader!!.text = I18n.resourceString(host, R.string.text_continue_watching_5df929)
        val hlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        hlp.bottomMargin = 0
        hlp.leftMargin = pad + dp(2f)
        shelfBox!!.addView(shelfHeader, hlp)

        shelfRow = object : LinearLayout(host) {
            override fun hasOverlappingRendering(): Boolean {
                return false
            }
        }
        shelfRow!!.orientation = LinearLayout.HORIZONTAL
        shelfRow!!.clipChildren = false
        shelfRow!!.clipToPadding = false
        shelfRow!!.setPadding(pad, pad, pad, pad)

        shelfScroll = HorizontalScrollView(host)
        shelfScroll!!.isHorizontalScrollBarEnabled = false
        shelfScroll!!.overScrollMode = View.OVER_SCROLL_NEVER
        shelfScroll!!.isFocusable = false
        shelfScroll!!.clipChildren = false
        shelfScroll!!.clipToPadding = false
        shelfScroll!!.addView(
            shelfRow, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        shelfBox!!.addView(
            shelfScroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val slp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        )
        slp.leftMargin = dp(SHELF_LEFT_DP) - pad
        slp.rightMargin = dp(SHELF_LEFT_DP) - pad
        slp.topMargin = this.shelfTopPx
        overlay.addView(shelfBox, slp)
    }

    private fun buildDashboardBox() {
        dashboardBox = object : FrameLayout(host) {
            override fun hasOverlappingRendering(): Boolean {
                return false
            }
        }
        dashboardBox!!.clipChildren = false
        dashboardBox!!.clipToPadding = false
        dashboardBox!!.visibility = View.GONE
        val dlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        )
        dlp.leftMargin = dp(SHELF_LEFT_DP)
        dlp.rightMargin = dp(SHELF_LEFT_DP)
        dlp.topMargin = this.dashboardTopPx
        overlay.addView(dashboardBox, dlp)
    }

    val isDashboardShowing: Boolean
        get() = dashboardBox != null && dashboardBox!!.isVisible && !dashboardHiding && dashboardCards.isNotEmpty()

    private val isAnyAppDockTileFocused: Boolean
        get() {
            val f = host.currentFocus ?: return false
            val idx = dockTiles.indexOf(f)
            if (idx < 0 || idx >= dockEntries.size) return false
            val a = dockEntries[idx]
            return (GEAR_KEY != a.key) && (MORE_KEY != a.key) && !a.pkg.isNullOrEmpty()
        }

    fun syncDashboardIfFocusChanged() {
        if (host.menuLayer != null || pendingDockFocusSync != null) {
            return
        }
        if (!HomeDashboard.isEnabled(host) || moreExpanded || moveDockIdx >= 0 || sheetLayer != null) {
            hideDashboard()
            return
        }
        val f = host.currentFocus
        if (f != null && dashboardCards.contains(f)) {
            return
        }
        if ((this.isAnyAppDockTileFocused && !HomeDashboard.isShowWhenNoCw(host)) || this.isShelfShowing || this.isAnyPopupShowing) {
            hideDashboard()
        } else {
            showDashboard()
        }
    }

    fun refreshDashboard() {
        if (!HomeDashboard.isEnabled(host)) {
            if (dashboardBox != null) dashboardBox!!.removeAllViews()
            dashboardCards.clear()
            hideDashboardImmediate()
            return
        }
        if (this.isDashboardShowing) {
            populateDashboard(true)
        } else {
            if (dashboardBox != null) dashboardBox!!.removeAllViews()
            dashboardCards.clear()
            syncDashboardIfFocusChanged()
        }
    }

    fun refreshDashboardInPlace() {
        if (!HomeDashboard.isEnabled(host)) {
            if (dashboardBox != null) dashboardBox!!.removeAllViews()
            dashboardCards.clear()
            hideDashboardImmediate()
            return
        }
        if (dashboardBox != null && dashboardBox!!.isNotEmpty() && dashboardCards.isNotEmpty()) {
            HomeDashboard.refreshCardsInPlace(dashboardCards)
            if (!this.isDashboardShowing) {
                syncDashboardIfFocusChanged()
            }
            return
        }
        syncDashboardIfFocusChanged()
    }

    fun showDashboard() {
        if (dashboardBox == null || !HomeDashboard.isEnabled(host) || moreExpanded || moveDockIdx >= 0 || sheetLayer != null) {
            hideDashboard()
            return
        }
        if (dashboardBox!!.isVisible && !dashboardHiding && dashboardCards.isNotEmpty()) {
            return
        }
        if (dashboardBox!!.isNotEmpty() && dashboardCards.isNotEmpty()) {
            val wasHiding = dashboardHiding
            dashboardHiding = false
            dashboardBox!!.animate().cancel()
            dashboardBox!!.isVisible = true
            if (cwAnimSuppressed()) {
                dashboardBox!!.alpha = 1f
                dashboardBox!!.translationY = 0f
            } else {
                if (!wasHiding) {
                    dashboardBox!!.alpha = 0f
                    dashboardBox!!.translationY = dp(8f).toFloat()
                }
                dashboardBox!!.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180)
                    .setInterpolator(MainActivity.LIFT)
                    .withEndAction(null)
                    .start()
            }
            return
        }
        populateDashboard(false)
    }

    private fun populateDashboard(keepFocus: Boolean) {
        if (dashboardBox == null) return
        val focusedIdx = if (keepFocus) dashboardCards.indexOf(host.currentFocus) else -1
        dashboardBox!!.removeAllViews()
        dashboardCards.clear()
        val row: View? = HomeDashboard.buildDashboardView(
            host,
            host.glassSource,
            host.screenW,
            host.screenH,
            host.unit,
            dashboardCards
        )
        if (row == null || dashboardCards.isEmpty()) {
            hideDashboardImmediate()
            return
        }
        for (i in dashboardCards.indices) {
            val card = dashboardCards[i]
            val prev = card.onFocusChangeListener
            card.setOnFocusChangeListener { v, has ->
                if (has) focusedDashboardIdx = i
                prev?.onFocusChange(v, has)
                if (!has) overlay.post { this.syncDashboardIfFocusChanged() }
            }
        }
        if (focusedDashboardIdx >= dashboardCards.size) {
            focusedDashboardIdx = max(0, dashboardCards.size - 1)
        }
        dashboardBox!!.addView(
            row, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val wasVisible = dashboardBox!!.isVisible && !dashboardHiding
        dashboardHiding = false
        dashboardBox!!.animate().cancel()
        dashboardBox!!.isVisible = true
        if (wasVisible || cwAnimSuppressed()) {
            dashboardBox!!.alpha = 1f
            dashboardBox!!.translationY = 0f
        } else {
            dashboardBox!!.alpha = 0f
            dashboardBox!!.translationY = dp(8f).toFloat()
            dashboardBox!!.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180)
                .setInterpolator(MainActivity.LIFT)
                .withEndAction(null)
                .start()
        }
        if (focusedIdx >= 0 && dashboardCards.isNotEmpty()) {
            dashboardCards[min(focusedIdx, dashboardCards.size - 1)].requestFocus()
        }
    }

    private fun focusRememberedDashboardCard() {
        if (dashboardCards.isEmpty()) return
        val idx = max(0, min(focusedDashboardIdx, dashboardCards.size - 1))
        focusedDashboardIdx = idx
        val target = dashboardCards[idx]
        if (idx == 0) {
            var p = target.parent
            while (p is View) {
                if (p is HorizontalScrollView) {
                    p.smoothScrollTo(0, 0)
                    break
                }
                p = p.parent
            }
        }
        target.requestFocus()
    }

    fun hideDashboardImmediate() {
        dashboardHiding = false
        if (dashboardBox != null) {
            dashboardBox!!.animate().cancel()
            dashboardBox!!.alpha = 1f
            dashboardBox!!.translationY = 0f
            dashboardBox!!.isVisible = false
        }
    }

    fun hideDashboard() {
        if (cwAnimSuppressed()) {
            hideDashboardImmediate()
            return
        }
        if (dashboardBox == null || !dashboardBox!!.isVisible) {
            dashboardHiding = false
            if (dashboardBox != null) {
                dashboardBox!!.isVisible = false
            }
            return
        }
        if (dashboardHiding) return
        dashboardHiding = true
        dashboardBox!!.animate().cancel()
        dashboardBox!!.animate()
            .alpha(0f)
            .translationY(dp(6f).toFloat())
            .setDuration(130)
            .withEndAction {
                if (dashboardHiding) {
                    dashboardHiding = false
                    dashboardBox!!.isVisible = false
                    dashboardBox!!.translationY = 0f
                }
            }
            .start()
    }

    fun refreshKeepWatching() {
        if (shelfRow == null) return
        shelfHeader!!.text = I18n.resourceString(host, R.string.text_continue_watching_5df929)
        if (!host.cwEnabled() || moreExpanded) {
            pkgWatchCache.clear()
            hideShelf()
            return
        }
        val curPkg = activeShelfPkg
        val dockPkgs: MutableList<String> = ArrayList()
        for (e in dockEntries) {
            val pkgVal = e.pkg
            if (!pkgVal.isNullOrEmpty() && (GEAR_KEY != e.key) && (MORE_KEY != e.key)) {
                val p: WatchPopup? = watchPopupFor(pkgVal)
                if (p == null) {
                    dockPkgs.add(pkgVal)
                }
            }
        }
        val gen = ++shelfLoadGen
        host.io.execute {
            if (!curPkg.isNullOrEmpty()) {
                val curCards = loadWatchCardsForPackage(curPkg)
                pkgWatchCache[curPkg] = curCards
                host.handler.post {
                    if (gen != shelfLoadGen || curPkg != activeShelfPkg) return@post
                    populateWatchRow(curPkg, curCards)
                }
            }
            for (p in dockPkgs) {
                if (p == curPkg) continue
                val cards = loadWatchCardsForPackage(p)
                pkgWatchCache[p] = cards
                for (cd in cards) {
                    if (cd.thumb == null && !cd.backdropUrl.isNullOrEmpty()) {
                        val b: Bitmap? = Suggestions.image(host, cd.backdropUrl, "w300", 240)
                        if (b != null) {
                            shelfThumbs.put(cd.backdropUrl, b)
                            cd.thumb = b
                        }
                    }
                }
            }
        }
    }

    private var pendingDockFocusSync: Runnable? = null

    private fun cancelPendingDockFocusSync() {
        if (pendingDockFocusSync != null) {
            overlay.removeCallbacks(pendingDockFocusSync)
            pendingDockFocusSync = null
        }
    }

    private fun flushPendingDockFocusSync() {
        if (pendingDockFocusSync != null) {
            val r = pendingDockFocusSync
            overlay.removeCallbacks(r)
            pendingDockFocusSync = null
            r!!.run()
        }
    }

    private fun scheduleDockFocusSync(
        tile: View?,
        a: MainActivity.AppEntry,
        isGear: Boolean,
        isMore: Boolean,
        popup: WatchPopup?
    ) {
        cancelPendingDockFocusSync()
        pendingDockFocusSync = Runnable {
            pendingDockFocusSync = null
            if (host.currentFocus !== tile) return@Runnable
            host.prefs.edit { putInt("last_dock_idx", focusedDockIdx) }
            popup?.onTileFocus(tile, a.pkg, moveDockIdx < 0)
            onDockTileFocusForShelf(tile, a, isGear, isMore, popup, true)
        }
        overlay.postDelayed(pendingDockFocusSync, 150L)
    }

    fun onDockTileFocusForShelf(
        tile: View?,
        a: MainActivity.AppEntry?,
        isGear: Boolean,
        isMore: Boolean,
        popup: WatchPopup?,
        has: Boolean
    ) {
        if (has) {
            if (isGear || isMore || a == null || a.pkg.isNullOrEmpty()) {
                hideShelf()
                showDashboard()
                return
            }
            if (moveDockIdx >= 0 || moreExpanded || (popup?.isShowing() == true)) {
                hideDashboard()
                hideShelf()
                return
            }
            if (!host.cwEnabled()) {
                hideShelf()
                if (HomeDashboard.isShowWhenNoCw(host)) {
                    showDashboard()
                } else {
                    hideDashboard()
                }
                return
            }
            val pkgVal = a.pkg
            if (pkgVal != null) showShelfForPackage(tile, pkgVal)
        } else {
            overlay.post { this.hideShelfIfFocusLeft() }
            overlay.post { this.syncDashboardIfFocusChanged() }
        }
    }

    private var shelfHiding = false

    private fun showShelfForPackage(tile: View?, pkg: String) {
        activeShelfTile = tile
        activeShelfPkg = pkg
        shelfHeader!!.text = I18n.resourceString(host, R.string.text_continue_watching_5df929)
        val cached = pkgWatchCache[pkg]
        if (!cached.isNullOrEmpty()) {
            hideDashboard()
            populateWatchRow(pkg, cached)
        } else if (cached != null) {
            animateShelfOut()
            if (HomeDashboard.isShowWhenNoCw(host)) {
                showDashboard()
            } else {
                hideDashboard()
            }
        } else if (!HomeDashboard.isShowWhenNoCw(host)) {
            hideDashboard()
        }
        val gen = ++shelfLoadGen
        host.io.execute {
            val fresh = loadWatchCardsForPackage(pkg)
            pkgWatchCache[pkg] = fresh
            host.handler.post {
                if (gen != shelfLoadGen || pkg != activeShelfPkg) return@post
                populateWatchRow(pkg, fresh)
            }
        }
    }

    private fun hideShelfIfFocusLeft() {
        val f = host.currentFocus
        if (f != null && (f === activeShelfTile || shelfCards.contains(f)
                    || host.menuLayer != null || sheetLayer != null)
        ) {
            return
        }
        if (f != null && dockTiles.contains(f)) {
            return
        }
        hideShelf()
    }

    fun hideShelf() {
        // A continue-watching popup took over (or the launcher just resumed): swap instantly.
        if (this.isAnyPopupShowing || cwAnimSuppressed()) {
            hideShelfImmediate()
            return
        }
        activeShelfTile = null
        activeShelfPkg = null
        animateShelfOut()
    }

    val isShelfShowing: Boolean
        /** Whether the Keep Watching shelf is on screen (and not fading away).  */
        get() = shelfBox != null && shelfBox!!.isVisible && !shelfHiding && shelfCards.isNotEmpty()

    val isAnyPopupShowing: Boolean
        get() {
            for (p in watchPopups) if (p.isShowing()) return true
            return false
        }

    fun isOtherPopupShowing(self: WatchPopup?): Boolean {
        for (p in watchPopups) if (p !== self && p.isShowing()) return true
        return false
    }

    fun hideShelfImmediate() {
        activeShelfTile = null
        activeShelfPkg = null
        lastWatchSig = ""
        shelfHiding = false
        if (shelfRow != null) shelfRow!!.removeAllViews()
        shelfCards.clear()
        if (shelfBox != null) {
            shelfBox!!.animate().cancel()
            shelfBox!!.alpha = 1f
            shelfBox!!.translationY = 0f
            shelfBox!!.isVisible = false
        }
    }

    private fun animateShelfOut() {
        lastWatchSig = ""
        shelfCards.clear()
        if (shelfBox == null || !shelfBox!!.isVisible) {
            shelfHiding = false
            if (shelfRow != null) shelfRow!!.removeAllViews()
            if (shelfBox != null) shelfBox!!.isVisible = false
            return
        }
        if (shelfHiding) return
        shelfHiding = true
        shelfBox!!.animate().cancel()
        shelfBox!!.animate()
            .alpha(0f)
            .translationY(dp(8f).toFloat())
            .setDuration(140)
            .withEndAction {
                if (shelfHiding) {
                    shelfHiding = false
                    shelfBox!!.isVisible = false
                    shelfBox!!.translationY = 0f
                    if (shelfRow != null) shelfRow!!.removeAllViews()
                }
            }
            .start()
    }

    fun loadWatchCardsForPackage(pkg: String?): MutableList<WatchCardData> {
        val out: MutableList<WatchCardData> = ArrayList()
        if (pkg.isNullOrEmpty()) return out
        var cloud: WatchCloud? = null
        if (nuvioCloud != null && nuvioCloud.ownsPackage(pkg)) cloud = nuvioCloud
        else if (stremioCloud != null && stremioCloud.ownsPackage(pkg)) cloud = stremioCloud
        if (cloud != null && cloud.popupEnabled() && cloud.isSignedIn()) {
            try {
                var cloudItems: MutableList<WatchCloud.Item>? = cloud.loadCache(cloud.profile())
                if (cloudItems.isNullOrEmpty()) {
                    cloudItems = cloud.continueWatching(cloud.profile(), MAX_SHELF_ITEMS)
                }
                if (cloudItems != null) {
                    val appName: String? = host.appLabel(pkg)
                    for (it in cloudItems) {
                        if (out.size >= MAX_SHELF_ITEMS) break
                        val c = WatchCardData()
                        c.key = "${cloud.name().lowercase(Locale.ROOT)}:${it.contentId}"
                        c.pkg = pkg
                        c.appName = appName
                        val titleVal = it.title
                        c.title = if (titleVal.isNullOrEmpty())
                            (if (it.isSeries()) I18n.resourceString(
                                host,
                                R.string.text_series
                            ) else I18n.resourceString(host, R.string.text_movie))
                        else
                            titleVal
                        val sub = StringBuilder()
                        if (it.season >= 0 && it.episode >= 0) sub.append('S').append(it.season)
                            .append(" · E").append(it.episode)
                        else if (it.episode >= 0) sub.append('E').append(it.episode)
                        val leftMin = max(0L, it.duration - it.position) / 60000L
                        if (it.upNext) {
                            if (sub.isNotEmpty()) sub.append(" · ")
                            sub.append(I18n.resourceString(host, R.string.text_up_next))
                        } else if (leftMin > 0) {
                            if (sub.isNotEmpty()) sub.append(" · ")
                            sub.append(leftMin)
                                .append(I18n.resourceString(host, R.string.text_min_left))
                        }
                        if (sub.isEmpty()) sub.append(
                            I18n.resourceString(
                                host,
                                R.string.text_resume_playback
                            )
                        )
                        c.subtitle = sub.toString()
                        c.progress = max(0.05f, min(1.0f, it.fraction()))
                        val base: String? = it.baseId()
                        c.backdropUrl = if (base != null && base.startsWith("tt"))
                            "https://images.metahub.space/background/medium/$base/img"
                        else
                            it.poster
                        if (!c.backdropUrl.isNullOrEmpty()) {
                            c.thumb = shelfThumbs.get(c.backdropUrl)
                        }
                        out.add(c)
                    }
                    if (out.isNotEmpty()) return out
                }
            } catch (_: Exception) {
            }
        }
        val cw = MediaWatchService.Store.listForPackage(host, pkg, MAX_SHELF_ITEMS)
        val appName: String? = host.appLabel(pkg)
        for (it in cw) {
            if (out.size >= MAX_SHELF_ITEMS) break
            val c = WatchCardData()
            c.key = it.key
            c.pkg = pkg
            c.appName = appName
            val titleVal = it.title
            c.title = titleVal
            val overviewVal = it.overview
            val remMin = it.remainingMin
            if (remMin > 0 && !overviewVal.isNullOrEmpty() && overviewVal != titleVal) {
                c.subtitle = "$overviewVal · $remMin${I18n.resourceString(
                    host,
                    R.string.text_min_left
                )}"
            } else if (remMin > 0) {
                c.subtitle = "$remMin${I18n.resourceString(host, R.string.text_min_left)}"
            } else if (!overviewVal.isNullOrEmpty()) {
                c.subtitle = overviewVal
            } else {
                c.subtitle = I18n.resourceString(host, R.string.text_resume_playback)
            }
            c.progress = if (it.progress > 0) it.progress else 0.08f
            val bd = it.backdrop
            c.backdropUrl = bd
            c.sourceItem = it
            c.removable = true
            if (!bd.isNullOrEmpty()) {
                c.thumb = shelfThumbs.get(bd)
            }
            out.add(c)
        }
        return out
    }

    private var lastWatchSig = ""

    private fun populateWatchRow(
        pkg: String?,
        cards: MutableList<WatchCardData>?,
        forcedFocusSlot: Int = -1
    ) {
        if (cards.isNullOrEmpty() || !host.cwEnabled() || moreExpanded || moveDockIdx >= 0 || pkg == null || (pkg != activeShelfPkg)) {
            val wasFocusedInShelf = shelfCards.contains(host.currentFocus)
            animateShelfOut()
            if (wasFocusedInShelf) {
                focusDock(focusedDockIdx)
            }
            if (!moreExpanded && moveDockIdx < 0 && !this.isAnyPopupShowing && HomeDashboard.isShowWhenNoCw(
                    host
                )
            ) {
                showDashboard()
            }
            return
        }
        hideDashboard()
        val wasVisible = shelfBox!!.isVisible && !shelfHiding
        val sb = StringBuilder(pkg).append("::")
        run {
            var i = 0
            while (i < cards.size && i < MAX_SHELF_ITEMS) {
                val c = cards[i]
                sb.append(c.key).append('|').append(c.title).append('|').append(c.subtitle)
                    .append('|').append(c.progress).append(';')
                i++
            }
        }
        val sig = sb.toString()
        if (sig == lastWatchSig && shelfCards.isNotEmpty() && wasVisible) {
            if (forcedFocusSlot >= 0) {
                shelfCards[min(forcedFocusSlot, shelfCards.size - 1)].requestFocus()
            }
            return
        }
        val currentSlot = shelfCards.indexOf(host.currentFocus)
        val focusedSlot = if (forcedFocusSlot >= 0) forcedFocusSlot else currentSlot
        lastWatchSig = sig
        if (dockBox != null) dockBox!!.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        shelfRow!!.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        shelfRow!!.removeAllViews()
        shelfCards.clear()
        if (shelfScroll != null) shelfScroll!!.scrollTo(0, 0)
        val cardW = dp(SHELF_CARD_W_DP)
        val cardH = dp(SHELF_CARD_H_DP)
        val gap = dp(SHELF_CARD_GAP_DP)
        var i = 0
        while (i < cards.size && i < MAX_SHELF_ITEMS) {
            val data = cards[i]
            val card = buildWatchCard(data, i, cardW, cardH)
            val lp = LinearLayout.LayoutParams(cardW, cardH)
            if (i > 0) lp.leftMargin = gap
            shelfRow!!.addView(card, lp)
            shelfCards.add(card)
            i++
        }
        val wasHiding = shelfHiding
        shelfHiding = false
        shelfBox!!.animate().cancel()
        shelfBox!!.isVisible = true
        if (wasVisible || this.isAnyPopupShowing || cwAnimSuppressed()) {
            // Switching between apps that both have a continue-watching row: no re-animation.
            shelfBox!!.alpha = 1f
            shelfBox!!.translationY = 0f
        } else {
            if (!wasHiding) {
                shelfBox!!.alpha = 0f
                shelfBox!!.translationY = dp(10f).toFloat()
            }
            shelfBox!!.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180)
                .setInterpolator(MainActivity.LIFT)
                .withEndAction(null)
                .start()
        }
        shelfRow!!.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        if (focusedSlot >= 0 && shelfCards.isNotEmpty()) {
            shelfCards[min(focusedSlot, shelfCards.size - 1)].requestFocus()
        }
        if (dockBox != null) dockBox!!.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }

    @JvmOverloads
    fun buildWatchCard(
        d: WatchCardData,
        index: Int,
        cardW: Int,
        cardH: Int,
        onFocus: OnFocusChangeListener? = OnFocusChangeListener { _, has ->
            if (has) {
                focusedShelfIdx = index
            } else {
                overlay.post { this.hideShelfIfFocusLeft() }
            }
        }
    ): View {
        val card = watchCard(d, cardW, cardH, onFocus)
        card.isLongClickable = true
        card.setOnClickListener { openWatchCard(d) }
        card.setOnLongClickListener { v ->
            showWatchCardMenu(v, d)
            true
        }
        if (d.thumb == null && !d.backdropUrl.isNullOrEmpty()) {
            val thumbIv = card.findViewWithTag<ImageView?>(WATCH_THUMB)
            val url = d.backdropUrl
            if (thumbIv != null) {
                host.io.execute {
                    var b = shelfThumbs.get(url)
                    if (b == null) {
                        b = Suggestions.image(host, url, "w300", 240)
                        if (b != null) shelfThumbs.put(url, b)
                    }
                    if (b != null) {
                        val bmp: Bitmap = b
                        d.thumb = bmp
                        host.handler.post {
                            if (thumbIv.isAttachedToWindow) {
                                thumbIv.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        }
        return card
    }

    init {
        this.focusedDockIdx = host.prefs.getInt("last_dock_idx", 0)
        this.sceneView = SceneView(host)
        this.sceneView.setOnSceneChangedListener { bg: Bitmap? ->
            if (bg != null && isScenesLook(host)) {
                host.io.execute {
                    val blurred = glassBackdrop(bg, 192, 108)
                    host.handler.post {
                        if (blurred != null && isScenesLook(host)) {
                            host.glassBg = blurred
                            host.invalidateGlass()
                            invalidateSceneGlass()
                        }
                    }
                }
            }
        }

        this.overlay = FrameLayout(host)
        this.overlay.clipChildren = false
        this.overlay.clipToPadding = false

        buildTopBar()
        buildKeepWatchingShelf()
        buildDashboardBox()
        buildBottomDock()
        nuvioCloud = NuvioCloud(host)
        stremioCloud = StremioCloud(host)
        watchPopups.add(WatchPopup(this, nuvioCloud))
        watchPopups.add(WatchPopup(this, stremioCloud))
    }

    /**
     * The Keep Watching glass card: thumbnail, app name, title, subtitle, progress bar.
     * WatchPopup uses it too, so both rows look the same. Callers set click handling.
     */
    @Suppress("UNUSED_PARAMETER")
    fun watchCard(d: WatchCardData, cardW: Int, cardH: Int, onFocus: OnFocusChangeListener?): View {
        val card: LinearLayout = object : LinearLayout(host) {
            override fun hasOverlappingRendering(): Boolean {
                return false
            }
        }
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        val pad = dp(8f)
        card.setPadding(pad, pad, dp(12f), pad)
        card.isFocusable = true
        card.isClickable = true

        val r = dp(15f).toFloat()
        val glass = MainActivity.LiquidGlass(
            r, 0x5C1E141C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        glass.lens = dp(6f).toFloat()
        glass.rimStrength = 0.42f
        card.background = glass

        val focusRing = HighContrastFocus.createFocusRing(host, r, Color.WHITE, 2f)

        // Left thumbnail (16:9)
        val tw = dp(84f)
        val th = dp(48f)
        val thumb = ImageView(host)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        val tbg = GradientDrawable()
        tbg.cornerRadius = dp(8.5f).toFloat()
        tbg.setColor(-0xe5e3de)
        thumb.background = tbg
        thumb.outlineProvider = host.roundedOutline(floatArrayOf(dp(8.5f).toFloat()))
        thumb.clipToOutline = true
        thumb.tag = WATCH_THUMB
        if (d.thumb != null) thumb.setImageBitmap(d.thumb)
        card.addView(thumb, LinearLayout.LayoutParams(tw, th))

        // Right text column + progress bar
        val body = LinearLayout(host)
        body.orientation = LinearLayout.VERTICAL
        body.gravity = Gravity.CENTER_VERTICAL
        val blp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        blp.leftMargin = dp(10f)
        card.addView(body, blp)

        // App icon + uppercase app name
        val metaRow = LinearLayout(host)
        metaRow.orientation = LinearLayout.HORIZONTAL
        metaRow.gravity = Gravity.CENTER_VERTICAL
        val appLogo = getSquareAppLogo(d.pkg)
        if (appLogo != null) {
            val aiv = ImageView(host)
            aiv.scaleType = ImageView.ScaleType.CENTER_CROP
            aiv.setImageBitmap(appLogo)
            aiv.outlineProvider = host.roundedOutline(floatArrayOf(dp(2.5f).toFloat()))
            aiv.clipToOutline = true
            val alp = LinearLayout.LayoutParams(dp(10f), dp(10f))
            alp.rightMargin = dp(4.5f)
            metaRow.addView(aiv, alp)
        }
        val appTxt = TextView(host)
        textSize(appTxt, 8f)
        appTxt.typeface = font(host, "semibold")
        appTxt.setTextColor(-0x470b0b0a)
        appTxt.letterSpacing = 0.06f
        appTxt.isSingleLine = true
        appTxt.ellipsize = TextUtils.TruncateAt.END
        appTxt.text = d.appName?.uppercase(locale(host)) ?: ""
        metaRow.addView(appTxt)
        body.addView(metaRow)

        // Title
        val titleTxt = TextView(host)
        textSize(titleTxt, 11.5f)
        titleTxt.typeface = font(host, "semibold")
        titleTxt.setTextColor(-0xb0b0a)
        titleTxt.isSingleLine = true
        titleTxt.ellipsize = TextUtils.TruncateAt.END
        titleTxt.text = d.title
        val tlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        tlp.topMargin = dp(1f)
        body.addView(titleTxt, tlp)

        // Subtitle
        val subTxt = TextView(host)
        textSize(subTxt, 9.2f)
        subTxt.typeface = font(host, "regular")
        subTxt.setTextColor(-0x470b0b0a)
        subTxt.isSingleLine = true
        subTxt.ellipsize = TextUtils.TruncateAt.END
        subTxt.text = d.subtitle
        body.addView(subTxt)

        // Progress bar
        val barTrack = FrameLayout(host)
        val trBg = GradientDrawable()
        trBg.cornerRadius = dp(1.5f).toFloat()
        trBg.setColor(0x2EFFFFFF)
        barTrack.background = trBg
        val barFill = View(host)
        val flBg = GradientDrawable()
        flBg.cornerRadius = dp(1.5f).toFloat()
        flBg.setColor(-0x14000001)
        barFill.background = flBg
        val maxBarW = cardW - tw - dp(30f)
        val fillW = max(dp(6f), (maxBarW * max(0.05f, min(1f, d.progress))).roundToInt())
        barTrack.addView(
            barFill,
            FrameLayout.LayoutParams(fillW, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        val prlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(2.5f)
        )
        prlp.topMargin = dp(4.5f)
        body.addView(barTrack, prlp)

        card.setOnFocusChangeListener { v, has ->
            v.foreground = if (has) focusRing else null
            v.animate().scaleX(if (has) 1.035f else 1f).scaleY(if (has) 1.035f else 1f)
                .translationY((if (has) -dp(2f) else 0).toFloat())
                .setDuration(180).setInterpolator(MainActivity.LIFT).start()
            onFocus?.onFocusChange(v, has)
        }
        return card
    }

    /**
     * Placeholder version of [.watchCard]: same glass card and layout, with soft blocks
     * where the thumbnail, app name, title, subtitle and progress bar go. The blocks pulse
     * gently; `index` staggers the pulse so a row of them ripples. Not focusable.
     */
    fun ghostWatchCard(index: Int): View {
        val card = LinearLayout(host)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        val pad = dp(8f)
        card.setPadding(pad, pad, dp(12f), pad)
        val glass = MainActivity.LiquidGlass(
            dp(15f).toFloat(), 0x5C1E141C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        glass.lens = dp(6f).toFloat()
        glass.rimStrength = 0.42f
        card.background = glass

        val thumb = ghostBlock(dp(8.5f).toFloat())
        card.addView(thumb, LinearLayout.LayoutParams(dp(84f), dp(48f)))

        val body = LinearLayout(host)
        body.orientation = LinearLayout.VERTICAL
        body.gravity = Gravity.CENTER_VERTICAL
        val blp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        blp.leftMargin = dp(10f)
        card.addView(body, blp)

        // App name, title, subtitle: widths vary a little per card so the row doesn't look stamped.
        val lines = arrayOf(
            floatArrayOf(44f, 7f, 0f),
            floatArrayOf((if (index % 2 == 0) 132 else 108).toFloat(), 11f, 5f),
            floatArrayOf((if (index % 2 == 0) 78 else 92).toFloat(), 8f, 5f)
        )
        for (l in lines) {
            val b = ghostBlock(dp(3.5f).toFloat())
            val lp = LinearLayout.LayoutParams(dp(l[0]), dp(l[1]))
            lp.topMargin = dp(l[2])
            body.addView(b, lp)
        }
        val bar = ghostBlock(dp(1.5f).toFloat())
        val plp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2.5f))
        plp.topMargin = dp(7f)
        body.addView(bar, plp)

        val pulse = ValueAnimator.ofFloat(0.45f, 1f)
        pulse.duration = 850
        pulse.startDelay = index * 140L
        pulse.repeatMode = ValueAnimator.REVERSE
        pulse.repeatCount = ValueAnimator.INFINITE
        pulse.addUpdateListener { a ->
            val alpha = a.animatedValue as Float
            thumb.alpha = alpha
            body.alpha = alpha
        }
        card.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (!pulse.isStarted) pulse.start()
            }

            override fun onViewDetachedFromWindow(v: View) {
                pulse.cancel()
            }
        })
        return card
    }

    private fun ghostBlock(radius: Float): View {
        val v = View(host)
        val bg = GradientDrawable()
        bg.cornerRadius = radius
        bg.setColor(0x2EFFFFFF)
        v.background = bg
        return v
    }

    /**
     * Fades the Keep Watching row out while a continue-watching popup sits in front of it.
     * Checks all popups, so moving from one app's tile straight to another's keeps it hidden.
     */
    fun updateShelfDim() {
        var dim = false
        for (p in watchPopups) dim = dim or p.isShowing()
        val a = if (dim) 0f else 1f
        if (shelfHeader != null) {
            shelfHeader!!.animate().cancel()
            shelfHeader!!.alpha = a
        }
        if (shelfRow != null) {
            shelfRow!!.animate().cancel()
            shelfRow!!.alpha = a
        }
    }

    private fun openWatchCard(d: WatchCardData) {
        if (d.sourceItem != null) {
            host.openHeroItem(d.sourceItem)
            return
        }
        if (!d.pkg.isNullOrEmpty()) {
            for (e in host.all.values.filterIsInstance<MainActivity.AppEntry>()) {
                if (d.pkg == e.pkg && e.launch != null) {
                    host.launchAnimated(null, e)
                    return
                }
            }
            var launch = host.packageManager.getLeanbackLaunchIntentForPackage(d.pkg!!)
            if (launch == null) launch = host.packageManager.getLaunchIntentForPackage(d.pkg!!)
            if (launch != null) {
                host.showLaunchDim()
                if (Suggestions.start(host, launch)) {
                    @Suppress("DEPRECATION")
                    host.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                    val pkg = d.pkg
                    host.io.execute { host.noteLaunched(pkg) }
                } else {
                    host.clearLaunchDim()
                }
                return
            }
        }
        // Fallback: open first streaming app or show toast

    }

    fun showWatchCardMenu(anchor: View?, d: WatchCardData) {
        val anchorIdx: Int = if (shelfCards.indexOf(anchor) < 0) 0 else shelfCards.indexOf(anchor)
        var classicIdx = 0
        for (i in host.classicCwCards.indices) {
            if (host.classicCwCards[i] === anchor) {
                classicIdx = i
                break
            }
        }
        val labels: MutableList<String?> = ArrayList()
        val actions = ArrayList<Runnable?>()
        labels.add(I18n.resourceString(host, R.string.text_resume_45e750))
        actions.add(Runnable { openWatchCard(d) })
        var destructive = -1
        if (d.removable && d.key != null) {
            destructive = labels.size
            labels.add(I18n.resourceString(host, R.string.text_remove_from_keep_watching))
            actions.add(Runnable {
                MediaWatchService.Store.remove(host, d.key, d.pkg, d.title)
                lastWatchSig = ""
                val pkg = d.pkg
                if (pkg != null) {
                    val cached = pkgWatchCache[pkg]
                    if (cached != null) {
                        val updated: MutableList<WatchCardData> = ArrayList()
                        for (item in cached) {
                            if (item == d) continue
                            if (d.key == item.key) continue
                            if (d.title != null && d.title == item.title) continue
                            updated.add(item)
                        }
                        pkgWatchCache[pkg] = updated
                        if (isScenesLook(host)) {
                            if (activeShelfPkg == null) activeShelfPkg = pkg
                            if (pkg == activeShelfPkg) {
                                populateWatchRow(pkg, updated, anchorIdx)
                            }
                        }
                    } else {
                        pkgWatchCache.remove(pkg)
                    }
                }
                if (!isScenesLook(host)) {
                    host.refreshClassicCwAfterRemove(d.pkg, classicIdx)
                } else {
                    refreshKeepWatching()
                }
            })
        }
        host.showMenu(anchor, d.title, labels, actions, destructive)
    }

    // ---------------------------------------------------------------- Bottom Frosted Glass Dock
    private fun buildBottomDock() {
        dockContainer = LinearLayout(host)
        dockContainer!!.orientation = LinearLayout.VERTICAL
        dockContainer!!.gravity = Gravity.CENTER_HORIZONTAL
        dockContainer!!.clipChildren = false
        dockContainer!!.clipToPadding = false
        dockContainer!!.elevation = 0f
        dockContainer!!.outlineProvider = null
        dockContainer!!.translationZ = dp(24f).toFloat()

        val ptrH = dp(5f)
        dockLabel = TextView(host)
        textSize(dockLabel!!, 11.5f)
        dockLabel!!.typeface = font(host, "medium")
        dockLabel!!.setTextColor(-0xa0a0a09)
        dockLabel!!.gravity = Gravity.CENTER
        dockLabel!!.setSingleLine(true)
        dockLabel!!.ellipsize = TextUtils.TruncateAt.END
        dockLabel!!.setPadding(dp(12f), dp(5f), dp(12f), dp(5f) + ptrH)
        dockLabel!!.background = createMacTooltipDrawable()
        dockLabel!!.elevation = 0f
        dockLabel!!.outlineProvider = null
        dockLabel!!.translationZ = dp(32f).toFloat()
        dockLabel!!.visibility = View.INVISIBLE
        val llp = LinearLayout.LayoutParams(
            dp(340f), dp(26f) + ptrH
        )
        llp.bottomMargin = dp(5f)
        dockContainer!!.addView(dockLabel, llp)

        dockBox = LinearLayout(host)
        dockBox!!.orientation = LinearLayout.VERTICAL
        dockBox!!.gravity = Gravity.CENTER_HORIZONTAL
        dockBox!!.clipChildren = false
        dockBox!!.clipToPadding = false
        val padH = dp(13f)
        val padV = dp(10f)
        dockBox!!.setPadding(padH, padV, padH, padV)

        val dockGlass = MainActivity.LiquidGlass(
            dp(23f).toFloat(), 0x541E141C, host.glassSource, host.screenW, host.screenH, host.unit
        )
        dockGlass.lens = dp(10f).toFloat()
        dockGlass.rimStrength = 0.38f
        dockBox!!.background = dockGlass

        dockContainer!!.addView(
            dockBox, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val dlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        )
        dlp.bottomMargin = dp(14f)
        overlay.addView(dockContainer, dlp)
    }

    private fun createMacTooltipDrawable(): Drawable {
        val rad = dp(6.5f).toFloat()
        val ptrW = dp(9.5f).toFloat()
        val ptrH = dp(5f).toFloat()
        val strokeW = max(1f, dp(0.8f).toFloat())
        val padX = dp(24f).toFloat()
        val minBubbleW = dp(44f).toFloat()
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = -0x14e3e1dc
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        borderPaint.style = Paint.Style.STROKE
        borderPaint.strokeWidth = strokeW
        borderPaint.color = 0x2EFFFFFF

        return object : Drawable() {
            private val cachedPath = Path()
            private var lastLeft = -1f
            private var lastRight = -1f
            private var lastH = -1f

            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width().toFloat()
                val h = b.height() - ptrH
                if (w <= 0 || h <= 0) return

                val halfStroke = strokeW / 2f
                val cx = w / 2f
                var textW = 0f
                if (dockLabel != null && dockLabel!!.text != null) {
                    val cs = dockLabel!!.text
                    textW = dockLabel!!.paint.measureText(cs, 0, cs.length)
                }
                val bubbleW = min(w - strokeW, max(minBubbleW, textW + padX))
                val left = max(halfStroke, cx - bubbleW / 2f)
                val right = min(w - halfStroke, cx + bubbleW / 2f)

                if (abs(left - lastLeft) > 0.5f || abs(right - lastRight) > 0.5f || abs(h - lastH) > 0.5f) {
                    lastLeft = left
                    lastRight = right
                    lastH = h
                    buildTooltipPath(cachedPath, left, halfStroke, right, h, rad, cx, ptrW, ptrH)
                }
                canvas.drawPath(cachedPath, fillPaint)
                canvas.drawPath(cachedPath, borderPaint)
            }

            fun buildTooltipPath(
                p: Path,
                l: Float,
                t: Float,
                r: Float,
                b: Float,
                radius: Float,
                cx: Float,
                pw: Float,
                ph: Float
            ) {
                p.reset()
                val cr = min(radius, min((r - l) / 2f, (b - t) / 2f))
                val pLeft = max(l + cr, cx - pw / 2f)
                val pRight = min(r - cr, cx + pw / 2f)

                p.moveTo(l + cr, t)
                p.lineTo(r - cr, t)
                p.quadTo(r, t, r, t + cr)
                p.lineTo(r, b - cr)
                p.quadTo(r, b, r - cr, b)
                p.lineTo(pRight, b)
                p.lineTo(cx, b + ph)
                p.lineTo(pLeft, b)
                p.lineTo(l + cr, b)
                p.quadTo(l, b, l, b - cr)
                p.lineTo(l, t + cr)
                p.quadTo(l, t, l + cr, t)
                p.close()
            }

            override fun setAlpha(alpha: Int) {
                fillPaint.alpha = alpha
                borderPaint.alpha = alpha
            }

            override fun setColorFilter(colorFilter: ColorFilter?) {
                fillPaint.colorFilter = colorFilter
                borderPaint.colorFilter = colorFilter
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun getOpacity(): Int {
                return PixelFormat.TRANSLUCENT
            }
        }
    }

    private fun updateDockTooltip(tile: View?, text: String?) {
        if (dockLabel == null) return
        if (text.isNullOrEmpty() || tile == null || !isDockNamesShown(host)) {
            dockLabel!!.visibility = View.INVISIBLE
            return
        }
        dockLabel!!.text = text
        val lblZ = dp(40f).toFloat()
        if (dockLabel!!.translationZ != lblZ) dockLabel!!.translationZ = lblZ
        if (dockBox != null && dockBox!!.translationZ != 0f) dockBox!!.translationZ = 0f
        if (dockContainer != null) {
            val contZ = dp(24f).toFloat()
            if (dockContainer!!.translationZ != contZ) dockContainer!!.translationZ = contZ
        }
        if (!dockLabel!!.isVisible) {
            dockLabel!!.isVisible = true
        }
        val align = Runnable {
            if (dockBox == null || dockBox!!.width <= 0 || tile.width <= 0) return@Runnable
            val parent = tile.parent as? View
            val rowLeft = parent?.left ?: 0
            val tileCenterInDock = rowLeft + tile.left + tile.width / 2f
            val dockCenter = dockBox!!.width / 2f
            dockLabel!!.translationX = tileCenterInDock - dockCenter

            val idx = dockTiles.indexOf(tile)
            val visualRow: Int =
                (if (idx >= 0 && idx < dockTileRowOf.size) dockTileRowOf[idx] else 0)!!
            if (visualRow <= 0 || parent == null) {
                // Row 1: sit cleanly right above the top of the dock
                dockLabel!!.translationY = 0f
            } else {
                // Row 2 / Row 3: float directly above the focused icon itself, always-on-top over upper row icons
                val focusedTileTopInContainer =
                    (dockBox!!.top + parent.top + tile.top
                            - tile.height * 0.065f)
                val targetBottom = focusedTileTopInContainer - dp(4f)
                dockLabel!!.translationY = targetBottom - dockLabel!!.bottom
            }
            dockLabel!!.invalidate()
        }
        if (dockBox != null && dockBox!!.width > 0 && tile.width > 0 && !dockBox!!.isLayoutRequested && !tile.isLayoutRequested) {
            align.run()
        } else if (dockBox != null) {
            dockBox!!.post(align)
        } else {
            tile.post(align)
        }
    }

    fun rebuildDock() {
        if (dockBox == null) return
        val savedFocusIdx = focusedDockIdx
        stopDockWiggle()
        dockBox!!.removeAllViews()
        dockTiles.clear()
        dockEntries.clear()
        dockRowTileIndices.clear()
        dockTileRowOf.clear()
        dockVisualToBucketRow.clear()
        moreExpanded = false

        val scale = getDockScaleFactor(host)
        val tileSize = max(dp(26f), (dp(54f) * scale).roundToInt())
        val tileGap = max(dp(4f), (dp(10f) * scale).roundToInt())
        val padH = max(dp(8f), (dp(13f) * scale).roundToInt())
        val padV = max(dp(6f), (dp(10f) * scale).roundToInt())
        dockBox!!.setPadding(padH, padV, padH, padV)

        val maxDockInnerW = max(tileSize * 4, host.screenW - dp(72f) - 2 * padH)
        val maxColsFit = max(4, (maxDockInnerW + tileGap) / (tileSize + tileGap))
        val cols = min(12, maxColsFit)
        currentDockCols = cols
        val dockRows = getDockRows(host)
        val totalSlots = cols * dockRows

        val pools = buildDockCandidatePools()
        val orderedPool = pools.orderedPool

        // Show Other Apps (...) only when at least one eligible app is not represented in the
        // visible dock (accounting for otherPool entries promoted into the dock via pinning).
        val maxWithoutMore = max(1, totalSlots - 1)
        val noMoreVisibleCount = min(maxWithoutMore, orderedPool.size)
        val noMoreVisiblePkgs = HashSet<String>()
        val noMoreVisibleKeys = HashSet<String>()
        for (i in 0 until noMoreVisibleCount) {
            val e = orderedPool[i]
            val pkg = e.pkg
            val key = e.key
            if (!pkg.isNullOrBlank()) noMoreVisiblePkgs.add(pkg)
            else if (!key.isNullOrBlank()) noMoreVisibleKeys.add(key)
        }
        val hasUnshownOther = pools.otherPool.any { o ->
            val pkg = o.pkg
            if (!pkg.isNullOrBlank()) {
                !noMoreVisiblePkgs.contains(pkg)
            } else {
                val key = o.key
                if (!key.isNullOrBlank()) !noMoreVisibleKeys.contains(key)
                else orderedPool.take(noMoreVisibleCount).none { it === o }
            }
        }
        val hasAnyOtherOrOverflow = (orderedPool.size > maxWithoutMore) || hasUnshownOther

        val maxDockApps =
            if (hasAnyOtherOrOverflow) max(1, totalSlots - 2) else maxWithoutMore
        currentMaxSingleRowApps = maxDockApps

        val visibleApps: MutableList<MainActivity.AppEntry> =
            orderedPool.subList(0, min(maxDockApps, orderedPool.size)).toMutableList()

        val gearEntry: MainActivity.AppEntry = MainActivity.AppEntry()
        gearEntry.key = GEAR_KEY
        gearEntry.label = I18n.resourceString(host, R.string.text_settings)

        var moreEntry: MainActivity.AppEntry? = null
        if (hasAnyOtherOrOverflow) {
            moreEntry = MainActivity.AppEntry()
            moreEntry.key = MORE_KEY
            moreEntry.label = I18n.resourceString(host, R.string.text_other_apps_5ccac2)
        }

        // Group apps into explicit dock rows (default row 0 overflows naturally into rows 1/2
        // identical to sequential layout, while apps explicitly moved to Row 2 / Row 3 appear
        // directly on their assigned row even when Row 1 isn't full).
        val buckets: MutableList<MutableList<MainActivity.AppEntry>> =
            ArrayList(dockRows)
        repeat(dockRows) {
            buckets.add(ArrayList())
        }
        if (dockRows <= 1) {
            buckets[0].addAll(visibleApps)
            buckets[0].add(gearEntry)
            if (moreEntry != null) buckets[0].add(moreEntry)
        } else {
            for (e in visibleApps) {
                val prefRow = min(dockRows - 1, getAppDockRow(host, e.key))
                var placed = -1
                if (buckets[prefRow].size < cols) {
                    placed = prefRow
                } else {
                    for (step in 1..<dockRows) {
                        val cand = (prefRow + step) % dockRows
                        if (buckets[cand].size < cols) {
                            placed = cand
                            break
                        }
                    }
                }
                if (placed >= 0) {
                    buckets[placed].add(e)
                }
            }
            // Place Gear (and More) into the first row that fits them together, or spill individually.
            val specialCount = if (moreEntry != null) 2 else 1
            var specialRow = -1
            for (r in 0..<dockRows) {
                if (buckets[r].size + specialCount <= cols) {
                    specialRow = r
                    break
                }
            }
            if (specialRow >= 0) {
                buckets[specialRow].add(gearEntry)
                if (moreEntry != null) buckets[specialRow].add(moreEntry)
            } else {
                for (r in 0..<dockRows) {
                    if (buckets[r].size < cols) {
                        buckets[r].add(gearEntry)
                        break
                    }
                }
                if (moreEntry != null) {
                    for (r in 0..<dockRows) {
                        if (buckets[r].size < cols) {
                            buckets[r].add(moreEntry)
                            break
                        }
                    }
                }
            }
        }

        for (r in 0..<dockRows) {
            val bucket: MutableList<MainActivity.AppEntry> = buckets[r]
            if (bucket.isEmpty()) continue
            val visualRowIdx = dockRowTileIndices.size
            val rowTileList: MutableList<Int?> = ArrayList(bucket.size)
            dockRowTileIndices.add(rowTileList)
            dockVisualToBucketRow.add(r)

            val row = LinearLayout(host)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.clipChildren = false
            row.clipToPadding = false
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (visualRowIdx > 0) rlp.topMargin = tileGap
            dockBox!!.addView(row, rlp)

            for (c in bucket.indices) {
                val entry: MainActivity.AppEntry = bucket[c]
                val flatIdx = dockEntries.size
                dockEntries.add(entry)
                val tile = buildDockTile(entry, flatIdx, tileSize, scale)
                val tlp = LinearLayout.LayoutParams(tileSize, tileSize)
                if (c > 0) tlp.leftMargin = tileGap
                row.addView(tile, tlp)
                dockTiles.add(tile)
                rowTileList.add(flatIdx)
                dockTileRowOf.add(visualRowIdx)
            }
        }
        updateShelfAndDashboardTopMargin()
        focusedDockIdx = max(0, min(savedFocusIdx, max(0, dockTiles.size - 1)))
        dockBox!!.requestLayout()
        dockBox!!.invalidate()
        if (dockContainer != null) {
            dockContainer!!.requestLayout()
            dockContainer!!.invalidate()
        }
    }

    private fun buildDockTile(a: MainActivity.AppEntry, index: Int, size: Int, scale: Float): View {
        val tile = FrameLayout(host)
        tile.isFocusable = true
        tile.isClickable = true
        tile.isLongClickable = true
        tile.pivotX = size / 2f
        tile.pivotY = size / 2f
        val rad = max(dp(6f), (dp(13f) * scale).roundToInt()).toFloat()

        val isGear = GEAR_KEY == a.key
        val isMore = MORE_KEY == a.key
        var whiteCorners = isMore

        if (isGear || isMore) {
            val assetIcon =
                getSpecialDockIconBitmap(if (isGear) "icons/System Settings.png" else "icons/Apps.png")
            if (assetIcon != null) {
                whiteCorners = hasWhiteCorners(assetIcon)
                tile.background = createSmoothSquircleDrawable(
                    assetIcon,
                    rad,
                    1.0f,
                    if (isGear) -0x8f8f8b else -0xd0d0c
                )
                tile.clipToOutline = false
            } else {
                val bg = GradientDrawable()
                bg.cornerRadius = rad
                bg.setColor(0x1EFFFFFF)
                bg.setStroke(max(1, dp(0.8f)), 0x24FFFFFF)
                tile.background = bg
                tile.outlineProvider = host.roundedOutline(floatArrayOf(rad))
                tile.clipToOutline = true
            }
        } else {
            val hasCustom = hasCustomAppIcon(host, a.key, a.pkg)
            val sq = getSquareAppIcon(a)
            val baseBg =
                if (hasCustom || getSquareAppLogo(a.pkg) != null) -0xebeae7 else (if (a.color != 0) a.color else -0xe5e3de)
            if (sq != null) {
                whiteCorners = hasWhiteCorners(sq)
                val z = if (hasCustom) 1.0f else 1.05f
                tile.background = createSmoothSquircleDrawable(sq, rad, z, baseBg)
                tile.clipToOutline = false
            } else {
                val bg = GradientDrawable()
                bg.cornerRadius = rad
                bg.setColor(baseBg)
                tile.background = bg
                tile.outlineProvider = host.roundedOutline(floatArrayOf(rad))
                tile.clipToOutline = true
            }
        }
        // Zero elevation on dock tiles avoids Android's dark inner/outer shadow artifact bleeding through translucent Gear/More tiles
        tile.elevation = 0f

        val glyphSize = max(dp(14f), (dp(26f) * scale).roundToInt())
        if (isGear && tile.background is GradientDrawable) {
            val iv = ImageView(host)
            iv.scaleType = ImageView.ScaleType.CENTER
            iv.setImageBitmap(get("gear", glyphSize, -0x140b0b0a))
            tile.addView(iv, host.match())
        } else if (isMore && tile.background is GradientDrawable) {
            val iv = ImageView(host)
            iv.scaleType = ImageView.ScaleType.CENTER
            iv.setImageBitmap(get("more", glyphSize, -0x140b0b0a))
            tile.addView(iv, host.match())
        } else if (!isGear && !isMore && tile.background is GradientDrawable && a.icon != null) {
            val iv = ImageView(host)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            val iconVal = a.icon
            if (iconVal != null) iv.setImageDrawable(iconVal)
            iv.scaleX = 1.05f
            iv.scaleY = 1.05f
            tile.addView(iv, host.match())
        }

        val focusRing = if (HighContrastFocus.isEnabled(host)) {
            HighContrastFocus.createFocusRing(host, rad, Color.WHITE, 2.2f)
        } else {
            createIconFocusRingDrawable(rad, dp(2.2f).toFloat(), whiteCorners)
        }

        tile.setOnFocusChangeListener { v, has ->
            val popup: WatchPopup? = if (isGear || isMore) null else watchPopupFor(a.pkg)
            if (has) {
                scheduleDockFocusSync(v, a, isGear, isMore, popup)
            } else {
                popup?.onTileFocus(v, a.pkg, false)
                onDockTileFocusForShelf(v, a, isGear, isMore, popup, false)
            }
            v.pivotX = if (v.width > 0) v.width / 2f else size / 2f
            v.pivotY = if (v.height > 0) v.height / 2f else size / 2f
            v.foreground = if (has) focusRing else null
            if (has) {
                focusedDockIdx = index
                if (moveDockIdx >= 0) {
                    val multiRow = getDockRows(host) > 1
                    val label: String = a.label ?: "null"
                    if (multiRow) {
                        updateDockTooltip(
                            v,
                            I18n.resourceString(host, R.string.scene_move_dock_arrows, label)
                        )
                    } else {
                        updateDockTooltip(
                            v, I18n.resourceString(
                                host, if (label.isEmpty())
                                    R.string.dock_move_tooltip_empty
                                else
                                    R.string.dock_move_tooltip, label
                            )
                        )
                    }
                } else {
                    updateDockTooltip(v, a.label)
                }
                v.animate().cancel()
                v.animate().scaleX(1.13f).scaleY(1.13f)
                    .translationY(0f)
                    .setDuration(190).setInterpolator(MainActivity.LIFT).start()
            } else {
                v.animate().cancel()
                v.animate().scaleX(1f).scaleY(1f)
                    .translationY(0f)
                    .setDuration(150).setInterpolator(MainActivity.EASE).start()
                overlay.post {
                    if (!this.isAnyDockTileFocused) updateDockTooltip(null, "")
                }
            }
        }

        tile.setOnClickListener { v ->
            if (moveDockIdx >= 0) {
                endDockMove()
                return@setOnClickListener
            }
            if (isGear) {
                showGearSheet(v)
            } else if (isMore) {
                showOtherAppsSheet(v)
            } else {
                openDockApp(v, a)
            }
        }

        tile.setOnLongClickListener { v ->
            if (!isGear && !isMore && moveDockIdx < 0) {
                showDockAppMenu(index, a, v)
                return@setOnLongClickListener true
            }
            false
        }

        return tile
    }

    private val isAnyDockTileFocused: Boolean
        get() {
            val f = host.currentFocus
            return f != null && dockTiles.contains(f)
        }

    private fun openDockApp(tile: View?, a: MainActivity.AppEntry) {
        val keyVal = a.key
        val pkgVal = a.pkg
        if (keyVal != null && keyVal.startsWith("demo_app:")) {
            for (e in host.all.values.filterIsInstance<MainActivity.AppEntry>()) {
                if (pkgVal != null && pkgVal == e.pkg && e.launch != null) {
                    host.launchAnimated(tile, e)
                    return
                }
            }
            var launch = if (pkgVal != null) host.packageManager.getLeanbackLaunchIntentForPackage(pkgVal) else null
            if (launch == null && pkgVal != null) launch = host.packageManager.getLaunchIntentForPackage(pkgVal)
            if (launch != null) {
                host.showLaunchDim()
                if (Suggestions.start(host, launch)) {
                    @Suppress("DEPRECATION")
                    host.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                    val pkg: String? = a.pkg
                    host.io.execute { host.noteLaunched(pkg) }
                } else {
                    host.clearLaunchDim()
                }
                return
            }
            // Try opening Play Store or Settings if not installed on this device
            if (!Suggestions.start(host, a.launch)) {
                host.toast(I18n.resourceString(host, R.string.message_app_not_installed, a.label))
            }
            return
        }
        host.launchAnimated(tile, a)
    }

    private fun toggleMoreApps() {
        val returnTile =
            if (focusedDockIdx >= 0 && focusedDockIdx < dockTiles.size) dockTiles[focusedDockIdx] else null
        showOtherAppsSheet(returnTile)
    }

    private data class DockCandidatePools(
        val homePool: List<MainActivity.AppEntry>,
        val otherPool: List<MainActivity.AppEntry>,
        val allCandidates: List<MainActivity.AppEntry>,
        val orderedPool: List<MainActivity.AppEntry>
    )

    private fun buildDockCandidatePools(): DockCandidatePools {
        val homePool = ArrayList<MainActivity.AppEntry>()
        val seenPkgs = HashSet<String>()
        for (e in host.apps) {
            if (MainActivity.SETTINGS_KEY == e.key || MainActivity.TV_SETTINGS == e.pkg) {
                continue  // Settings has its own dedicated Gear tile in the dock
            }
            homePool.add(e)
            val pkg = e.pkg
            if (!pkg.isNullOrBlank()) seenPkgs.add(pkg)
        }

        val otherPool = ArrayList<MainActivity.AppEntry>()
        for (o in host.otherApps) {
            if (o == null) continue
            if (MainActivity.SETTINGS_KEY == o.key || MainActivity.TV_SETTINGS == o.pkg) {
                continue
            }
            val pkg = o.pkg
            if (pkg.isNullOrBlank() || seenPkgs.add(pkg)) {
                otherPool.add(o)
            }
        }

        // Prioritize shared PinnedAppsManager entries at the front of the dock (no duplicate tiles,
        // no overlapping rows, respects Scenes.getDockRows() and existing dock focus/launch paths).
        val allCandidates = ArrayList<MainActivity.AppEntry>(homePool.size + otherPool.size)
        allCandidates.addAll(homePool)
        allCandidates.addAll(otherPool)

        val pinnedResolved = PinnedAppsManager.resolveEntries(host, allCandidates)
        val orderedPool = ArrayList<MainActivity.AppEntry>(homePool.size + pinnedResolved.size)
        val placedPkgs = HashSet<String>()
        for (p in pinnedResolved) {
            val pkg = p.pkg
            if (pkg.isNullOrBlank() || placedPkgs.add(pkg)) {
                orderedPool.add(p)
            }
        }
        for (e in homePool) {
            val pkg = e.pkg
            if (pkg.isNullOrBlank() || placedPkgs.add(pkg)) {
                orderedPool.add(e)
            }
        }

        return DockCandidatePools(homePool, otherPool, allCandidates, orderedPool)
    }

    private fun moveVisibleDockAppToOtherApps(targetApp: MainActivity.AppEntry?) {
        if (targetApp == null) return
        // Collect any implicit overflow apps in orderedPool beyond the currently visible dock apps
        // so moving 1 visible dock app to Other Apps immediately reduces the dock length by 1 icon
        // even when pinned Other Apps entries occupy visible dock slots.
        val pools = buildDockCandidatePools()
        val visibleCount = min(currentMaxSingleRowApps, pools.orderedPool.size)
        if (pools.orderedPool.size > visibleCount) {
            val overflowToMove: MutableList<MainActivity.AppEntry> =
                ArrayList(
                    pools.orderedPool.subList(visibleCount, pools.orderedPool.size)
                )
            val originalHome = HashSet<MainActivity.AppEntry>(pools.homePool)
            for (ov in overflowToMove) {
                if (ov !== targetApp && originalHome.contains(ov)) {
                    host.setOtherApp(ov, true)
                }
            }
        }
        setAppDockRow(host, targetApp.key, 0)
        host.setOtherApp(targetApp, true)
    }

    private fun showAppOnHomeDock(targetApp: MainActivity.AppEntry?): Boolean {
        if (targetApp == null) return false

        val scale = getDockScaleFactor(host)
        val tileSize = max(dp(26f), (dp(54f) * scale).roundToInt())
        val tileGap = max(dp(4f), (dp(10f) * scale).roundToInt())
        val padH = max(dp(8f), (dp(13f) * scale).roundToInt())
        val maxDockInnerW = max(tileSize * 4, host.screenW - dp(72f) - 2 * padH)
        val maxColsFit = max(4, (maxDockInnerW + tileGap) / (tileSize + tileGap))
        val cols = min(12, maxColsFit)
        val dockRows = getDockRows(host)
        val totalSlots = cols * dockRows

        val homePool: MutableList<MainActivity.AppEntry?> = ArrayList()
        val seenPkgs: MutableSet<String?> = HashSet()
        for (e in host.apps) {
            if (MainActivity.SETTINGS_KEY == e.key || MainActivity.TV_SETTINGS == e.pkg) {
                continue
            }
            homePool.add(e)
            if (e.pkg != null) seenPkgs.add(e.pkg)
        }

        var otherRemaining = 0
        for (o in host.otherApps) {
            if (o == null || o === targetApp) continue
            if (MainActivity.SETTINGS_KEY == o.key || MainActivity.TV_SETTINGS == o.pkg) continue
            if (o.pkg == null || !seenPkgs.contains(o.pkg)) {
                otherRemaining++
            }
        }

        // If targetApp is already in homePool beyond visible slots, check if dock already has max visible apps
        val alreadyInHome = homePool.contains(targetApp)
        val visibleSlotsIfOther = max(1, totalSlots - 2)
        val visibleSlotsIfNoOther = max(1, totalSlots - 1)
        val effectiveCountAfter = if (alreadyInHome) homePool.size else (homePool.size + 1)
        val willHaveOtherOrOverflow = otherRemaining > 0 || (effectiveCountAfter + 1 > totalSlots)
        val maxAllowed = if (willHaveOtherOrOverflow) visibleSlotsIfOther else visibleSlotsIfNoOther

        val currentlyVisible = min(homePool.size, maxAllowed)
        if (alreadyInHome && homePool.indexOf(targetApp) < currentlyVisible) {
            return true
        }
        if (currentlyVisible >= maxAllowed) {
            host.toast(I18n.resourceString(host, R.string.scene_dock_full, maxAllowed))
            return false
        }

        // Normalize any stale overflow beyond maxAllowed to Other Apps so no hidden apps accumulate
        if (homePool.size > currentlyVisible) {
            val overflowToMove: MutableList<MainActivity.AppEntry?> =
                ArrayList(
                    homePool.subList(currentlyVisible, homePool.size)
                )
            for (ov in overflowToMove) {
                if (ov !== targetApp) {
                    host.setOtherApp(ov, true)
                }
            }
        }

        host.setOtherApp(targetApp, false)
        val idx: Int = host.apps.indexOf(targetApp)
        if (idx >= 0 && idx >= maxAllowed) {
            host.apps.removeAt(idx)
            val insertAt = max(0, min(maxAllowed - 1, host.apps.size))
            host.apps.add(insertAt, targetApp)
            host.saveOrder()
        }
        return true
    }

    /**
     * macOS 26 style "Applications" (App Library) popup modal for Other Apps.
     */
    fun showOtherAppsSheet(returnTo: View?) {
        closeSheet()
        sheetReturnFocus = returnTo
        sheetLayer = FrameLayout(host)
        val sl = sheetLayer!!
        sl.isClickable = true
        sl.clipChildren = false
        sl.clipToPadding = false
        host.addBlurredBackdrop(sl, 0x55000000)
        if (shelfBox != null && shelfBox!!.isVisible) {
            shelfBox!!.animate().alpha(0f).setDuration(150).start()
        }
        if (dashboardBox != null && dashboardBox!!.isVisible) {
            dashboardBox!!.animate().alpha(0f).setDuration(150).start()
        }

        // Gather apps not currently visible in the dock using the same candidate ordering as rebuildDock()
        val pools = buildDockCandidatePools()
        val visibleDockPkgs = HashSet<String>()
        val visibleDockKeys = HashSet<String>()
        for (d in dockEntries) {
            if (GEAR_KEY == d.key || MORE_KEY == d.key) continue
            val pkg = d.pkg
            val key = d.key
            if (!pkg.isNullOrBlank()) visibleDockPkgs.add(pkg)
            else if (!key.isNullOrBlank()) visibleDockKeys.add(key)
        }

        val popupApps: MutableList<MainActivity.AppEntry> = ArrayList()
        val popupSeenPkgs = HashSet<String>()
        val popupSeenKeys = HashSet<String>()
        fun addIfEligible(e: MainActivity.AppEntry) {
            val pkg = e.pkg
            if (!pkg.isNullOrBlank()) {
                if (visibleDockPkgs.contains(pkg) || !popupSeenPkgs.add(pkg)) return
            } else {
                val key = e.key
                if (!key.isNullOrBlank()) {
                    if (visibleDockKeys.contains(key) || !popupSeenKeys.add(key)) return
                } else if (dockEntries.any { it === e } || popupApps.any { it === e }) {
                    return
                }
            }
            popupApps.add(e)
        }

        val overflowStart = min(currentMaxSingleRowApps, pools.orderedPool.size)
        for (i in overflowStart until pools.orderedPool.size) {
            addIfEligible(pools.orderedPool[i])
        }
        for (i in 0 until overflowStart) {
            addIfEligible(pools.orderedPool[i])
        }
        for (o in pools.otherPool) {
            addIfEligible(o)
        }

        val panelW = dp(636f)
        val panelH = dp(404f)
        val card = LinearLayout(host)
        card.orientation = LinearLayout.VERTICAL
        card.clipChildren = true
        card.clipToPadding = true
        val glass = MainActivity.LiquidGlass(
            dp(24f).toFloat(), -0x47e7e5de, host.glassSource, host.screenW, host.screenH, host.unit
        )
        glass.lens = dp(10f).toFloat()
        glass.rimStrength = 0.45f
        card.background = glass
        card.outlineProvider = host.roundedOutline(floatArrayOf(dp(24f).toFloat()))
        card.clipToOutline = true
        card.elevation = dp(28f).toFloat()

        // Top Header Bar: [2x2 Grid Icon] Applications .................... [(...)]
        val header = LinearLayout(host)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(22f), dp(15f), dp(18f), dp(13f))

        val gridGlyph: View = object : View(host) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
            private val r = RectF()
            override fun onDraw(c: Canvas) {
                p.setColor(-0xb0b0a)
                val w = width.toFloat()
                val h = height.toFloat()
                val gap = dp(2.2f).toFloat()
                val sq = (min(w, h) - gap) / 2f
                val rad = dp(2.2f).toFloat()
                r.set(0f, 0f, sq, sq)
                c.drawRoundRect(r, rad, rad, p)
                r.set(sq + gap, 0f, sq * 2 + gap, sq)
                c.drawRoundRect(r, rad, rad, p)
                r.set(0f, sq + gap, sq, sq * 2 + gap)
                c.drawRoundRect(r, rad, rad, p)
                r.set(sq + gap, sq + gap, sq * 2 + gap, sq * 2 + gap)
                c.drawRoundRect(r, rad, rad, p)
            }
        }
        val glp = LinearLayout.LayoutParams(dp(16f), dp(16f))
        glp.rightMargin = dp(9f)
        header.addView(gridGlyph, glp)

        val titleTv = TextView(host)
        textSize(titleTv, 15.5f)
        titleTv.typeface = font(host, "semibold")
        titleTv.setTextColor(-0xb0b0a)
        titleTv.text = I18n.resourceString(host, R.string.text_applications)
        header.addView(
            titleTv,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        // Options (...) circular button on top-right of Applications header
        val optBtn = FrameLayout(host)
        optBtn.isFocusable = true
        optBtn.isClickable = true
        val optSz = dp(28f)
        val optBg = GradientDrawable()
        optBg.shape = GradientDrawable.OVAL
        optBg.setColor(0x1EFFFFFF)
        optBg.setStroke(max(1, dp(0.8f)), 0x2EFFFFFF)
        optBtn.background = optBg
        val optIv = ImageView(host)
        optIv.scaleType = ImageView.ScaleType.CENTER
        optIv.setImageBitmap(get("more", dp(15f), -0x140b0b0a))
        optBtn.addView(
            optIv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val optHcRing = if (HighContrastFocus.isEnabled(host)) {
            HighContrastFocus.createFocusRing(host, optSz / 2f, Color.WHITE, 2f)
        } else {
            null
        }
        optBtn.setOnFocusChangeListener { v, has ->
            optBg.setColor(if (has) -0xd000001 else 0x1EFFFFFF)
            v.foreground = if (has) optHcRing else null
            optIv.setImageBitmap(get("more", dp(15f), if (has) -0xeeeeec else -0x140b0b0a))
            v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f)
                .setDuration(140).start()
        }
        optBtn.setOnClickListener { v ->
            val mLabels: MutableList<String?> = ArrayList()
            val mActions: MutableList<Runnable?> = ArrayList()
            mLabels.add(I18n.resourceString(host, R.string.text_reset_layout))
            mActions.add(Runnable {
                closeSheetImmediate()
                host.prefs.edit {
                    remove(MainActivity.PREF_ORDER)
                    remove(MainActivity.PREF_OTHER)
                }
                host.loadApps()
                rebuildDock()
                focusDock(0)
            })
            host.showMenu(
                v,
                I18n.resourceString(host, R.string.text_applications),
                mLabels,
                mActions,
                -1
            )
        }
        header.addView(optBtn, LinearLayout.LayoutParams(optSz, optSz))
        card.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Subtle 1dp horizontal divider
        val div = View(host)
        div.setBackgroundColor(0x1FFFFFFF)
        card.addView(
            div,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max(1, dp(0.8f)))
        )

        // Scrollable 5-column App Grid
        val scroll = ScrollView(host)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false

        val grid = LinearLayout(host)
        grid.orientation = LinearLayout.VERTICAL
        grid.clipChildren = false
        grid.clipToPadding = false
        grid.setPadding(dp(20f), dp(16f), dp(20f), dp(18f))

        val cols = 5
        val cellW = dp(116f)
        val cellH = dp(102f)
        val iconSz = dp(60f)
        val iconRad = dp(14.5f).toFloat()
        var curRow: LinearLayout? = null
        val cells: MutableList<View> = ArrayList()

        for (i in popupApps.indices) {
            if (i % cols == 0) {
                curRow = LinearLayout(host)
                curRow.orientation = LinearLayout.HORIZONTAL
                curRow.clipChildren = false
                curRow.clipToPadding = false
                val rlp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                if (i > 0) rlp.topMargin = dp(10f)
                grid.addView(curRow, rlp)
            }
            val app: MainActivity.AppEntry = popupApps[i]
            val cell = LinearLayout(host)
            cell.id = View.generateViewId()
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.clipChildren = false
            cell.clipToPadding = false
            cell.isFocusable = true
            cell.isClickable = true
            cell.isLongClickable = true
            cell.setPadding(dp(4f), dp(4f), dp(4f), dp(4f))

            val iconBox = FrameLayout(host)
            val hasCustom = hasCustomAppIcon(host, app.key, app.pkg)
            val sq = getSquareAppIcon(app)
            val baseBg =
                if (hasCustom || getSquareAppLogo(app.pkg) != null) -0xebeae7 else (if (app.color != 0) app.color else -0xe5e3de)
            if (sq != null) {
                val z = if (hasCustom) 1.0f else 1.05f
                iconBox.background = createSmoothSquircleDrawable(sq, iconRad, z, baseBg)
            } else {
                val ibg = GradientDrawable()
                ibg.cornerRadius = iconRad
                ibg.setColor(baseBg)
                iconBox.background = ibg
                iconBox.outlineProvider = host.roundedOutline(floatArrayOf(iconRad))
                iconBox.clipToOutline = true
                val appIconVal = app.icon
                if (appIconVal != null) {
                    val iv = ImageView(host)
                    iv.scaleType = ImageView.ScaleType.CENTER_CROP
                    iv.setImageDrawable(appIconVal)
                    iv.scaleX = 1.05f
                    iv.scaleY = 1.05f
                    iconBox.addView(iv, host.match())
                }
            }
            val focusRing = if (HighContrastFocus.isEnabled(host)) {
                HighContrastFocus.createFocusRing(host, iconRad, Color.WHITE, 2.2f)
            } else {
                createIconFocusRingDrawable(
                    iconRad,
                    dp(2.2f).toFloat(),
                    sq != null && hasWhiteCorners(sq)
                )
            }

            cell.addView(iconBox, LinearLayout.LayoutParams(iconSz, iconSz))

            val lbl = TextView(host)
            textSize(lbl, 10.5f)
            lbl.typeface = font(host, "medium")
            lbl.setTextColor(-0x260b0b0a)
            lbl.gravity = Gravity.CENTER_HORIZONTAL
            lbl.maxLines = 2
            lbl.ellipsize = TextUtils.TruncateAt.END
            lbl.text = app.label
            val llp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            llp.topMargin = dp(6f)
            cell.addView(lbl, llp)

            val rowRef = curRow
            cell.setOnFocusChangeListener { _, has ->
                iconBox.foreground = if (has) focusRing else null
                lbl.setTextColor(if (has) -0x1 else -0x260b0b0a)
                iconBox.animate().scaleX(if (has) 1.11f else 1f).scaleY(if (has) 1.11f else 1f)
                    .setDuration(170).setInterpolator(MainActivity.LIFT).start()
                if (has && rowRef != null) {
                    val rowTop = rowRef.top
                    val rowBot = rowRef.bottom
                    val sy = scroll.scrollY
                    val sh = scroll.height
                    if (sh > 0) {
                        if (rowTop < sy + dp(12f)) {
                            scroll.smoothScrollTo(0, max(0, rowTop - dp(16f)))
                        } else if (rowBot > sy + sh - dp(12f)) {
                            scroll.smoothScrollTo(0, max(0, rowBot - sh + dp(16f)))
                        }
                    }
                }
            }

            cell.setOnClickListener { v ->
                closeSheetImmediate()
                openDockApp(v, app)
            }

            cell.setOnLongClickListener { v ->
                showOtherAppItemMenu(app, v)
                true
            }

            curRow!!.addView(cell, LinearLayout.LayoutParams(cellW, cellH))
            cells.add(cell)
        }

        optBtn.id = View.generateViewId()
        for (i in cells.indices) {
            val c = cells[i]
            val r = i / cols
            val col = i % cols
            c.nextFocusLeftId = if (col > 0) cells[i - 1].id else c.id
            c.nextFocusRightId =
                if (col < cols - 1 && i + 1 < cells.size) cells[i + 1].id else c.id
            if (r == 0) {
                c.nextFocusUpId = optBtn.id
            } else {
                c.nextFocusUpId = cells[i - cols].id
            }
            if (i + cols < cells.size) {
                c.nextFocusDownId = cells[i + cols].id
            } else if ((r + 1) * cols < cells.size) {
                c.nextFocusDownId = cells[cells.size - 1].id
            } else {
                c.nextFocusDownId = c.id
            }
        }
        if (cells.isNotEmpty()) {
            optBtn.nextFocusDownId = cells[min(cols - 1, cells.size - 1)].id
            optBtn.nextFocusLeftId = cells[0].id
        }

        scroll.addView(
            grid, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        card.addView(
            scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        val clp = FrameLayout.LayoutParams(panelW, panelH, Gravity.CENTER)
        clp.bottomMargin = dp(18f)
        sheetLayer!!.addView(card, clp)
        host.root?.addView(sheetLayer, host.match())
        sheetLayer!!.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        sheetLayer!!.animate().alpha(1f).setDuration(180).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(MainActivity.LIFT)
            .start()
        if (cells.isNotEmpty()) {
            cells[0].requestFocus()
        } else {
            optBtn.requestFocus()
        }
    }

    private fun showOtherAppItemMenu(a: MainActivity.AppEntry, anchor: View?) {
        val labels: MutableList<String?> = ArrayList()
        val actions: MutableList<Runnable?> = ArrayList()
        labels.add(I18n.resourceString(host, R.string.text_open_4f0000))
        actions.add(Runnable {
            closeSheetImmediate()
            openDockApp(anchor, a)
        })

        val isOverflowHomeApp: Boolean = host.apps.contains(a)
        if (isOverflowHomeApp && !host.isSettings(a)) {
            labels.add(I18n.resourceString(host, R.string.legacy_error_remove_from_dock_b27d77465c))
            actions.add(Runnable {
                host.setOtherApp(a, true)
                rebuildDock()
                if (sheetLayer != null) {
                    val ret = sheetReturnFocus
                    closeSheetImmediate()
                    showOtherAppsSheet(ret)
                }
            })
        }

        labels.add(I18n.resourceString(host, R.string.text_show_on_home_screen))
        actions.add(Runnable {
            if (showAppOnHomeDock(a)) {
                rebuildDock()
                if (sheetLayer != null) {
                    val ret = sheetReturnFocus
                    closeSheetImmediate()
                    showOtherAppsSheet(ret)
                }
            }
        })

        labels.add(I18n.resourceString(host, R.string.text_rename_f9a6a6))
        actions.add(Runnable {
            host.promptRenameApp(a) {
                rebuildDock()
                if (sheetLayer != null) {
                    val ret = sheetReturnFocus
                    closeSheetImmediate()
                    showOtherAppsSheet(ret)
                }
            }
        })

        labels.add(I18n.resourceString(host, R.string.text_change_app_icon))
        actions.add(Runnable {
            host.promptChangeAppIcon(a) {
                invalidateAppLogoCache(a)
                host.loadApps()
                host.buildGrid()
                rebuildDock()
                if (sheetLayer != null) {
                    val ret = sheetReturnFocus
                    closeSheetImmediate()
                    showOtherAppsSheet(ret)
                }
            }
        })

        if (!host.isSettings(a)) {
            labels.add(I18n.resourceString(host, R.string.text_hide))
            actions.add(Runnable {
                host.setHidden(a, true)
                rebuildDock()
                if (sheetLayer != null) {
                    val ret = sheetReturnFocus
                    closeSheetImmediate()
                    showOtherAppsSheet(ret)
                }
            })
        }

        if (a.pkg != null && a.key?.startsWith("demo_app:") != true && MainActivity.INPUTS_KEY != a.key) {
            labels.add(I18n.resourceString(host, R.string.text_app_info_c575c9))
            actions.add(Runnable {
                closeSheetImmediate()
                host.startSafe(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        "package:${a.pkg}".toUri()
                    )
                )
            })
            if (!a.system) {
                labels.add(I18n.resourceString(host, R.string.text_uninstall_3fd78c))
                actions.add(Runnable {
                    closeSheetImmediate()
                    host.startSafe(Intent(Intent.ACTION_DELETE, "package:${a.pkg}".toUri()))
                })
            }
        }

        val uninstIdx = labels.indexOf(I18n.resourceString(host, R.string.text_uninstall_3fd78c))
        host.showMenu(anchor, a.label, labels, actions, uninstIdx)
    }

    private fun showDockAppMenu(index: Int, a: MainActivity.AppEntry, tile: View?) {
        val labels: MutableList<String?> = ArrayList()
        val actions: MutableList<Runnable?> = ArrayList()
        labels.add(I18n.resourceString(host, R.string.text_open_4f0000))
        actions.add(Runnable { openDockApp(tile, a) })

        val realIdx: Int = host.apps.indexOf(a)
        if (realIdx >= 0) {
            labels.add(I18n.resourceString(host, R.string.text_move))
            actions.add(Runnable { startDockMove(index) })
        }

        val dockRows = getDockRows(host)
        if (dockRows > 1 && realIdx >= 0 && !host.otherApps.contains(a)) {
            val curVisualRow: Int =
                (if (index >= 0 && index < dockTileRowOf.size) dockTileRowOf[index] else 0)!!
            val curBucketRow: Int =
                (if (curVisualRow >= 0 && curVisualRow < dockVisualToBucketRow.size)
                    dockVisualToBucketRow[curVisualRow]
                else min(dockRows - 1, getAppDockRow(host, a.key)))!!
            for (r in 0..<dockRows) {
                if (r == curBucketRow) continue
                labels.add(I18n.resourceString(host, R.string.scene_move_to_row, r + 1))
                actions.add(Runnable { moveAppToDockRow(a, r, false) })
            }
        }

        labels.add(I18n.resourceString(host, R.string.text_rename_f9a6a6))
        actions.add(Runnable {
            host.promptRenameApp(a) {
                rebuildDock()
                val targetIdx = min(index, max(0, dockTiles.size - 1))
                focusDock(targetIdx)
                if (targetIdx >= 0 && targetIdx < dockTiles.size && targetIdx < dockEntries.size) {
                    updateDockTooltip(dockTiles[targetIdx], dockEntries[targetIdx].label)
                }
            }
        })

        labels.add(I18n.resourceString(host, R.string.text_change_app_icon))
        actions.add(Runnable {
            host.promptChangeAppIcon(a) {
                invalidateAppLogoCache(a)
                host.loadApps()
                host.buildGrid()
                rebuildDock()
                val targetIdx = min(index, max(0, dockTiles.size - 1))
                focusDock(targetIdx)
            }
        })

        val inOtherApps: Boolean = host.otherApps.contains(a)
        if (!host.isSettings(a)) {
            if (inOtherApps) {
                labels.add(I18n.resourceString(host, R.string.text_show_on_home_screen))
                actions.add(Runnable {
                    showAppOnHomeDock(a)
                    rebuildDock()
                    focusDock(min(index, max(0, dockTiles.size - 1)))
                })
            } else {
                labels.add(I18n.resourceString(host, R.string.text_move_to_other_apps))
                actions.add(Runnable {
                    moveVisibleDockAppToOtherApps(a)
                    rebuildDock()
                    focusDock(min(index, max(0, dockTiles.size - 1)))
                })
            }
            labels.add(I18n.resourceString(host, R.string.text_hide))
            actions.add(Runnable {
                host.setHidden(a, true)
                rebuildDock()
                focusDock(min(index, max(0, dockTiles.size - 1)))
            })
        }

        if (!a.pkg.isNullOrBlank() && MainActivity.FOLDER_KEY != a.key && a.key?.startsWith("demo_app:") != true && MainActivity.INPUTS_KEY != a.key) {
            val isPinned = PinnedAppsManager.isPinned(host, a.pkg)
            if (isPinned) {
                labels.add("Unpin from Quick Bar")
                actions.add(Runnable {
                    PinnedAppsManager.unpin(host, a.pkg)
                    host.toast("Unpinned ${a.label ?: a.pkg}")
                    rebuildDock()
                    focusDock(min(index, max(0, dockTiles.size - 1)))
                })
            } else {
                labels.add("Pin to Quick Bar")
                actions.add(Runnable {
                    when (PinnedAppsManager.pin(host, a.pkg)) {
                        PinnedAppsManager.PinResult.PINNED -> {
                            host.toast("Pinned ${a.label ?: a.pkg}")
                            rebuildDock()
                            val newIdx = dockEntries.indexOfFirst { it.pkg == a.pkg }
                            focusDock(if (newIdx >= 0) newIdx else 0)
                        }
                        PinnedAppsManager.PinResult.LIMIT_REACHED -> {
                            host.toast("Pinned bar is full (max ${PinnedAppsManager.MAX_PINNED} apps). Unpin an app first.")
                        }
                        PinnedAppsManager.PinResult.ALREADY_PINNED -> {
                            host.toast("${a.label ?: a.pkg} is already pinned")
                        }
                        PinnedAppsManager.PinResult.INVALID -> {
                            host.toast("Cannot pin this item")
                        }
                    }
                })
            }
        }

        if (a.pkg != null && a.key?.startsWith("demo_app:") != true && MainActivity.INPUTS_KEY != a.key) {
            labels.add(I18n.resourceString(host, R.string.text_app_info_c575c9))
            actions.add(Runnable {
                host.startSafe(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        "package:${a.pkg}".toUri()
                    )
                )
            })
            if (!a.system) {
                labels.add(I18n.resourceString(host, R.string.text_uninstall_3fd78c))
                actions.add(Runnable {
                    host.startSafe(
                        Intent(
                            Intent.ACTION_DELETE,
                            "package:${a.pkg}".toUri()
                        )
                    )
                })
            }
        }

        labels.add(I18n.resourceString(host, R.string.text_reset_layout))
        actions.add(Runnable {
            host.prefs.edit {
                remove(MainActivity.PREF_ORDER)
                remove(MainActivity.PREF_OTHER)
            }
            clearAllAppDockRows(host)
            host.loadApps()
            rebuildDock()
            focusDock(0)
        })

        val uninstIdx = labels.indexOf(I18n.resourceString(host, R.string.text_uninstall_3fd78c))
        host.showMenu(tile, a.label, labels, actions, uninstIdx)
    }

    private fun findDockEntryIndex(a: MainActivity.AppEntry?): Int {
        if (a == null) return -1

        for (i in dockEntries.indices) {
            val e = dockEntries[i]

            if (e === a || (a.key != null && a.key == e.key)) {
                return i
            }
        }

        return -1
    }

    private fun moveAppToDockRow(
        a: MainActivity.AppEntry?,
        targetBucketRow: Int,
        keepMoveMode: Boolean
    ) {
        if (a?.key == null) return
        val dockRows = getDockRows(host)
        if (dockRows <= 1) return
        val target = max(0, min(dockRows - 1, targetBucketRow))
        val cols = max(1, currentDockCols)

        val oldIdx = findDockEntryIndex(a)
        val oldVisualRow: Int =

            (if (oldIdx >= 0 && oldIdx < dockTileRowOf.size) dockTileRowOf[oldIdx] else 0)!!
        val oldBucketRow: Int = (if (oldVisualRow >= 0 && oldVisualRow < dockVisualToBucketRow.size)
            dockVisualToBucketRow[oldVisualRow]
        else min(dockRows - 1, getAppDockRow(host, a.key)))!!
        if (oldBucketRow == target) return

        // If target row is already at full capacity (cols apps), swap its last non-special app into oldBucketRow.
        val targetVisualRow = dockVisualToBucketRow.indexOf(target)
        if (targetVisualRow >= 0 && targetVisualRow < dockRowTileIndices.size) {
            val targetTiles = dockRowTileIndices[targetVisualRow]
            var targetAppCount = 0
            var lastAppInTarget: MainActivity.AppEntry? = null
            for (ti in targetTiles) {
                if (ti == null || ti < 0 || ti >= dockEntries.size) continue

                val te = dockEntries[ti]

                if (GEAR_KEY != te.key && MORE_KEY != te.key) {
                    targetAppCount++
                    lastAppInTarget = te
                }
            }
            if (targetAppCount >= cols && lastAppInTarget != null && lastAppInTarget !== a) {
                setAppDockRow(host, lastAppInTarget.key, oldBucketRow)
            }
        }

        setAppDockRow(host, a.key, target)
        rebuildDock()
        var newIdx = findDockEntryIndex(a)
        if (newIdx < 0) newIdx = max(0, min(focusedDockIdx, dockTiles.size - 1))
        if (keepMoveMode) {
            moveDockIdx = newIdx
            focusDock(newIdx)
            if (newIdx >= 0 && newIdx < dockTiles.size) {
                startDockWiggle(dockTiles[newIdx])
            }
        } else {
            focusDock(newIdx)
        }
    }

    private fun startDockMove(index: Int) {
        moveDockIdx = index
        hideShelf()
        hideDashboard()
        focusDock(index)
        if (index >= 0 && index < dockTiles.size) {
            startDockWiggle(dockTiles[index])
        }
    }

    private fun moveDockBy(delta: Int) {
        if (moveDockIdx < 0 || moveDockIdx >= dockEntries.size) return
        val cur = dockEntries[moveDockIdx]
        val fromReal: Int = host.apps.indexOf(cur)
        if (fromReal < 0) return
        // When multiple dock rows exist, swap with the visual left/right neighbor on the same row
        // so moving an icon left/right always shifts it visibly by 1 slot in its row.
        val visualRow: Int =
            (if (moveDockIdx < dockTileRowOf.size) dockTileRowOf[moveDockIdx] else 0)!!
        if (visualRow >= 0 && visualRow < dockRowTileIndices.size && abs(delta) == 1) {
            val rowIndices = dockRowTileIndices[visualRow]
            val posInRow = rowIndices.indexOf(moveDockIdx)
            val neighborPos = posInRow + delta
            if (posInRow >= 0 && neighborPos >= 0 && neighborPos < rowIndices.size) {
                val neighborDockIdx: Int = rowIndices[neighborPos]!!
                if (neighborDockIdx >= 0 && neighborDockIdx < dockEntries.size) {
                    val neighbor = dockEntries[neighborDockIdx]

                    if (GEAR_KEY != neighbor.key && MORE_KEY != neighbor.key) {
                        val toReal: Int = host.apps.indexOf(neighbor)
                        if (toReal >= 0) {
                            host.apps[fromReal] = neighbor
                            host.apps[toReal] = cur
                            host.saveOrder()
                            rebuildDock()
                            val newIdx = findDockEntryIndex(cur)
                            if (newIdx >= 0) moveDockIdx = newIdx
                            focusDock(moveDockIdx)
                            if (moveDockIdx >= 0 && moveDockIdx < dockTiles.size) {
                                startDockWiggle(dockTiles[moveDockIdx])
                            }
                            return
                        }
                    }
                }
            }
            return
        }

        val toReal = fromReal + delta
        if (toReal < 0 || toReal >= host.apps.size) return
        host.apps.removeAt(fromReal)
        host.apps.add(toReal, cur)
        host.saveOrder()
        rebuildDock()
        val newIdx = findDockEntryIndex(cur)
        if (newIdx >= 0) moveDockIdx = newIdx
        focusDock(moveDockIdx)
        if (moveDockIdx >= 0 && moveDockIdx < dockTiles.size) {
            startDockWiggle(dockTiles[moveDockIdx])
        }
    }

    private fun moveDockVertical(dir: Int) {
        if (moveDockIdx < 0 || moveDockIdx >= dockEntries.size) return

        val dockRows = getDockRows(host)
        if (dockRows <= 1) return

        val cur = dockEntries[moveDockIdx]

        if (GEAR_KEY == cur.key || MORE_KEY == cur.key) return

        val visualRow: Int = dockTileRowOf.getOrNull(moveDockIdx) ?: 0

        val curBucketRow: Int =
            if (visualRow >= 0 && visualRow < dockVisualToBucketRow.size) {
                dockVisualToBucketRow[visualRow] ?: 0
            } else {
                min(dockRows - 1, getAppDockRow(host, cur.key))
            }

        val targetBucket = curBucketRow + dir
        if (targetBucket !in 0 until dockRows) return

        moveAppToDockRow(cur, targetBucket, true)
    }

    private fun getTileCenterXInDock(tile: View?): Float {
        if (tile == null) return 0f
        val parent = tile.parent as? View
        val rowLeft = parent?.left ?: 0
        return rowLeft + tile.left + tile.width / 2f
    }

    /**
     * Finds the dock tile index in `targetVisualRow` visually closest horizontally to `fromIdx`.
     * Fixes diagonal jumps when rows are centered with different icon counts.
     */
    private fun findNearestDockTileInRow(targetVisualRow: Int, fromIdx: Int): Int {
        if (targetVisualRow < 0 || targetVisualRow >= dockRowTileIndices.size) return -1
        val targetIndices = dockRowTileIndices[targetVisualRow]
        if (targetIndices.isEmpty()) return -1
        if (fromIdx < 0 || fromIdx >= dockTiles.size) return targetIndices[0]!!

        val fromTile = dockTiles[fromIdx]
        if (fromTile.width > 0 && dockTiles[targetIndices[0]!!].width > 0) {
            val fromCx = getTileCenterXInDock(fromTile)
            var bestIdx: Int = targetIndices[0]!!
            var bestDist = Float.MAX_VALUE
            for (candIdx in targetIndices) {
                if (candIdx!! < 0 || candIdx >= dockTiles.size) continue
                val dist = abs(getTileCenterXInDock(dockTiles[candIdx]) - fromCx)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = candIdx
                }
            }
            return bestIdx
        }
        val fromRow: Int = (if (fromIdx < dockTileRowOf.size) dockTileRowOf[fromIdx] else 0)!!
        val fromIndices =
            if (fromRow >= 0 && fromRow < dockRowTileIndices.size) dockRowTileIndices[fromRow] else null
        if (fromIndices != null && fromIndices.size > 1) {
            val pos = fromIndices.indexOf(fromIdx)
            if (pos >= 0) {
                val frac = pos / (fromIndices.size - 1).toFloat()
                val tPos = (frac * (targetIndices.size - 1)).roundToInt()
                return targetIndices[max(0, min(tPos, targetIndices.size - 1))]!!
            }
        }
        return targetIndices[0]!!
    }

    private fun endDockMove() {
        stopDockWiggle()
        val idx = moveDockIdx
        moveDockIdx = -1
        if (idx >= 0 && idx < dockEntries.size && idx < dockTiles.size) {
            updateDockTooltip(dockTiles[idx], dockEntries[idx].label)
            focusDock(idx)
        }
    }

    private fun startDockWiggle(v: View?) {
        stopDockWiggle()
        moveWiggle = ObjectAnimator.ofFloat(v, View.ROTATION, -2f, 2f)
        moveWiggle!!.duration = 120
        moveWiggle!!.repeatCount = ValueAnimator.INFINITE
        moveWiggle!!.repeatMode = ValueAnimator.REVERSE
        moveWiggle!!.start()
    }

    private fun stopDockWiggle() {
        if (moveWiggle != null) {
            moveWiggle!!.cancel()
            val t = moveWiggle!!.target
            if (t is View) t.rotation = 0f
            moveWiggle = null
        }
    }

    fun focusDockPreserveState(idx: Int) {
        if (dockTiles.isEmpty()) return
        val clamped = max(0, min(idx, dockTiles.size - 1))
        focusedDockIdx = clamped
        val tile = dockTiles[clamped]
        if (tile.isFocused) {
            return
        }
        tile.requestFocus()
    }

    fun focusDock(idx: Int) {
        if (dockTiles.isEmpty()) return
        val clamped = max(0, min(idx, dockTiles.size - 1))
        focusedDockIdx = clamped
        val tile = dockTiles[clamped]
        val alreadyFocused = tile.isFocused
        tile.requestFocus()
        // Coming back to Home with focus still on the same dock tile fires no focus change,
        // so the popup/shelf has to be told directly.
        if (alreadyFocused && moveDockIdx < 0 && clamped < dockEntries.size) {
            host.prefs.edit { putInt("last_dock_idx", clamped) }
            val entry = dockEntries[clamped]
            updateDockTooltip(tile, entry.label)
            val pkg: String? = entry.pkg
            val isGear = GEAR_KEY == entry.key
            val isMore = MORE_KEY == entry.key
            val popup: WatchPopup? = if (isGear || isMore) null else watchPopupFor(pkg)
            popup?.onTileFocus(tile, pkg, true)
            onDockTileFocusForShelf(tile, entry, isGear, isMore, popup, true)
        }
    }

    fun invalidateAppLogoCache(a: MainActivity.AppEntry?) {
        if (a == null) {
            logoCache.clear()
            return
        }
        if (a.key != null) logoCache.remove(a.key)
        if (a.pkg != null) logoCache.remove(a.pkg)
    }

    fun getSquareAppIcon(a: MainActivity.AppEntry?): Bitmap? {
        if (a == null) return null
        val cacheKey: String? = a.key ?: a.pkg
        if (cacheKey != null && logoCache.containsKey(cacheKey)) {
            return logoCache[cacheKey]
        }
        if (hasCustomAppIcon(host, a.key, a.pkg)) {
            val custom = getCustomAppIcon(host, a.key, a.pkg)
            if (custom != null && !custom.isRecycled) {
                val scaled = if ((custom[0, 0] ushr 24) == 255)
                    custom.scale(192, 192)
                else
                    prepareFullBleedAppIcon(custom, 192, 192)
                if (cacheKey != null && scaled != null) {
                    logoCache[cacheKey] = scaled
                }
                return scaled
            }
        }
        var bmp = getSquareAppLogo(a.pkg)
        if (bmp == null) {
            bmp = buildFullSquareIcon(a)
        }
        if (cacheKey != null) {
            logoCache[cacheKey] = bmp
        }
        return bmp
    }

    private fun buildFullSquareIcon(a: MainActivity.AppEntry): Bitmap {
        val s = 192
        val out = createBitmap(s, s)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        if (MainActivity.INPUTS_KEY == a.key) {
            p.shader = LinearGradient(
                0f,
                0f,
                0f,
                s.toFloat(),
                -0x91918d,
                -0xd3d3d2,
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
            val g = get("input", (s * 0.52f).roundToInt(), Color.WHITE)
            c.drawBitmap(g, (s - g.width) / 2f, (s - g.height) / 2f, null)
            return out
        }
        if (MainActivity.PRESENT_KEY == a.key) {
            p.shader = LinearGradient(
                0f,
                0f,
                0f,
                s.toFloat(),
                -0xa97d01,
                -0xd4af34,
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
            val g = get("present", (s * 0.52f).roundToInt(), Color.WHITE)
            c.drawBitmap(g, (s - g.width) / 2f, (s - g.height) / 2f, null)
            return out
        }
        val isPlayStore = "com.android.vending" == a.pkg
        if (isPlayStore) {
            c.drawColor(-0x1)
        } else {
            val baseCol = if (a.color != 0) a.color else -0xdbd9d2
            val hsv = FloatArray(3)
            Color.colorToHSV(baseCol, hsv)
            val topCol = Color.HSVToColor(
                floatArrayOf(
                    hsv[0],
                    min(1f, hsv[1] * 0.9f),
                    max(0.28f, min(0.85f, hsv[2] * 1.35f))
                )
            )
            val botCol = Color.HSVToColor(
                floatArrayOf(
                    hsv[0],
                    min(1f, hsv[1]),
                    max(0.14f, min(0.55f, hsv[2] * 0.85f))
                )
            )
            p.shader = LinearGradient(
                0f,
                0f,
                0f,
                s.toFloat(),
                topCol,
                botCol,
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
            p.shader = null
        }

        val iconVal = a.icon
        if (iconVal is AdaptiveIconDrawable) {
            val bgD = iconVal.background
            val fgD = iconVal.foreground
            // Expand adaptive 108dp layers by 24% around the 72dp safe zone so they bleed edge-to-edge in a square
            val inset = -(s * 0.24f).roundToInt()
            if (bgD != null && !isPlayStore) {
                val old = bgD.copyBounds()
                bgD.setBounds(inset, inset, s - inset, s - inset)
                bgD.draw(c)
                bgD.bounds = old
            }
            if (fgD != null) {
                val old = fgD.copyBounds()
                fgD.setBounds(inset, inset, s - inset, s - inset)
                fgD.draw(c)
                fgD.bounds = old
            }
            return out
        }

        if (iconVal != null) {
            val rawW = max(128, iconVal.intrinsicWidth)
            val rawH = max(128, iconVal.intrinsicHeight)
            // Avoid wide 16:9 banner icons being squished; if it's a wide banner, center-crop or extract icon
            if (rawW > rawH * 1.35f) {
                val tmp = createBitmap(rawW, rawH)
                val tc = Canvas(tmp)
                val old = iconVal.copyBounds()
                iconVal.setBounds(0, 0, rawW, rawH)
                iconVal.draw(tc)
                iconVal.bounds = old
                val sx = (rawW - rawH) / 2
                val zoom = 10
                c.drawBitmap(
                    tmp,
                    Rect(sx, 0, sx + rawH, rawH),
                    Rect(-zoom, -zoom, s + zoom, s + zoom),
                    p
                )
                tmp.recycle()
                return out
            }
            val tmp = createBitmap(s, s)
            val tc = Canvas(tmp)
            val old = iconVal.copyBounds()
            iconVal.setBounds(0, 0, s, s)
            iconVal.draw(tc)
            iconVal.bounds = old

            // Trim transparent padding around legacy icons so they fill the square nicely
            val px = IntArray(s * s)
            tmp.getPixels(px, 0, s, 0, 0, s, s)
            var minX = s
            var minY = s
            var maxX = 0
            var maxY = 0
            for (y in 0..<s) {
                for (x in 0..<s) {
                    if (Color.alpha(px[y * s + x]) > 32) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX > minX && maxY > minY) {
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                val nearlySquare = abs(bw - bh) <= max(bw, bh) * 0.18f
                // Sample an inner inset (14% in from trimmed bounds) so rounded-square legacy icons (like Kodi, Stremio, Projectivy)
                // are detected as full-bleed icons and zoomed past their rounded corners!
                val insetX = max(6, (bw * 0.14f).roundToInt())
                val insetY = max(6, (bh * 0.14f).roundToInt())
                val cx0 = minX + insetX
                val cy0 = minY + insetY
                val cx1 = maxX - insetX
                val cy1 = maxY - insetY
                val filledBody =
                    nearlySquare && cx1 > cx0 && cy1 > cy0 && Color.alpha(px[cy0 * s + cx0]) > 200 && Color.alpha(
                        px[cy0 * s + cx1]
                    ) > 200 && Color.alpha(px[cy1 * s + cx0]) > 200 && Color.alpha(px[cy1 * s + cx1]) > 200
                val src = Rect(minX, minY, maxX + 1, maxY + 1)
                if (filledBody) {
                    // Paint background with the icon's own top/bottom edge colors and zoom out any rounded corner border
                    val topEdge = px[(minY + insetY) * s + (minX + bw / 2)]
                    val botEdge = px[(maxY - insetY) * s + (minX + bw / 2)]
                    if (Color.alpha(topEdge) > 180 && Color.alpha(botEdge) > 180) {
                        p.shader = LinearGradient(
                            0f,
                            0f,
                            0f,
                            s.toFloat(),
                            topEdge or -0x1000000,
                            botEdge or -0x1000000,
                            Shader.TileMode.CLAMP
                        )
                        c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
                        p.shader = null
                    }
                    val zoom =
                        (s * 0.06f).roundToInt() // +15px zoom on 256x256 to eliminate rounded corner gaps
                    c.drawBitmap(tmp, src, Rect(-zoom, -zoom, s + zoom, s + zoom), p)
                } else {
                    val pad = (s * 0.10f).roundToInt()
                    c.drawBitmap(tmp, src, Rect(pad, pad, s - pad, s - pad), p)
                }
            } else {
                c.drawBitmap(tmp, 0f, 0f, p)
            }
            tmp.recycle()
        }
        return out
    }

    fun getSquareAppLogo(pkg: String?): Bitmap? {
        if (pkg.isNullOrEmpty()) return null
        if (logoCache.containsKey(pkg)) return logoCache[pkg]
        val assetName = mapPkgToLogoAsset(pkg)
        var bmp: Bitmap? = null
        if (assetName != null) {
            val raw = loadAssetBitmap(host, "app-logos/$assetName", 192, 192)
            if (raw != null) {
                val s = 192
                val out = createBitmap(s, s)
                val cv = Canvas(out)
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                if ("com.google.android.youtube.tv.png" == assetName) {
                    // Official YouTube squircle look: crisp white tile with centered red YouTube badge
                    cv.drawColor(-0x1)
                    val padX = (s * 0.16f).roundToInt()
                    val badgeW = s - padX * 2
                    val badgeH =
                        (badgeW * (raw.height.toFloat() / max(1, raw.width))).roundToInt()
                    val topY = (s - badgeH) / 2
                    cv.drawBitmap(raw, null, Rect(padX, topY, padX + badgeW, topY + badgeH), p)
                } else {
                    val zoom = 5
                    cv.drawBitmap(raw, null, Rect(-zoom, -zoom, s + zoom, s + zoom), p)
                }
                if (raw != out) raw.recycle()
                bmp = out
            }
        }
        logoCache[pkg] = bmp
        return bmp
    }

    fun getSpecialDockIconBitmap(assetPath: String?): Bitmap? {
        if (assetPath.isNullOrEmpty()) return null
        if (logoCache.containsKey(assetPath)) return logoCache[assetPath]
        val raw = loadAssetBitmap(host, assetPath, 192, 192)
        if (raw != null) {
            logoCache[assetPath] = raw
        }
        return raw
    }

    // ---------------------------------------------------------------- Gear Popup & Sleep Sheet
    fun showGearSheet(returnTo: View?) {
        closeSheet()
        sheetReturnFocus = returnTo
        sheetLayer = FrameLayout(host)
        sheetLayer!!.isClickable = true
        sheetLayer!!.clipChildren = false
        sheetLayer!!.clipToPadding = false
        if (shelfBox != null && shelfBox!!.isVisible) {
            shelfBox!!.animate().alpha(0f).setDuration(150).start()
        }
        if (dashboardBox != null && dashboardBox!!.isVisible) {
            dashboardBox!!.animate().alpha(0f).setDuration(150).start()
        }

        val card = LinearLayout(host)
        card.orientation = LinearLayout.VERTICAL
        card.clipChildren = true
        card.clipToPadding = true
        val pad = dp(8f)
        card.setPadding(pad, pad, pad, pad)
        val glass = MainActivity.LiquidGlass(
            dp(18f).toFloat(), -0x42e3e7e2, host.glassSource, host.screenW, host.screenH, host.unit
        )
        glass.lens = dp(7f).toFloat()
        card.background = glass

        val rows: MutableList<View> = ArrayList()
        val btnHomeSettings = makeGearOptionRow(
            "sliders",
            I18n.resourceString(host, R.string.text_home_settings_2f49b8),
            I18n.resourceString(host, R.string.text_language_weather_scenes_apps_and_people)
        ) {
            closeSheetImmediate()
            ControlPanelOverlay.showPersonalizationHubDialog(host)
        }
        card.addView(btnHomeSettings)
        rows.add(btnHomeSettings)

        val btnTvSettings = makeGearOptionRow(
            "gear",
            I18n.resourceString(host, R.string.text_tv_settings_95b137),
            I18n.resourceString(host, R.string.text_wi_fi_picture_sound_and_the_rest_of_the)
        ) {
            closeSheetImmediate()
            host.startSafe(Intent(Settings.ACTION_SETTINGS))
        }
        val tvlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        tvlp.topMargin = dp(2f)
        card.addView(btnTvSettings, tvlp)
        rows.add(btnTvSettings)

        if (isRedditWallpaperActiveOnCurrentLook(host)) {
            val btnNextWall = makeGearOptionRow(
                "refresh",
                I18n.resourceString(host, R.string.text_next_wallpaper_b7a1c2),
                I18n.resourceString(host, R.string.text_skip_to_the_next_reddit_wallpaper)
            ) {
                closeSheet()
                host.toast(
                    I18n.resourceString(
                        host,
                        R.string.text_loading_next_reddit_wallpaper
                    )
                )
                skipToNextRedditWallpaperOnCurrentLook(host) {
                    if (isScenesLook(host)) {
                        sceneView.syncSettings()
                    } else {
                        host.setWallpaper(host.wallStyle)
                    }
                }
            }
            val nwlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            nwlp.topMargin = dp(2f)
            card.addView(btnNextWall, nwlp)
            rows.add(btnNextWall)
        }

        for (r in rows) r.id = View.generateViewId()
        for (i in rows.indices) {
            val r = rows[i]
            val up = rows[(i - 1 + rows.size) % rows.size]
            val dn = rows[(i + 1) % rows.size]
            r.nextFocusUpId = up.id
            r.nextFocusDownId = dn.id
            r.nextFocusLeftId = r.id
            r.nextFocusRightId = r.id
        }

        val popW = dp(330f)
        card.measure(
            View.MeasureSpec.makeMeasureSpec(popW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.UNSPECIFIED
        )
        val popH = card.measuredHeight

        val clp = FrameLayout.LayoutParams(popW, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (returnTo != null) {
            val loc = IntArray(2)
            returnTo.getLocationInWindow(loc)
            var left = loc[0] + returnTo.width / 2 - popW / 2
            left = max(dp(40f), min(host.screenW - popW - dp(40f), left))
            var top = loc[1] - popH - dp(18f)
            if (top < dp(30f)) {
                top = min(host.screenH - popH - dp(30f), loc[1] + returnTo.height + dp(14f))
            }
            top = max(dp(30f), top)
            clp.leftMargin = left
            clp.topMargin = top
        } else {
            clp.gravity = Gravity.CENTER
        }
        sheetLayer!!.addView(card, clp)
        host.root?.addView(sheetLayer, host.match())
        sheetLayer!!.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        sheetLayer!!.animate().alpha(1f).setDuration(180).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(MainActivity.LIFT)
            .start()
        btnHomeSettings.requestFocus()
    }

    private fun makeGearOptionRow(
        glyphName: String,
        title: String?,
        sub: String?,
        onClick: Runnable
    ): View {
        val row = LinearLayout(host)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(7f), dp(7f), dp(14f), dp(7f))
        row.isFocusable = true
        row.isClickable = true

        val bg = GradientDrawable()
        bg.cornerRadius = dp(12f).toFloat()
        bg.setColor(Color.TRANSPARENT)
        row.background = bg

        val iconBox = FrameLayout(host)
        val iconBoxSz = dp(28f)
        val iconRad = iconBoxSz * 0.26f
        val ibg = GradientDrawable()
        ibg.cornerRadius = iconRad
        ibg.setColor(0x1FFFFFFF)
        iconBox.background = ibg
        val iconIv = ImageView(host)
        iconIv.scaleType = ImageView.ScaleType.FIT_CENTER
        iconIv.setImageBitmap(get(glyphName, dp(16f), -0x140b0b0a))
        iconBox.addView(iconIv, FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER))
        val iblp = LinearLayout.LayoutParams(iconBoxSz, iconBoxSz)
        iblp.rightMargin = dp(10f)
        row.addView(iconBox, iblp)

        val texts = LinearLayout(host)
        texts.orientation = LinearLayout.VERTICAL

        val t = TextView(host)
        textSize(t, 13.5f)
        t.typeface = font(host, "semibold")
        t.setTextColor(-0x140b0b0a)
        t.text = title
        texts.addView(t)

        val s = TextView(host)
        textSize(s, 9.5f)
        s.typeface = font(host, "regular")
        s.setTextColor(-0x610b0b0a)
        s.text = sub
        val slp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        slp.topMargin = dp(1f)
        texts.addView(s, slp)

        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        row.setOnFocusChangeListener { _, has ->
            bg.setColor(if (has) Color.WHITE else Color.TRANSPARENT)
            HighContrastFocus.applyViewForeground(row, dp(12f).toFloat(), has)
            ibg.setColor(if (has) 0x12000000 else 0x1FFFFFFF)
            iconIv.setImageBitmap(get(glyphName, dp(16f), if (has) -0xeeeeec else -0x140b0b0a))
            t.setTextColor(if (has) -0xeeeeec else -0x140b0b0a)
            s.setTextColor(if (has) -0x67000000 else -0x610b0b0a)
        }
        row.setOnClickListener { onClick.run() }
        return row
    }

    fun showSleepSheet() {
        closeSheet()
        sheetReturnFocus = moonBtn
        sheetLayer = FrameLayout(host)
        val sl = sheetLayer!!
        sl.isClickable = true
        host.addBlurredBackdrop(sl, -0x78000000)

        val card = LinearLayout(host)
        card.orientation = LinearLayout.VERTICAL
        val pad = dp(20f)
        card.setPadding(pad, pad, pad, pad)
        val glass = MainActivity.LiquidGlass(
            dp(22f).toFloat(), -0x47e7e7e0, host.glassSource, host.screenW, host.screenH, host.unit
        )
        glass.lens = dp(8f).toFloat()
        card.background = glass
        card.elevation = dp(24f).toFloat()

        val hTitle = TextView(host)
        textSize(hTitle, 17f)
        hTitle.typeface = font(host, "semibold")
        hTitle.setTextColor(-0xb0b0a)
        hTitle.text = I18n.resourceString(host, R.string.text_sleep_timer_e034d8)
        card.addView(hTitle)

        val hSub = TextView(host)
        textSize(hSub, 11f)
        hSub.typeface = font(host, "regular")
        hSub.setTextColor(-0x4c0b0b0a)
        val curLeft: Int = SleepReceiver.timerLeft(host)
        hSub.text =
            if (curLeft > 0)
                I18n.resourceString(host, R.string.message_sleep_off_in_minutes, curLeft)
            else
                I18n.resourceString(host, R.string.text_turn_the_tv_off_after)
        val slp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        slp.topMargin = dp(2f)
        slp.bottomMargin = dp(12f)
        card.addView(hSub, slp)

        val pillsRow = LinearLayout(host)
        pillsRow.orientation = LinearLayout.HORIZONTAL
        val mins = intArrayOf(0, 15, 30, 45, 60, 90, 120)
        var firstFocus: View? = null
        for (i in mins.indices) {
            val m = mins[i]
            val pill = TextView(host)
            textSize(pill, 11.5f)
            pill.typeface = font(host, "semibold")
            pill.gravity = Gravity.CENTER
            pill.setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            pill.isFocusable = true
            pill.isClickable = true
            pill.text =
                if (m == 0)
                    I18n.resourceString(host, R.string.status_off)
                else
                    m.toString() + I18n.resourceString(host, R.string.text_min_0240eb)
            val pbg = GradientDrawable()
            pbg.cornerRadius = dp(11f).toFloat()
            pbg.setColor(0x18FFFFFF)
            pill.background = pbg
            pill.setTextColor(-0xb0b0a)
            pill.setOnFocusChangeListener { v, has ->
                pbg.setColor(if (has) -0xd000001 else 0x18FFFFFF)
                HighContrastFocus.applyViewForeground(v, dp(11f).toFloat(), has)
                pill.setTextColor(if (has) -0xeeeeec else -0xb0b0a)
                v!!.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f)
                    .setDuration(150).setInterpolator(MainActivity.LIFT).start()
            }
            pill.setOnClickListener {
                SleepReceiver.setTimer(host, m)
                refreshMoonBtn()
                closeSheet()
            }
            val plp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (i > 0) plp.leftMargin = dp(6f)
            pillsRow.addView(pill, plp)
            if ((curLeft == 0 && m == 0) || (curLeft in 1..m && firstFocus == null)) {
                firstFocus = pill
            }
        }
        card.addView(pillsRow)

        // Quick shortcuts row below Sleep Timer pills: Control Center, Search, Weather
        val quickRow = LinearLayout(host)
        quickRow.orientation = LinearLayout.HORIZONTAL
        val qrlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        qrlp.topMargin = dp(12f)
        card.addView(quickRow, qrlp)

        val ccShortcut =
            makeQuickChip(I18n.resourceString(host, R.string.text_control_center)) {
                closeSheet()
                host.showControlCenter()
            }
        val searchShortcut =
            makeQuickChip(I18n.resourceString(host, R.string.text_search_946f53)) {
                closeSheet()
                host.showSearch(null)
            }
        val weatherShortcut = makeQuickChip(
            I18n.resourceString(host, R.string.text_weather_forecast_1f637b)
        ) {
            closeSheet()
            host.showWeather()
        }
        quickRow.addView(
            ccShortcut,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val s2lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        s2lp.leftMargin = dp(8f)
        quickRow.addView(searchShortcut, s2lp)
        val s3lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        s3lp.leftMargin = dp(8f)
        quickRow.addView(weatherShortcut, s3lp)

        val clp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        )
        sheetLayer!!.addView(card, clp)
        host.root?.addView(sheetLayer, host.match())
        sheetLayer!!.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        sheetLayer!!.animate().alpha(1f).setDuration(180).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(MainActivity.LIFT)
            .start()
        if (firstFocus != null) firstFocus.requestFocus()
        else if (pillsRow.isNotEmpty()) pillsRow.getChildAt(0).requestFocus()
    }

    private fun makeQuickChip(label: String?, onClick: Runnable): View {
        val chip = TextView(host)
        textSize(chip, 11f)
        chip.typeface = font(host, "medium")
        chip.gravity = Gravity.CENTER
        chip.setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        chip.isFocusable = true
        chip.isClickable = true
        chip.text = label
        val bg = GradientDrawable()
        bg.cornerRadius = dp(10f).toFloat()
        bg.setColor(0x14FFFFFF)
        chip.background = bg
        chip.setTextColor(-0x260b0b0a)
        chip.setOnFocusChangeListener { v, has ->
            bg.setColor(if (has) -0xd000001 else 0x14FFFFFF)
            HighContrastFocus.applyViewForeground(v, dp(10f).toFloat(), has)
            chip.setTextColor(if (has) -0xeeeeec else -0x260b0b0a)
            v!!.animate().scaleX(if (has) 1.04f else 1f).scaleY(if (has) 1.04f else 1f)
                .setDuration(150).start()
        }
        chip.setOnClickListener { onClick.run() }
        return chip
    }

    val isSheetOpen: Boolean
        get() = sheetLayer != null

    fun closeSheetImmediate() {
        if (sheetLayer == null) return
        val l = sheetLayer
        sheetLayer = null
        sheetReturnFocus = null
        if (shelfBox != null && shelfBox!!.isVisible) {
            shelfBox!!.animate().cancel()
            shelfBox!!.alpha = 1f
        }
        if (dashboardBox != null && dashboardBox!!.isVisible) {
            dashboardBox!!.animate().cancel()
            dashboardBox!!.alpha = 1f
        }
        l!!.animate().cancel()
        host.root?.removeView(l)
    }

    fun closeSheet() {
        if (sheetLayer == null) return
        val l = sheetLayer
        sheetLayer = null
        if (shelfBox != null && shelfBox!!.isVisible) {
            shelfBox!!.animate().alpha(1f).setDuration(150).start()
        }
        if (dashboardBox != null && dashboardBox!!.isVisible) {
            dashboardBox!!.animate().alpha(1f).setDuration(150).start()
        }
        l!!.animate().alpha(0f).setDuration(150).withEndAction { host.root?.removeView(l) }
            .start()
        if (sheetReturnFocus != null && sheetReturnFocus!!.isAttachedToWindow) {
            sheetReturnFocus!!.requestFocus()
        } else if (isScenesLook(host)) {
            focusDock(focusedDockIdx)
        } else {
            host.goTop()
        }
        sheetReturnFocus = null
    }

    // ---------------------------------------------------------------- D-pad Key Handling in Scenes Mode
    fun dispatchKey(ev: KeyEvent): Boolean {
        val k = ev.keyCode
        val down = ev.action == KeyEvent.ACTION_DOWN

        if (sheetLayer != null) {
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
                if (!down) closeSheet()
                return true
            }
            if (k == KeyEvent.KEYCODE_MENU && !down) {
                val sf = host.currentFocus
                if (sf != null && sf.isLongClickable) {
                    sf.performLongClick()
                    return true
                }
            }
            return false
        }

        if (moveDockIdx >= 0) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down) moveDockBy(-1)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) moveDockBy(1)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) moveDockVertical(-1)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) moveDockVertical(1)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (down) endDockMove()
                    return true
                }

                else -> return true
            }
        }

        val f = host.currentFocus

        if (k == KeyEvent.KEYCODE_MENU && !down) {
            val dIdx = dockTiles.indexOf(f)
            if (dIdx >= 0 && dIdx < dockEntries.size) {
                val a = dockEntries[dIdx]
                if (GEAR_KEY != a.key && MORE_KEY != a.key) {
                    showDockAppMenu(dIdx, a, f)
                    return true
                }
            }
            host.showControlCenter()
            return true
        }

        if (k == KeyEvent.KEYCODE_BACK) {
            if (down) {
                backDownInHome = true
            } else if (backDownInHome) {
                backDownInHome = false
                if (moreExpanded) {
                    toggleMoreApps()
                } else if (!this.isAnyDockTileFocused) {
                    focusDock(focusedDockIdx)
                }
            }
            return true
        }

        // Top Bar navigation
        val whoVisible = whoBar != null && whoBar!!.isVisible
        val wxVisible = weatherBtn != null && weatherBtn!!.isVisible
        val searchVisible = searchBtn != null && searchBtn!!.isVisible
        if (f === whoBar || f === weatherBtn || f === searchBtn || f === moonBtn) {
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) {
                    if (f === whoBar) {
                        if (wxVisible) weatherBtn!!.requestFocus()
                        else if (searchVisible) searchBtn!!.requestFocus()
                        else moonBtn!!.requestFocus()
                    } else if (f === weatherBtn) {
                        if (searchVisible) searchBtn!!.requestFocus()
                        else moonBtn!!.requestFocus()
                    } else if (f === searchBtn) {
                        moonBtn!!.requestFocus()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down) {
                    if (f === moonBtn) {
                        if (searchVisible) searchBtn!!.requestFocus()
                        else if (wxVisible) weatherBtn!!.requestFocus()
                        else if (whoVisible) whoBar!!.requestFocus()
                    } else if (f === searchBtn) {
                        if (wxVisible) weatherBtn!!.requestFocus()
                        else if (whoVisible) whoBar!!.requestFocus()
                    } else if (f === weatherBtn && whoVisible) {
                        whoBar!!.requestFocus()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) {
                    if (this.isDashboardShowing && dashboardCards.isNotEmpty()) {
                        focusRememberedDashboardCard()
                    } else if (shelfBox!!.isVisible && shelfCards.isNotEmpty()) {
                        cwSourceDockIdx = -1
                        cwSourceDockRow = -1
                        shelfCards[shelfCards.size - 1].requestFocus()
                    } else {
                        focusDock(focusedDockIdx)
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) return true
        }

        // Home Dashboard navigation
        val dbIdx = dashboardCards.indexOf(f)
        if (dbIdx >= 0) {
            if (HomeDashboard.isMovingWidget()) {
                if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (down) HomeDashboard.moveActiveWidget(host, -1)
                    return true
                }
                if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (down) HomeDashboard.moveActiveWidget(host, 1)
                    return true
                }
                if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (down) HomeDashboard.endMovingWidget(host)
                    return true
                }
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && dbIdx > 0) dashboardCards[dbIdx - 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && dbIdx + 1 < dashboardCards.size) dashboardCards[dbIdx + 1]
                    .requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) moonBtn!!.requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) focusDock(focusedDockIdx)
                return true
            }
        }

        // WatchPopup top-row UP: if entered from a lower dock row (Row 2 / Row 3), climb to the dock row above!
        if (k == KeyEvent.KEYCODE_DPAD_UP && cwSourceDockRow > 0) {
            for (p in watchPopups) {
                if (p.isTopRowFocus(f)) {
                    if (down) {
                        val aboveIdx =
                            findNearestDockTileInRow(cwSourceDockRow - 1, cwSourceDockIdx)
                        cwSourceDockRow = -1
                        cwSourceDockIdx = -1
                        if (aboveIdx >= 0) {
                            focusDock(aboveIdx)
                        } else {
                            moonBtn!!.requestFocus()
                        }
                    }
                    return true
                }
            }
        }

        // Keep Watching Shelf navigation
        val sIdx = shelfCards.indexOf(f)
        if (sIdx >= 0) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && sIdx > 0) shelfCards[sIdx - 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && sIdx + 1 < shelfCards.size) shelfCards[sIdx + 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) {
                    if (cwSourceDockRow > 0) {
                        val aboveIdx =
                            findNearestDockTileInRow(cwSourceDockRow - 1, cwSourceDockIdx)
                        cwSourceDockRow = -1
                        cwSourceDockIdx = -1
                        if (aboveIdx >= 0) {
                            focusDock(aboveIdx)
                        } else {
                            moonBtn!!.requestFocus()
                        }
                    } else {
                        cwSourceDockRow = -1
                        cwSourceDockIdx = -1
                        moonBtn!!.requestFocus()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) {
                    val retIdx =
                        if (cwSourceDockIdx >= 0 && cwSourceDockIdx < dockTiles.size) cwSourceDockIdx else focusedDockIdx
                    cwSourceDockRow = -1
                    cwSourceDockIdx = -1
                    focusDock(retIdx)
                }
                return true
            }
        }

        // Bottom Dock navigation
        val dIdx = dockTiles.indexOf(f)
        if (dIdx >= 0) {
            val n = dockTiles.size
            val curRow: Int = (if (dIdx < dockTileRowOf.size) dockTileRowOf[dIdx] else 0)!!
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && n > 1) focusDock((dIdx - 1 + n) % n)
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && n > 1) focusDock((dIdx + 1) % n)
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) {
                    flushPendingDockFocusSync()
                    if (focusWatchPopupRow(f)) {
                        // Moved into the continue-watching popup above the tile.
                        cwSourceDockIdx = dIdx
                        cwSourceDockRow = curRow
                    } else if (shelfBox!!.isVisible && shelfCards.isNotEmpty() && !shelfHiding) {
                        // Option B: 1st UP enters this app's Continue Watching; 2nd UP from CW climbs to row above (or Top Bar on Row 1).
                        cwSourceDockIdx = dIdx
                        cwSourceDockRow = curRow
                        shelfCards[0].requestFocus()
                    } else if (curRow > 0) {
                        val aboveIdx = findNearestDockTileInRow(curRow - 1, dIdx)
                        if (aboveIdx >= 0) focusDock(aboveIdx)
                    } else if (this.isDashboardShowing && dashboardCards.isNotEmpty()) {
                        focusRememberedDashboardCard()
                    } else {
                        moonBtn!!.requestFocus()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down && curRow + 1 < dockRowTileIndices.size) {
                    val downIdx = findNearestDockTileInRow(curRow + 1, dIdx)
                    if (downIdx >= 0) focusDock(downIdx)
                }
                return true
            }
        }

        return false
    }

    companion object {
        const val GEAR_KEY: String = "scene:gear"
        const val MORE_KEY: String = "scene:more"

        private const val KEY_WEATHER_SHORTCUT = "home_weather_shortcut"
        private const val KEY_SEARCH_SHORTCUT = "home_search_shortcut"

        fun isWeatherShortcutEnabled(c: Context?): Boolean =
            c == null || homePrefs(c).getBoolean(KEY_WEATHER_SHORTCUT, true)

        fun setWeatherShortcutEnabled(c: Context?, enabled: Boolean) {
            if (c == null) return
            homePrefs(c).edit { putBoolean(KEY_WEATHER_SHORTCUT, enabled) }
        }

        fun isSearchShortcutEnabled(c: Context?): Boolean =
            c == null || homePrefs(c).getBoolean(KEY_SEARCH_SHORTCUT, true)

        fun setSearchShortcutEnabled(c: Context?, enabled: Boolean) {
            if (c == null) return
            homePrefs(c).edit { putBoolean(KEY_SEARCH_SHORTCUT, enabled) }
        }

        const val MAX_SHELF_ITEMS: Int = 5
        // ---------------------------------------------------------------- Keep Watching Glass Shelf
        /** Where the Keep Watching shelf sits. WatchPopup lines its row up with the same spot.  */
        const val SHELF_LEFT_DP: Float = 40f
        const val SHELF_TOP_DP: Float = 336f
        const val SHELF_HEADER_GAP_DP: Float = 7f
        const val SHELF_CARD_W_DP: Float = 282f
        const val SHELF_CARD_H_DP: Float = 64f
        const val SHELF_CARD_GAP_DP: Float = 12f

        /** Tag on a watch card's thumbnail ImageView, for art that loads after the card is built.  */
        const val WATCH_THUMB: String = "watch_thumb"

        fun createSmoothSquircleDrawable(
            bmp: Bitmap?,
            cornerRadiusPx: Float,
            zoom: Float,
            bgColor: Int
        ): Drawable? {
            if (bmp == null || bmp.isRecycled) return null
            val paint =
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            val shader = BitmapShader(
                bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP
            )
            paint.shader = shader
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            bgPaint.style = Paint.Style.FILL
            bgPaint.setColor(bgColor)
            val matrix = Matrix()
            val dstRect = RectF()
            return object : Drawable() {
                override fun onBoundsChange(bounds: Rect) {
                    super.onBoundsChange(bounds)
                    dstRect.set(bounds)
                    val vw = bounds.width().toFloat()
                    val vh = bounds.height().toFloat()
                    val bw = bmp.width.toFloat()
                    val bh = bmp.height.toFloat()
                    if (vw > 0 && vh > 0 && bw > 0 && bh > 0) {
                        val scale = max(vw / bw, vh / bh) * zoom
                        val dx = bounds.left + (vw - bw * scale) * 0.5f
                        val dy = bounds.top + (vh - bh * scale) * 0.5f
                        matrix.reset()
                        matrix.setScale(scale, scale)
                        matrix.postTranslate(dx, dy)
                        shader.setLocalMatrix(matrix)
                    }
                }

                override fun draw(canvas: Canvas) {
                    if (dstRect.isEmpty) return
                    if (bgColor != 0) {
                        canvas.drawRoundRect(dstRect, cornerRadiusPx, cornerRadiusPx, bgPaint)
                    }
                    canvas.drawRoundRect(dstRect, cornerRadiusPx, cornerRadiusPx, paint)
                }

                override fun setAlpha(alpha: Int) {
                    paint.alpha = alpha
                    bgPaint.alpha = alpha
                }

                override fun setColorFilter(colorFilter: ColorFilter?) {
                    paint.colorFilter = colorFilter
                }

                @Suppress("OVERRIDE_DEPRECATION")
                override fun getOpacity(): Int {
                    return PixelFormat.TRANSLUCENT
                }
            }
        }

        fun hasWhiteCorners(bmp: Bitmap?): Boolean {
            if (bmp == null || bmp.isRecycled) return false
            val w = bmp.width
            val h = bmp.height
            if (w <= 4 || h <= 4) return false
            val pts = arrayOf(
                floatArrayOf(0.14f, 0.14f), floatArrayOf(0.86f, 0.14f),
                floatArrayOf(0.14f, 0.86f), floatArrayOf(0.86f, 0.86f),
                floatArrayOf(0.50f, 0.08f), floatArrayOf(0.50f, 0.92f),
                floatArrayOf(0.08f, 0.50f), floatArrayOf(0.92f, 0.50f)
            )
            var sumLum = 0f
            var count = 0
            for (pt in pts) {
                val px = max(0, min(w - 1, (pt[0] * (w - 1)).roundToInt()))
                val py = max(0, min(h - 1, (pt[1] * (h - 1)).roundToInt()))
                val c = bmp[px, py]
                if (Color.alpha(c) < 128) continue
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                sumLum += (0.2126f * r + 0.7152f * g + 0.0722f * b)
                count++
            }
            return count > 0 && (sumLum / count) >= 0.78f
        }

        fun createIconFocusRingDrawable(
            cornerRadiusPx: Float,
            strokeWidthPx: Float,
            useBlackRing: Boolean
        ): Drawable {
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            ringPaint.style = Paint.Style.STROKE
            ringPaint.strokeWidth = strokeWidthPx
            ringPaint.setColor(if (useBlackRing) -0xeeeeec else Color.WHITE)

            val ringRect = RectF()
            return object : Drawable() {
                override fun onBoundsChange(bounds: Rect) {
                    super.onBoundsChange(bounds)
                    val half = strokeWidthPx * 0.5f
                    ringRect.set(
                        bounds.left + half,
                        bounds.top + half,
                        bounds.right - half,
                        bounds.bottom - half
                    )
                }

                override fun draw(canvas: Canvas) {
                    if (ringRect.isEmpty) return
                    val r = max(1f, cornerRadiusPx - strokeWidthPx * 0.5f)
                    canvas.drawRoundRect(ringRect, r, r, ringPaint)
                }

                override fun setAlpha(alpha: Int) {
                    ringPaint.alpha = alpha
                }

                override fun setColorFilter(colorFilter: ColorFilter?) {
                    ringPaint.colorFilter = colorFilter
                }

                @Suppress("OVERRIDE_DEPRECATION")
                override fun getOpacity(): Int {
                    return PixelFormat.TRANSLUCENT
                }
            }
        }

        fun computeDockMaxApps(
            c: Context?,
            scalePct: Int,
            dockRows: Int,
            hasOtherApps: Boolean
        ): Int {
            if (c == null) return 10
            val sc = screen(c)
            val u = unit(c)
            val scale = max(50, min(150, scalePct)) / 100f
            val tileSize = max((26f * u).roundToInt(), (54f * u * scale).roundToInt())
            val tileGap = max((4f * u).roundToInt(), (10f * u * scale).roundToInt())
            val padH = max((8f * u).roundToInt(), (13f * u * scale).roundToInt())
            val maxDockInnerW = max(tileSize * 4, sc.x - (72f * u).roundToInt() - 2 * padH)
            val maxColsFit = max(4, (maxDockInnerW + tileGap) / (tileSize + tileGap))
            val cols = min(12, maxColsFit)
            val rows = max(1, min(3, dockRows))
            val totalSlots = cols * rows
            return if (hasOtherApps) max(1, totalSlots - 2) else max(1, totalSlots - 1)
        }

        private fun mapPkgToLogoAsset(pkg: String): String? {
            return when (pkg) {
                "com.google.android.youtube.tv", "com.google.android.youtube.tvkids", "org.smarttube.stable", "com.liskovsoft.smarttubetv.beta" -> "com.google.android.youtube.tv.png"
                "com.netflix.ninja" -> "com.netflix.ninja.png"
                "com.disney.disneyplus", "in.startv.hotstar" -> "com.disney.disneyplus.png"
                "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient" -> "com.amazon.amazonvideo.livingroom.png"
                "com.apple.atve.androidtv.appletv" -> "com.apple.atve.androidtv.appletv.png"
                "com.spotify.tv.android", "com.spotify.music" -> "com.spotify.tv.android.png"
                "tv.twitch.android.app" -> "tv.twitch.android.app.png"
                "com.wbd.stream", "com.hbo.hbonow" -> "com.wbd.stream.png"
                "com.cbs.ca", "com.cbs.ott" -> "com.cbs.ca.png"
                "au.net.abc.iview" -> "au.net.abc.iview.png"
                "com.sbs.ondemand.tv" -> "com.sbs.ondemand.tv.png"
                "au.com.ninenow.ctv" -> "au.com.ninenow.ctv.png"
                "com.swm.live" -> "com.swm.live.png"
                "au.com.tenplay" -> "au.com.tenplay.png"
                "au.com.stan.and" -> "au.com.stan.and.png"
                "au.com.kayosports.tv" -> "au.com.kayosports.tv.png"
                "au.com.streamotion.ares.tv" -> "au.com.streamotion.ares.tv.png"
                "au.com.foxtel.atv" -> "au.com.foxtel.atv.png"
                else -> null
            }
        }
    }
}
