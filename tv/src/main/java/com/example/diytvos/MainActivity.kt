package com.example.diytvos

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.InputType
import android.text.TextUtils
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

/**
 * tvOS-style home screen adopting MainActivity.java's View/Canvas/LiquidGlass/SceneHome
 * architecture while hosting Compose screens (AmbientModeScreen and DIYTVOSHome) via ComposeView
 * and retaining MainActivity.kt's category grouping, search/filter, and visibility toggle features.
 */
class MainActivity : ComponentActivity() {

    internal class AppEntry {
        var key: String? = null
        var pkg: String? = null
        var label: String? = null
        var defaultLabel: String? = null
        var banner: Drawable? = null
        var icon: Drawable? = null
        var launch: Intent? = null
        var color: Int = 0
        var system: Boolean = false
        var category: Int = 0
    }

    internal class EntertainmentItem(
        val title: String,
        val subtitle: String,
        val colors: List<androidx.compose.ui.graphics.Color>,
        val artworkRes: Int?
    )

    /** Scroll position is driven by focus changes, not by ScrollView's own key handling. */
    internal class ShelfScrollView(c: Context) : ScrollView(c) {
        override fun computeScrollDeltaToGetChildRectOnScreen(r: Rect): Int = 0
        override fun executeKeyEvent(e: KeyEvent): Boolean = false
    }

    internal lateinit var prefs: SharedPreferences
    internal val all: MutableMap<String, AppEntry> = LinkedHashMap()

    /** Visible home apps, in user order. */
    internal val apps: MutableList<AppEntry> = ArrayList()

    /** Apps moved to "Other Apps" (not on first dock row / main grid, reachable from Other Apps button). */
    internal val otherApps: MutableList<AppEntry> = ArrayList()

    /** Other apps including any dock overflow when the dock is enlarged (> 100%). */
    internal val effectiveOtherApps: MutableList<AppEntry> = ArrayList()
    internal var currentDockCols: Int = COLS

    /** Apps the user hid; reachable through Launcher Settings > Apps > Hidden apps. */
    internal val hiddenApps: MutableList<AppEntry> = ArrayList()

    /** What the grid currently shows: home apps (+ folder tile) or the folder's contents. */
    internal val shown: MutableList<AppEntry> = ArrayList()
    internal val tiles: MutableList<View> = ArrayList()
    internal val pinnedTiles: MutableList<View> = ArrayList()
    private val pinnedPkgs: MutableList<String> = ArrayList()
    private var focusedPinnedIdx: Int = 0
    internal val handler: Handler = Handler(Looper.getMainLooper())

    internal lateinit var root: FrameLayout
    internal lateinit var wallView: ImageView

    /** Top shelf carousel: two crossfading backdrops + info panel. */
    internal lateinit var heroBack: ImageView
    internal lateinit var heroFront: ImageView
    internal lateinit var heroScrim: View
    internal lateinit var shade: View
    internal lateinit var shelfView: FrameLayout
    internal lateinit var heroInfo: LinearLayout
    internal lateinit var heroDots: LinearLayout
    internal lateinit var heroLogo: ImageView
    internal lateinit var heroTitle: TextView
    internal lateinit var heroMeta: TextView
    internal lateinit var heroOverview: TextView
    internal lateinit var heroRemove: TextView
    internal lateinit var heroRemoveBg: GradientDrawable
    internal var removeSelected: Boolean = false

    /** tvOS-style capsule button: glass when idle, solid white with dark text when focused. */
    internal lateinit var heroButton: LinearLayout
    internal lateinit var heroBtnText: TextView
    internal lateinit var heroBtnIcon: ImageView
    internal lateinit var heroProvider: ImageView
    internal lateinit var heroBtnBg: GradientDrawable
    internal var heroItems: List<Suggestions.Item> = ArrayList()
    internal var heroIndex: Int = 0
    internal var heroShown: Boolean = false
    internal var heroVersion: Int = -1
    internal var wallStyle: String? = null

    /** What Liquid Glass samples: a blurred copy of the wallpaper or of the carousel artwork. */
    internal var wallBlur: Bitmap? = null
    internal var heroBlur: Bitmap? = null
    internal var glassBg: Bitmap? = null
    internal val glassSource: LiquidGlass.Backdrop = LiquidGlass.Backdrop { glassBg }
    internal var dockRow: View? = null
    internal var returningFromSettings: Boolean = false
    internal val io: ExecutorService = Ui.newIdlePool(1, 20L, "home-io")
    internal val heroAdvance: Runnable = Runnable {
        if (this.search != null) scheduleAdvance()
        else heroStep(1, false)
    }
    internal lateinit var scroll: ShelfScrollView
    internal lateinit var content: LinearLayout
    internal lateinit var clockBox: LinearLayout
    internal var titleBox: LinearLayout? = null
    internal lateinit var chevron: View
    internal lateinit var shelfTitle: TextView
    internal lateinit var shelfHint: TextView
    internal var unit: Float = 2f
    internal var screenW: Int = 0
    internal var screenH: Int = 0
    internal var tileW: Int = 0
    internal var tileH: Int = 0
    internal var gap: Int = 0
    internal var side: Int = 0
    internal var shelfH: Int = 0
    internal var labelH: Int = 0
    internal var radius: Int = 0
    internal var dockPadV: Int = 0
    internal var dockInset: Int = 0
    internal var dockOuter: Int = 0
    internal var focusedIndex: Int = 0
    internal var moveIndex: Int = -1
    internal var folderMode: Boolean = false
    @JvmField var resumed: Boolean = false

    /** Package of the last app the launcher opened; read and cleared on the next resume. */
    internal var lastLaunchedPkg: String? = null
    internal var wiggle: ObjectAnimator? = null
    internal var shelfEntry: AppEntry? = null
    internal var pkgReceiver: BroadcastReceiver? = null

    /** Full-screen card that zooms out of a tile when an app is launched. */
    internal var launchOverlay: View? = null
    internal var launchTile: View? = null
    internal var sceneHome: SceneHome? = null
    internal var activeLang: String? = null
    internal var activeLook: String? = null

    /** Hosted ComposeView overlays for AmbientModeScreen and DIYTVOSHome (from MainActivity.kt). */
    internal var composeAmbientView: ComposeView? = null
    internal var composeCatalogView: ComposeView? = null
    internal var composeAmbientActive: Boolean = false
    internal var composeCatalogActive: Boolean = false
    private val composeAppSearchQuery = mutableStateOf("")
    private var composeActiveTab = mutableStateOf("HOME")
    private val composeThemeMode = mutableStateOf(DEFAULT_THEME_MODE)

    internal val shelfUpdate: Runnable = Runnable {
        if (focusedIndex >= 0 && focusedIndex < shown.size) {
            updateShelf(shown[focusedIndex])
            if (!folderMode) {
                prefs.edit().putInt("last_classic_idx", focusedIndex).apply()
            }
        }
    }
    internal val reloadRun: Runnable = Runnable { reload(currentKey()) }

    private val wallExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        1,
        1,
        20L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(2),
        { runnable ->
            Thread({
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                } catch (_: Throwable) {
                }
                runnable.run()
            }, "wall-loader").apply {
                isDaemon = true
            }
        },
        ThreadPoolExecutor.DiscardOldestPolicy()
    ).apply {
        allowCoreThreadTimeOut(true)
    }
    private val wallReqGen = AtomicInteger(0)
    private val wallDestroyed = AtomicBoolean(false)
    @Volatile
    private var inFlightWallGen: Int = 0
    @Volatile
    private var inFlightWallStyle: String? = null
    @Volatile
    private var inFlightWallProfileId: String? = null
    private var wallTaskFuture: Future<*>? = null
    private var scenesSyncedOnCreate: Boolean = false
    private var wasStopped: Boolean = false
    private var fromHomeNewIntent: Boolean = false

    internal var heroRequested: Boolean = false

    internal var avatarView: ImageView? = null
    internal lateinit var ccButton: ImageView
    internal lateinit var refreshButton: ImageView
    internal var searchButton: ImageView? = null
    internal var classicWeatherButton: ImageView? = null
    internal lateinit var netIcon: ImageView
    internal var timeChipView: View? = null
    internal var statusClock: TextClock? = null

    internal var classicCwBox: LinearLayout? = null
    internal var classicCwRow: LinearLayout? = null
    internal var classicCwHeader: TextView? = null
    internal var classicCwScroll: HorizontalScrollView? = null
    internal val classicCwCards: MutableList<View> = ArrayList()
    internal var classicDashboardBox: FrameLayout? = null
    internal val classicDashboardCards: MutableList<View> = ArrayList()
    internal var focusedClassicDashboardIdx: Int = 0
    internal var activeClassicCwPkg: String? = null
    internal var classicCwLoadGen: Int = 0
    internal var pendingClassicCwFocusSlot: Int = -1

    internal val dialogManager: com.example.diytvos.dialogs.DialogManager by lazy {
        com.example.diytvos.dialogs.DialogManager(this)
    }

    internal var search: SearchPanel?
        get() = dialogManager.search
        set(v) { dialogManager.search = v }

    internal var netCallback: ConnectivityManager.NetworkCallback? = null
    internal lateinit var weatherCard: WeatherView
    internal lateinit var weatherGlass: LiquidGlass
    internal var avatarSize: Int = 0

    internal var pickerLayer: FrameLayout?
        get() = dialogManager.pickerLayer
        set(v) { dialogManager.pickerLayer = v }

    internal var wakeReceiver: BroadcastReceiver? = null

    internal var shelfMode: String? = null
    internal lateinit var switcher: LinearLayout
    internal lateinit var tabSuggest: TextView
    internal lateinit var tabContinue: TextView
    internal lateinit var tabSuggestBg: GradientDrawable
    internal lateinit var tabContinueBg: GradientDrawable
    internal lateinit var heroStrip: LinearLayout
    internal lateinit var shelfEmpty: TextView

    internal var lastCwSig: String = ""

    private var sway: ValueAnimator? = null
    private var swayView: View? = null

    internal var launchDimView: View? = null
    internal var inputs: MutableList<Inputs.Input> = ArrayList()
    internal var memBarFill: View? = null
    private var netState: Int = -1
    private var netBars: Int = -1
    private var netEthernet: Boolean = false

    internal var weatherOpen: Boolean
        get() = dialogManager.weatherOpen
        set(v) { dialogManager.weatherOpen = v }

    internal var pickerCells: List<View>?
        get() = dialogManager.pickerCells
        set(v) { dialogManager.pickerCells = v }

    internal var popoverReturn: View?
        get() = dialogManager.popoverReturn
        set(v) { dialogManager.popoverReturn = v }

    internal var hiddenUnderOverlay: MutableList<View>?
        get() = dialogManager.hiddenUnderOverlay
        set(v) { dialogManager.hiddenUnderOverlay = v }

    internal var backDownAt: Long
        get() = dialogManager.backDownAt
        set(v) { dialogManager.backDownAt = v }

    internal var backFired: Boolean
        get() = dialogManager.backFired
        set(v) { dialogManager.backFired = v }

    internal var replayingBack: Boolean
        get() = dialogManager.replayingBack
        set(v) { dialogManager.replayingBack = v }

    internal var idle: Boolean = false
    internal var swallowUp: Boolean = false
    internal val idleRunnable: Runnable = Runnable { enterIdle() }
    internal val lockIdleRunnable: Runnable = Runnable { enterLockFromIdle() }

    internal var ambientShowcase: Boolean = false
    internal var ambientEnterTime: Long = 0L
    internal val ambientDownKeys: MutableSet<Int> = HashSet()

    private var defaultHomeDialog: AlertDialog? = null
    private var defaultHomePromptPending: Boolean = false
    private var defaultHomeActionHandled: Boolean = false
    private var defaultHomeWindowFocused: Boolean = false

    internal var menuLayer: FrameLayout?
        get() = dialogManager.menuLayer
        set(v) { dialogManager.menuLayer = v }

    internal val weatherTick: Runnable = object : Runnable {
        override fun run() {
            Weather.refresh(this@MainActivity, false) { updateWeather() }
            handler.postDelayed(this, 60_000L)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(I18n.wrap(base))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        registerBackCallbackIfSupported()
        val prev = activeInstance
        if (prev != null && prev !== this && !prev.isFinishing) {
            prev.finish()
        }
        activeInstance = this
        LiquidGlass.lowRamMode = isLowRam1Gb(this)
        window.setBackgroundDrawable(null)
        prefs = Profiles.homePrefs(this)
        val initLang = intent?.getStringExtra("lang")
        if (!initLang.isNullOrEmpty()) {
            I18n.setLang(this, initLang)
        }
        focusedIndex = Math.max(0, prefs.getInt("last_classic_idx", 0))
        activeLang = I18n.getLang(this)
        activeLook = Scenes.getLook(this)

        val size = Ui.screen(this)
        screenW = size.x
        screenH = size.y
        unit = Ui.unit(this)
        dockOuter = dp(18)
        dockInset = dp(24)
        side = dockOuter + dockInset
        gap = dp(18)
        tileW = (screenW - 2 * side - (COLS - 1) * gap) / COLS
        tileH = tileW * 3 / 5
        labelH = dp(30)
        radius = Math.round(tileW * 0.16f)
        shelfH = (screenH * 0.72f).toInt()
        dockPadV = dp(19)

        Clicks.init(this)
        val appsTask = io.submit { loadApps() }
        if (!Scenes.isScenesLook(this)) {
            val initWall = Profiles.homePrefs(this)
                .getString("wallpaper", "photo:tessellated-pavement.jpg")
                ?: "photo:tessellated-pavement.jpg"
            wallStyle = initWall
            setWallpaper(initWall)
        }
        if (Suggestions.prefs(this).getInt("cache_format", 0) != 3) {
            Suggestions.changed(this)
            Suggestions.prefs(this).edit().putInt("cache_format", 3).apply()
        }
        buildChrome()
        try {
            appsTask.get()
        } catch (_: Exception) {
            loadApps()
        }
        if (!Scenes.isScenesLook(this)) {
            buildGrid()
        }
        applyLookMode()
        scenesSyncedOnCreate = Scenes.isScenesLook(this)
        registerPackageReceiver()
        com.techgenius.tvoslauncher.present.Presenter.ensureRunning(this)
        if (com.techgenius.tvoslauncher.present.Presenter.justBooted()) {
            handler.postDelayed({ com.techgenius.tvoslauncher.present.Presenter.openOnBootOnce(this) }, 1500)
        }
        wakeReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                AirPlayGuard.check(c, true)
                LocalAdb.scheduleKeepAliveRepair(c, 1500L)
                if (!Profiles.askOnWake(c) || Profiles.list(c).size < 2) return
                if (resumed) {
                    showProfilePicker(true)
                } else {
                    startActivity(
                        Intent(c, MainActivity::class.java)
                            .putExtra("pick_profile", true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
        registerReceiver(wakeReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
        LocalAdb.ensureKeepAliveWatchdog(this)
        AppUpdater.cleanupUpdatesFolderOnStartup(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("dock_scale")) {
            Scenes.setDockScalePercent(this, intent.getIntExtra("dock_scale", 100))
        }
        val lang = intent.getStringExtra("lang")
        if (!lang.isNullOrEmpty()) {
            I18n.setLang(this, lang)
            activeLang = I18n.getLang(this)
            recreate()
            return
        }
        if (intent.getBooleanExtra("pick_profile", false)) {
            closeMenu()
            if (launchOverlay != null) finishLaunchReturn()
            showProfilePicker(true)
            return
        }
        val perf = intent.getStringExtra("perf")
        if (perf != null) {
            when (perf) {
                "weather" -> weatherCard.visibility = View.GONE
                "status" -> clockBox.visibility = View.GONE
                "hero" -> {
                    heroFront.visibility = View.GONE
                    heroBack.visibility = View.GONE
                }
                "dockglass" -> dockRow?.background = null
                "shadows" -> for (t in tiles) t.elevation = 0f
                else -> recreate()
            }
            return
        }
        val panel = intent.getStringExtra("panel")
        if (panel != null) {
            closeMenu()
            HomeDashboard.dismissActiveDialog()
            RecentAppsOverlay.dismiss()
            ControlPanelOverlay.dismiss()
            when (panel) {
                "cc" -> showControlCenter()
                "recents" -> RecentAppsOverlay.showInActivity(this)
                "inputs" -> ControlPanelOverlay.showInputsOverlay(this)
                "weather" -> showWeather()
                "present" -> com.techgenius.tvoslauncher.present.Presenter.open(this)
                "search" -> showSearch(intent.getStringExtra("q"))
                "compose_home" -> showComposeHome(intent.getStringExtra("tab"))
                "ambient" -> {
                    setIntent(intent)
                    enterAmbientShowcase()
                }
                "lock" -> {
                    val ext = intent.getBooleanExtra("lock_from_external", false)
                    setIntent(intent)
                    enterLockScreen(ext)
                }
            }
            return
        }
        if (composeCatalogActive) hideComposeHome()
        val wasAmbient = ambientShowcase
        if (ambientShowcase) exitAmbientShowcase()
        if (idle) exitIdle()
        resetIdle()
        HomeDashboard.dismissActiveDialog()
        RecentAppsOverlay.dismiss()
        ControlPanelOverlay.dismiss()
        AdbWifi.dismissPairingOverlay()
        val pl = pickerLayer
        if (pl != null) {
            popoverReturn = null
            releaseSearch()
            pickerLayer = null
            weatherOpen = false
            root.removeView(pl)
            weatherCard.alpha = weatherAlpha()
        }
        closeMenu()
        if (sceneHome?.isSheetOpen == true) sceneHome?.closeSheet()
        if (moveIndex >= 0) endMove()
        if (folderMode) {
            folderMode = false
            switcher.alpha = 1f
            weatherCard.alpha = weatherAlpha()
            launchTile = null
            buildGrid()
            shelfEntry = null
            scroll.scrollTo(0, 0)
            focusIndex(0)
        } else if (launchOverlay == null) {
            closeMenu()
            fromHomeNewIntent = !wasAmbient
            goTop()
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val size = Ui.screen(this)
        if (size.x != screenW || size.y != screenH || Ui.unit(this) != unit) recreate()
    }

    override fun onResume() {
        super.onResume()
        if (I18n.getLang(this) != activeLang || Scenes.getLook(this) != activeLook) {
            recreate()
            return
        }
        resumed = true
        activeInstance = this
        clearLaunchDim()
        val resumedFromBackground = wasStopped
        wasStopped = false
        val wasReturningFromSettings = returningFromSettings
        val quickHomePress = !resumedFromBackground && !wasReturningFromSettings && fromHomeNewIntent
        fromHomeNewIntent = false
        if (quickHomePress) {
            scenesSyncedOnCreate = false
            if (Scenes.isScenesLook(this)) {
                sceneHome?.sceneView?.start()
            }
            if (launchOverlay != null) finishLaunchReturn()
            resetIdle()
            handler.removeCallbacks(weatherTick)
            handler.postDelayed(weatherTick, 60_000L)
            return
        }
        if (!Scenes.isScenesLook(this)) {
            val activeProfileId = Profiles.current(this).id
            val ws = Profiles.homePrefs(this).getString("wallpaper", "photo:tessellated-pavement.jpg")
                ?: "photo:tessellated-pavement.jpg"
            val alreadyLoadingCurrent = inFlightWallGen != 0 &&
                inFlightWallGen == wallReqGen.get() &&
                inFlightWallStyle == ws &&
                inFlightWallProfileId == activeProfileId
            if (ws != wallStyle || (wallView.drawable == null && !alreadyLoadingCurrent) || wasReturningFromSettings) {
                wallStyle = ws
                setWallpaper(ws)
            }
            syncClassicClockAndWeatherUi()
        }
        if (returningFromSettings && !folderMode && launchOverlay == null && moveIndex < 0) reload(currentKey())
        returningFromSettings = false
        updateStatusClockFormat()
        avatarView?.let { av ->
            av.setImageBitmap(Profiles.avatar(this, Profiles.current(this), avatarSize))
            av.visibility = if (Profiles.list(this).size > 1) View.VISIBLE else View.GONE
        }
        ensureTvListingsPermission()
        MediaWatchService.ensureSessionTracking(this)
        val returnedFrom = lastLaunchedPkg
        lastLaunchedPkg = null
        sceneHome?.onWatchPopupsResume(returnedFrom)
        if (Scenes.isScenesLook(this) && sceneHome != null) {
            val sh = sceneHome!!
            val skipInitialSync = scenesSyncedOnCreate && !wasReturningFromSettings
            scenesSyncedOnCreate = false
            if (!skipInitialSync) {
                sh.sceneView.setClassicClockOnlyMode(false)
                sh.sceneView.syncSettings()
                sh.sceneView.start()
                sh.refreshWhoBar()
                sh.refreshWeatherBtn()
                sh.refreshSearchBtn()
                sh.refreshMoonBtn()
                sh.refreshKeepWatching()
                if (wasReturningFromSettings) {
                    sh.refreshDashboard()
                } else {
                    sh.refreshDashboardInPlace()
                }
                if (wasReturningFromSettings || sh.dockTiles.isEmpty()) {
                    sh.rebuildDock()
                } else {
                    sh.updateShelfAndDashboardTopMargin()
                }
                if (pickerLayer == null && menuLayer == null && !sh.isSheetOpen) {
                    sh.focusDock(sh.focusedDockIdx)
                }
            }
        } else {
            scenesSyncedOnCreate = false
            loadHero()
            if (wasReturningFromSettings) refreshClassicDashboard()
            else HomeDashboard.notifyMemoryCleaned()
            if (pickerLayer == null && menuLayer == null && !composeCatalogActive && !composeAmbientActive
                && (sceneHome?.isSheetOpen != true)
                && !statusFocused() && !shelfView.hasFocus()
                && !classicDashboardCards.contains(currentFocus)
                && !classicCwCards.contains(currentFocus)
            ) {
                focusIndex(focusedIndex)
            }
        }
        if (launchOverlay != null) finishLaunchReturn()
        if (!SetupActivity.done(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        CloudEngine.checkPendingRestoreJournal(this)
        PowerService.syncCaffeine(this)
        if (PowerService.isCaffeineEnabled(this) || !getSharedPreferences("screensaver", MODE_PRIVATE).getBoolean("allow", true)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        updateWeather()
        refreshAvatar()
        applyTabs()
        resetIdle()
        if (SetupActivity.done(this)
            && readDefaultHomePromptState() == DefaultHomePromptState.NOT_SHOWN
            && !Perms.isDefaultHome(this)
        ) {
            defaultHomePromptPending = true
            maybeShowDefaultHomePrompt()
        } else {
            defaultHomePromptPending = false
        }
        handler.removeCallbacks(weatherTick)
        handler.post(weatherTick)
        LocalAdb.ensureKeepAliveWatchdog(this)
        LocalAdb.scheduleKeepAliveRepair(this, 1000L)
        AppUpdater.checkAutoUpdateIfNeeded(this)
        val curIntent = intent
        if (ambientShowcase || curIntent?.getStringExtra("panel") == "ambient") {
            curIntent?.removeExtra("panel")
            enterAmbientShowcase()
        } else if (curIntent?.getStringExtra("panel") == "lock") {
            val ext = curIntent.getBooleanExtra("lock_from_external", false)
            curIntent.removeExtra("panel")
            curIntent.removeExtra("lock_from_external")
            enterLockScreen(ext)
        }
    }

    private fun ensureTvListingsPermission() {
        try {
            if (checkSelfPermission("android.permission.READ_TV_LISTINGS") == PackageManager.PERMISSION_GRANTED) {
                return
            }
            if (LocalAdb.getAdbMode(this) == LocalAdb.ADB_MODE_PERSISTENT
                || LocalAdb.getAdbMode(this) == LocalAdb.ADB_MODE_WIFI
            ) {
                LocalAdb.grantVolumeLongPressPermissionIfNeeded(this) {
                    if (sceneHome != null && Scenes.isScenesLook(this)) {
                        sceneHome?.refreshKeepWatching()
                    } else {
                        loadHero()
                    }
                }
                return
            }
            if (SetupActivity.done(this) && cwEnabled() && !prefs.getBoolean("asked_tv_listings_perm", false)) {
                prefs.edit().putBoolean("asked_tv_listings_perm", true).apply()
                requestPermissions(arrayOf("android.permission.READ_TV_LISTINGS"), 901)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        if (ambientShowcase && (SystemClock.uptimeMillis() - ambientEnterTime > 1000L)) {
            exitAmbientShowcase()
        }
        if (sceneHome != null && !ambientShowcase) sceneHome?.sceneView?.stop()
        sceneHome?.onWatchPopupsPause()
        handler.removeCallbacks(heroAdvance)
        handler.removeCallbacks(weatherTick)
        handler.removeCallbacks(idleRunnable)
        handler.removeCallbacks(lockIdleRunnable)
        if (idle) exitIdle()
        if (isFinishing) {
            defaultHomePromptPending = false
            dismissDefaultHomeDialog()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        defaultHomeWindowFocused = hasFocus
        if (hasFocus && defaultHomePromptPending) {
            maybeShowDefaultHomePrompt()
        }
    }

    private fun readDefaultHomePromptState(): DefaultHomePromptState {
        val raw = prefs.getString(DefaultHomePromptState.PREF_STATE, null)
        val legacyAsked = prefs.getBoolean(DefaultHomePromptState.LEGACY_KEY_ASKED, false)
        val resolved = DefaultHomePromptState.resolveInitialState(raw, legacyAsked)
        if ((raw.isNullOrBlank() || DefaultHomePromptState.entries.none { it.name == raw }) && legacyAsked) {
            prefs.edit().putString(DefaultHomePromptState.PREF_STATE, resolved.name).apply()
        }
        return resolved
    }

    private fun persistDefaultHomePromptState(state: DefaultHomePromptState) {
        prefs.edit()
            .putString(DefaultHomePromptState.PREF_STATE, state.name)
            .putBoolean(
                DefaultHomePromptState.LEGACY_KEY_ASKED,
                state != DefaultHomePromptState.NOT_SHOWN
            )
            .apply()
    }

    private fun isDeviceInteractive(): Boolean = try {
        val pm = getSystemService(android.os.PowerManager::class.java)
        pm?.isInteractive ?: true
    } catch (_: Exception) {
        true
    }

    private fun maybeShowDefaultHomePrompt() {
        if (!defaultHomePromptPending) return
        val currentState = readDefaultHomePromptState()
        val isDefault = Perms.isDefaultHome(this)
        if (currentState != DefaultHomePromptState.NOT_SHOWN || isDefault) {
            defaultHomePromptPending = false
            return
        }
        if (!DefaultHomePromptState.shouldShowPrompt(
                state = currentState,
                setupDone = SetupActivity.done(this),
                isDefaultHome = isDefault,
                isDialogShowing = defaultHomeDialog?.isShowing == true,
                isFinishing = isFinishing,
                isDestroyed = isDestroyed,
                isResumed = resumed,
                hasWindowFocus = defaultHomeWindowFocused && hasWindowFocus(),
                isInteractive = isDeviceInteractive()
            )
        ) {
            return
        }
        defaultHomeActionHandled = false
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(I18n.resourceString(this, R.string.text_make_tvos_launcher_your_home_screen))
            .setMessage(I18n.resourceString(this, R.string.text_the_home_button_on_the_remote_will_open))
            .setPositiveButton(I18n.resourceString(this, R.string.text_make_home_screen)) { _, _ ->
                if (isFinishing || isDestroyed || activeInstance !== this || defaultHomeActionHandled) {
                    return@setPositiveButton
                }
                val outcome = DefaultHomePromptState.onPositiveAction(readDefaultHomePromptState())
                defaultHomeActionHandled = true
                defaultHomePromptPending = false
                persistDefaultHomePromptState(outcome.nextState)
                dismissDefaultHomeDialog()
                if (outcome.shouldRequestSettings) {
                    Perms.requestDefaultHome(this)
                }
            }
            .setNegativeButton(I18n.resourceString(this, R.string.text_not_now)) { _, _ ->
                if (isFinishing || isDestroyed || activeInstance !== this || defaultHomeActionHandled) {
                    return@setNegativeButton
                }
                defaultHomeActionHandled = true
                defaultHomePromptPending = false
                persistDefaultHomePromptState(DefaultHomePromptState.onNegativeAction())
                dismissDefaultHomeDialog()
            }
            .setCancelable(true)
            .create()
        dialog.setOnCancelListener {
            if (isFinishing || isDestroyed || activeInstance !== this || defaultHomeActionHandled) {
                return@setOnCancelListener
            }
            defaultHomeActionHandled = true
            defaultHomePromptPending = false
            persistDefaultHomePromptState(DefaultHomePromptState.onCancelAction())
            if (defaultHomeDialog === dialog) defaultHomeDialog = null
        }
        dialog.setOnDismissListener {
            if (defaultHomeDialog === dialog) defaultHomeDialog = null
        }
        try {
            defaultHomeDialog = dialog
            defaultHomePromptPending = false
            dialog.show()
        } catch (_: Exception) {
            if (defaultHomeDialog === dialog) defaultHomeDialog = null
        }
    }

    private fun dismissDefaultHomeDialog() {
        val d = defaultHomeDialog ?: return
        defaultHomeDialog = null
        try {
            if (d.isShowing) d.dismiss()
        } catch (_: Exception) {
        }
    }

    override fun onStop() {
        super.onStop()
        wasStopped = true
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            if (Scenes.isScenesLook(this)) {
                cancelPendingWallpaper()
                sceneHome?.sceneView?.setClassicWallpaperBitmap(null)
                if (::wallView.isInitialized) {
                    wallView.setImageDrawable(null)
                }
                wallBlur?.let { oldBlur ->
                    if (glassBg === oldBlur) glassBg = null
                    wallBlur = null
                }
            }
            sceneHome?.let {
                it.sceneView.releaseCache()
                it.clearTransientMemory()
            }
            HomeDashboard.clearImageCaches()
            RecentAppsOverlay.clearCaches()
            LiquidGlass.clearBakedCaches()
            SettingsActivity.clearPrewarmCache()
            CustomMedia.clearTransientCaches()
        }
        if (level >= TRIM_MEMORY_BACKGROUND && !resumed && sceneHome != null) {
            sceneHome?.sceneView?.releaseCache()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (CloudEngine.onActivityResult(this, requestCode, resultCode, data)) return
        if (CustomMedia.onActivityResult(requestCode, resultCode, data)) return
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        VoiceAssistantOverlay.onRequestPermissionsResult(this, requestCode, grantResults)
    }

    override fun onDestroy() {
        unregisterBackCallbackIfSupported()
        super.onDestroy()
        defaultHomePromptPending = false
        dismissDefaultHomeDialog()
        if (activeInstance === this) activeInstance = null
        try { VoiceAssistantOverlay.dismiss() } catch (_: Exception) {}
        try { VoiceAssistantEngine.shutdownTts() } catch (_: Exception) {}
        try { SmartHomeEngine.cancelDiscovery() } catch (_: Exception) {}
        try { AiAssistantOverlay.dismiss() } catch (_: Exception) {}
        try { ControlPanelOverlay.dismiss() } catch (_: Exception) {}
        try { ControlPanelOverlay.cancelBackgroundJobs() } catch (_: Exception) {}
        try { CloudEngine.onActivityDestroy(this) } catch (_: Exception) {}
        pkgReceiver?.let { unregisterReceiver(it) }
        netCallback?.let { cb ->
            try {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
        }
        wakeReceiver?.let { unregisterReceiver(it) }
        handler.removeCallbacksAndMessages(null)
        stopSway(null)
        wallDestroyed.set(true)
        cancelPendingWallpaper()
        wallExecutor.shutdownNow()
        io.shutdownNow()
        sceneHome?.let {
            it.sceneView.setClassicWallpaperBitmap(null)
            it.sceneView.releaseCache()
            it.release()
        }
        if (::wallView.isInitialized) {
            wallView.setImageDrawable(null)
        }
        wallBlur?.let { oldBlur ->
            if (glassBg === oldBlur) glassBg = null
            wallBlur = null
        }
        composeAmbientView?.disposeComposition()
        composeAmbientView = null
        composeCatalogView?.disposeComposition()
        composeCatalogView = null
        if (::root.isInitialized) {
            root.removeAllViews()
        }
        LiquidGlass.clearBakedCaches()
    }

    // ---------------------------------------------------------------- layout

    internal fun buildChrome() {
        root = FrameLayout(this)
        root.background = null

        wallView = ImageView(this)
        wallView.scaleType = ImageView.ScaleType.CENTER_CROP
        val activeProfileId = Profiles.current(this).id
        wallStyle = Profiles.homePrefs(this).getString("wallpaper", "photo:tessellated-pavement.jpg")
            ?: "photo:tessellated-pavement.jpg"
        if (!Scenes.isScenesLook(this)) {
            val matchesInFlight = inFlightWallGen != 0 &&
                inFlightWallGen == wallReqGen.get() &&
                inFlightWallStyle == wallStyle &&
                inFlightWallProfileId == activeProfileId
            if (!matchesInFlight) {
                setWallpaper(wallStyle)
            }
        }
        root.addView(wallView, match())

        val sh = SceneHome(this)
        sceneHome = sh
        root.addView(sh.sceneView, match())

        heroBack = heroLayer()
        heroFront = heroLayer()
        root.addView(heroBack, match())
        root.addView(heroFront, match())

        shade = View(this)
        shade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x14000000, 0x40000000, 0xB3000000.toInt())
        )
        root.addView(shade, match())
        shade.visibility = View.GONE

        heroScrim = View(this)
        heroScrim.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xCC000000.toInt(), 0x66000000, 0x00000000)
        )
        heroScrim.alpha = 0f
        heroScrim.visibility = View.GONE
        root.addView(heroScrim, FrameLayout.LayoutParams(screenW * 3 / 4, ViewGroup.LayoutParams.MATCH_PARENT))

        scroll = ShelfScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.isFillViewport = true
        scroll.setOnScrollChangeListener { _, _, y, _, oy ->
            if (y == oy) return@setOnScrollChangeListener
            val ca = clockAlpha()
            if (launchOverlay == null && !statusFocused() && Math.abs(clockBox.alpha - ca) > 0.005f) {
                clockBox.alpha = ca
            }
            if (launchOverlay == null && !Scenes.isScenesLook(this) && Scenes.isClassicBigClockEnabled(this)) {
                sceneHome?.sceneView?.alpha = if (folderMode) 0f else ca
            }
            if (launchOverlay == null && !switcher.isFocused) {
                val sa = if (folderMode) 0f else ca
                if (Math.abs(switcher.alpha - sa) > 0.005f) switcher.alpha = sa
            }
            if (launchOverlay == null && !weatherCard.isFocused) {
                val wa = weatherAlpha()
                if (Math.abs(weatherCard.alpha - wa) > 0.005f) weatherCard.alpha = wa
            }
            val dockMaxY = shelfH + tileH + 2 * dockPadV
            if (dockRow != null && (y < dockMaxY || oy < dockMaxY)) {
                dockRow?.invalidate()
            }
        }

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        content.clipToPadding = false
        content.setPadding(0, 0, 0, dp(80))
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, match())

        val shelf = FrameLayout(this)
        shelf.clipChildren = false
        shelf.clipToPadding = false
        shelfView = shelf
        buildHeroInfo(shelf)
        buildClassicShelfOverlays(shelf)
        val tBox = LinearLayout(this)
        tBox.orientation = LinearLayout.VERTICAL
        tBox.setPadding(side, 0, side, dp(26))
        shelfTitle = text(46f, Ui.font(this, "display"), 1f)
        shelfTitle.isSingleLine = true
        shelfTitle.ellipsize = TextUtils.TruncateAt.END
        shelfHint = text(15f, Ui.font(this, "regular"), 0.6f)
        tBox.addView(shelfTitle)
        tBox.addView(shelfHint)
        titleBox = tBox
        shelf.addView(tBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        val cw = dp(30)
        val ch = dp(9)
        val cb = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val cp = Paint(Paint.ANTI_ALIAS_FLAG)
        cp.color = 0xCCFFFFFF.toInt()
        cp.style = Paint.Style.STROKE
        cp.strokeWidth = dp(2).toFloat()
        cp.strokeCap = Paint.Cap.ROUND
        cp.strokeJoin = Paint.Join.ROUND
        val cpath = Path()
        val pad = dp(2).toFloat()
        cpath.moveTo(pad, ch - pad)
        cpath.lineTo(cw / 2f, pad)
        cpath.lineTo(cw - pad, ch - pad)
        Canvas(cb).drawPath(cpath, cp)
        val chevronView = ImageView(this)
        chevronView.setImageBitmap(cb)
        chevron = chevronView
        val chp = FrameLayout.LayoutParams(cw, ch, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        chp.bottomMargin = dp(14)
        shelf.addView(chevron, chp)
        content.addView(shelf, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, shelfH))

        val btn = dp(34)
        clockBox = LinearLayout(this)
        clockBox.orientation = LinearLayout.HORIZONTAL
        clockBox.gravity = Gravity.CENTER_VERTICAL
        clockBox.clipChildren = false
        val time = TextClock(this)
        statusClock = time
        Ui.textSize(time, 16f)
        time.typeface = Ui.font(this, "medium")
        time.setTextColor(Color.WHITE)
        time.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x66000000)
        updateStatusClockFormat()
        time.isAllCaps = true
        netIcon = ImageView(this)
        val nlp = LinearLayout.LayoutParams(dp(24), dp(20))
        nlp.rightMargin = dp(8)
        val timeChip = LinearLayout(this)
        timeChip.orientation = LinearLayout.HORIZONTAL
        timeChip.gravity = Gravity.CENTER_VERTICAL
        timeChip.setPadding(dp(12), 0, dp(14), 0)
        val chipGlass = LiquidGlass(btn / 2f, 0x1F000000, glassSource, screenW, screenH, unit).adaptive()
        chipGlass.lens = dp(4).toFloat()
        timeChip.background = chipGlass
        timeChipView = timeChip
        time.setShadowLayer(dp(8).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        timeChip.addView(netIcon, nlp)
        timeChip.addView(time)
        clockBox.addView(timeChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, btn))

        val cwxBtn = ImageView(this)
        classicWeatherButton = cwxBtn
        cwxBtn.scaleType = ImageView.ScaleType.CENTER
        cwxBtn.setImageBitmap(Glyphs.get("cloud", dp(19), Color.WHITE))
        val cwxGlass = LiquidGlass(btn / 2f, 0x1F000000, glassSource, screenW, screenH, unit).adaptive()
        cwxGlass.lens = dp(4).toFloat()
        cwxBtn.background = cwxGlass
        cwxBtn.isFocusable = true
        cwxBtn.isClickable = true
        val cwxlp = LinearLayout.LayoutParams(btn, btn)
        cwxlp.leftMargin = dp(12)
        clockBox.addView(cwxBtn, cwxlp)
        val cwxLit = GradientDrawable()
        cwxLit.shape = GradientDrawable.OVAL
        cwxLit.setColor(Color.WHITE)
        cwxBtn.setOnFocusChangeListener { v, has ->
            cwxBtn.background = if (has) cwxLit else cwxGlass
            cwxBtn.setImageBitmap(Glyphs.get("cloud", dp(19), if (has) 0xFF111114.toInt() else Color.WHITE))
            val targetScale = if (has) 1.12f else 1f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(200).setInterpolator(LIFT).start()
            }
            if (has) onClassicNonAppFocused()
        }
        cwxBtn.setOnClickListener { showWeather() }

        refreshButton = ImageView(this)
        refreshButton.scaleType = ImageView.ScaleType.CENTER
        refreshButton.setImageBitmap(Glyphs.get("refresh", dp(20), Color.WHITE))
        val rfGlass = LiquidGlass(btn / 2f, 0x1F000000, glassSource, screenW, screenH, unit).adaptive()
        rfGlass.lens = dp(4).toFloat()
        refreshButton.background = rfGlass
        refreshButton.isFocusable = true
        refreshButton.isClickable = true
        val rblp = LinearLayout.LayoutParams(btn, btn)
        rblp.leftMargin = dp(12)
        clockBox.addView(refreshButton, rblp)
        val rfLit = GradientDrawable()
        rfLit.shape = GradientDrawable.OVAL
        rfLit.setColor(Color.WHITE)
        refreshButton.setOnFocusChangeListener { v, has ->
            refreshButton.background = if (has) rfLit else rfGlass
            refreshButton.setImageBitmap(Glyphs.get("refresh", dp(20), if (has) 0xFF111114.toInt() else Color.WHITE))
            val targetScale = if (has) 1.12f else 1f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(200).setInterpolator(LIFT).start()
            }
            if (has) onClassicNonAppFocused()
        }
        refreshButton.setOnClickListener { refreshAll() }

        val sBtn = ImageView(this)
        searchButton = sBtn
        sBtn.scaleType = ImageView.ScaleType.CENTER
        sBtn.setImageBitmap(Glyphs.get("search", dp(20), Color.WHITE))
        val seGlass = LiquidGlass(btn / 2f, 0x1F000000, glassSource, screenW, screenH, unit).adaptive()
        seGlass.lens = dp(4).toFloat()
        sBtn.background = seGlass
        sBtn.isFocusable = true
        sBtn.isClickable = true
        val sblp = LinearLayout.LayoutParams(btn, btn)
        sblp.leftMargin = dp(12)
        clockBox.addView(sBtn, sblp)
        val seLit = GradientDrawable()
        seLit.shape = GradientDrawable.OVAL
        seLit.setColor(Color.WHITE)
        sBtn.setOnFocusChangeListener { v, has ->
            sBtn.background = if (has) seLit else seGlass
            sBtn.setImageBitmap(Glyphs.get("search", dp(20), if (has) 0xFF111114.toInt() else Color.WHITE))
            val targetScale = if (has) 1.12f else 1f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(200).setInterpolator(LIFT).start()
            }
            if (has) onClassicNonAppFocused()
        }
        sBtn.setOnClickListener { showSearch(null) }
        sBtn.visibility = if (SceneHome.isSearchShortcutEnabled(this)) View.VISIBLE else View.GONE

        ccButton = ImageView(this)
        ccButton.scaleType = ImageView.ScaleType.CENTER
        ccButton.setImageBitmap(Glyphs.get("controls", dp(20), Color.WHITE))
        val ccGlass = LiquidGlass(btn / 2f, 0x1F000000, glassSource, screenW, screenH, unit).adaptive()
        ccGlass.lens = dp(4).toFloat()
        ccButton.background = ccGlass
        ccButton.isFocusable = true
        ccButton.isClickable = true
        val cblp = LinearLayout.LayoutParams(btn, btn)
        cblp.leftMargin = dp(12)
        clockBox.addView(ccButton, cblp)
        val ccLit = GradientDrawable()
        ccLit.shape = GradientDrawable.OVAL
        ccLit.setColor(Color.WHITE)
        ccButton.setOnFocusChangeListener { v, has ->
            ccButton.background = if (has) ccLit else ccGlass
            ccButton.setImageBitmap(Glyphs.get("controls", dp(20), if (has) 0xFF111114.toInt() else Color.WHITE))
            val targetScale = if (has) 1.12f else 1f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(200).setInterpolator(LIFT).start()
            }
            if (has) onClassicNonAppFocused()
        }
        ccButton.setOnClickListener { showControlCenter() }

        val av = btn
        val avatar = ImageView(this)
        avatar.setImageBitmap(Profiles.avatar(this, Profiles.current(this), av))
        avatar.isFocusable = true
        avatar.isClickable = true
        avatar.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setOval(0, 0, v.width, v.height)
            }
        }
        avatar.clipToOutline = true
        avatarView = avatar
        avatarSize = av
        avatar.visibility = if (Profiles.list(this).size > 1) View.VISIBLE else View.GONE
        val alp = LinearLayout.LayoutParams(av, av)
        alp.leftMargin = dp(12)
        clockBox.addView(avatar, alp)
        val avRing = GradientDrawable()
        avRing.shape = GradientDrawable.OVAL
        avRing.setColor(Color.TRANSPARENT)
        avRing.setStroke(dp(2), Color.WHITE)
        avatar.setOnFocusChangeListener { v, has ->
            avatar.foreground = if (has) avRing else null
            val targetScale = if (has) 1.14f else 1f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().withLayer().scaleX(targetScale).scaleY(targetScale)
                    .setDuration(180).setInterpolator(LIFT).start()
            }
            if (has) onClassicNonAppFocused()
        }
        avatar.setOnClickListener { showProfilePicker(false) }

        val grow = dp(6)
        clockBox.setPadding(grow, grow, grow, grow)
        clockBox.clipToPadding = false
        val clp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, btn + 2 * grow, Gravity.TOP or Gravity.END
        )
        clp.topMargin = dp(24) - grow
        clp.rightMargin = dockOuter - grow
        root.addView(clockBox, clp)
        watchNetwork()

        weatherCard = WeatherView(this, false, unit)
        weatherGlass = LiquidGlass(dp(WeatherView.COMPACT_H) / 2f, 0x2E000000, glassSource, screenW, screenH, unit).adaptive()
        weatherGlass.lens = dp(6).toFloat()
        weatherCard.background = weatherGlass
        weatherCard.isFocusable = true
        weatherCard.isClickable = true
        weatherCard.setOnFocusChangeListener { v, has ->
            weatherGlass.setLit(has)
            if (has) {
                v.alpha = 1f
                onClassicNonAppFocused()
            }
            val targetScale = if (has) 1.05f else 1f
            val targetZ = if (has) dp(10).toFloat() else 0f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
                v.translationZ = targetZ
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).translationZ(targetZ)
                    .setDuration(200).setInterpolator(LIFT).start()
            }
        }
        weatherCard.pivotX = 0f
        weatherCard.pivotY = 0f
        weatherCard.setOnClickListener { showWeather() }
        val wlp = FrameLayout.LayoutParams(dp(WeatherView.COMPACT_W), dp(WeatherView.COMPACT_H), Gravity.TOP or Gravity.START)
        wlp.topMargin = dp(24)
        wlp.leftMargin = dockOuter
        root.addView(weatherCard, wlp)
        root.addView(sh.overlay, match())

        launchDimView = object : View(this) {
            override fun hasOverlappingRendering(): Boolean = false
        }
        launchDimView?.setBackgroundColor(0xFF000000.toInt())
        launchDimView?.alpha = 0f
        launchDimView?.visibility = View.GONE
        root.addView(launchDimView, match())

        updateWeather()

        I18n.keepLtr(this, root)
        setContentView(root)
    }

    // ---------------------------------------------------------------- ComposeView integration

    private val hiddenAppsMigrationLock = Any()

    internal fun migrateHiddenAppsIfNeeded() {
        val globalPrefs = getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE)
        if (globalPrefs.getBoolean(PREF_HIDDEN_MIGRATED, false)) return
        synchronized(hiddenAppsMigrationLock) {
            if (globalPrefs.getBoolean(PREF_HIDDEN_MIGRATED, false)) return
            val targetPrefs = Profiles.homePrefs(this)
            val merged = HashSet<String>(targetPrefs.getStringSet(PREF_HIDDEN, Collections.emptySet()) ?: emptySet())
            val composePrefs = getSharedPreferences(DIYTVOS_PREFS, Context.MODE_PRIVATE)
            composePrefs.getStringSet(DIYTVOS_HIDDEN_KEY, Collections.emptySet())?.let { merged.addAll(it) }
            globalPrefs.getStringSet(LEGACY_HIDDEN_KEY, Collections.emptySet())?.let { merged.addAll(it) }
            val persisted = targetPrefs.edit()
                .putStringSet(PREF_HIDDEN, merged)
                .commit()
            if (persisted) {
                globalPrefs.edit()
                    .putBoolean(PREF_HIDDEN_MIGRATED, true)
                    .commit()
            }
        }
    }

    internal fun getComposeHiddenApps(): Set<String> {
        migrateHiddenAppsIfNeeded()
        return prefs.getStringSet(PREF_HIDDEN, Collections.emptySet())?.toSet() ?: emptySet()
    }

    internal fun saveComposeHiddenApps(hiddenSet: Set<String>) {
        prefs.edit()
            .putStringSet(PREF_HIDDEN, hiddenSet.toSet())
            .apply()
    }

    internal fun toggleComposeHiddenApp(packageName: String?) {
        if (packageName.isNullOrEmpty()) return
        val updated = getComposeHiddenApps().toMutableSet()
        if (updated.contains(packageName)) {
            updated.remove(packageName)
        } else {
            updated.add(packageName)
        }
        saveComposeHiddenApps(updated)
    }

    internal fun getThemeMode(): String {
        val raw = getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE)
            .getString(PREF_THEME_MODE, DEFAULT_THEME_MODE)
        return when (raw) {
            "Dark Slate", "Midnight Blue", "Deep Obsidian", "Classic TV" -> raw
            else -> DEFAULT_THEME_MODE
        }
    }

    internal fun themeSurfaceColorInt(themeMode: String = getThemeMode()): Int {
        if (AdaptiveLayoutEngine.isHighContrast(this)) {
            return Color.BLACK
        }
        return when (themeMode) {
            "Midnight Blue" -> 0xFF090E1A.toInt()
            "Deep Obsidian" -> 0xFF050507.toInt()
            "Classic TV" -> 0xFF141821.toInt()
            else -> 0xFF0F172A.toInt() // Dark Slate
        }
    }

    internal fun classifyAppCategory(app: AppEntry): String {
        val name = app.label?.lowercase(Locale.ROOT) ?: ""
        val pkg = app.pkg?.lowercase(Locale.ROOT) ?: ""
        val ott = listOf(
            "youtube", "netflix", "prime video", "amazon video", "hotstar", "disney",
            "jio cinema", "jiohotstar", "zee5", "sonyliv", "sun nxt", "aha",
            "lionsgate", "tubi", "plex", "twitch", "voot", "zee", "hulu"
        )
        for (token in ott) {
            if (name.contains(token) || pkg.contains(token.replace(" ", ""))) {
                return "ENTERTAINMENT"
            }
        }
        if (app.system) return "SYSTEM"
        if (app.category == ApplicationInfo.CATEGORY_GAME || name.contains("game") || pkg.contains("game")) {
            return "GAMES"
        }
        if (app.category == ApplicationInfo.CATEGORY_VIDEO
            || app.category == ApplicationInfo.CATEGORY_IMAGE
            || app.category == ApplicationInfo.CATEGORY_AUDIO
        ) {
            return "MEDIA"
        }
        for (token in listOf("player", "gallery", "photos", "video", "media", "vlc")) {
            if (name.contains(token) || pkg.contains(token)) return "MEDIA"
        }
        if (app.category == ApplicationInfo.CATEGORY_PRODUCTIVITY) return "TOOLS & UTILITIES"
        for (token in listOf("browser", "file", "manager", "calculator", "clock", "weather", "remote", "explorer")) {
            if (name.contains(token) || pkg.contains(token)) return "TOOLS & UTILITIES"
        }
        return "OTHER"
    }

    internal fun launchPackageDirect(packageName: String?, label: String?) {
        if (packageName.isNullOrEmpty()) return
        for (e in all.values) {
            if (packageName == e.pkg && e.launch != null) {
                launchAnimated(null, e)
                return
            }
        }
        var launchIntent = packageManager.getLeanbackLaunchIntentForPackage(packageName)
        if (launchIntent == null) launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            try {
                showLaunchDim()
                startActivity(launchIntent)
                overridePendingTransition(0, 0)
                lastLaunchedPkg = packageName
                io.execute { noteLaunched(packageName) }
            } catch (_: ActivityNotFoundException) {
                clearLaunchDim()
                toast(I18n.resourceString(this, R.string.message_cannot_open_app, label ?: packageName))
            } catch (_: SecurityException) {
                clearLaunchDim()
                toast(I18n.resourceString(this, R.string.message_cannot_open_app, label ?: packageName))
            }
        } else {
            clearLaunchDim()
            toast(I18n.resourceString(this, R.string.message_cannot_open_app, label ?: packageName))
        }
    }

    /** Hosts MainActivity.kt's AmbientModeScreen inside a ComposeView on top of root. */
    internal fun showComposeAmbientOverlay(onExitCallback: Runnable?) {
        if (!::root.isInitialized) return
        if (composeAmbientView == null) {
            val cv = ComposeView(this)
            cv.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            cv.setContent {
                AmbientModeScreenContent {
                    hideComposeAmbientOverlay()
                    onExitCallback?.run()
                }
            }
            composeAmbientView = cv
            root.addView(cv, match())
        } else {
            composeAmbientView?.visibility = View.VISIBLE
            composeAmbientView?.alpha = 1f
            composeAmbientView?.bringToFront()
        }
        composeAmbientActive = true
    }

    internal fun hideComposeAmbientOverlay() {
        composeAmbientActive = false
        composeAmbientView?.visibility = View.GONE
    }

    /** Hosts MainActivity.kt's DIYTVOSHome composable (categories, search/filter, visibility toggles) inside ComposeView. */
    @JvmOverloads
    fun showComposeHome(initialTab: String?, initialSearchQuery: String? = null) {
        if (!::root.isInitialized) return
        val startTab = if (!initialTab.isNullOrEmpty()) initialTab.uppercase(Locale.ROOT) else "HOME"
        val incomingQuery = initialSearchQuery.orEmpty()
        composeAppSearchQuery.value = incomingQuery
        composeActiveTab.value = startTab
        composeThemeMode.value = getThemeMode()
        if (composeCatalogActive && composeCatalogView != null) {
            // Already open: update query/tab state in place without creating duplicate ComposeViews
            composeCatalogView?.requestFocus()
            return
        }
        dropPicker()
        closeMenu()
        stopSway(null)
        hideComposeHome()
        composeAppSearchQuery.value = incomingQuery
        composeActiveTab.value = startTab
        val cv = ComposeView(this)
        cv.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
        cv.setContent {
            DIYTVOSHomeContent(composeActiveTab.value) { hideComposeHome() }
        }
        composeCatalogView = cv
        composeCatalogActive = true
        root.addView(cv, match())
        hideUnderOverlay(null)
        cv.requestFocus()
    }

    fun hideComposeHome() {
        composeCatalogActive = false
        composeAppSearchQuery.value = ""
        val old = composeCatalogView
        if (old != null) {
            composeCatalogView = null
            root.removeView(old)
            old.disposeComposition()
        }
        restoreUnderOverlay()
        reload(currentKey())
    }

    @Composable
    private fun AmbientModeScreenContent(onExit: () -> Unit) {
        BackHandler { onExit() }
        val sdf = remember { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
        var timeText by remember { mutableStateOf(sdf.format(Date())) }
        LaunchedEffect(Unit) {
            while (true) {
                timeText = sdf.format(Date())
                delay(1000L)
            }
        }
        val currentDate = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.getDefault()).format(Date())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color(0xFF090E1A))
                .clickable { onExit() }
        ) {
            val ambRes = resources.getIdentifier("diytvos_amb1_artwork", "drawable", packageName)
            if (ambRes != 0) {
                Image(
                    painter = painterResource(id = ambRes),
                    contentDescription = "Ambient landscape",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.28f))
            )
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 80.dp)
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(
                    text = timeText,
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Light
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = currentDate,
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.80f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal
                )
            }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomEnd
            ) {
                Text(
                    text = "DIYTVOS",
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.75f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 3.sp,
                    modifier = Modifier.padding(end = 40.dp, bottom = 28.dp)
                )
            }
        }
    }

    @Composable
    private fun DIYTVOSHomeContent(startTab: String, onCloseCatalog: () -> Unit) {
        BackHandler { onCloseCatalog() }
        val ctx = LocalContext.current
        val snapshot = remember { ArrayList(all.values) }
        var hiddenSet by remember { mutableStateOf(getComposeHiddenApps()) }
        var appSearchQuery by composeAppSearchQuery
        var selectedAppCategory by remember { mutableStateOf("ALL") }
        var selectedTab by remember(startTab) { mutableStateOf(startTab) }
        var focusedNavItem by remember(startTab) { mutableStateOf(startTab) }

        val visibleEntries = snapshot.filter { e ->
            val p = e.pkg
            val k = e.key
            (p == null || !hiddenSet.contains(p)) && (k == null || !hiddenSet.contains(k))
        }
        val grouped = LinkedHashMap<String, MutableList<AppEntry>>()
        for (e in visibleEntries) {
            val cat = classifyAppCategory(e)
            grouped.getOrPut(cat) { ArrayList() }.add(e)
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = androidx.compose.ui.graphics.Color(themeSurfaceColorInt(composeThemeMode.value))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 55.dp, vertical = 30.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "DIYTVOS",
                        color = androidx.compose.ui.graphics.Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (navTitle in listOf("HOME", "APPS", "SETTINGS")) {
                            val isFocused = navTitle == focusedNavItem
                            val isSelected = navTitle == selectedTab
                            val bgCol = when {
                                isFocused -> androidx.compose.ui.graphics.Color(0xFF2563EB)
                                isSelected -> androidx.compose.ui.graphics.Color(0xFF1E293B)
                                else -> androidx.compose.ui.graphics.Color.Transparent
                            }
                            Box(
                                modifier = Modifier
                                    .onFocusChanged { f -> if (f.isFocused) focusedNavItem = navTitle }
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(bgCol)
                                    .clickable {
                                        if ("SETTINGS" == navTitle) {
                                            startSafe(Intent(Settings.ACTION_SETTINGS))
                                        } else {
                                            selectedTab = navTitle
                                        }
                                    }
                                    .padding(horizontal = 20.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = navTitle,
                                    color = androidx.compose.ui.graphics.Color.White,
                                    fontSize = if (isFocused) 14.sp else 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(25.dp))

                if ("APPS" == selectedTab) {
                    Text(
                        text = "${visibleEntries.size} applications available",
                        color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(25.dp))

                    for (category in listOf("ENTERTAINMENT", "GAMES", "MEDIA", "TOOLS & UTILITIES", "SYSTEM", "OTHER")) {
                        val catApps = grouped[category]
                        if (!catApps.isNullOrEmpty()) {
                            Text(
                                text = category,
                                color = androidx.compose.ui.graphics.Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(15.dp))
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(155.dp),
                                horizontalArrangement = Arrangement.spacedBy(18.dp)
                            ) {
                                items(catApps, key = { item -> item.key ?: item.pkg.orEmpty() }) { app ->
                                    ComposeAppCard(
                                        app = app,
                                        isVisible = true,
                                        onVisibilityToggle = {
                                            val next = hiddenSet.toMutableSet()
                                            app.pkg?.let { next.add(it) }
                                            hiddenSet = next
                                            saveComposeHiddenApps(next)
                                        },
                                        onClick = { launchPackageDirect(app.pkg, app.label) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(25.dp))
                        }
                    }

                    HorizontalDivider(color = androidx.compose.ui.graphics.Color(0xFF29364D))
                    Spacer(modifier = Modifier.height(25.dp))
                    Text(text = "YOUR APPS", color = androidx.compose.ui.graphics.Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Search, organize, and control which apps are visible.",
                        color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextField(
                            value = appSearchQuery,
                            onValueChange = { value -> appSearchQuery = value },
                            placeholder = { Text("Search applications...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        var filterFocused by remember { mutableStateOf(false) }
                        Button(
                            onClick = {
                                selectedAppCategory = when (selectedAppCategory) {
                                    "ALL" -> "SYSTEM"
                                    "SYSTEM" -> "USER"
                                    else -> "ALL"
                                }
                            },
                            modifier = Modifier
                                .onFocusChanged { f -> filterFocused = f.isFocused }
                                .scale(if (filterFocused) 1.06f else 1f)
                                .then(
                                    with(HighContrastFocus) {
                                        Modifier.highContrastFocusBorder(this@MainActivity, filterFocused, 20.dp)
                                    }
                                ),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (filterFocused) {
                                    androidx.compose.ui.graphics.Color(0xFF2563EB)
                                } else {
                                    androidx.compose.ui.graphics.Color(0xFF1E293B)
                                }
                            )
                        ) {
                            Text(text = selectedAppCategory, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))
                    for (app in snapshot) {
                        val q = appSearchQuery.trim().lowercase(Locale.ROOT)
                        val matchesSearch = q.isEmpty() || (app.label?.lowercase(Locale.ROOT)?.contains(q) == true)
                        val matchesCat = selectedAppCategory == "ALL"
                                || (selectedAppCategory == "SYSTEM" && app.system)
                                || (selectedAppCategory == "USER" && !app.system)
                        val pkg = app.pkg
                        if (!matchesSearch || !matchesCat || pkg == null) continue
                        val isVisible = !hiddenSet.contains(pkg)
                        var rowFocused by remember(app.key) { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { f -> rowFocused = f.isFocused }
                                .scale(if (rowFocused) 1.02f else 1f)
                                .background(
                                    if (rowFocused) androidx.compose.ui.graphics.Color(0xFF142B4D)
                                    else androidx.compose.ui.graphics.Color.Transparent,
                                    RoundedCornerShape(12.dp)
                                )
                                .then(
                                    with(HighContrastFocus) {
                                        Modifier.highContrastFocusBorder(this@MainActivity, rowFocused, 12.dp)
                                    }
                                )
                                .clickable {
                                    val next = hiddenSet.toMutableSet()
                                    if (isVisible) next.add(pkg) else next.remove(pkg)
                                    hiddenSet = next
                                    saveComposeHiddenApps(next)
                                }
                                .focusable()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.icon?.let { iconDrawable ->
                                Image(
                                    bitmap = drawableToBitmap(iconDrawable).asImageBitmap(),
                                    contentDescription = app.label,
                                    modifier = Modifier.size(42.dp)
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label ?: pkg,
                                    color = androidx.compose.ui.graphics.Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (app.system) "System application" else "Installed application",
                                    color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = if (isVisible) "VISIBLE" else "HIDDEN",
                                color = if (isVisible) {
                                    androidx.compose.ui.graphics.Color(0xFF63D9A1)
                                } else {
                                    androidx.compose.ui.graphics.Color(0xFFFF8585)
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        HorizontalDivider(color = androidx.compose.ui.graphics.Color(0xFF29364D))
                    }
                } else {
                    var ambientBtnFocused by remember { mutableStateOf(false) }
                    Button(
                        onClick = { showComposeAmbientOverlay {} },
                        modifier = Modifier
                            .onFocusChanged { f -> ambientBtnFocused = f.isFocused }
                            .scale(if (ambientBtnFocused) 1.06f else 1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (ambientBtnFocused) {
                                androidx.compose.ui.graphics.Color(0xFF2563EB)
                            } else {
                                androidx.compose.ui.graphics.Color(0xFF1E293B)
                            }
                        )
                    ) {
                        Text(text = "OPEN AMBIENT MODE", fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(16.dp))

                    ComposeFeaturedBanner { selectedTab = "APPS" }
                    Spacer(modifier = Modifier.height(30.dp))

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "POPULAR ENTERTAINMENT",
                            color = androidx.compose.ui.graphics.Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(155.dp),
                            horizontalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            items(POPULAR_ENTERTAINMENT, key = { item -> item.title }) { item ->
                                Box(
                                    modifier = Modifier
                                        .width(210.dp)
                                        .height(140.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Brush.linearGradient(item.colors))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(
                                                        androidx.compose.ui.graphics.Color.Transparent,
                                                        androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.78f)
                                                    )
                                                )
                                            )
                                    )
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(14.dp)
                                    ) {
                                        Text(
                                            text = item.title,
                                            color = androidx.compose.ui.graphics.Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = item.subtitle,
                                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.82f),
                                            fontSize = 11.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(25.dp))
                    Text(
                        text = "QUICK LAUNCH",
                        color = androidx.compose.ui.graphics.Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(155.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        items(visibleEntries, key = { item -> item.key ?: item.pkg.orEmpty() }) { app ->
                            val pkg = app.pkg
                            ComposeAppCard(
                                app = app,
                                isVisible = pkg == null || !hiddenSet.contains(pkg),
                                onVisibilityToggle = {
                                    if (pkg != null) {
                                        val next = hiddenSet.toMutableSet()
                                        if (next.contains(pkg)) next.remove(pkg) else next.add(pkg)
                                        hiddenSet = next
                                        saveComposeHiddenApps(next)
                                    }
                                },
                                onClick = { launchPackageDirect(pkg, app.label) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        text = "YOUR TELEVISION. YOUR WAY.",
                        color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }

    @Composable
    private fun ComposeFeaturedBanner(onExplore: () -> Unit) {
        var isFocused by remember { mutableStateOf(false) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(270.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            androidx.compose.ui.graphics.Color(0xFF345F99),
                            androidx.compose.ui.graphics.Color(0xFF1B355C),
                            androidx.compose.ui.graphics.Color(0xFF0B1425)
                        )
                    )
                )
                .border(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f), RoundedCornerShape(26.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.68f)
                    .padding(start = 34.dp, top = 28.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "FEATURED FOR YOU",
                    color = androidx.compose.ui.graphics.Color(0xFFD0E3FF),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.8.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50.dp))
                        .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.13f))
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                )
                Spacer(modifier = Modifier.height(17.dp))
                Text(
                    text = "ENTERTAINMENT, REIMAGINED.",
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 29.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 36.sp,
                    maxLines = 2
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Discover something amazing to watch tonight.",
                    color = androidx.compose.ui.graphics.Color(0xFFD0DCEC),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    maxLines = 2
                )
                Spacer(modifier = Modifier.height(21.dp))
                Box(
                    modifier = Modifier
                        .scale(if (isFocused) 1.08f else 1f)
                        .onFocusChanged { f -> isFocused = f.hasFocus }
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isFocused) androidx.compose.ui.graphics.Color.White
                            else androidx.compose.ui.graphics.Color(0xFF477FCB)
                        )
                        .border(
                            if (isFocused) 2.dp else 0.dp,
                            androidx.compose.ui.graphics.Color.White,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onExplore() }
                        .focusable()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "▶   EXPLORE NOW",
                        color = if (isFocused) {
                            androidx.compose.ui.graphics.Color(0xFF172D50)
                        } else {
                            androidx.compose.ui.graphics.Color.White
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }
    }

    @Composable
    private fun ComposeAppCard(
        app: AppEntry,
        isVisible: Boolean,
        onVisibilityToggle: () -> Unit,
        onClick: () -> Unit
    ) {
        var appFocused by remember(app.key) { mutableStateOf(false) }
        var visFocused by remember(app.key) { mutableStateOf(false) }
        val focused = appFocused || visFocused
        Column(
            modifier = Modifier
                .width(155.dp)
                .height(140.dp)
                .graphicsLayer {
                    scaleX = if (focused) 1.07f else 1f
                    scaleY = if (focused) 1.07f else 1f
                }
                .shadow(
                    elevation = if (focused) 18.dp else 2.dp,
                    shape = RoundedCornerShape(18.dp),
                    ambientColor = androidx.compose.ui.graphics.Color(0xFF5B9DFF),
                    spotColor = androidx.compose.ui.graphics.Color(0xFF5B9DFF)
                )
                .border(
                    width = if (focused) 2.5.dp else 1.dp,
                    color = if (focused) {
                        androidx.compose.ui.graphics.Color(0xFF9BC5FF)
                    } else {
                        androidx.compose.ui.graphics.Color(0xFF29364D)
                    },
                    shape = RoundedCornerShape(18.dp)
                )
                .background(
                    color = if (focused) {
                        androidx.compose.ui.graphics.Color(0xFF344F78)
                    } else {
                        androidx.compose.ui.graphics.Color(0xFF182337)
                    },
                    shape = RoundedCornerShape(18.dp)
                )
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onFocusChanged { f -> appFocused = f.isFocused }
                    .focusable()
                    .clickable { onClick() },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                app.icon?.let { iconDrawable ->
                    Image(
                        bitmap = drawableToBitmap(iconDrawable).asImageBitmap(),
                        contentDescription = app.label,
                        modifier = Modifier
                            .size(48.dp)
                            .graphicsLayer {
                                scaleX = if (appFocused) 1.12f else 1f
                                scaleY = if (appFocused) 1.12f else 1f
                            }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(
                    text = app.label ?: "",
                    color = if (appFocused) {
                        androidx.compose.ui.graphics.Color.White
                    } else {
                        androidx.compose.ui.graphics.Color(0xFFE2E8F0)
                    },
                    fontSize = if (appFocused) 15.sp else 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            Box(
                modifier = Modifier
                    .onFocusChanged { f -> visFocused = f.isFocused }
                    .focusable()
                    .clickable { onVisibilityToggle() }
                    .background(
                        color = if (isVisible) {
                            androidx.compose.ui.graphics.Color(0xFF244A3A)
                        } else {
                            androidx.compose.ui.graphics.Color(0xFF59402D)
                        },
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isVisible) "VISIBLE" else "HIDDEN",
                    color = if (isVisible) {
                        androidx.compose.ui.graphics.Color(0xFF7DDFA5)
                    } else {
                        androidx.compose.ui.graphics.Color(0xFFFFB86B)
                    },
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    // ---------------------------------------------------------------- classic & look modes

    internal fun syncClassicClockAndWeatherUi() {
        val scenes = Scenes.isScenesLook(this)
        if (scenes) {
            sceneHome?.sceneView?.setClassicClockOnlyMode(false)
            classicWeatherButton?.visibility = View.GONE
            return
        }
        val bigClock = Scenes.isClassicBigClockEnabled(this)
        timeChipView?.visibility = if (bigClock) View.GONE else View.VISIBLE
        val showWxShortcut = bigClock && SceneHome.isWeatherShortcutEnabled(this) && Weather.enabled(this)
        classicWeatherButton?.visibility = if (showWxShortcut) View.VISIBLE else View.GONE
        searchButton?.visibility = if (SceneHome.isSearchShortcutEnabled(this)) View.VISIBLE else View.GONE
        if (::weatherCard.isInitialized) {
            val showCard = !bigClock && SceneHome.isWeatherShortcutEnabled(this)
                    && Weather.enabled(this) && Weather.cached(this) != null
            if (!showCard && weatherCard.isFocused) focusTop()
            weatherCard.visibility = if (showCard) View.VISIBLE else View.GONE
        }
        sceneHome?.let { sh ->
            val dr = wallView.drawable
            if (dr is BitmapDrawable) {
                sh.sceneView.setClassicWallpaperBitmap(dr.bitmap)
            }
            sh.sceneView.setClassicClockOnlyMode(bigClock)
            sh.sceneView.visibility = if (bigClock) View.VISIBLE else View.GONE
            if (bigClock) {
                sh.sceneView.syncSettings()
                sh.sceneView.start()
                sh.sceneView.alpha = if (folderMode) 0f else clockAlpha()
            } else {
                sh.sceneView.stop()
                sh.sceneView.releaseCache()
            }
        }
    }

    internal fun applyLookMode() {
        val scenes = Scenes.isScenesLook(this)
        sceneHome?.let { sh ->
            sh.overlay.visibility = if (scenes) View.VISIBLE else View.GONE
            if (scenes) {
                sh.sceneView.setClassicClockOnlyMode(false)
                sh.sceneView.visibility = View.VISIBLE
                sh.sceneView.alpha = 1f
                sh.sceneView.syncSettings()
                sh.sceneView.start()
                sh.refreshWhoBar()
                sh.refreshMoonBtn()
                sh.refreshKeepWatching()
                sh.refreshDashboard()
                sh.rebuildDock()
            }
        }
        if (scenes) {
            cancelPendingWallpaper()
            sceneHome?.sceneView?.setClassicWallpaperBitmap(null)
            wallView.setImageDrawable(null)
            wallBlur?.let { oldBlur ->
                if (glassBg === oldBlur) glassBg = null
                wallBlur = null
            }
        } else {
            if (wallView.drawable == null) {
                setWallpaper(wallStyle)
            }
            if (tiles.isEmpty()) {
                buildGrid()
            }
        }
        wallView.visibility = if (scenes) View.GONE else View.VISIBLE
        heroBack.visibility = View.GONE
        heroFront.visibility = View.GONE
        scroll.visibility = if (scenes) View.GONE else View.VISIBLE
        heroInfo.visibility = View.GONE
        heroDots.visibility = View.GONE
        if (::switcher.isInitialized) switcher.visibility = View.GONE
        clockBox.visibility = if (scenes) View.GONE else View.VISIBLE
        syncClassicClockAndWeatherUi()
        if (scenes && sceneHome != null) {
            val sh = sceneHome!!
            sh.focusDock(sh.focusedDockIdx)
        } else {
            focusIndex(focusedIndex)
        }
    }

    internal fun buildGrid() {
        stopWiggle()
        shown.clear()
        effectiveOtherApps.clear()

        val focusGrowX = Math.round(tileW * (FOCUS_SCALE - 1f) / 2f)
        val focusGrowY = Math.round(tileH * (FOCUS_SCALE - 1f) / 2f)
        val focusedRimMargin = dp(11)
        val dockPadH = focusGrowX + focusedRimMargin
        val dockPadVScaled = focusGrowY + focusedRimMargin
        currentDockCols = COLS

        effectiveOtherApps.addAll(otherApps)
        if (folderMode && effectiveOtherApps.isEmpty()) {
            folderMode = false
        }
        if (folderMode) {
            shown.addAll(effectiveOtherApps)
        } else {
            shown.addAll(apps)
            if (!effectiveOtherApps.isEmpty()) shown.add(folderEntry())
        }
        titleBox?.visibility = if (folderMode) View.VISIBLE else View.GONE
        chevron.visibility = if (folderMode) View.GONE else View.VISIBLE
        shelfTitle.text = I18n.resourceString(this, R.string.text_other_apps_bdcc9c)
        shelfHint.text = I18n.resourceString(this, R.string.text_back_to_return_hold_ok_for_options)

        content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        while (content.childCount > 1) content.removeViewAt(1)
        tiles.clear()
        pinnedTiles.clear()
        pinnedPkgs.clear()

        if (!folderMode) {
            val allLoaded = ArrayList<AppEntry>(apps.size + otherApps.size)
            allLoaded.addAll(apps)
            allLoaded.addAll(otherApps)
            val pinnedEntries = PinnedAppsManager.resolveEntries(this, allLoaded)
            if (pinnedEntries.isNotEmpty()) {
                val pinnedBar = buildPinnedAppsBar(pinnedEntries, dockPadH)
                val plp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                plp.gravity = Gravity.CENTER_HORIZONTAL
                plp.bottomMargin = dp(14)
                content.addView(pinnedBar, plp)
            }
        }

        var row: LinearLayout? = null
        val rowInnerW = COLS * tileW + (COLS - 1) * gap
        for (i in shown.indices) {
            val inDockRow = hasDock() && i < COLS
            val startNewRow = (i % COLS == 0)
            if (startNewRow) {
                val newRow = LinearLayout(this)
                newRow.orientation = LinearLayout.HORIZONTAL
                newRow.clipChildren = false
                newRow.clipToPadding = false
                if (i == 0 && hasDock()) {
                    newRow.setPadding(dockPadH, dockPadVScaled, dockPadH, dockPadVScaled)
                    val rlp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    rlp.gravity = Gravity.CENTER_HORIZONTAL
                    rlp.bottomMargin = dockGapBelow()
                    newRow.background = dockBackground()
                    dockRow = newRow
                    content.addView(newRow, rlp)
                } else {
                    newRow.setPadding(dockPadH, 0, dockPadH, 0)
                    val rlp = LinearLayout.LayoutParams(
                        rowInnerW + 2 * dockPadH, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    rlp.gravity = Gravity.CENTER_HORIZONTAL
                    rlp.bottomMargin = gap / 2
                    content.addView(newRow, rlp)
                }
                row = newRow
            }
            val lp = LinearLayout.LayoutParams(tileW, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (!startNewRow) lp.leftMargin = gap
            row?.addView(makeCell(shown[i], i, inDockRow, tileW, tileH, radius.toFloat(), labelH), lp)
        }
        content.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }

    private fun buildPinnedAppsBar(
        pinnedEntries: List<AppEntry>,
        padH: Int
    ): LinearLayout {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.clipChildren = false
        bar.clipToPadding = false
        bar.setPadding(padH, dp(10), padH, dp(10))
        val barBg = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0x33000000)
            setStroke(dp(1), 0x26FFFFFF)
        }
        bar.background = barBg

        val header = text(12f, Ui.font(this, "semibold"), 0.8f)
        header.text = "PINNED"
        val hlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        hlp.rightMargin = dp(12)
        bar.addView(header, hlp)

        val pW = (tileW * 0.56f).toInt().coerceAtLeast(dp(84))
        val pH = (tileH * 0.56f).toInt().coerceAtLeast(dp(48))
        val pRadius = dp(10).toFloat()
        val pGap = dp(10)

        for ((idx, entry) in pinnedEntries.withIndex()) {
            val cell = LinearLayout(this)
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.clipChildren = false

            val tile = FrameLayout(this)
            tile.isFocusable = true
            tile.isClickable = true
            tile.isLongClickable = true
            val bg = GradientDrawable()
            bg.cornerRadius = pRadius
            bg.setColor(if (entry.banner != null) 0xFF1C1C1E.toInt() else entry.color)
            tile.background = bg
            tile.outlineProvider = roundedOutline(floatArrayOf(pRadius))
            tile.clipToOutline = true

            val iv = ImageView(this)
            if (entry.banner != null) {
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.setImageDrawable(entry.banner)
                tile.addView(iv, match())
            } else {
                iv.scaleType = ImageView.ScaleType.FIT_CENTER
                iv.setImageDrawable(entry.icon)
                val s = pH * 60 / 100
                tile.addView(iv, FrameLayout.LayoutParams(s, s, Gravity.CENTER))
            }

            val label = text(11f, Ui.font(this, "medium"), 0.9f)
            label.text = entry.label
            label.isSingleLine = true
            label.ellipsize = TextUtils.TruncateAt.END
            label.gravity = Gravity.CENTER

            tile.setOnFocusChangeListener { v, has ->
                if (has) focusedPinnedIdx = idx
                cell.translationZ = if (has) dp(8).toFloat() else 0f
                val targetScale = if (has) 1.08f else 1f
                if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                    v.animate().cancel()
                    v.scaleX = targetScale
                    v.scaleY = targetScale
                } else {
                    v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(if (has) 160 else 120)
                        .setInterpolator(if (has) LIFT else EASE).start()
                }
                HighContrastFocus.applyViewForeground(v, pRadius, has)
                label.alpha = if (has) 1f else 0.78f
            }

            tile.setOnClickListener { v ->
                if (moveIndex >= 0 || launchOverlay != null) return@setOnClickListener
                launchAnimated(v, entry)
            }

            tile.setOnLongClickListener {
                val labels = ArrayList<String>()
                val actions = ArrayList<Runnable>()
                labels.add(I18n.resourceString(this, R.string.text_open_4f0000))
                actions.add(Runnable { launchAnimated(tile, entry) })
                if (idx > 0) {
                    labels.add("Move Left")
                    actions.add(Runnable {
                        PinnedAppsManager.move(this, entry.pkg, -1)
                        reload(entry.key, entry.pkg)
                    })
                }
                if (idx < pinnedEntries.lastIndex) {
                    labels.add("Move Right")
                    actions.add(Runnable {
                        PinnedAppsManager.move(this, entry.pkg, 1)
                        reload(entry.key, entry.pkg)
                    })
                }
                labels.add("Unpin from Quick Bar")
                actions.add(Runnable {
                    val neighborPinnedPkg = when {
                        idx + 1 < pinnedEntries.size -> pinnedEntries[idx + 1].pkg
                        idx - 1 >= 0 -> pinnedEntries[idx - 1].pkg
                        else -> null
                    }
                    val fallbackKey = if (shown.isNotEmpty()) shown[0].key else null
                    PinnedAppsManager.unpin(this, entry.pkg)
                    toast("Unpinned ${entry.label ?: entry.pkg}")
                    reload(fallbackKey, neighborPinnedPkg)
                })
                dialogManager.showMenu(tile, entry.label ?: "", labels, actions, labels.lastIndex)
                true
            }

            cell.addView(tile, LinearLayout.LayoutParams(pW, pH))
            val labelLp = LinearLayout.LayoutParams(pW, dp(18))
            labelLp.topMargin = dp(4)
            cell.addView(label, labelLp)

            val clp = LinearLayout.LayoutParams(pW, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (idx > 0) clp.leftMargin = pGap
            bar.addView(cell, clp)
            pinnedTiles.add(tile)
            pinnedPkgs.add(entry.pkg.orEmpty())
        }
        return bar
    }

    internal fun makeCell(
        a: AppEntry,
        index: Int,
        inDock: Boolean,
        cardW: Int,
        cardH: Int,
        cardRadius: Float,
        cellLabelH: Int
    ): View {
        val cell = LinearLayout(this)
        cell.orientation = LinearLayout.VERTICAL
        cell.clipChildren = false

        val tile = FrameLayout(this)
        tile.isFocusable = true
        tile.isClickable = true
        tile.isLongClickable = true
        val bg = GradientDrawable()
        bg.cornerRadius = cardRadius
        bg.setColor(if (a.banner != null) 0xFF1C1C1E.toInt() else a.color)
        tile.background = bg
        tile.outlineProvider = roundedOutline(floatArrayOf(cardRadius))
        tile.clipToOutline = true

        val iv = ImageView(this)
        if (a.banner != null) {
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setImageDrawable(a.banner)
            tile.addView(iv, match())
        } else {
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            iv.setImageDrawable(a.icon)
            val s = cardH * 55 / 100
            tile.addView(iv, FrameLayout.LayoutParams(s, s, Gravity.CENTER))
        }

        val topSheen = View(this)
        topSheen.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x1AFFFFFF, 0x00FFFFFF)
        )
        topSheen.alpha = 0f
        tile.addView(topSheen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH / 2, Gravity.TOP))

        val label = text(15f, Ui.font(this, "medium"), 0f)
        label.text = a.label
        label.isSingleLine = true
        label.ellipsize = TextUtils.TruncateAt.END
        label.gravity = Gravity.CENTER

        cell.addView(tile, LinearLayout.LayoutParams(cardW, cardH))
        if (!inDock) cell.addView(label, LinearLayout.LayoutParams(cardW, cellLabelH))

        tile.setOnFocusChangeListener { v, has ->
            if (has) {
                cell.translationZ = dp(10).toFloat()
                if (moveIndex >= 0 || AdaptiveLayoutEngine.isReducedMotion(this)) {
                    v.animate().cancel()
                    label.animate().cancel()
                    v.scaleX = FOCUS_SCALE
                    v.scaleY = FOCUS_SCALE
                    label.alpha = 1f
                    label.translationY = cardH * (FOCUS_SCALE - 1f) / 2f
                } else {
                    v.animate().scaleX(FOCUS_SCALE).scaleY(FOCUS_SCALE).setDuration(180)
                        .setInterpolator(LIFT).start()
                    label.animate().alpha(1f).translationY(cardH * (FOCUS_SCALE - 1f) / 2f).setDuration(160).start()
                }
                topSheen.alpha = 1f
                HighContrastFocus.applyViewForeground(v, cardRadius, true)
                onTileFocused(index)
            } else {
                cell.translationZ = 0f
                stopSway(v)
                if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                    v.animate().cancel()
                    label.animate().cancel()
                    v.scaleX = 1f
                    v.scaleY = 1f
                    label.alpha = 0f
                    label.translationY = 0f
                } else {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(EASE).start()
                    label.animate().alpha(0f).translationY(0f).setDuration(120).start()
                }
                topSheen.alpha = 0f
                HighContrastFocus.applyViewForeground(v, cardRadius, false)
            }
        }
        tile.cameraDistance = 9000 * unit
        tile.setOnClickListener { v ->
            if (moveIndex >= 0 || launchOverlay != null) return@setOnClickListener
            stopSway(v)
            when {
                FOLDER_KEY == a.key -> enterFolder()
                SETTINGS_KEY == a.key || TV_SETTINGS == a.pkg -> {
                    val sh = sceneHome
                    if (sh != null) sh.showGearSheet(v)
                    else launchAnimated(v, a)
                }
                else -> launchAnimated(v, a)
            }
        }
        tile.setOnLongClickListener {
            if (moveIndex < 0 && FOLDER_KEY != a.key) showOptions(index)
            true
        }
        tiles.add(tile)
        return cell
    }

    private fun cancelPendingWallpaper() {
        wallReqGen.incrementAndGet()
        inFlightWallGen = 0
        inFlightWallStyle = null
        inFlightWallProfileId = null
        wallTaskFuture?.cancel(false)
        wallTaskFuture = null
    }

    internal fun setWallpaper(style: String?) {
        if (wallDestroyed.get() || isFinishing || isDestroyed) return
        if (Scenes.isScenesLook(this)) {
            sceneHome?.sceneView?.syncSettings()
            return
        }
        val targetStyle = style ?: "aurora"
        val profileId = Profiles.current(this).id
        val gen = wallReqGen.incrementAndGet()
        inFlightWallGen = gen
        inFlightWallStyle = targetStyle
        inFlightWallProfileId = profileId
        wallTaskFuture?.cancel(false)
        val appCtx = applicationContext
        val future = try {
            wallExecutor.submit {
                if (wallDestroyed.get() || gen != wallReqGen.get()) return@submit
                val wp: Bitmap? = try {
                    makeWallpaper(targetStyle)
                } catch (_: Throwable) {
                    null
                }
                if (wp == null || wp.isRecycled || wallDestroyed.get() || gen != wallReqGen.get()) {
                    handler.post {
                        if (inFlightWallGen == gen) {
                            inFlightWallGen = 0
                            inFlightWallStyle = null
                            inFlightWallProfileId = null
                            wallTaskFuture = null
                        }
                    }
                    return@submit
                }
                val newBlur: Bitmap? = try {
                    Ui.glassBackdrop(wp, 192, 108)
                } catch (_: Throwable) {
                    null
                }
                if (wallDestroyed.get() || gen != wallReqGen.get()) {
                    handler.post {
                        if (inFlightWallGen == gen) {
                            inFlightWallGen = 0
                            inFlightWallStyle = null
                            inFlightWallProfileId = null
                            wallTaskFuture = null
                        }
                    }
                    return@submit
                }
                handler.post {
                    if (inFlightWallGen == gen) {
                        inFlightWallGen = 0
                        inFlightWallStyle = null
                        inFlightWallProfileId = null
                        wallTaskFuture = null
                    }
                    if (wallDestroyed.get() || isFinishing || isDestroyed) return@post
                    if (gen != wallReqGen.get()) return@post
                    if (Profiles.current(appCtx).id != profileId) return@post
                    if (Scenes.isScenesLook(appCtx)) return@post
                    if (!::wallView.isInitialized) return@post
                    if (wp.isRecycled) return@post
                    wallView.setImageBitmap(wp)
                    sceneHome?.sceneView?.setClassicWallpaperBitmap(wp)
                    val oldBlur = wallBlur
                    if (newBlur != null && !newBlur.isRecycled) {
                        wallBlur = newBlur
                        if (!heroShown || heroBlur == null || glassBg === oldBlur) glassBg = newBlur
                    } else if (oldBlur != null && (!heroShown || heroBlur == null)) {
                        glassBg = oldBlur
                    }
                    invalidateGlass()
                }
            }
        } catch (_: Throwable) {
            null
        }
        if (future != null && inFlightWallGen == gen) {
            wallTaskFuture = future
        } else if (future == null && inFlightWallGen == gen) {
            inFlightWallGen = 0
            inFlightWallStyle = null
            inFlightWallProfileId = null
            wallTaskFuture = null
        }
    }

    internal fun invalidateGlass() {
        dockRow?.invalidate()
        if (::clockBox.isInitialized) clockBox.invalidate()
        timeChipView?.invalidate()
        classicWeatherButton?.invalidate()
        if (::refreshButton.isInitialized) refreshButton.invalidate()
        searchButton?.invalidate()
        if (::ccButton.isInitialized) ccButton.invalidate()
        if (::weatherCard.isInitialized) weatherCard.invalidate()
        for (c in classicCwCards) c.invalidate()
        for (c in classicDashboardCards) c.invalidate()
        sceneHome?.invalidateSceneGlass()
        menuLayer?.let { ml ->
            if (ml.childCount > 0) ml.getChildAt(0).invalidate()
        }
    }

    internal fun makeWallpaper(style: String): Bitmap {
        if (CustomMedia.hasSafWallpaper(this)) {
            val safBmp = CustomMedia.getSafWallpaperBitmap(this, 1280, 720)
            if (safBmp != null && !safBmp.isRecycled) {
                val copy = safBmp.copy(Bitmap.Config.ARGB_8888, true)
                return bakeShade(copy)
            }
            // If SAF URI is inaccessible (e.g., USB removed or permission revoked), fall through safely
        }
        if (CustomMedia.isCustomWallpaperEnabled(this, CustomMedia.SCOPE_CLASSIC)) {
            val subMode = CustomMedia.getCustomWallpaperSubMode(this, CustomMedia.SCOPE_CLASSIC)
            if (subMode == CustomMedia.CUSTOM_MODE_REDDIT || Scenes.REDDIT_WALLPAPER_ID == style) {
                val rb = CustomMedia.getRedditWallpaperBitmap(this, CustomMedia.SCOPE_CLASSIC, 1920, 1080)
                if (rb != null && !rb.isRecycled) {
                    val copy = rb.copy(Bitmap.Config.ARGB_8888, true)
                    return bakeShade(copy)
                } else {
                    CustomMedia.fetchNextRedditWallpaperAsync(this, CustomMedia.SCOPE_CLASSIC) {
                        if (!wallDestroyed.get() && !isFinishing && !isDestroyed && !Scenes.isScenesLook(this)) {
                            setWallpaper(wallStyle)
                        }
                    }
                }
            } else if (subMode == CustomMedia.CUSTOM_MODE_FOLDER_SHUFFLE || FOLDER_SHUFFLE_WALL_KEY == style) {
                val folderBmp = CustomMedia.getNextShuffledFolderBitmap(this, CustomMedia.SCOPE_CLASSIC, 1920, 1080, true)
                if (folderBmp != null && !folderBmp.isRecycled) {
                    val copy = folderBmp.copy(Bitmap.Config.ARGB_8888, true)
                    return bakeShade(copy)
                }
            } else {
                val custom = CustomMedia.getCustomClassicWallpaper(this)
                if (custom != null && !custom.isRecycled) {
                    val copy = custom.copy(Bitmap.Config.ARGB_8888, true)
                    return bakeShade(copy)
                }
            }
        }
        if (FOLDER_SHUFFLE_WALL_KEY == style) {
            val folderBmp = CustomMedia.getNextShuffledFolderBitmap(this, CustomMedia.SCOPE_CLASSIC, 1920, 1080, true)
            if (folderBmp != null && !folderBmp.isRecycled) {
                val copy = folderBmp.copy(Bitmap.Config.ARGB_8888, true)
                return bakeShade(copy)
            }
        }
        if (CUSTOM_WALL_KEY == style) {
            val custom = CustomMedia.getCustomClassicWallpaper(this)
            if (custom != null && !custom.isRecycled) {
                val copy = custom.copy(Bitmap.Config.ARGB_8888, true)
                return bakeShade(copy)
            }
        }
        if (style.startsWith("photo:")) {
            val ph = Scenes.loadAssetBitmap(this, "backgrounds/${style.substring(6)}", 1280, 720)
            if (ph != null) {
                val copy = ph.copy(Bitmap.Config.ARGB_8888, true)
                if (copy !== ph) ph.recycle()
                return bakeShade(copy)
            }
        }
        return bakeShade(makeWallpaperBase(style))
    }

    internal fun tvosCard(e: AppEntry): Bitmap {
        val w = 360
        val h = 216
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        val settings = TV_SETTINGS == e.pkg
        val playStore = "com.android.vending" == e.pkg
        val spotify = "com.spotify.tv.android" == e.pkg || "com.spotify.music" == e.pkg
        val top: Int
        val bottom: Int
        when {
            settings -> {
                top = 0xFFE9E9EE.toInt()
                bottom = 0xFFAFAFB8.toInt()
            }
            playStore -> {
                top = Color.WHITE
                bottom = 0xFFF2F2F7.toInt()
            }
            spotify -> {
                top = 0xFF1E1E22.toInt()
                bottom = 0xFF121214.toInt()
            }
            else -> {
                val hsv = FloatArray(3)
                Color.colorToHSV(e.color, hsv)
                val sat = if (hsv[1] < 0.15f) 0.12f else 0.7f
                top = Color.HSVToColor(floatArrayOf(hsv[0], sat * 0.85f, 0.92f))
                bottom = Color.HSVToColor(
                    floatArrayOf(
                        (hsv[0] + 8f) % 360f,
                        Math.min(1f, sat * 1.15f),
                        if (sat < 0.2f) 0.42f else 0.68f
                    )
                )
            }
        }
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null

        if (settings) {
            drawGear(c, w / 2f, h / 2f, h * 0.27f, 0xFF4A4A52.toInt(), 0xFFD2D2D9.toInt())
            return b
        }
        if (playStore) {
            val icon = e.icon
            if (Build.VERSION.SDK_INT >= 26 && icon is AdaptiveIconDrawable) {
                val fg = icon.foreground
                if (fg != null) {
                    val sz = (h * 0.82f).toInt()
                    val old = fg.copyBounds()
                    fg.setBounds((w - sz) / 2, (h - sz) / 2, (w + sz) / 2, (h + sz) / 2)
                    fg.draw(c)
                    fg.bounds = old
                    return b
                }
            }
            if (icon != null) {
                val sz = (h * 0.50f).toInt()
                val old = icon.copyBounds()
                icon.setBounds((w - sz) / 2, (h - sz) / 2, (w + sz) / 2, (h + sz) / 2)
                icon.draw(c)
                icon.bounds = old
            }
            return b
        }
        if (spotify) {
            val spLogo = Scenes.loadAssetBitmap(this, "app-logos/com.spotify.tv.android.png", 192, 192)
            if (spLogo != null) {
                val sz = (h * 0.54f).toInt()
                val left = (w - sz) / 2f
                val topY = (h - sz) / 2f
                c.save()
                val oval = Path()
                oval.addOval(left, topY, left + sz, topY + sz, Path.Direction.CW)
                c.clipPath(oval)
                c.drawBitmap(
                    spLogo,
                    null,
                    RectF(left, topY, left + sz, topY + sz),
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                )
                c.restore()
                spLogo.recycle()
                return b
            }
        }
        val glyph = whiteGlyph(e, (h * 0.5f).toInt())
        val icon = e.icon
        if (glyph != null) {
            val sp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            sp.colorFilter = PorterDuffColorFilter(0x38000000, PorterDuff.Mode.SRC_IN)
            sp.maskFilter = BlurMaskFilter(h * 0.025f, BlurMaskFilter.Blur.NORMAL)
            val x = (w - glyph.width) / 2f
            val y = (h - glyph.height) / 2f
            c.drawBitmap(glyph.extractAlpha(), x, y + h * 0.015f, sp)
            c.drawBitmap(glyph, x, y, Paint(Paint.FILTER_BITMAP_FLAG))
        } else if (icon != null) {
            val sz = (h * 0.46f).toInt()
            val old = icon.copyBounds()
            icon.setBounds((w - sz) / 2, (h - sz) / 2, (w + sz) / 2, (h + sz) / 2)
            icon.draw(c)
            icon.bounds = old
        }
        return b
    }

    internal fun whiteGlyph(e: AppEntry, size: Int): Bitmap? {
        var d: Drawable = e.icon ?: return null
        var zoom = 1f
        if (Build.VERSION.SDK_INT >= 26 && d is AdaptiveIconDrawable) {
            val fg = d.foreground
            if (fg != null) {
                d = fg
                zoom = 1.5f
            }
        }
        val big = Math.round(size * zoom)
        val full = Bitmap.createBitmap(big, big, Bitmap.Config.ARGB_8888)
        val old = d.copyBounds()
        d.setBounds(0, 0, big, big)
        d.draw(Canvas(full))
        d.bounds = old
        val g = Bitmap.createBitmap(full, (big - size) / 2, (big - size) / 2, size, size)
        val px = IntArray(size * size)
        g.getPixels(px, 0, size, 0, 0, size, size)
        var solid = 0
        for (v in px) if (Color.alpha(v) > 128) solid++
        if (solid > px.size * 0.6f || solid < px.size * 0.02f) return null
        for (i in px.indices) px[i] = (Color.alpha(px[i]) shl 24) or 0xFFFFFF
        val out = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
        if (g !== full) g.recycle()
        full.recycle()
        return out
    }

    internal fun hasDock(): Boolean = !folderMode

    internal fun dockGapBelow(): Int = dp(20)

    internal fun dockBackground(): Drawable {
        val dockRad = Math.max(dp(24).toFloat(), radius * 1.65f)
        val g = LiquidGlass(dockRad, 0x14FFFFFF, glassSource, screenW, screenH, unit)
        g.lens = dp(12).toFloat()
        g.rimStrength = 0.28f
        return g
    }

    internal class LiquidGlass(
        private val r: Float,
        private val baseTint: Int,
        private val backdrop: Backdrop?,
        private val screenW: Int,
        private val screenH: Int,
        private val density: Float
    ) : Drawable() {

        internal fun interface Backdrop {
            fun get(): Bitmap?
        }

        internal var lens: Float = 0f
        internal var rimStrength: Float = 1f
        private val body = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val lens1 = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()
        private val tmp = RectF()
        private val m = Matrix()
        private val loc = IntArray(2)
        private var shaderFor: Bitmap? = null
        private var shader1: android.graphics.BitmapShader? = null
        private var shader2: android.graphics.BitmapShader? = null

        private var lit: Boolean = false
        private var adaptive: Boolean = false
        private var adaptiveTint: Int = 0
        private var minBlack: Int = 0
        private var lumFor: Bitmap? = null
        private var matFor: Bitmap? = null
        private var lumX: Int = Int.MIN_VALUE
        private var lumY: Int = 0
        private var matLocX: Int = Int.MIN_VALUE
        private var matLocY: Int = Int.MIN_VALUE
        private var matBoxW: Float = -1f
        private var matBoxH: Float = -1f

        private var bakedBmp: Bitmap? = null
        private var bakedFor: Bitmap? = null
        private var bakedLocX: Int = Int.MIN_VALUE
        private var bakedLocY: Int = Int.MIN_VALUE
        private var bakedW: Float = -1f
        private var bakedH: Float = -1f
        private var bakedLit: Boolean = false
        private var bakedTint: Int = 0
        private var stableDraws: Int = 0

        init {
            fill.color = baseTint
            lens1.style = Paint.Style.STROKE
            lens1.alpha = 150
            rim.style = Paint.Style.STROKE
            rim.strokeWidth = 1.1f * density
        }

        internal fun releaseBake() {
            bakedBmp = null
            bakedFor = null
            bakedW = -1f
            bakedH = -1f
            stableDraws = 0
        }

        internal fun darker(alpha: Int): LiquidGlass {
            minBlack = alpha
            if (!lit && (backdrop == null || backdrop.get() == null)) {
                fill.color = (alpha shl 24) or 0x161822
            }
            return this
        }

        internal fun adaptive(): LiquidGlass {
            adaptive = true
            return this
        }

        internal fun setLit(lit: Boolean) {
            this.lit = lit
            fill.color = if (lit) 0x52FFFFFF else if (adaptive && adaptiveTint != 0) adaptiveTint else baseTint
            invalidateSelf()
        }

        private fun luminanceBehind(b: Bitmap): Float {
            val sx = b.width / screenW.toFloat()
            val sy = b.height / screenH.toFloat()
            val x0 = Math.max(0, ((loc[0] + box.left) * sx).toInt())
            val y0 = Math.max(0, ((loc[1] + box.top) * sy).toInt())
            val x1 = Math.min(b.width - 1, ((loc[0] + box.right) * sx).toInt())
            val y1 = Math.min(b.height - 1, ((loc[1] + box.bottom) * sy).toInt())
            if (x1 < x0 || y1 < y0) return 0.3f
            var sum = 0f
            for (j in 0 until 4) {
                val py = y0 + (y1 - y0) * j / 3
                for (i in 0 until 4) {
                    val px = b.getPixel(x0 + (x1 - x0) * i / 3, py)
                    sum += (0.2126f * Color.red(px) + 0.7152f * Color.green(px) + 0.0722f * Color.blue(px)) / 255f
                }
            }
            return sum / 16f
        }

        private fun rimA(a: Int): Int = (Math.round(a * rimStrength) shl 24) or 0xFFFFFF

        override fun onBoundsChange(b: Rect) {
            box.set(b)
            matBoxW = -1f
            releaseBake()
            val h = box.height()
            glow.shader = LinearGradient(0f, box.top, 0f, box.top + h * 0.5f, 0x1FFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            rim.shader = LinearGradient(
                box.left, box.top, box.right, box.bottom,
                intArrayOf(rimA(0xD9), rimA(0x40), rimA(0x14), rimA(0x26), rimA(0x8C)),
                floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            val l = Math.min(lens, Math.min(box.width(), box.height()) / 3f)
            lens1.strokeWidth = l
        }

        private fun place(sh: android.graphics.BitmapShader, b: Bitmap, zoom: Float) {
            m.reset()
            m.setScale(screenW / b.width.toFloat(), screenH / b.height.toFloat())
            m.postTranslate(box.left - loc[0], box.top - loc[1])
            if (zoom != 1f) m.postScale(zoom, zoom, box.centerX(), box.centerY())
            sh.setLocalMatrix(m)
        }

        override fun draw(c: Canvas) {
            val b = backdrop?.get()
            val cb = callback
            var animatingView = false
            if (cb is View) {
                cb.getLocationOnScreen(loc)
                animatingView = (cb.scaleX != 1f || cb.scaleY != 1f || cb.translationX != 0f || cb.translationY != 0f)
            }
            val cachedBaked = bakedBmp
            if (cachedBaked != null && !cachedBaked.isRecycled
                && b === bakedFor
                && box.width() == bakedW && box.height() == bakedH
                && lit == bakedLit && fill.color == bakedTint
                && Math.abs(loc[0] - bakedLocX) <= 32 && Math.abs(loc[1] - bakedLocY) <= 32
            ) {
                c.drawBitmap(cachedBaked, box.left, box.top, null)
                return
            }
            if (b != null && !b.isRecycled) {
                if (b !== shaderFor) {
                    val s1 = android.graphics.BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    shader1 = s1
                    if (!adaptive && !lowRamMode && lens > 0f) {
                        val s2 = android.graphics.BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        shader2 = s2
                        lens1.shader = s2
                    }
                    body.shader = s1
                    shaderFor = b
                    matFor = null
                }
                if (adaptive && (b !== lumFor || Math.abs(loc[0] - lumX) > 32 || Math.abs(loc[1] - lumY) > 32)) {
                    lumFor = b
                    lumX = loc[0]
                    lumY = loc[1]
                    var t = tintFor(luminanceBehind(b))
                    if (minBlack > 0) {
                        val black = (t and 0xFFFFFF) == 0
                        t = (if (black) Math.max(t ushr 24, minBlack) else minBlack) shl 24
                    }
                    if (t != adaptiveTint) {
                        adaptiveTint = t
                        if (!lit) fill.color = t
                    }
                }
                if (b !== matFor || loc[0] != matLocX || loc[1] != matLocY
                    || box.width() != matBoxW || box.height() != matBoxH
                ) {
                    matFor = b
                    matLocX = loc[0]
                    matLocY = loc[1]
                    matBoxW = box.width()
                    matBoxH = box.height()
                    shader1?.let { place(it, b, 1f) }
                    if (!adaptive && !lowRamMode && lens > 0f) {
                        shader2?.let { place(it, b, 1.04f) }
                    }
                }
            } else if (!lit && minBlack > 0) {
                fill.color = (minBlack shl 24) or 0x161822
            }

            val curTint = fill.color
            val sameState = (b === bakedFor
                    && loc[0] == bakedLocX && loc[1] == bakedLocY
                    && box.width() == bakedW && box.height() == bakedH
                    && lit == bakedLit && curTint == bakedTint)
            if (sameState) {
                val existing = bakedBmp
                if (existing != null && !existing.isRecycled) {
                    c.drawBitmap(existing, box.left, box.top, null)
                    return
                }
                if (!lowRamMode && !animatingView && stableDraws >= 1) {
                    val nowNs = System.nanoTime()
                    if (nowNs - lastBakeNs >= 14_000_000L) {
                        val bw = Math.round(box.width())
                        val bh = Math.round(box.height())
                        if (bw > 0 && bh > 0 && bw.toLong() * bh.toLong() <= 600_000L) {
                            try {
                                val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                                val bc = Canvas(bmp)
                                if (box.left != 0f || box.top != 0f) bc.translate(-box.left, -box.top)
                                drawLayers(bc, b)
                                bakedBmp = bmp
                                lastBakeNs = nowNs
                                synchronized(BAKED_INSTANCES) {
                                    BAKED_INSTANCES[this] = true
                                }
                                c.drawBitmap(bmp, box.left, box.top, null)
                                return
                            } catch (_: Throwable) {
                                bakedBmp = null
                            }
                        }
                    }
                }
                stableDraws++
            } else {
                bakedBmp = null
                bakedFor = b
                bakedLocX = loc[0]
                bakedLocY = loc[1]
                bakedW = box.width()
                bakedH = box.height()
                bakedLit = lit
                bakedTint = curTint
                stableDraws = if (animatingView) 0 else 1
            }
            drawLayers(c, b)
        }

        private fun drawLayers(c: Canvas, b: Bitmap?) {
            if (b != null && !b.isRecycled) {
                c.drawRoundRect(box, r, r, body)
                if (!adaptive && !lowRamMode && lens > 0f && shader2 != null) {
                    val w1 = lens1.strokeWidth
                    tmp.set(box.left + w1 / 2f, box.top + w1 / 2f, box.right - w1 / 2f, box.bottom - w1 / 2f)
                    c.drawRoundRect(tmp, r - w1 / 2f, r - w1 / 2f, lens1)
                }
            }
            c.drawRoundRect(box, r, r, fill)
            c.drawRoundRect(box, r, r, glow)
            val inset = rim.strokeWidth / 2f
            c.drawRoundRect(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset, r - inset, r - inset, rim)
        }

        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        companion object {
            @JvmField var lowRamMode: Boolean = false
            private val BAKED_INSTANCES: MutableMap<LiquidGlass, Boolean> =
                Collections.synchronizedMap(WeakHashMap<LiquidGlass, Boolean>())
            private var lastBakeNs: Long = 0L

            @JvmStatic
            fun clearBakedCaches() {
                synchronized(BAKED_INSTANCES) {
                    for (lg in BAKED_INSTANCES.keys) {
                        lg.releaseBake()
                    }
                    BAKED_INSTANCES.clear()
                }
            }

            @JvmStatic
            internal fun tintFor(lum: Float): Int {
                if (lum >= 0.45f) {
                    val a = Math.round(0x1F + (Math.min(lum, 0.85f) - 0.45f) / 0.4f * (0x5C - 0x1F))
                    return a shl 24
                }
                val a = Math.round((0.45f - Math.max(lum, 0.05f)) / 0.4f * 0x24)
                return (a shl 24) or 0xFFFFFF
            }
        }
    }

    internal fun roundedOutline(r: FloatArray): ViewOutlineProvider {
        return object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, r[0])
            }
        }
    }

    // ---------------------------------------------------------------- suggestions carousel

    internal fun heroLayer(): ImageView {
        val v = ImageView(this)
        v.scaleType = ImageView.ScaleType.CENTER_CROP
        v.alpha = 0f
        return v
    }

    internal fun buildHeroInfo(shelf: FrameLayout) {
        heroInfo = LinearLayout(this)
        heroInfo.orientation = LinearLayout.VERTICAL
        heroInfo.clipChildren = false
        heroInfo.clipToPadding = false
        heroInfo.alpha = 0f
        heroProvider = ImageView(this)
        heroProvider.scaleType = ImageView.ScaleType.CENTER_CROP
        heroProvider.outlineProvider = roundedOutline(floatArrayOf(dp(7).toFloat()))
        heroProvider.clipToOutline = true
        heroProvider.elevation = dp(2).toFloat()
        val pvlp = LinearLayout.LayoutParams(dp(30), dp(30))
        pvlp.bottomMargin = dp(12)
        heroInfo.addView(heroProvider, pvlp)
        heroLogo = ImageView(this)
        heroLogo.adjustViewBounds = true
        heroLogo.scaleType = ImageView.ScaleType.FIT_START
        heroLogo.maxWidth = dp(260)
        heroLogo.maxHeight = dp(90)
        heroInfo.addView(heroLogo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        heroTitle = text(36f, Ui.font(this, "display"), 1f)
        heroTitle.letterSpacing = -0.02f
        heroTitle.includeFontPadding = false
        heroTitle.maxLines = 2
        heroTitle.ellipsize = TextUtils.TruncateAt.END
        heroInfo.addView(heroTitle, LinearLayout.LayoutParams(dp(420), ViewGroup.LayoutParams.WRAP_CONTENT))
        heroMeta = text(12.5f, Ui.font(this, "medium"), 0.8f)
        val mlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        mlp.topMargin = dp(10)
        heroInfo.addView(heroMeta, mlp)
        heroOverview = text(12.5f, Ui.font(this, "regular"), 0.8f)
        heroOverview.maxLines = 2
        heroOverview.ellipsize = TextUtils.TruncateAt.END
        heroOverview.setLineSpacing(0f, 1.15f)
        val olp = LinearLayout.LayoutParams(dp(380), ViewGroup.LayoutParams.WRAP_CONTENT)
        olp.topMargin = dp(6)
        heroInfo.addView(heroOverview, olp)
        heroButton = LinearLayout(this)
        heroButton.orientation = LinearLayout.HORIZONTAL
        heroButton.gravity = Gravity.CENTER_VERTICAL
        heroButton.setPadding(dp(18), 0, dp(20), 0)
        heroBtnBg = GradientDrawable()
        heroBtnBg.cornerRadius = dp(16).toFloat()
        heroBtnBg.setColor(0x47FFFFFF)
        heroButton.background = heroBtnBg
        heroBtnText = text(13f, Ui.font(this, "semibold"), 1f)
        heroBtnText.setShadowLayer(0f, 0f, 0f, 0)
        heroButton.addView(heroBtnText)
        heroBtnIcon = ImageView(this)
        heroBtnIcon.scaleType = ImageView.ScaleType.CENTER_CROP
        heroBtnIcon.outlineProvider = roundedOutline(floatArrayOf(dp(5).toFloat()))
        heroBtnIcon.clipToOutline = true
        val iclp = LinearLayout.LayoutParams(dp(22), dp(22))
        iclp.leftMargin = dp(9)
        heroButton.addView(heroBtnIcon, iclp)
        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.clipChildren = false
        btnRow.addView(heroButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)))
        heroRemove = text(13f, Ui.font(this, "semibold"), 1f)
        heroRemove.setShadowLayer(0f, 0f, 0f, 0)
        heroRemove.text = "\u2715  ${I18n.resourceString(this, R.string.text_remove_8d75c6)}"
        heroRemove.gravity = Gravity.CENTER
        heroRemove.setPadding(dp(16), 0, dp(18), 0)
        heroRemoveBg = GradientDrawable()
        heroRemoveBg.cornerRadius = dp(16).toFloat()
        heroRemoveBg.setColor(0x47FFFFFF)
        heroRemove.background = heroRemoveBg
        heroRemove.visibility = View.GONE
        val rlp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
        rlp2.leftMargin = dp(10)
        btnRow.addView(heroRemove, rlp2)
        val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
        blp.topMargin = dp(14)
        heroInfo.addView(btnRow, blp)
        heroOverview.alpha = 0f
        heroButton.alpha = 0f
        heroOverview.visibility = View.GONE
        heroButton.visibility = View.GONE
        val ilp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START
        )
        val room = dp(12)
        heroInfo.setPadding(room, room, room, room)
        ilp.leftMargin = side - room
        ilp.bottomMargin = dp(40) - room
        root.addView(heroInfo, ilp)
        heroInfo.translationY = heroInfoRestY()

        heroDots = LinearLayout(this)
        heroDots.orientation = LinearLayout.HORIZONTAL
        heroDots.alpha = 0f
        val dlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        )
        dlp.bottomMargin = dp(22)
        root.addView(heroDots, dlp)
        heroDots.translationY = heroDotsRestY()

        heroStrip = LinearLayout(this)
        heroStrip.orientation = LinearLayout.HORIZONTAL
        heroStrip.clipChildren = false
        heroStrip.clipToPadding = false
        heroStrip.visibility = View.GONE
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(64))
        slp.topMargin = dp(16)
        heroInfo.addView(heroStrip, slp)

        shelfEmpty = text(15f, Ui.font(this, "medium"), 0f)
        shelfEmpty.gravity = Gravity.CENTER
        val elp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        )
        shelf.addView(shelfEmpty, elp)

        buildSwitcher()

        shelf.isFocusable = false
        shelf.setOnFocusChangeListener { _, has -> heroFocused(has) }
    }

    internal fun bakeScrims(src: Bitmap?): Bitmap? {
        if (src == null) return null
        val b = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true)
        if (b !== src) src.recycle()
        val w = b.width
        val h = b.height
        val c = Canvas(b)
        val p = Paint(Paint.DITHER_FLAG)
        p.shader = LinearGradient(
            0f, 0f, w * 0.75f, 0f,
            intArrayOf(0xCC000000.toInt(), 0x66000000, 0x00000000),
            null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w * 0.75f, h.toFloat(), p)
        p.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(0x14000000, 0x40000000, 0xB3000000.toInt()),
            null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        topShade(c, w, h)
        return b
    }

    internal fun bakeNews(src: Bitmap?): Bitmap? {
        if (src == null) return null
        val tw = Math.min(1280, screenW)
        val th = tw * screenH / screenW
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        val tiny = Bitmap.createScaledBitmap(src, 32, Math.max(1, 32 * src.height / src.width), true)
        c.drawBitmap(tiny, null, RectF(0f, 0f, tw.toFloat(), th.toFloat()), p)
        tiny.recycle()
        c.drawColor(0xB30B0B10.toInt())
        val dst = RectF(tw * 0.4f, 0f, tw.toFloat(), th.toFloat())
        val scale = Math.max(dst.width() / src.width, dst.height() / src.height)
        val sw = dst.width() / scale
        val sh = dst.height() / scale
        val from = Rect(
            ((src.width - sw) / 2).toInt(),
            ((src.height - sh) / 2).toInt(),
            ((src.width + sw) / 2).toInt(),
            ((src.height + sh) / 2).toInt()
        )
        val layer = c.saveLayer(dst, null)
        c.drawBitmap(src, from, dst, p)
        val mask = Paint()
        mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        mask.shader = LinearGradient(
            dst.left, 0f, dst.left + dst.width() * 0.35f, 0f,
            0x00000000, 0xFF000000.toInt(), Shader.TileMode.CLAMP
        )
        c.drawRect(dst, mask)
        c.restoreToCount(layer)
        src.recycle()
        p.shader = LinearGradient(
            0f, 0f, tw * 0.62f, 0f,
            intArrayOf(0xF20B0B10.toInt(), 0xD90B0B10.toInt(), 0x000B0B10),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, tw * 0.62f, th.toFloat(), p)
        p.shader = LinearGradient(
            0f, 0f, 0f, th.toFloat(),
            intArrayOf(0x00000000, 0x26000000, 0xB3000000.toInt()),
            null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, tw.toFloat(), th.toFloat(), p)
        topShade(c, tw, th)
        return out
    }

    internal fun heroInfoRestY(): Float = -(screenH - shelfH) + dp(40) - dp(36).toFloat()

    internal fun heroDotsRestY(): Float = -(screenH - shelfH) + dp(22) - dp(12).toFloat()

    internal fun buildSwitcher() {
        shelfMode = Profiles.homePrefs(this).getString("shelf_mode", "suggest") ?: "suggest"
        switcher = LinearLayout(this)
        switcher.orientation = LinearLayout.HORIZONTAL
        switcher.gravity = Gravity.CENTER_VERTICAL
        val h = dp(30)
        switcher.setPadding(dp(3), 0, dp(3), 0)
        val g = LiquidGlass(h / 2f, 0x1F000000, glassSource, screenW, screenH, unit).adaptive()
        g.rimStrength = 0.6f
        g.lens = dp(5).toFloat()
        switcher.background = g
        switcher.isFocusable = true
        tabSuggestBg = GradientDrawable()
        tabContinueBg = GradientDrawable()
        tabSuggest = tab(I18n.resourceString(this, R.string.text_suggestions), tabSuggestBg)
        tabContinue = tab(I18n.resourceString(this, R.string.text_continue_watching), tabContinueBg)
        switcher.addView(tabSuggest, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h - dp(6)))
        switcher.addView(tabContinue, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h - dp(6)))
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, h, Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        lp.topMargin = dp(26)
        root.addView(switcher, lp)
        switcher.setOnFocusChangeListener { v, has ->
            styleTabs()
            val targetScale = if (has) 1.08f else 1f
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(200).setInterpolator(LIFT).start()
            }
            if (has) setHeroShown(!heroItems.isEmpty())
        }
        styleTabs()
    }

    internal fun tab(label: String, bg: GradientDrawable): TextView {
        val t = text(12.5f, Ui.font(this, "medium"), 1f)
        t.text = label
        t.setShadowLayer(0f, 0f, 0f, 0)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(14), 0, dp(14), 0)
        bg.cornerRadius = dp(12).toFloat()
        t.background = bg
        return t
    }

    internal fun styleTabs() {
        val focused = switcher.isFocused
        val sug = "continue" != shelfMode
        val on = if (sug) tabSuggest else tabContinue
        val off = if (sug) tabContinue else tabSuggest
        val onBg = if (sug) tabSuggestBg else tabContinueBg
        val offBg = if (sug) tabContinueBg else tabSuggestBg
        onBg.setColor(if (focused) Color.WHITE else 0x33FFFFFF)
        on.setTextColor(if (focused) 0xFF111114.toInt() else Color.WHITE)
        offBg.setColor(Color.TRANSPARENT)
        off.setTextColor(0xB3FFFFFF.toInt())
    }

    @JvmName("applyShelfMode")
    internal fun setShelfMode(mode: String) {
        if (mode == shelfMode) return
        shelfMode = mode
        Profiles.homePrefs(this).edit().putString("shelf_mode", mode).apply()
        styleTabs()
        heroItems = ArrayList()
        heroIndex = 0
        heroVersion = -1
        heroFront.setImageDrawable(null)
        heroBack.setImageDrawable(null)
        setHeroShown(false)
        loadHero()
    }

    internal fun cwEnabled(): Boolean = Profiles.homePrefs(this).getBoolean("cw_enabled", false)

    internal fun tabsShown(): Boolean = false

    internal fun applyTabs() {
        if (!::switcher.isInitialized) return
        if ("suggest" != shelfMode) setShelfMode("suggest")
        val show = tabsShown()
        if (!show && switcher.isFocused) ccButton.requestFocus()
        switcher.visibility = if (show) View.VISIBLE else View.GONE
    }

    internal fun focusBelowStatus() {
        val dashBox = classicDashboardBox
        val cwBox = classicCwBox
        if (::switcher.isInitialized && switcher.visibility == View.VISIBLE) {
            switcher.requestFocus()
        } else if (!folderMode && dashBox != null && dashBox.visibility == View.VISIBLE && classicDashboardCards.isNotEmpty()) {
            focusRememberedClassicDashboardCard()
        } else if (!folderMode && cwBox != null && cwBox.visibility == View.VISIBLE && classicCwCards.isNotEmpty()) {
            classicCwCards[0].requestFocus()
        } else if (shelfView.isFocusable && !folderMode) {
            heroRequested = true
            shelfView.requestFocus()
        } else {
            focusPinnedOrDock(COLS)
        }
    }

    internal fun focusTop() {
        val cwx = classicWeatherButton
        if (::switcher.isInitialized && switcher.visibility == View.VISIBLE) {
            switcher.requestFocus()
        } else if (cwx != null && cwx.visibility == View.VISIBLE) {
            cwx.requestFocus()
        } else {
            ccButton.requestFocus()
        }
    }

    internal fun continueMode(): Boolean = "continue" == shelfMode

    internal fun loadHero() {
        if (::shelfEmpty.isInitialized) shelfEmpty.alpha = 0f
        heroItems = ArrayList()
        if (::shelfView.isInitialized) shelfView.isFocusable = false
        setHeroShown(false)
        activeClassicCwPkg = null
        if (!Scenes.isScenesLook(this)) {
            syncClassicTopShelfForIndex(focusedIndex)
        }
    }

    internal fun updateEmpty() {
        val show = continueMode() && heroItems.isEmpty() && !folderMode
        if (show) {
            shelfEmpty.text = when {
                MediaWatchService.granted(this) ->
                    I18n.resourceString(this, R.string.text_shows_and_movies_you_play_will_appear_he)
                !Perms.listenerSupported(this) ->
                    I18n.resourceString(this, R.string.text_continue_watching_isn_t_available_on_thi)
                else ->
                    I18n.resourceString(this, R.string.text_to_see_what_you_watch_here_allow_it_in_s)
            }
        }
        shelfEmpty.animate().alpha(if (show) 0.75f else 0f).setDuration(250).start()
    }

    @JvmName("applyHeroItems")
    internal fun setHeroItems(itemsList: List<Suggestions.Item>) {
        var items = itemsList
        val curTitle = if (heroItems.isEmpty()) null else heroItems[Math.min(heroIndex, heroItems.size - 1)].title
        val same = curTitle != null && heroFront.drawable != null
        if (items.size > 24) items = ArrayList(items.subList(0, 24))
        heroItems = items
        var keep = 0
        for (i in items.indices) if (curTitle != null && items[i].title == curTitle) keep = i
        heroIndex = keep
        shelfView.isFocusable = !items.isEmpty()
        heroDots.removeAllViews()
        for (i in items.indices) {
            if (i >= items.size || items.size <= 1 || continueMode()) break
            val d = View(this)
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor(Color.WHITE)
            d.background = g
            val lp = LinearLayout.LayoutParams(dp(5), dp(5))
            lp.rightMargin = dp(5)
            heroDots.addView(d, lp)
        }
        buildStrip(items)
        if (items.isEmpty()) {
            setHeroShown(false)
            return
        }
        val f = currentFocus
        val i = tiles.indexOf(f)
        val dock = f === shelfView || (hasDock() && i >= 0 && i < COLS)
        setHeroShown(dock)
        if (!(same && items[keep].title == curTitle)) showHero(keep, 0)
        else for (j in 0 until heroDots.childCount) heroDots.getChildAt(j).alpha = if (j == keep) 1f else 0.35f
        val pre = items
        io.execute {
            for (it in pre) {
                Suggestions.image(this, it.backdrop, "w1280", 64)
                Suggestions.logoFor(this, it)
            }
        }
    }

    @JvmName("applyHeroShown")
    internal fun setHeroShown(showFlag: Boolean) {
        val show = showFlag && !heroItems.isEmpty() && !folderMode
        if (show == heroShown) return
        heroShown = show
        glassBg = if (show && heroBlur != null) heroBlur else wallBlur
        invalidateGlass()
        val a = if (show) 1f else 0f
        if (show) {
            heroFront.visibility = View.VISIBLE
        } else {
            wallView.visibility = View.VISIBLE
        }
        val dur = if (show) 360L else 220L
        heroFront.animate().alpha(a).setDuration(dur).withEndAction {
            if (heroShown && heroFront.alpha >= 1f) {
                wallView.visibility = View.INVISIBLE
            } else if (!heroShown && heroFront.alpha <= 0f) {
                heroFront.visibility = View.GONE
                heroBack.visibility = View.GONE
            }
        }.start()
        heroScrim.visibility = View.GONE

        heroInfo.animate().alpha(a).setDuration(dur).start()
        heroDots.animate().alpha(a).setDuration(dur).start()
        chevron.animate().alpha(1f - a).setDuration(dur).start()
        heroBack.animate().alpha(0f).setDuration(dur).start()
        handler.removeCallbacks(heroAdvance)
        if (show) scheduleAdvance()
    }

    internal fun scheduleAdvance() {
        handler.removeCallbacks(heroAdvance)
        if (continueMode()) return
        var sec = Suggestions.advanceSeconds(this)
        if (sec > 0 && heroIsNews()) sec = Math.max(sec, 15)
        if (sec > 0 && heroShown && resumed) handler.postDelayed(heroAdvance, sec * 1000L)
    }

    internal fun heroStep(dir: Int, user: Boolean) {
        if (heroItems.size < 2) return
        showHero((heroIndex + dir + heroItems.size) % heroItems.size, dir)
        if (!user || !shelfView.hasFocus()) scheduleAdvance()
    }

    internal fun showHero(index: Int, dir: Int) {
        heroIndex = index
        val it = heroItems[index]
        for (i in 0 until heroDots.childCount) {
            heroDots.getChildAt(i).animate().alpha(if (i == index) 1f else 0.35f).setDuration(250).start()
        }
        val want = index
        io.execute {
            val raw = Suggestions.image(this, it.backdrop, "w1280", Math.min(1280, screenW))
            val bd = if ("news" == it.type) bakeNews(raw) else bakeScrims(raw)
            val bdBlur = Ui.glassBackdrop(bd, 160, 90)
            val logoPath = Suggestions.logoFor(this, it)
            val logo = if (logoPath.isNullOrEmpty()) null else Suggestions.image(this, logoPath, "w500", 500)
            handler.post {
                if (heroIndex != want || heroItems.isEmpty()) return@post
                applyHeroInfo(it, logo, dir)
                if (bd != null) crossfadeHero(bd, dir)
                if (bdBlur != null) {
                    heroBlur = bdBlur
                    if (heroShown) {
                        glassBg = heroBlur
                        invalidateGlass()
                    }
                }
            }
        }
    }

    internal fun applyHeroInfo(it: Suggestions.Item, logo: Bitmap?, dir: Int) {
        val news = "news" == it.type
        if (removeSelected) selectRemove(false)
        heroRemove.visibility = if (!it.pkg.isEmpty() && shelfView.isFocused) View.VISIBLE else View.GONE
        if (shelfView.isFocused) {
            heroButton.visibility = if (news) View.GONE else View.VISIBLE
            if (!news) heroButton.alpha = 1f
        }
        Ui.textSize(heroTitle, if (news) 26f else 36f)
        heroTitle.maxLines = if (news) 4 else 2
        if (!news) {
            heroOverview.maxLines = 2
            Ui.textSize(heroOverview, 12.5f)
            if (!shelfView.isFocused) {
                heroOverview.animate().cancel()
                heroOverview.alpha = 0f
                heroOverview.visibility = View.GONE
            }
        }
        heroTitle.text = it.title
        heroTitle.visibility = View.VISIBLE
        heroLogo.setImageDrawable(null)
        heroLogo.visibility = View.GONE
        selectStrip(heroIndex)
        if (!it.pkg.isEmpty()) {
            val meta = ArrayList<String>()
            meta.add(appLabel(it.pkg))
            if (it.remainingMin > 0) {
                meta.add(
                    if (it.remainingMin >= 60) {
                        I18n.resourceString(this, R.string.remaining_hours_minutes, it.remainingMin / 60, it.remainingMin % 60)
                    } else {
                        I18n.resourceString(this, R.string.remaining_minutes, it.remainingMin)
                    }
                )
            }
            heroMeta.text = TextUtils.join("  \u00B7  ", meta)
            heroOverview.text = it.overview
            heroBtnText.text = "\u25B6  ${I18n.resourceString(this, R.string.text_resume_06852b)}"
            try {
                heroProvider.setImageDrawable(packageManager.getApplicationIcon(it.pkg))
                heroProvider.visibility = View.VISIBLE
            } catch (_: PackageManager.NameNotFoundException) {
                heroProvider.visibility = View.GONE
            }
            heroBtnIcon.visibility = View.GONE
            if (heroShown && dir != 0) {
                heroInfo.animate().cancel()
                heroInfo.alpha = 0f
                heroInfo.translationX = dp(28) * dir.toFloat()
                heroInfo.animate().withLayer().alpha(1f).translationX(0f).setDuration(520).setInterpolator(EASE).start()
            }
            return
        }
        if ("news" == it.type) {
            val age = News.age(this, it.published)
            heroMeta.text = it.genres + (if (age.isEmpty()) "" else "  \u00B7  $age")
            heroOverview.text = it.overview
            heroOverview.maxLines = 4
            Ui.textSize(heroOverview, 13.5f)
            heroOverview.animate().cancel()
            heroOverview.visibility = if (it.overview.isNullOrEmpty()) View.GONE else View.VISIBLE
            heroOverview.alpha = 0.85f
            heroProvider.visibility = View.GONE
            heroBtnIcon.visibility = View.GONE
            if (heroShown && dir != 0) {
                heroInfo.animate().cancel()
                heroInfo.alpha = 0f
                heroInfo.translationX = dp(28) * dir.toFloat()
                heroInfo.animate().withLayer().alpha(1f).translationX(0f).setDuration(520).setInterpolator(EASE).start()
            }
            return
        }
        val meta = ArrayList<String>()
        if (!it.year.isNullOrEmpty()) meta.add(it.year!!)
        meta.add(if (it.type == "tv") "Series" else "Movie")
        if (!it.genres.isEmpty()) meta.add(it.genres)
        if (it.rating > 0) meta.add(String.format(Locale.US, "\u2605 %.1f", it.rating))
        heroMeta.text = meta.joinToString("  \u00B7  ")
        heroOverview.text = it.overview
        val p = it.provider(this)
        heroBtnText.text = if (p != null && !Suggestions.installed(this, p.pkg)) {
            I18n.resourceString(this, R.string.text_get)
        } else {
            "\u25B6  ${I18n.resourceString(this, R.string.text_open_55abf9)}"
        }
        val iconRes = if (p == null) 0 else resources.getIdentifier("provider_${p.jwShort}", "drawable", packageName)
        heroProvider.setImageResource(iconRes)
        heroProvider.visibility = if (iconRes == 0) View.GONE else View.VISIBLE
        heroBtnIcon.visibility = View.GONE
        if (logo != null) {
            heroLogo.setImageBitmap(logo)
            heroLogo.visibility = View.VISIBLE
            heroTitle.visibility = View.GONE
        }
        if (heroShown && dir != 0) {
            heroInfo.animate().cancel()
            heroInfo.alpha = 0f
            heroInfo.translationX = dp(28) * dir.toFloat()
            heroInfo.animate().withLayer().alpha(1f).translationX(0f).setDuration(520).setInterpolator(EASE).start()
        }
    }

    internal fun crossfadeHero(bd: Bitmap, dir: Int) {
        val next = heroBack
        heroBack = heroFront
        heroFront = next
        val old = heroBack
        next.animate().cancel()
        next.setImageBitmap(bd)
        val target = if (heroShown) 1f else 0f
        if (dir == 0 || !heroShown) {
            next.translationX = 0f
            next.alpha = target
            old.alpha = 0f
            return
        }
        next.translationX = screenW * 0.12f * dir
        next.alpha = 0f
        next.animate().translationX(0f).alpha(1f).setDuration(650).setInterpolator(EASE).start()
        old.animate().cancel()
        old.animate().translationX(-screenW * 0.06f * dir).alpha(0f).setDuration(650)
            .setInterpolator(EASE).withEndAction { old.translationX = 0f }.start()
    }

    internal fun buildClassicShelfOverlays(shelf: FrameLayout) {
        val cwBox = LinearLayout(this)
        cwBox.orientation = LinearLayout.VERTICAL
        cwBox.clipChildren = false
        cwBox.clipToPadding = false
        cwBox.visibility = View.GONE
        cwBox.alpha = 0f

        val cwHeader = text(12f, Ui.font(this, "semibold"), 0.88f)
        cwHeader.text = I18n.resourceString(this, R.string.text_continue_watching_5df929)
        cwHeader.letterSpacing = 0.01f
        cwHeader.setShadowLayer(dp(8).toFloat(), 0f, dp(2).toFloat(), 0xCC000000.toInt())
        val hlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        hlp.leftMargin = dp(14)
        hlp.bottomMargin = dp(4)
        cwBox.addView(cwHeader, hlp)
        classicCwHeader = cwHeader

        val cwScroll = object : HorizontalScrollView(this) {
            override fun executeKeyEvent(event: KeyEvent): Boolean = false
        }
        cwScroll.isHorizontalScrollBarEnabled = false
        cwScroll.overScrollMode = View.OVER_SCROLL_NEVER
        cwScroll.clipChildren = false
        cwScroll.clipToPadding = false
        classicCwScroll = cwScroll

        val cwRow = LinearLayout(this)
        cwRow.orientation = LinearLayout.HORIZONTAL
        cwRow.clipChildren = false
        cwRow.clipToPadding = false
        val padH = dp(14)
        val padTop = dp(10)
        val padBot = dp(16)
        cwRow.setPadding(padH, padTop, side, padBot)
        cwScroll.addView(cwRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        cwBox.addView(cwScroll, LinearLayout.LayoutParams(screenW - (side - padH), ViewGroup.LayoutParams.WRAP_CONTENT))
        classicCwRow = cwRow

        val wlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START
        )
        wlp.leftMargin = side - padH
        wlp.bottomMargin = dp(14)
        shelf.addView(cwBox, wlp)
        classicCwBox = cwBox

        if (!Scenes.isScenesLook(this)) {
            rebuildClassicDashboardBox(shelf)
        }
    }

    internal fun rebuildClassicDashboardBox(shelf: FrameLayout) {
        classicDashboardBox?.let { shelf.removeView(it) }
        val dashBox = HomeDashboard.buildRow(this, unit, screenW, side, classicDashboardCards, glassSource)
        for (i in classicDashboardCards.indices) {
            val cardIdx = i
            val card = classicDashboardCards[i]
            val prev = card.onFocusChangeListener
            card.setOnFocusChangeListener { v, has ->
                if (has) focusedClassicDashboardIdx = cardIdx
                prev?.onFocusChange(v, has)
            }
        }
        if (focusedClassicDashboardIdx >= classicDashboardCards.size) {
            focusedClassicDashboardIdx = Math.max(0, classicDashboardCards.size - 1)
        }
        dashBox.visibility = View.GONE
        dashBox.alpha = 0f
        val dlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START
        )
        dlp.bottomMargin = dp(16)
        shelf.addView(dashBox, dlp)
        classicDashboardBox = dashBox
    }

    internal fun focusRememberedClassicDashboardCard() {
        if (classicDashboardCards.isEmpty()) return
        val idx = Math.max(0, Math.min(focusedClassicDashboardIdx, classicDashboardCards.size - 1))
        focusedClassicDashboardIdx = idx
        val target = classicDashboardCards[idx]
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

    internal fun refreshClassicDashboard() {
        if (::shelfView.isInitialized) {
            rebuildClassicDashboardBox(shelfView)
            syncClassicTopShelfForIndex(focusedIndex)
        }
    }

    internal fun onClassicNonAppFocused() {
        if (Scenes.isScenesLook(this) || folderMode) return
        activeClassicCwPkg = null
        hideClassicCw()
        showClassicDashboard()
    }

    internal fun syncClassicTopShelfForIndex(index: Int) {
        if (Scenes.isScenesLook(this) || folderMode) {
            activeClassicCwPkg = null
            hideClassicCw()
            hideClassicDashboard()
            return
        }
        if (statusFocused() || (::weatherCard.isInitialized && weatherCard.isFocused)) {
            onClassicNonAppFocused()
            return
        }
        if (index >= Math.max(1, currentDockCols)) {
            activeClassicCwPkg = null
            hideClassicCw()
            if (HomeDashboard.isShowWhenNoCw(this)) {
                showClassicDashboard()
            } else {
                hideClassicDashboard()
            }
            return
        }
        val a = if (index >= 0 && index < shown.size) shown[index] else null
        if (a == null || isSettings(a) || FOLDER_KEY == a.key || INPUTS_KEY == a.key || a.pkg.isNullOrEmpty()) {
            onClassicNonAppFocused()
            return
        }
        if (!cwEnabled()) {
            activeClassicCwPkg = null
            hideClassicCw()
            if (HomeDashboard.isShowWhenNoCw(this)) {
                showClassicDashboard()
            } else {
                hideClassicDashboard()
            }
            return
        }
        showClassicCwForPackage(a.pkg!!)
    }

    internal fun showClassicDashboard() {
        val dashBox = classicDashboardBox
        if (!HomeDashboard.isAnyEnabled(this) || folderMode) {
            hideClassicDashboard()
            return
        }
        if ((dashBox == null || classicDashboardCards.isEmpty()) && ::shelfView.isInitialized) {
            rebuildClassicDashboardBox(shelfView)
        }
        val targetBox = classicDashboardBox ?: return
        if (classicDashboardCards.isEmpty()) return
        targetBox.animate().cancel()
        if (targetBox.visibility != View.VISIBLE) {
            targetBox.visibility = View.VISIBLE
            targetBox.alpha = 0f
            targetBox.translationY = dp(8).toFloat()
        }
        targetBox.animate().alpha(1f).translationY(0f).setDuration(210).setInterpolator(EASE).start()
    }

    internal fun hideClassicDashboard() {
        val dashBox = classicDashboardBox ?: return
        if (dashBox.visibility != View.VISIBLE) return
        dashBox.animate().cancel()
        dashBox.alpha = 0f
        dashBox.visibility = View.GONE
    }

    internal fun hideClassicCw() {
        classicCwLoadGen++
        val cwBox = classicCwBox ?: return
        if (cwBox.visibility != View.VISIBLE) return
        cwBox.animate().cancel()
        cwBox.alpha = 0f
        cwBox.visibility = View.GONE
    }

    internal fun showClassicCwForPackage(pkg: String) {
        val sh = sceneHome
        val cwBox = classicCwBox
        val cwRow = classicCwRow
        if (sh == null || cwBox == null || cwRow == null || pkg.isEmpty()) {
            hideClassicCw()
            if (HomeDashboard.isShowWhenNoCw(this)) showClassicDashboard()
            else hideClassicDashboard()
            return
        }
        if (!cwEnabled()) {
            activeClassicCwPkg = null
            hideClassicCw()
            if (HomeDashboard.isShowWhenNoCw(this)) showClassicDashboard()
            else hideClassicDashboard()
            return
        }
        if (pkg == activeClassicCwPkg && cwBox.visibility == View.VISIBLE && classicCwCards.isNotEmpty()) {
            hideClassicDashboard()
            return
        }
        if (!HomeDashboard.isShowWhenNoCw(this)) {
            hideClassicDashboard()
        }
        activeClassicCwPkg = pkg
        val gen = ++classicCwLoadGen
        io.execute {
            val list = sh.loadWatchCardsForPackage(pkg)
            handler.post {
                if (gen != classicCwLoadGen || pkg != activeClassicCwPkg || folderMode || Scenes.isScenesLook(this)) {
                    return@post
                }
                val restoreSlot = pendingClassicCwFocusSlot
                pendingClassicCwFocusSlot = -1
                cwRow.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                cwRow.removeAllViews()
                classicCwCards.clear()
                if (list.isEmpty()) {
                    cwRow.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                    cwBox.animate().cancel()
                    cwBox.alpha = 0f
                    cwBox.visibility = View.GONE
                    if (HomeDashboard.isShowWhenNoCw(this)) {
                        showClassicDashboard()
                    } else {
                        hideClassicDashboard()
                    }
                    if (restoreSlot >= 0) {
                        focusIndex(focusedIndex)
                    }
                    return@post
                }
                hideClassicDashboard()
                classicCwHeader?.text = I18n.resourceString(this, R.string.text_continue_watching_5df929)
                val cardW = dp(SceneHome.SHELF_CARD_W_DP)
                val cardH = dp(SceneHome.SHELF_CARD_H_DP)
                val cardGap = dp(SceneHome.SHELF_CARD_GAP_DP)
                var idx = 0
                while (idx < list.size && idx < SceneHome.MAX_SHELF_ITEMS) {
                    val cardIndex = idx
                    val item = list[idx]
                    val card = sh.buildWatchCard(item, cardIndex, cardW, cardH) { v, has ->
                        if (has) {
                            classicCwScroll?.let { sc ->
                                val scrollX = Math.max(0, v.left - dp(32))
                                sc.smoothScrollTo(scrollX, 0)
                            }
                        }
                    }
                    val clp = LinearLayout.LayoutParams(cardW, cardH)
                    if (idx > 0) clp.leftMargin = cardGap
                    cwRow.addView(card, clp)
                    classicCwCards.add(card)
                    idx++
                }
                classicCwScroll?.scrollTo(0, 0)
                cwRow.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                if (restoreSlot >= 0 && classicCwCards.isNotEmpty()) {
                    classicCwCards[Math.min(restoreSlot, classicCwCards.size - 1)].requestFocus()
                }
                cwBox.animate().cancel()
                if (cwBox.visibility != View.VISIBLE) {
                    cwBox.visibility = View.VISIBLE
                    cwBox.alpha = 0f
                    cwBox.translationY = dp(8).toFloat()
                }
                cwBox.animate().alpha(1f).translationY(0f).setDuration(210).setInterpolator(EASE).start()
            }
        }
    }

    internal fun refreshClassicCwAfterRemove(pkg: String?, focusSlot: Int) {
        activeClassicCwPkg = null
        pendingClassicCwFocusSlot = Math.max(0, focusSlot)
        syncClassicTopShelfForIndex(focusedIndex)
    }

    internal fun updateStatusClockFormat() {
        val sc = statusClock ?: return
        val fmt = if (Scenes.isClock24h(this)) "H:mm" else "h:mm a"
        sc.format12Hour = fmt
        sc.format24Hour = fmt
    }

    internal fun heroFocused(has: Boolean) {
        if (has && !heroRequested) {
            handler.post { focusIndex(Math.min(focusedIndex, Math.max(0, tiles.size - 1))) }
            return
        }
        if (!has) heroRequested = false
        if (has) {
            setHeroShown(true)
            heroButton.animate().scaleX(1.08f).scaleY(1.08f).setDuration(220).setInterpolator(LIFT).start()
            heroButton.elevation = dp(10).toFloat()
            heroBtnBg.setColor(Color.WHITE)
            heroBtnText.setTextColor(0xFF111114.toInt())
            scroll.smoothScrollTo(0, 0)
            scroll.animate().translationY((screenH - shelfH + dp(30)).toFloat()).setDuration(380).setInterpolator(EASE)
                .setUpdateListener(null).withEndAction { invalidateGlass() }.start()
            heroInfo.animate().translationY(0f).setDuration(380).setInterpolator(EASE).start()
            heroDots.animate().translationY(0f).setDuration(380).setInterpolator(EASE).start()
            heroOverview.visibility = View.VISIBLE
            heroButton.visibility = if (heroIsNews()) View.GONE else View.VISIBLE
            heroRemove.visibility = if (heroIsContinue()) View.VISIBLE else View.GONE
            heroRemove.alpha = 1f
            if (continueMode() && heroStrip.childCount > 0) heroStrip.visibility = View.VISIBLE
            heroOverview.animate().alpha(0.85f).setDuration(320).setStartDelay(80).start()
            heroButton.animate().alpha(1f).setDuration(320).setStartDelay(80).start()
            handler.removeCallbacks(heroAdvance)
        } else {
            heroButton.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            heroButton.elevation = 0f
            heroBtnBg.setColor(0x47FFFFFF)
            heroBtnText.setTextColor(Color.WHITE)
            scroll.animate().translationY(0f).setDuration(340).setInterpolator(EASE)
                .setUpdateListener(null).withEndAction { invalidateGlass() }.start()
            heroInfo.animate().translationY(heroInfoRestY()).setDuration(340).setInterpolator(EASE).start()
            heroDots.animate().translationY(heroDotsRestY()).setDuration(340).setInterpolator(EASE).start()
            if (!heroIsNews()) {
                heroOverview.animate().alpha(0f).setDuration(160).setStartDelay(0)
                    .withEndAction { heroOverview.visibility = View.GONE }.start()
            }
            heroButton.animate().alpha(0f).setDuration(160).setStartDelay(0)
                .withEndAction { heroButton.visibility = View.GONE }.start()
            if (removeSelected) selectRemove(false)
            heroRemove.visibility = View.GONE
            heroStrip.visibility = View.GONE
            scheduleAdvance()
        }
    }

    internal fun heroIsContinue(): Boolean =
        heroIndex >= 0 && heroIndex < heroItems.size && heroItems[heroIndex].pkg.isEmpty().not()

    internal fun selectRemove(on: Boolean) {
        removeSelected = on
        heroBtnBg.setColor(if (on) 0x47FFFFFF else Color.WHITE)
        heroBtnText.setTextColor(if (on) Color.WHITE else 0xFF111114.toInt())
        heroRemoveBg.setColor(if (on) Color.WHITE else 0x47FFFFFF)
        heroRemove.setTextColor(if (on) 0xFF111114.toInt() else Color.WHITE)
        heroButton.animate().scaleX(if (on) 1f else 1.08f).scaleY(if (on) 1f else 1.08f).setDuration(180).start()
        heroRemove.animate().scaleX(if (on) 1.08f else 1f).scaleY(if (on) 1.08f else 1f).setDuration(180).start()
    }

    internal fun removeHeroItem(it: Suggestions.Item) {
        MediaWatchService.Store.remove(this, it.key)
        selectRemove(false)
        lastCwSig = ""
        heroVersion = -1
        toast(I18n.resourceString(this, R.string.message_removed, it.title))
        loadHero()
    }

    internal fun heroIsNews(): Boolean =
        heroIndex >= 0 && heroIndex < heroItems.size && "news" == heroItems[heroIndex].type

    internal fun heroKeys(ev: KeyEvent): Boolean {
        if (moveIndex >= 0) return false
        val k = ev.keyCode
        val down = ev.action == KeyEvent.ACTION_DOWN
        val f = currentFocus
        val heroActive = shelfView.isFocusable && !folderMode
        if (f === shelfView) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down) {
                        if (removeSelected) selectRemove(false)
                        else heroStep(-1, true)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) {
                        if (!removeSelected && heroIsContinue()) selectRemove(true)
                        else heroStep(1, true)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!down && !heroItems.isEmpty()) {
                        if (removeSelected) removeHeroItem(heroItems[heroIndex])
                        else openHeroItem(heroItems[heroIndex])
                    }
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    if (!down && !heroItems.isEmpty() && !heroItems[heroIndex].pkg.isEmpty()) {
                        val it = heroItems[heroIndex]
                        val l = ArrayList<String>()
                        val act = ArrayList<Runnable>()
                        l.add(I18n.resourceString(this, R.string.text_resume_06852b))
                        act.add(Runnable { openHeroItem(it) })
                        l.add(I18n.resourceString(this, R.string.text_remove_from_continue_watching))
                        act.add(Runnable {
                            MediaWatchService.Store.remove(this, it.key)
                            heroItems = ArrayList()
                            loadHero()
                        })
                        showMenu(heroButton, it.title, l, act, 1)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) focusTop()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) focusIndex(Math.min(focusedIndex, Math.max(1, currentDockCols) - 1))
                    return true
                }
                else -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && k == KeyEvent.KEYCODE_BACK) {
                        if (down) focusIndex(Math.min(focusedIndex, Math.max(1, currentDockCols) - 1))
                        return true
                    }
                    return false
                }
            }
        }
        if (f === switcher) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down) {
                        if (continueMode()) setShelfMode("suggest")
                        else if (weatherShown()) weatherCard.requestFocus()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) {
                        if (continueMode()) ccButton.requestFocus()
                        else setShelfMode("continue")
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!down) setShelfMode(if (continueMode()) "suggest" else "continue")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) ccButton.requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) {
                        if (heroActive) {
                            heroRequested = true
                            shelfView.requestFocus()
                        } else {
                            focusIndex(Math.min(focusedIndex, Math.max(1, currentDockCols) - 1))
                        }
                    }
                    return true
                }
                else -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && k == KeyEvent.KEYCODE_BACK) {
                        if (down) {
                            if (heroActive) {
                                heroRequested = true
                                shelfView.requestFocus()
                            } else {
                                focusIndex(Math.min(focusedIndex, Math.max(1, currentDockCols) - 1))
                            }
                        }
                        return true
                    }
                    return false
                }
            }
        }
        if (f === classicWeatherButton || f === refreshButton || f === searchButton || f === ccButton || f === avatarView) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down) {
                    val sBtn = searchButton
                    val cwxBtn = classicWeatherButton
                    when {
                        f === avatarView -> ccButton.requestFocus()
                        f === ccButton -> {
                            if (sBtn != null && sBtn.visibility == View.VISIBLE) sBtn.requestFocus()
                            else refreshButton.requestFocus()
                        }
                        f === searchButton -> refreshButton.requestFocus()
                        f === refreshButton && cwxBtn != null && cwxBtn.visibility == View.VISIBLE -> cwxBtn.requestFocus()
                        switcher.visibility == View.VISIBLE -> switcher.requestFocus()
                        weatherShown() -> weatherCard.requestFocus()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) {
                    val sBtn = searchButton
                    when {
                        f === classicWeatherButton -> refreshButton.requestFocus()
                        f === refreshButton -> {
                            if (sBtn != null && sBtn.visibility == View.VISIBLE) sBtn.requestFocus()
                            else ccButton.requestFocus()
                        }
                        f === searchButton -> ccButton.requestFocus()
                        f === ccButton && avatarView?.visibility == View.VISIBLE -> avatarView?.requestFocus()
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_BACK) {
                if (down) focusBelowStatus()
                return true
            }
            return k == KeyEvent.KEYCODE_DPAD_UP
        }
        if (f === weatherCard) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) focusTop()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) focusBelowStatus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> return true
                else -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && k == KeyEvent.KEYCODE_BACK) {
                        if (down) focusBelowStatus()
                        return true
                    }
                    return false
                }
            }
        }
        val dashIdx = classicDashboardCards.indexOf(f)
        if (dashIdx >= 0) {
            if (HomeDashboard.isMovingWidget()) {
                when (k) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (down) HomeDashboard.moveActiveWidget(this, -1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (down) HomeDashboard.moveActiveWidget(this, 1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (down) HomeDashboard.endMovingWidget(this)
                        return true
                    }
                    else -> {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && k == KeyEvent.KEYCODE_BACK) {
                            if (down) HomeDashboard.endMovingWidget(this)
                            return true
                        }
                    }
                }
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && dashIdx > 0) classicDashboardCards[dashIdx - 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && dashIdx + 1 < classicDashboardCards.size) classicDashboardCards[dashIdx + 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) focusTop()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_BACK) {
                if (down) focusPinnedOrDock(currentDockCols)
                return true
            }
            return false
        }
        val cwIdx = classicCwCards.indexOf(f)
        if (cwIdx >= 0) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && cwIdx > 0) classicCwCards[cwIdx - 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && cwIdx + 1 < classicCwCards.size) classicCwCards[cwIdx + 1].requestFocus()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) focusTop()
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_BACK) {
                if (down) focusPinnedOrDock(currentDockCols)
                return true
            }
            if (k == KeyEvent.KEYCODE_MENU) {
                if (!down && f != null && f.tag is SceneHome.WatchCardData) {
                    val item = f.tag as SceneHome.WatchCardData
                    sceneHome?.showWatchCardMenu(f, item)
                    activeClassicCwPkg = null
                }
                return true
            }
            return false
        }
        val pIdx = pinnedTiles.indexOf(f)
        if (pIdx >= 0) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && pIdx > 0) {
                    focusedPinnedIdx = pIdx - 1
                    pinnedTiles[focusedPinnedIdx].requestFocus()
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && pIdx + 1 < pinnedTiles.size) {
                    focusedPinnedIdx = pIdx + 1
                    pinnedTiles[focusedPinnedIdx].requestFocus()
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) focusAboveGrid(heroActive)
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down && tiles.isNotEmpty()) {
                    val cols = Math.max(1, currentDockCols)
                    focusIndex(Math.min(focusedIndex, cols - 1))
                }
                return true
            }
            return false
        }
        val i = tiles.indexOf(f)
        if (i >= 0) {
            val cols = Math.max(1, currentDockCols)
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && i > 0) focusIndex(i - 1)
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && i + 1 < tiles.size) focusIndex(i + 1)
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) {
                if (down) {
                    if (i < cols) {
                        if (!folderMode && pinnedTiles.isNotEmpty()) {
                            val target = focusedPinnedIdx.coerceIn(0, pinnedTiles.lastIndex)
                            focusedPinnedIdx = target
                            pinnedTiles[target].requestFocus()
                        } else {
                            focusAboveGrid(heroActive)
                        }
                    } else {
                        focusIndex(i - cols)
                    }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) {
                    val curGridRow = i / cols
                    val totalGridRows = (tiles.size + cols - 1) / cols
                    if (curGridRow + 1 < totalGridRows) {
                        focusIndex(Math.min(i + cols, tiles.size - 1))
                    }
                }
                return true
            }
        }
        return false
    }

    private fun focusPinnedOrDock(cols: Int) {
        if (!folderMode && pinnedTiles.isNotEmpty()) {
            val target = focusedPinnedIdx.coerceIn(0, pinnedTiles.lastIndex)
            focusedPinnedIdx = target
            pinnedTiles[target].requestFocus()
        } else {
            focusIndex(Math.min(focusedIndex, Math.max(1, cols) - 1))
        }
    }

    private fun focusAboveGrid(heroActive: Boolean) {
        val dashBox = classicDashboardBox
        val cwBox = classicCwBox
        if (!folderMode && dashBox != null && dashBox.visibility == View.VISIBLE && classicDashboardCards.isNotEmpty()) {
            focusRememberedClassicDashboardCard()
        } else if (!folderMode && cwBox != null && cwBox.visibility == View.VISIBLE && classicCwCards.isNotEmpty()) {
            classicCwCards[0].requestFocus()
        } else if (heroActive) {
            heroRequested = true
            shelfView.requestFocus()
        } else {
            focusTop()
        }
    }

    internal fun openHeroItem(it: Suggestions.Item) {
        if ("news" == it.type) return
        if (it.pkg.isEmpty()) {
            Suggestions.open(this, it)
            return
        }
        MediaWatchService.Store.openContinueItem(this, it, Runnable {
            for (e in all.values) {
                if (it.pkg == e.pkg && e.launch != null) {
                    launchAnimated(heroButton, e)
                    return@Runnable
                }
            }
            var intent = packageManager.getLeanbackLaunchIntentForPackage(it.pkg)
            if (intent == null) intent = packageManager.getLaunchIntentForPackage(it.pkg)
            if (intent != null) {
                showLaunchDim()
                Suggestions.start(this, intent)
                overridePendingTransition(0, 0)
                val pkg = it.pkg
                io.execute { noteLaunched(pkg) }
            }
        })
    }

    // ---------------------------------------------------------------- focus sway

    internal fun startSway(v: View, glare: View?) {
        if (AdaptiveLayoutEngine.isReducedMotion(this)) {
            stopSway(swayView)
            return
        }
        if (moveIndex >= 0 || (!v.hasFocus() && !v.isFocused)) return
        stopSway(swayView)
        swayView = v
        val anim = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat())
        anim.duration = 5200L
        anim.repeatCount = ValueAnimator.INFINITE
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { an ->
            val t = an.animatedValue as Float
            val sin = Math.sin(t.toDouble()).toFloat()
            val cos = Math.cos(t.toDouble()).toFloat()
            v.rotationY = 2.2f * sin
            v.rotationX = -1.4f * cos
        }
        anim.start()
        sway = anim
    }

    internal fun stopSway(v: View?) {
        val curAnim = sway
        if (curAnim != null && (v == null || v === swayView)) {
            curAnim.cancel()
            sway = null
            if (AdaptiveLayoutEngine.isReducedMotion(this)) {
                swayView?.animate()?.cancel()
                swayView?.rotationX = 0f
                swayView?.rotationY = 0f
            } else {
                swayView?.animate()?.rotationX(0f)?.rotationY(0f)?.setDuration(160)?.start()
            }
            swayView = null
        }
    }

    // ---------------------------------------------------------------- launch

    internal fun prepareForAppLaunch() {
        stopSway(null)
        if (!folderMode) {
            prefs.edit().putInt("last_classic_idx", focusedIndex).apply()
        }
        sceneHome?.sceneView?.stop()
        if (::scroll.isInitialized) scroll.animate().cancel()
        if (::heroFront.isInitialized) heroFront.animate().cancel()
        if (::heroBack.isInitialized) heroBack.animate().cancel()
        if (::heroInfo.isInitialized) heroInfo.animate().cancel()
        if (::heroDots.isInitialized) heroDots.animate().cancel()
        if (::chevron.isInitialized) chevron.animate().cancel()
        handler.removeCallbacks(shelfUpdate)
        handler.removeCallbacks(heroAdvance)
        handler.removeCallbacks(weatherTick)
        handler.removeCallbacks(idleRunnable)
    }

    internal fun showLaunchDim() {
        prepareForAppLaunch()
        launchDimView?.let { dim ->
            dim.animate().cancel()
            dim.visibility = View.VISIBLE
            dim.alpha = 0f
            dim.animate()
                .withLayer()
                .alpha(1f)
                .setDuration(150)
                .setInterpolator(EASE)
                .start()
        }
    }

    internal fun clearLaunchDim() {
        launchDimView?.let { dim ->
            dim.animate().cancel()
            dim.alpha = 0f
            dim.visibility = View.GONE
        }
    }

    internal fun launchAnimated(tile: View?, a: AppEntry?) {
        if (a != null && INPUTS_KEY == a.key) {
            ControlPanelOverlay.openInputs(this) { showInputs(tile) }
            return
        }
        val launchIntent = a?.launch ?: return
        try {
            showLaunchDim()
            startActivity(launchIntent)
            overridePendingTransition(R.anim.app_open_enter, R.anim.app_open_exit)
            val pkg = a.pkg
            lastLaunchedPkg = pkg
            io.execute { noteLaunched(pkg) }
        } catch (_: ActivityNotFoundException) {
            clearLaunchDim()
            if (Scenes.isScenesLook(this)) sceneHome?.sceneView?.start()
            toast(I18n.resourceString(this, R.string.message_cannot_open_app, a.label ?: ""))
        } catch (_: SecurityException) {
            clearLaunchDim()
            if (Scenes.isScenesLook(this)) sceneHome?.sceneView?.start()
            toast(I18n.resourceString(this, R.string.message_cannot_open_app, a.label ?: ""))
        }
    }

    internal fun finishLaunchReturn() {
        val ov = launchOverlay
        val tile = launchTile
        launchOverlay = null
        launchTile = null
        if (ov == null) return
        handler.removeCallbacksAndMessages(null)

        scroll.scaleX = 1.06f
        scroll.scaleY = 1.06f
        scroll.animate().withLayer().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420).setInterpolator(EASE)
            .setUpdateListener(null).withEndAction { invalidateGlass() }.start()
        clockBox.animate().alpha(clockAlpha()).setDuration(420).start()
        switcher.animate().alpha(if (folderMode) 0f else clockAlpha()).setDuration(420).start()
        weatherCard.animate().alpha(weatherAlpha()).setDuration(420).start()
        tile?.animate()?.alpha(1f)?.setDuration(300)?.start()
        ov.animate().withLayer().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(300)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.removeView(ov)
                }
            }).start()
        tile?.requestFocus()
    }

    internal fun appLabel(pkg: String): String {
        var e: AppEntry? = null
        for (a in all.values) if (pkg == a.pkg) e = a
        if (e != null && e.label != null) return e.label!!
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    internal fun buildStrip(items: List<Suggestions.Item>) {
        heroStrip.removeAllViews()
        if (!continueMode()) return
        var i = 0
        while (i < items.size && i < 8) {
            val it = items[i]
            val th = FrameLayout(this)
            val tbg = GradientDrawable()
            tbg.cornerRadius = dp(6).toFloat()
            tbg.setColor(0x33FFFFFF)
            th.background = tbg
            th.outlineProvider = roundedOutline(floatArrayOf(dp(6).toFloat()))
            th.clipToOutline = true
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            th.addView(iv, match())
            if (it.progress >= 0) {
                val track = View(this)
                track.setBackgroundColor(0x4DFFFFFF)
                val tlp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM)
                tlp.setMargins(dp(6), 0, dp(6), dp(5))
                th.addView(track, tlp)
                val bar = View(this)
                bar.setBackgroundColor(Color.WHITE)
                val blp = FrameLayout.LayoutParams(
                    Math.max(dp(3), Math.round((dp(100) - dp(12)) * it.progress)), dp(3), Gravity.BOTTOM or Gravity.START
                )
                blp.setMargins(dp(6), 0, 0, dp(5))
                th.addView(bar, blp)
            }
            val lp = LinearLayout.LayoutParams(dp(100), dp(56))
            lp.rightMargin = dp(10)
            heroStrip.addView(th, lp)
            io.execute {
                val b = Suggestions.image(this, it.backdrop, "w300", 240)
                if (b != null) handler.post { iv.setImageBitmap(b) }
            }
            i++
        }
    }

    internal fun selectStrip(index: Int) {
        for (i in 0 until heroStrip.childCount) {
            val v = heroStrip.getChildAt(i)
            val on = i == index
            v.animate().scaleX(if (on) 1.12f else 1f).scaleY(if (on) 1.12f else 1f)
                .alpha(if (on) 1f else 0.6f).setDuration(220).setInterpolator(LIFT).start()
        }
    }

    internal fun clockAlpha(): Float = Math.max(0f, 1f - scroll.scrollY / (shelfH * 0.4f))

    // ---------------------------------------------------------------- focus & shelf

    private var scrollAnim: ObjectAnimator? = null

    internal fun onTileFocused(index: Int) {
        focusedIndex = index
        val cols = Math.max(1, currentDockCols)
        setHeroShown(false)
        syncClassicTopShelfForIndex(index)
        val row = index / cols
        scrollToRow(row)
        handler.removeCallbacks(shelfUpdate)
        handler.postDelayed(shelfUpdate, 90)
    }

    internal fun scrollToRow(row: Int) {
        val focusGrowY = Math.round(tileH * (FOCUS_SCALE - 1f) / 2f)
        val dockPadVScaled = focusGrowY + dp(11)
        val rowH = tileH + labelH + gap / 2
        val rowTop = when {
            !hasDock() -> shelfH + row * rowH
            row == 0 -> shelfH
            else -> shelfH + tileH + 2 * dockPadVScaled + dockGapBelow() + (row - 1) * rowH
        }
        val target = Math.max(0, if (row == 0) 0 else rowTop - (screenH * 0.30f).toInt())
        val cur = scroll.scrollY
        scrollAnim?.cancel()
        scrollAnim = null
        if (Math.abs(cur - target) <= 2) {
            scroll.scrollTo(0, target)
            return
        }
        val anim = ObjectAnimator.ofInt(scroll, "scrollY", cur, target)
        anim.duration = 380L
        anim.interpolator = EASE
        anim.start()
        scrollAnim = anim
    }

    internal fun updateShelf(a: AppEntry?) {
        shelfEntry = a
    }

    internal fun focusIndex(i: Int) {
        if (tiles.isEmpty()) return
        val clamped = Math.max(0, Math.min(i, tiles.size - 1))
        tiles[clamped].requestFocus()
        focusedIndex = clamped
        updateShelf(shown[clamped])
        val cols = Math.max(1, currentDockCols)
        val row = clamped / cols
        if (content.isLayoutRequested) {
            scroll.post { scrollToRow(row) }
        }
    }

    internal fun goTop() {
        val sh = sceneHome
        if (Scenes.isScenesLook(this) && sh != null) {
            if (sh.isSheetOpen) sh.closeSheet()
            sh.focusDockPreserveState(sh.focusedDockIdx)
            return
        }
        focusIndex(focusedIndex)
    }

    internal fun currentKey(): String? =
        if (focusedIndex >= 0 && focusedIndex < shown.size) shown[focusedIndex].key else null

    internal fun indexOfKey(key: String?): Int {
        if (key == null) return -1
        for (j in shown.indices) if (key == shown[j].key) return j
        return -1
    }

    // ---------------------------------------------------------------- folder of hidden apps

    internal fun folderEntry(): AppEntry {
        val f = AppEntry()
        f.key = FOLDER_KEY
        f.label = I18n.resourceString(this, R.string.text_other_apps_bdcc9c)
        f.color = 0xFF3A3A3C.toInt()
        val art = BitmapDrawable(resources, folderArt())
        f.banner = art
        f.icon = art
        return f
    }

    internal fun folderArt(): Bitmap {
        val w = 360
        val h = 216
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF6E7BF2.toInt(), 0xFF3A3FC8.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null

        val cell = 28
        val gapPx = 11
        val grid = cell * 3 + gapPx * 2
        val gx = (w - grid) / 2f
        val gy = (h - grid) / 2f
        val sh = Paint(Paint.ANTI_ALIAS_FLAG)
        sh.color = 0x33000000
        sh.maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL)
        p.color = Color.WHITE
        for (i in 0 until 9) {
            val x = gx + (i % 3) * (cell + gapPx)
            val y = gy + (i / 3) * (cell + gapPx)
            c.drawRoundRect(x, y + 3f, x + cell, y + cell + 3f, 8f, 8f, sh)
            c.drawRoundRect(x, y, x + cell, y + cell, 8f, 8f, p)
        }
        return b
    }

    internal fun enterFolder() {
        if (effectiveOtherApps.isEmpty()) return
        animateGridSwap {
            folderMode = true
            setHeroShown(false)
            hideClassicCw()
            hideClassicDashboard()
            if (!Scenes.isScenesLook(this) && Scenes.isClassicBigClockEnabled(this)) {
                sceneHome?.sceneView?.alpha = 0f
            }
            switcher.alpha = 0f
            weatherCard.alpha = 0f
            shelfEmpty.alpha = 0f
            buildGrid()
            shelfEntry = null
            scroll.scrollTo(0, 0)
            focusIndex(0)
        }
    }

    internal fun exitFolder() {
        animateGridSwap {
            folderMode = false
            if (!Scenes.isScenesLook(this) && Scenes.isClassicBigClockEnabled(this)) {
                sceneHome?.sceneView?.animate()?.alpha(clockAlpha())?.setDuration(250)?.start()
            }
            switcher.animate().alpha(1f).setDuration(250).start()
            weatherCard.animate().alpha(weatherAlpha()).setDuration(250).start()
            buildGrid()
            shelfEntry = null
            val i = indexOfKey(FOLDER_KEY)
            focusIndex(if (i >= 0) i else 0)
            syncClassicTopShelfForIndex(focusedIndex)
        }
    }

    internal fun animateGridSwap(swap: Runnable) {
        scroll.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(140).setInterpolator(EASE)
            .withEndAction {
                swap.run()
                scroll.scaleX = 1.04f
                scroll.scaleY = 1.04f
                scroll.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(EASE)
                    .withEndAction(null).start()
            }.start()
    }

    // ---------------------------------------------------------------- keys

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(ev: KeyEvent?): Boolean {
        if (composeCatalogActive) {
            if (ev != null && ev.keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                hideComposeHome()
                return true
            }
            return ev != null && super.dispatchKeyEvent(ev)
        }
        if (composeAmbientActive) {
            if (ev != null && ev.action == KeyEvent.ACTION_UP) {
                hideComposeAmbientOverlay()
                exitAmbientShowcase()
            }
            return true
        }
        if (ambientShowcase) {
            if (ev == null) return true
            val action = ev.action
            val code = ev.keyCode
            if (action == KeyEvent.ACTION_DOWN) {
                if (SystemClock.uptimeMillis() - ambientEnterTime > 600L && ev.repeatCount == 0) {
                    ambientDownKeys.add(code)
                }
                return true
            }
            if (action == KeyEvent.ACTION_UP) {
                if (ambientDownKeys.remove(code)) {
                    exitAmbientShowcase()
                }
                return true
            }
            return true
        }
        if (ev == null) return false
        if (PowerService.instance == null && ButtonMapper.handleKeyEvent(this, ev)) {
            return true
        }
        if (launchOverlay != null) return true
        if (idle) {
            if (ev.action == KeyEvent.ACTION_DOWN) {
                exitIdle()
                swallowUp = true
            }
            return true
        }
        if (swallowUp && ev.action == KeyEvent.ACTION_UP) {
            swallowUp = false
            return true
        }
        resetIdle()
        if (!replayingBack) navSound(this, ev)

        val anyOverlayActive = VoiceAssistantOverlay.isShowing() ||
                AiAssistantOverlay.isShowing() ||
                ControlPanelOverlay.isShowing()

        if (ev.keyCode == KeyEvent.KEYCODE_BACK && anyOverlayActive) {
            if (ev.action == KeyEvent.ACTION_DOWN) {
                // Consume ACTION_DOWN while an overlay is open so holdBackSearch cannot fire underneath it
                backDownAt = 0L
                backFired = false
                return true
            }
            if (ev.action == KeyEvent.ACTION_UP) {
                if (VoiceAssistantOverlay.isShowing()) {
                    VoiceAssistantOverlay.dismiss()
                    dialogManager.restoreFocusSafe(null)
                    return true
                }
                if (AiAssistantOverlay.isShowing()) {
                    AiAssistantOverlay.dismiss()
                    dialogManager.restoreFocusSafe(null)
                    return true
                }
                if (ControlPanelOverlay.isShowing()) {
                    ControlPanelOverlay.dismissTopmost()
                    if (!ControlPanelOverlay.isShowing()) {
                        dialogManager.restoreFocusSafe(null)
                    }
                    return true
                }
            }
            return true
        }

        val sp = search
        if (sp != null && pickerLayer === sp.layer && menuLayer == null) {
            return sp.dispatch(ev) || super.dispatchKeyEvent(ev)
        }
        if (!anyOverlayActive && pickerLayer == null && menuLayer == null && moveIndex < 0 && keyboardSearch(ev)) return true
        if (!anyOverlayActive && pickerLayer == null && menuLayer == null && moveIndex < 0 && holdBackSearch(ev)) return true
        if (ev.keyCode == KeyEvent.KEYCODE_SEARCH && !anyOverlayActive && pickerLayer == null && menuLayer == null && moveIndex < 0) {
            if (ev.action == KeyEvent.ACTION_UP) {
                showSearch(null)
            }
            return true
        }
        if (pickerLayer != null && menuLayer == null) {
            val pk = ev.keyCode
            val pd = ev.action == KeyEvent.ACTION_DOWN
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && pk == KeyEvent.KEYCODE_BACK) {
                if (!pd) closeProfilePicker()
                return true
            }
            if (pk == KeyEvent.KEYCODE_MENU) {
                if (!pd) profileMenu(currentFocus)
                return true
            }
            if (pk == KeyEvent.KEYCODE_DPAD_UP || pk == KeyEvent.KEYCODE_DPAD_DOWN
                || pk == KeyEvent.KEYCODE_DPAD_LEFT || pk == KeyEvent.KEYCODE_DPAD_RIGHT
            ) {
                if (pd) pickerMove(pk)
                return true
            }
            return super.dispatchKeyEvent(ev)
        }
        if (menuLayer != null) {
            val mk = ev.keyCode
            if (mk == KeyEvent.KEYCODE_BACK || mk == KeyEvent.KEYCODE_MENU || mk == KeyEvent.KEYCODE_ESCAPE) {
                if (ev.action == KeyEvent.ACTION_UP) closeMenu()
                return true
            }
            return super.dispatchKeyEvent(ev)
        }
        if (anyOverlayActive) {
            return super.dispatchKeyEvent(ev)
        }
        val sh = sceneHome
        if (sh != null && sh.isSheetOpen) {
            if (sh.dispatchKey(ev)) return true
            return super.dispatchKeyEvent(ev)
        }
        if (Scenes.isScenesLook(this) && sh != null) {
            if (sh.dispatchKey(ev)) return true
            return super.dispatchKeyEvent(ev)
        }
        if (heroKeys(ev)) return true
        val k = ev.keyCode
        val down = ev.action == KeyEvent.ACTION_DOWN

        if (moveIndex >= 0) {
            val cols = Math.max(1, currentDockCols)
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down) moveTo(moveIndex - 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) moveTo(moveIndex + 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) moveTo(moveIndex - cols)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) moveTo(moveIndex + cols)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_ESCAPE -> {
                    if (down) endMove()
                    return true
                }
                else -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && k == KeyEvent.KEYCODE_BACK) {
                        if (down) endMove()
                        return true
                    }
                    return super.dispatchKeyEvent(ev)
                }
            }
        }
        if (k == KeyEvent.KEYCODE_MENU) {
            if (!down) {
                val i = tiles.indexOf(currentFocus)
                if (i >= 0 && FOLDER_KEY != shown[i].key) showOptions(i)
            }
            return true
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && k == KeyEvent.KEYCODE_BACK) {
            if (!down) {
                if (folderMode) exitFolder()
                else goTop()
            }
            return true
        }
        return super.dispatchKeyEvent(ev)
    }

    // ---------------------------------------------------------------- back navigation (API 33+)

    private var backCallback: Any? = null

    private fun registerBackCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backCallback == null) {
            val cb = android.window.OnBackInvokedCallback {
                if (!isFinishing && !isDestroyed) {
                    handleBackNavigation()
                }
            }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
            backCallback = cb
        }
    }

    private fun unregisterBackCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = backCallback as? android.window.OnBackInvokedCallback
            if (cb != null) {
                try {
                    onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
                } catch (_: Exception) {
                }
                backCallback = null
            }
        }
    }

    internal fun currentBackState(): BackState {
        val f = currentFocus
        return BackState(
            voiceOverlayShowing = VoiceAssistantOverlay.isShowing(),
            aiOverlayShowing = AiAssistantOverlay.isShowing(),
            controlPanelShowing = ControlPanelOverlay.isShowing(),
            pickerLayerOpen = pickerLayer != null,
            menuLayerOpen = menuLayer != null,
            widgetMoveActive = HomeDashboard.isMovingWidget(),
            tileMoveActive = moveIndex >= 0,
            shelfFocused = f === shelfView,
            switcherFocused = f === switcher,
            weatherCardFocused = f === weatherCard,
            folderMode = folderMode
        )
    }

    internal fun handleBackNavigation() {
        when (BackNavigationPolicy.resolveBackAction(currentBackState())) {
            BackAction.DISMISS_VOICE_OVERLAY -> {
                VoiceAssistantOverlay.dismiss()
                dialogManager.restoreFocusSafe(null)
            }
            BackAction.DISMISS_AI_OVERLAY -> {
                AiAssistantOverlay.dismiss()
                dialogManager.restoreFocusSafe(null)
            }
            BackAction.DISMISS_CONTROL_PANEL -> {
                ControlPanelOverlay.dismissTopmost()
                if (!ControlPanelOverlay.isShowing()) {
                    dialogManager.restoreFocusSafe(null)
                }
            }
            BackAction.CLOSE_PROFILE_PICKER -> closeProfilePicker()
            BackAction.CLOSE_MENU -> closeMenu()
            BackAction.END_WIDGET_MOVE -> HomeDashboard.endMovingWidget(this)
            BackAction.END_TILE_MOVE -> endMove()
            BackAction.HERO_SHELF_FOCUS_DOCK -> focusIndex(Math.min(focusedIndex, Math.max(1, currentDockCols) - 1))
            BackAction.HERO_SWITCHER_FOCUS_SHELF_OR_DOCK -> {
                val heroActive = shelfView.isFocusable && !folderMode
                if (heroActive) {
                    heroRequested = true
                    shelfView.requestFocus()
                } else {
                    focusIndex(Math.min(focusedIndex, Math.max(1, currentDockCols) - 1))
                }
            }
            BackAction.HERO_WEATHER_FOCUS_BELOW_STATUS -> focusBelowStatus()
            BackAction.EXIT_FOLDER -> exitFolder()
            BackAction.GO_TOP -> goTop()
        }
    }

    internal enum class BackAction {
        DISMISS_VOICE_OVERLAY,
        DISMISS_AI_OVERLAY,
        DISMISS_CONTROL_PANEL,
        CLOSE_PROFILE_PICKER,
        CLOSE_MENU,
        END_WIDGET_MOVE,
        END_TILE_MOVE,
        HERO_SHELF_FOCUS_DOCK,
        HERO_SWITCHER_FOCUS_SHELF_OR_DOCK,
        HERO_WEATHER_FOCUS_BELOW_STATUS,
        EXIT_FOLDER,
        GO_TOP
    }

    internal data class BackState(
        val voiceOverlayShowing: Boolean = false,
        val aiOverlayShowing: Boolean = false,
        val controlPanelShowing: Boolean = false,
        val pickerLayerOpen: Boolean = false,
        val menuLayerOpen: Boolean = false,
        val widgetMoveActive: Boolean = false,
        val tileMoveActive: Boolean = false,
        val shelfFocused: Boolean = false,
        val switcherFocused: Boolean = false,
        val weatherCardFocused: Boolean = false,
        val folderMode: Boolean = false
    )

    internal object BackNavigationPolicy {
        @JvmStatic
        fun resolveBackAction(state: BackState): BackAction = when {
            state.voiceOverlayShowing -> BackAction.DISMISS_VOICE_OVERLAY
            state.aiOverlayShowing -> BackAction.DISMISS_AI_OVERLAY
            state.controlPanelShowing -> BackAction.DISMISS_CONTROL_PANEL
            state.pickerLayerOpen && !state.menuLayerOpen -> BackAction.CLOSE_PROFILE_PICKER
            state.menuLayerOpen -> BackAction.CLOSE_MENU
            state.widgetMoveActive -> BackAction.END_WIDGET_MOVE
            state.tileMoveActive -> BackAction.END_TILE_MOVE
            state.shelfFocused -> BackAction.HERO_SHELF_FOCUS_DOCK
            state.switcherFocused -> BackAction.HERO_SWITCHER_FOCUS_SHELF_OR_DOCK
            state.weatherCardFocused -> BackAction.HERO_WEATHER_FOCUS_BELOW_STATUS
            state.folderMode -> BackAction.EXIT_FOLDER
            else -> BackAction.GO_TOP
        }
    }

    // ---------------------------------------------------------------- apps

    internal fun loadApps() {
        migrateHiddenAppsIfNeeded()
        all.clear()
        apps.clear()
        otherApps.clear()
        hiddenApps.clear()
        val scenesLook = Scenes.isScenesLook(this)
        val pm = packageManager
        val pkgs = HashSet<String>()
        addResolved(pm, Intent.CATEGORY_LEANBACK_LAUNCHER, pkgs, true, scenesLook)
        addResolved(pm, Intent.CATEGORY_LAUNCHER, pkgs, false, scenesLook)
        if (!pkgs.contains(TV_SETTINGS)) addSettingsEntry(pm)
        if (com.techgenius.tvoslauncher.present.Presenter.enabled(this)) addPresentEntry()
        inputs = Inputs.list(this).toMutableList()
        if (Inputs.showCard(this) && (!inputs.isEmpty() || ControlPanelOverlay.hasCustomAction(this, ControlPanelOverlay.ACTION_INPUTS))) {
            addInputsEntry()
        }
        for (e in all.values) {
            if (CustomMedia.hasCustomAppIcon(this, e.key, e.pkg)) {
                val cIcon = CustomMedia.getCustomAppIcon(this, e.key, e.pkg)
                if (cIcon != null && !cIcon.isRecycled) {
                    e.icon = BitmapDrawable(resources, cIcon)
                    if (!scenesLook) {
                        e.banner = BitmapDrawable(resources, CustomMedia.buildClassicBannerFromCustomIcon(cIcon, e.color))
                    }
                    continue
                }
            }
            if (!scenesLook && (e.banner == null || TVOS_CARD_PKGS.contains(e.pkg))) {
                e.banner = BitmapDrawable(resources, tvosCard(e))
            }
        }

        val hidden = prefs.getStringSet(PREF_HIDDEN, Collections.emptySet()) ?: emptySet()
        val other = prefs.getStringSet(PREF_OTHER, Collections.emptySet()) ?: emptySet()
        val pool = LinkedHashMap<String, AppEntry>()
        for (e in all.values) {
            val k = e.key
            val p = e.pkg
            when {
                (k != null && hidden.contains(k)) || (p != null && hidden.contains(p)) -> hiddenApps.add(e)
                (k != null && other.contains(k)) || (p != null && other.contains(p)) -> otherApps.add(e)
                k != null -> pool[k] = e
            }
        }
        hiddenApps.sortWith { x, y -> (x.label ?: "").compareTo(y.label ?: "", ignoreCase = true) }
        otherApps.sortWith { x, y -> (x.label ?: "").compareTo(y.label ?: "", ignoreCase = true) }

        val orderTokens = (prefs.getString(PREF_ORDER, "") ?: "").split(",")
        for (key in orderTokens) {
            val e = pool.remove(key)
            if (e != null) apps.add(e)
        }
        val rest = ArrayList(pool.values)
        rest.sortWith { x, y ->
            val px = priority(x)
            val py = priority(y)
            if (px != py) px.compareTo(py)
            else (x.label ?: "").compareTo(y.label ?: "", ignoreCase = true)
        }
        apps.addAll(rest)
        if (!orderTokens.contains(INPUTS_KEY)) {
            for (i in apps.indices) {
                if (INPUTS_KEY == apps[i].key) {
                    val moved = apps.removeAt(i)
                    apps.add(0, moved)
                    break
                }
            }
        }
    }

    internal fun addSettingsEntry(pm: PackageManager) {
        val s = AppEntry()
        s.key = SETTINGS_KEY
        s.pkg = TV_SETTINGS
        s.defaultLabel = I18n.resourceString(this, R.string.text_settings)
        s.label = getCustomAppName(this, s.key, s.pkg, s.defaultLabel)
        s.system = true
        s.launch = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            s.banner = pm.getApplicationBanner(s.pkg!!)
            s.icon = pm.getApplicationIcon(s.pkg!!)
        } catch (_: PackageManager.NameNotFoundException) {
            s.icon = getDrawable(android.R.drawable.ic_menu_preferences)
        }
        s.color = 0xFF3A3A3C.toInt()
        s.key?.let { all[it] = s }
    }

    internal fun priority(e: AppEntry): Int {
        if (INPUTS_KEY == e.key) return -1
        if (isSettings(e)) return 2000
        if (PRESENT_KEY == e.key) return 1999
        val i = DEFAULT_ORDER.indexOf(e.pkg)
        return if (i >= 0) i else 1000
    }

    internal fun isSettings(e: AppEntry): Boolean =
        SETTINGS_KEY == e.key || TV_SETTINGS == e.pkg

    internal fun addInputsEntry() {
        val e = AppEntry()
        e.key = INPUTS_KEY
        e.pkg = packageName
        e.defaultLabel = I18n.resourceString(this, R.string.text_inputs)
        e.label = getCustomAppName(this, e.key, null, e.defaultLabel)
        e.system = true
        e.color = 0xFF48484A.toInt()
        val w = 360
        val h = 216
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF6E6E73.toInt(), 0xFF2C2C2E.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        val g = Glyphs.get("input", (h * 0.5f).toInt(), Color.WHITE)
        c.drawBitmap(g, (w - g.width) / 2f, (h - g.height) / 2f, null)
        val dr = BitmapDrawable(resources, b)
        e.banner = dr
        e.icon = dr
        e.key?.let { all[it] = e }
    }

    internal fun addPresentEntry() {
        val e = AppEntry()
        e.key = PRESENT_KEY
        e.pkg = packageName
        e.defaultLabel = I18n.resourceString(this, R.string.text_presentation)
        e.label = getCustomAppName(this, e.key, null, e.defaultLabel)
        e.system = true
        e.color = 0xFF4370FF.toInt()
        e.launch = Intent(this, com.techgenius.tvoslauncher.present.PresentationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val b = com.techgenius.tvoslauncher.present.PresentIcon.banner(360, 216)
        val dr = BitmapDrawable(resources, b)
        e.banner = dr
        e.icon = dr
        e.key?.let { all[it] = e }
    }

    internal fun addResolved(
        pm: PackageManager,
        category: String,
        pkgs: MutableSet<String>,
        leanback: Boolean,
        scenesLook: Boolean
    ) {
        val q = Intent(Intent.ACTION_MAIN).addCategory(category)
        for (ri in pm.queryIntentActivities(q, 0)) {
            val ai = ri.activityInfo
            if (ai.packageName == packageName || pkgs.contains(ai.packageName)) continue
            val e = AppEntry()
            val cn = ComponentName(ai.packageName, ai.name)
            e.pkg = ai.packageName
            e.key = cn.flattenToShortString()
            e.defaultLabel = if (TV_SETTINGS == e.pkg) {
                I18n.resourceString(this, R.string.text_settings)
            } else {
                ri.loadLabel(pm).toString()
            }
            e.label = getCustomAppName(this, e.key, e.pkg, e.defaultLabel)
            e.banner = if (leanback && !scenesLook) ai.loadBanner(pm) else null
            e.icon = ri.loadIcon(pm)
            e.color = tintFrom(e.icon)
            e.system = (ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            e.category = ai.applicationInfo.category
            val launch = Intent(Intent.ACTION_MAIN)
                .setComponent(cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            if (leanback) launch.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            e.launch = launch
            e.key?.let { all[it] = e }
            e.pkg?.let { pkgs.add(it) }
        }
    }

    internal fun tintFrom(d: Drawable?): Int {
        if (d == null) return 0xFF2C2C2E.toInt()
        val b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val old = d.copyBounds()
        d.setBounds(0, 0, 16, 16)
        d.draw(Canvas(b))
        d.bounds = old
        var r = 0L
        var g = 0L
        var bl = 0L
        var n = 0L
        for (x in 0 until 16) {
            for (y in 0 until 16) {
                val p = b.getPixel(x, y)
                if (Color.alpha(p) < 128) continue
                r += Color.red(p)
                g += Color.green(p)
                bl += Color.blue(p)
                n++
            }
        }
        b.recycle()
        if (n == 0L) return 0xFF2C2C2E.toInt()
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (bl / n).toInt(), hsv)
        hsv[1] = Math.min(hsv[1], 0.8f)
        hsv[2] = Math.min(hsv[2], 0.5f)
        return Color.HSVToColor(hsv)
    }

    @JvmOverloads
    internal fun reload(focusKey: String?, focusPinnedPkg: String? = null) {
        composeThemeMode.value = getThemeMode()
        loadApps()
        if (folderMode && otherApps.isEmpty()) folderMode = false
        if (!Scenes.isScenesLook(this)) {
            buildGrid()
        }
        sceneHome?.rebuildDock()
        shelfEntry = null
        val sh = sceneHome
        if (Scenes.isScenesLook(this) && sh != null) {
            sh.focusDock(Math.min(sh.focusedDockIdx, Math.max(0, sh.dockTiles.size - 1)))
        } else {
            val pIdx = if (focusPinnedPkg.isNullOrBlank()) -1 else pinnedPkgs.indexOf(focusPinnedPkg)
            if (pIdx >= 0 && pIdx < pinnedTiles.size) {
                focusedPinnedIdx = pIdx
                pinnedTiles[pIdx].requestFocus()
            } else {
                val i = if (focusKey == null) -1 else indexOfKey(focusKey)
                focusIndex(if (i >= 0) i else Math.min(focusedIndex, Math.max(0, shown.size - 1)))
            }
        }
    }

    internal fun saveOrder() {
        val sb = StringBuilder()
        for (e in apps) {
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(e.key)
        }
        prefs.edit().putString(PREF_ORDER, sb.toString()).apply()
    }

    internal fun setOtherApp(a: AppEntry?, toOther: Boolean) {
        if (a == null) return
        val other = HashSet(prefs.getStringSet(PREF_OTHER, Collections.emptySet()) ?: emptySet())
        val hidden = HashSet(prefs.getStringSet(PREF_HIDDEN, Collections.emptySet()) ?: emptySet())
        if (toOther) {
            a.key?.let { other.add(it) }
            a.key?.let { hidden.remove(it) }
            a.pkg?.let { hidden.remove(it) }
        } else {
            a.key?.let { other.remove(it) }
            a.pkg?.let { other.remove(it) }
            a.key?.let { hidden.remove(it) }
            a.pkg?.let { hidden.remove(it) }
        }
        prefs.edit().putStringSet(PREF_OTHER, other).putStringSet(PREF_HIDDEN, hidden).apply()
        val i = focusedIndex
        loadApps()
        if (!toOther) {
            ensureInFirstDockRow(a.key)
        }
        if (folderMode && otherApps.isEmpty()) folderMode = false
        buildGrid()
        shelfEntry = null
        if (!Scenes.isScenesLook(this)) {
            focusIndex(Math.min(i, Math.max(0, shown.size - 1)))
        }
        toast(
            if (toOther) I18n.resourceString(this, R.string.message_app_moved_to_other_apps, a.label ?: "")
            else I18n.resourceString(this, R.string.message_app_back_home, a.label ?: "")
        )
    }

    internal fun ensureInFirstDockRow(key: String?) {
        if (key == null) return
        var curIdx = -1
        var dockPos = 0
        var tenthRealIdx = -1
        for (idx in apps.indices) {
            val e = apps[idx]
            if (SETTINGS_KEY == e.key || TV_SETTINGS == e.pkg) continue
            if (dockPos == 9) tenthRealIdx = idx
            if (key == e.key) {
                curIdx = idx
                if (dockPos < 10) return
            }
            dockPos++
        }
        if (curIdx >= 0 && tenthRealIdx >= 0 && curIdx > tenthRealIdx) {
            val moved = apps.removeAt(curIdx)
            apps.add(tenthRealIdx, moved)
            saveOrder()
        }
    }

    internal fun setHidden(a: AppEntry?, hide: Boolean) {
        if (a == null) return
        val hidden = HashSet(prefs.getStringSet(PREF_HIDDEN, Collections.emptySet()) ?: emptySet())
        val other = HashSet(prefs.getStringSet(PREF_OTHER, Collections.emptySet()) ?: emptySet())
        if (hide) {
            a.key?.let { hidden.add(it) }
            a.key?.let { other.remove(it) }
            a.pkg?.let { other.remove(it) }
        } else {
            a.key?.let { hidden.remove(it) }
            a.pkg?.let { hidden.remove(it) }
            a.key?.let { other.remove(it) }
            a.pkg?.let { other.remove(it) }
        }
        prefs.edit().putStringSet(PREF_HIDDEN, hidden).putStringSet(PREF_OTHER, other).apply()
        val i = focusedIndex
        loadApps()
        if (folderMode && otherApps.isEmpty()) folderMode = false
        buildGrid()
        shelfEntry = null
        if (!Scenes.isScenesLook(this)) {
            focusIndex(Math.min(i, Math.max(0, shown.size - 1)))
        }
        toast(
            if (hide) I18n.resourceString(this, R.string.message_app_hidden, a.label ?: "")
            else I18n.resourceString(this, R.string.message_app_back_home, a.label ?: "")
        )
    }

    internal fun registerPackageReceiver() {
        val rec = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                handler.removeCallbacks(reloadRun)
                handler.postDelayed(reloadRun, 600)
            }
        }
        pkgReceiver = rec
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(rec, f, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(rec, f)
        }
    }

    // ---------------------------------------------------------------- options

    internal fun promptRenameApp(a: AppEntry?, onDone: Runnable?) {
        if (a == null) return
        val input = EditText(this)
        input.isSingleLine = true
        input.setText(a.label ?: "")
        input.setSelection(input.text.length)
        val box = FrameLayout(this)
        val pad = dp(16)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)

        val fallback = if (!a.defaultLabel.isNullOrEmpty()) a.defaultLabel else a.label
        val b = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(I18n.resourceString(this, R.string.text_rename_app))
            .setView(box)
            .setPositiveButton(I18n.resourceString(this, R.string.text_save)) { _, _ ->
                var n = input.text.toString().trim()
                if (n.length > 32) n = n.substring(0, 32)
                if (n.isEmpty() || (fallback != null && n == fallback)) {
                    setCustomAppName(this, a.key, a.pkg, "")
                    a.label = fallback
                } else {
                    setCustomAppName(this, a.key, a.pkg, n)
                    a.label = n
                }
                onDone?.run()
            }
            .setNegativeButton(I18n.resourceString(this, R.string.text_cancel)) { _, _ ->
                onDone?.run()
            }
            .setOnCancelListener {
                onDone?.run()
            }

        if (hasCustomAppName(this, a.key, a.pkg)) {
            b.setNeutralButton(I18n.resourceString(this, R.string.text_reset_a1f27d)) { _, _ ->
                setCustomAppName(this, a.key, a.pkg, "")
                if (fallback != null) a.label = fallback
                onDone?.run()
            }
        }

        val dlg = b.show()
        Ui.setupDialogEditText(input, dlg)
        val btnIds = intArrayOf(
            DialogInterface.BUTTON_POSITIVE,
            DialogInterface.BUTTON_NEUTRAL,
            DialogInterface.BUTTON_NEGATIVE
        )
        val hMargin = dp(6)
        val vMargin = dp(5)
        for (id in btnIds) {
            val btn: Button? = dlg.getButton(id)
            if (btn != null) {
                btn.setPadding(dp(14), dp(8), dp(14), dp(8))
                val lp = btn.layoutParams
                if (lp is ViewGroup.MarginLayoutParams) {
                    lp.leftMargin = hMargin
                    lp.rightMargin = hMargin
                    lp.topMargin = vMargin
                    lp.bottomMargin = vMargin
                    btn.layoutParams = lp
                }
            }
        }
        input.requestFocus()
    }

    internal fun promptChangeAppIcon(a: AppEntry?, onDone: Runnable?) {
        if (a == null) return
        val hasCustom = CustomMedia.hasCustomAppIcon(this, a.key, a.pkg)
        val resetLabel = if (hasCustom) I18n.resourceString(this, R.string.text_reset_to_default_icon) else null
        val onReset: Runnable? = if (hasCustom) {
            Runnable {
                CustomMedia.clearCustomAppIcon(this, a.key, a.pkg)
                sceneHome?.invalidateAppLogoCache(a)
                toast(I18n.resourceString(this, R.string.text_app_icon_reset_to_default))
                onDone?.run()
            }
        } else {
            null
        }

        CustomMedia.showImageFilePicker(
            this,
            "${I18n.resourceString(this, R.string.text_change_app_icon)} \u2014 ${a.label ?: ""}",
            true,
            512,
            512,
            resetLabel,
            onReset
        ) { bmp ->
            CustomMedia.showAppIconEditor(this, a.label, bmp, a.color) { editedBmp ->
                if (CustomMedia.setCustomAppIcon(this, a.key, a.pkg, editedBmp)) {
                    sceneHome?.invalidateAppLogoCache(a)
                    toast(I18n.resourceString(this, R.string.text_app_icon_updated))
                    onDone?.run()
                }
            }
        }
    }

    internal fun showOptions(index: Int) = dialogManager.showOptions(index)

    // ---------------------------------------------------------------- Control Center

    internal fun showControlCenter() = dialogManager.showControlCenter()

    internal fun interface Status {
        fun get(): String
    }

    internal fun ccTile(
        panel: FrameLayout,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        glyph: String,
        title: String?,
        status: Status?,
        square: Boolean,
        click: View.OnClickListener
    ): View = dialogManager.ccTile(panel, x, y, w, h, glyph, title, status, square, click)

    // ---------------------------------------------------------------- memory

    internal fun memoryUsed(): Float {
        val am = getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        return if (mi.totalMem > 0) 1f - mi.availMem / mi.totalMem.toFloat() else 0f
    }

    internal fun memoryState(): String =
        "${Math.round(memoryUsed() * 100)}${I18n.resourceString(this, R.string.text_used_clean)}"

    internal fun addMemoryBar(tile: View) {
        if (tile !is LinearLayout || tile.childCount < 2) return
        val texts = tile.getChildAt(1)
        if (texts !is LinearLayout) return
        val track = FrameLayout(this)
        val tb = GradientDrawable()
        tb.cornerRadius = dp(2).toFloat()
        tb.setColor(0x40FFFFFF)
        track.background = tb
        val fillView = View(this)
        val fb = GradientDrawable()
        fb.cornerRadius = dp(2).toFloat()
        fb.setColor(Color.WHITE)
        fillView.background = fb
        track.addView(fillView, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        memBarFill = fillView
        val lp = LinearLayout.LayoutParams(dp(78), dp(4))
        lp.topMargin = dp(4)
        texts.addView(track, lp)
        track.post { updateMemoryBar() }
    }

    internal fun updateMemoryBar() {
        val mf = memBarFill ?: return
        val track = mf.parent as? View ?: return
        val used = memoryUsed()
        val lp = mf.layoutParams
        lp.width = Math.round(track.width * used)
        mf.layoutParams = lp
        (mf.background as? GradientDrawable)?.setColor(if (used > 0.85f) 0xFFFF9F0A.toInt() else Color.WHITE)
    }

    internal fun noteLaunched(pkg: String?) {
        RecentAppsOverlay.recordAppUsed(this, pkg)
    }

    internal fun recentApps(): List<String> {
        return RecentAppsOverlay.getInstalledRecentPackages(this)
    }

    internal fun cleanMemory() {
        ControlPanelOverlay.cleanMemoryWithCallback(this, true)
    }

    internal fun availMem(am: ActivityManager): Long {
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem
    }

    internal fun wifiName(): String {
        return try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val nc = cm?.getNetworkCapabilities(cm.activeNetwork)
                ?: return I18n.resourceString(this, R.string.text_not_connected_85d0dd)
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet"
            if (!nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return I18n.resourceString(this, R.string.text_connected)
            }
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val ssid = wm?.connectionInfo?.ssid
            if (ssid == null || ssid.contains("unknown ssid", ignoreCase = true)) {
                I18n.resourceString(this, R.string.text_connected)
            } else {
                ssid.replace("\"", "")
            }
        } catch (_: Exception) {
            I18n.resourceString(this, R.string.text_connected)
        }
    }

    internal fun dndState(): String {
        val nm = getSystemService(NotificationManager::class.java)
        return if ((nm?.currentInterruptionFilter ?: 0) > NotificationManager.INTERRUPTION_FILTER_ALL) {
            I18n.resourceString(this, R.string.status_on)
        } else {
            I18n.resourceString(this, R.string.status_off)
        }
    }

    internal fun toggleDnd() {
        val svc = MediaWatchService.instance
        if (svc == null) {
            Perms.requestListener(this)
            return
        }
        val nm = getSystemService(NotificationManager::class.java)
        val on = (nm?.currentInterruptionFilter ?: 0) > NotificationManager.INTERRUPTION_FILTER_ALL
        svc.requestInterruptionFilter(
            if (on) NotificationListenerService.INTERRUPTION_FILTER_ALL
            else NotificationListenerService.INTERRUPTION_FILTER_PRIORITY
        )
    }

    internal fun audioOutput(): String {
        val am = getSystemService(AudioManager::class.java)
        val devs = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: emptyArray()
        for (d in devs) {
            when (d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> return "${d.productName}"
                AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> return "HDMI ARC"
            }
        }
        return I18n.resourceString(this, R.string.text_tv_speakers)
    }

    internal fun timerState(): String {
        val left = SleepReceiver.timerLeft(this)
        return if (left > 0) "$left${I18n.resourceString(this, R.string.text_min_left)}"
        else I18n.resourceString(this, R.string.status_off)
    }

    internal fun cycleSleepTimer() {
        val left = SleepReceiver.timerLeft(this)
        val steps = intArrayOf(15, 30, 60, 90)
        var next = steps[0]
        if (left > 0) {
            next = 0
            for (st in steps) {
                if (st > left + 1) {
                    next = st
                    break
                }
            }
        }
        SleepReceiver.setTimer(this, next)
        sceneHome?.refreshMoonBtn()
    }

    // ---------------------------------------------------------------- inputs

    internal fun showInputs(from: View?) = dialogManager.showInputs(from)

    // ---------------------------------------------------------------- internet status

    internal fun watchNetwork() {
        updateNet()
        if (netCallback != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                handler.post { updateNet() }
            }

            override fun onLost(n: Network) {
                handler.post { updateNet() }
            }

            override fun onCapabilitiesChanged(n: Network, nc: NetworkCapabilities) {
                handler.post { updateNet() }
            }
        }
        netCallback = cb
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            if (cm != null) {
                if (Build.VERSION.SDK_INT >= 24) {
                    cm.registerDefaultNetworkCallback(cb)
                } else {
                    cm.registerNetworkCallback(NetworkRequest.Builder().build(), cb)
                }
            }
        } catch (_: Exception) {
            netCallback = null
        }
    }

    internal fun updateNet() {
        if (!::netIcon.isInitialized) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val nc = cm?.getNetworkCapabilities(cm.activeNetwork)
        val state = when {
            nc == null -> 0
            nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> 2
            else -> 1
        }
        val eth = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        var bars = 3
        if (nc != null && !eth) {
            try {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                @Suppress("DEPRECATION")
                val rssi = wm?.connectionInfo?.rssi ?: -50
                @Suppress("DEPRECATION")
                val level = WifiManager.calculateSignalLevel(rssi, 4)
                bars = if (level <= 1) 1 else if (level == 2) 2 else 3
            } catch (_: Exception) {
            }
        }
        val wasOffline = netState == 0
        val back = netState == 0 || netState == 1
        if (state == netState && eth == netEthernet && bars == netBars) return
        netState = state
        netEthernet = eth
        netBars = bars
        netIcon.setImageBitmap(netGlyph(state, eth, bars, dp(20)))
        netIcon.contentDescription = I18n.resourceString(
            this,
            when (state) {
                2 -> R.string.network_online
                1 -> R.string.network_no_internet
                else -> R.string.network_offline
            }
        )
        if (state == 2) AirPlayGuard.check(this, back)
        if (state == 2 && back) {
            Weather.refresh(this, true) { updateWeather() }
            loadHero()
            sceneHome?.refreshDashboardInPlace()
            if (classicDashboardCards.isNotEmpty()) {
                HomeDashboard.refreshCardsInPlace(classicDashboardCards)
            }
        } else if (state == 1 && wasOffline && HomeDashboard.needsNewsRefresh(this)) {
            sceneHome?.refreshDashboardInPlace()
            if (classicDashboardCards.isNotEmpty()) {
                HomeDashboard.refreshCardsInPlace(classicDashboardCards)
            }
        }
    }

    internal fun netGlyph(state: Int, eth: Boolean, bars: Int, s: Int): Bitmap {
        val w = Math.round(s * 1.2f)
        val b = Bitmap.createBitmap(w, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val on = Color.WHITE
        val off = 0x4DFFFFFF
        if (eth && state != 0) drawEthernet(c, s, if (state == 2) on else off)
        else drawWifi(c, s, if (state == 2) bars else 0, on, off)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFF453A.toInt()
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.1f
        p.strokeCap = Paint.Cap.ROUND
        if (state == 0) {
            c.drawLine(w * 0.72f, s * 0.22f, w * 0.96f, s * 0.46f, p)
            c.drawLine(w * 0.96f, s * 0.22f, w * 0.72f, s * 0.46f, p)
        } else if (state == 1) {
            val cx = w * 0.84f
            val r = s * 0.16f
            p.style = Paint.Style.FILL
            c.drawCircle(cx, s * 0.48f, r * 0.42f, p)
            p.style = Paint.Style.STROKE
            c.drawLine(cx, s * 0.14f, cx, s * 0.34f, p)
        }
        return b
    }

    // ---------------------------------------------------------------- weather

    internal fun updateWeather() {
        syncClassicClockAndWeatherUi()
        if (!::weatherCard.isInitialized || weatherCard.visibility != View.VISIBLE) return
        weatherCard.update(Weather.cached(this))
    }

    internal fun weatherShown(): Boolean =
        ::weatherCard.isInitialized && weatherCard.visibility == View.VISIBLE

    internal fun weatherAlpha(): Float =
        if (!weatherShown() || folderMode) 0f else clockAlpha()

    internal fun statusFocused(): Boolean =
        (::clockBox.isInitialized && clockBox.hasFocus())
                || classicWeatherButton?.isFocused == true
                || (::refreshButton.isInitialized && refreshButton.isFocused)
                || searchButton?.isFocused == true
                || (::ccButton.isInitialized && ccButton.isFocused)
                || avatarView?.isFocused == true

    internal fun refreshAll() {
        if (::refreshButton.isInitialized && !AdaptiveLayoutEngine.isReducedMotion(this)) {
            refreshButton.animate().rotationBy(360f).setDuration(600).setInterpolator(EASE).start()
        }
        Weather.refresh(this, true) { updateWeather() }
        loadHero()
        sceneHome?.refreshDashboardInPlace()
        if (classicDashboardCards.isNotEmpty()) {
            HomeDashboard.refreshCardsInPlace(classicDashboardCards)
        }
    }

    internal fun showWeather() = dialogManager.showWeather()

    // ---------------------------------------------------------------- profiles

    internal fun refreshAvatar() {
        val av = avatarView ?: return
        val list = Profiles.list(this)
        if (list.size < 2) {
            av.visibility = View.GONE
            if (av.isFocused) focusIndex(focusedIndex)
            return
        }
        av.setImageBitmap(Profiles.avatar(this, Profiles.current(this), avatarSize))
        av.visibility = View.VISIBLE
    }

    internal fun showProfilePicker(wake: Boolean) = dialogManager.showProfilePicker(wake)

    internal fun profileMenu(cell: View?) = dialogManager.profileMenu(cell)

    internal fun pickProfile(id: String, wake: Boolean) = dialogManager.pickProfile(id, wake)

    internal fun askPin(id: String, wake: Boolean) = dialogManager.askPin(id, wake)

    internal fun applyProfileSwitch(id: String, wake: Boolean) = dialogManager.applyProfileSwitch(id, wake)

    internal fun hideUnderOverlay(overlay: View?) = dialogManager.hideUnderOverlay(overlay)

    internal fun restoreUnderOverlay() = dialogManager.restoreUnderOverlay()

    internal fun dropPicker() = dialogManager.dropPicker()

    internal fun releaseSearch() = dialogManager.releaseSearch()

    internal fun addBlurredBackdrop(layer: FrameLayout, scrim: Int) = dialogManager.addBlurredBackdrop(layer, scrim)

    internal fun closeProfilePicker() = dialogManager.closeProfilePicker()

    internal fun pickerMove(k: Int) = dialogManager.pickerMove(k)

    // ---------------------------------------------------------------- search

    internal fun showSearch(query: String?) = dialogManager.showSearch(query)

    internal fun keyboardSearch(ev: KeyEvent): Boolean = dialogManager.keyboardSearch(ev)

    internal fun holdBackSearch(ev: KeyEvent): Boolean = dialogManager.holdBackSearch(ev)

    // ---------------------------------------------------------------- idle / screensaver

    internal fun resetIdle() {
        handler.removeCallbacks(idleRunnable)
        handler.removeCallbacks(lockIdleRunnable)
        if (idle) return
        val min = getSharedPreferences("screensaver", MODE_PRIVATE).getInt("idle_min", 0)
        if (min > 0 && resumed && launchOverlay == null && pickerLayer == null && menuLayer == null) {
            handler.postDelayed(idleRunnable, min * 60_000L)
        }
        val lockMin = LockScreen.getAutoLockMinutes(this)
        if (lockMin > 0 && resumed && launchOverlay == null && pickerLayer == null && menuLayer == null
            && !LockScreen.isLocked(this)
        ) {
            handler.postDelayed(lockIdleRunnable, lockMin * 60_000L)
        }
    }

    internal fun enterLockFromIdle() {
        if (!resumed || launchOverlay != null || pickerLayer != null || menuLayer != null) return
        if (LockScreen.isLocked(this)) return
        enterLockScreen(false)
    }

    internal fun enterLockScreen(fromExternal: Boolean) {
        if (idle) exitIdle()
        if (composeCatalogActive) hideComposeHome()
        if (composeAmbientActive) hideComposeAmbientOverlay()
        if (ambientShowcase) exitAmbientShowcase()
        dropPicker()
        closeMenu()
        if (sceneHome?.isSheetOpen == true) sceneHome?.closeSheet()
        if (moveIndex >= 0) endMove()
        val intent = Intent(this, LockScreenActivity::class.java)
        if (fromExternal) {
            intent.putExtra("lock_from_external", true)
        }
        startActivity(intent)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    internal fun enterAmbientShowcase() {
        if (idle) exitIdle()
        if (composeCatalogActive) hideComposeHome()
        if (composeAmbientActive) hideComposeAmbientOverlay()
        dropPicker()
        closeMenu()
        if (sceneHome?.isSheetOpen == true) sceneHome?.closeSheet()
        if (moveIndex >= 0) endMove()
        ambientShowcase = true
        ambientEnterTime = SystemClock.uptimeMillis()
        ambientDownKeys.clear()
        val sh = sceneHome
        if (sh != null) {
            sh.sceneView.setClassicClockOnlyMode(false)
            sh.sceneView.visibility = View.VISIBLE
            sh.sceneView.alpha = 1f
            sh.sceneView.syncSettings()
            sh.sceneView.start()
        }
        val curIntent = intent
        if (curIntent != null && curIntent.hasExtra("ambient_scene")) {
            val scene = curIntent.getStringExtra("ambient_scene")
            if (!scene.isNullOrEmpty() && sh != null) {
                sh.sceneView.setScene(scene)
            }
        }
        if (::wallView.isInitialized) wallView.visibility = View.GONE
        heroBack.visibility = View.GONE
        heroFront.visibility = View.GONE
        scroll.visibility = View.GONE
        heroInfo.visibility = View.GONE
        heroDots.visibility = View.GONE
        if (::switcher.isInitialized) switcher.visibility = View.GONE
        if (::clockBox.isInitialized) clockBox.visibility = View.GONE
        if (::weatherCard.isInitialized) weatherCard.visibility = View.GONE
        sh?.overlay?.visibility = View.GONE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showComposeAmbientOverlay { exitAmbientShowcase() }
    }

    internal fun exitAmbientShowcase() {
        if (!ambientShowcase && !composeAmbientActive) return
        ambientShowcase = false
        ambientDownKeys.clear()
        hideComposeAmbientOverlay()
        val sh = sceneHome
        if (!Scenes.isScenesLook(this)) {
            sh?.sceneView?.stop()
        }
        if (!PowerService.isCaffeineEnabled(this)
            && getSharedPreferences("screensaver", MODE_PRIVATE).getBoolean("allow", true)
        ) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        applyLookMode()
        resetIdle()
    }

    internal fun enterIdle() {
        if (idle || !resumed || launchOverlay != null || pickerLayer != null || menuLayer != null) return
        if (!getSharedPreferences("screensaver", MODE_PRIVATE).getBoolean("allow", true)) return
        idle = true
        stopSway(null)
        val layer = FrameLayout(this)
        layer.isClickable = true
        layer.setBackgroundColor(Color.BLACK)

        val iv = ImageView(this)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        layer.addView(iv, match())

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        val clock = TextClock(this)
        Ui.textSize(clock, 64f)
        clock.typeface = Ui.font(this, "display")
        clock.setTextColor(Color.WHITE)
        clock.setShadowLayer(dp(12).toFloat(), 0f, dp(2).toFloat(), 0xCC000000.toInt())
        val fmt = if (Scenes.isClock24h(this)) "H:mm" else "h:mm"
        clock.format12Hour = fmt
        clock.format24Hour = fmt
        box.addView(clock)
        val cap = text(14f, Ui.font(this, "regular"), 0.7f)
        box.addView(cap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layer.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val curIntent = intent
        val fromHome = curIntent != null && Intent.ACTION_MAIN == curIntent.action
        val dir = if (fromHome) "home" else "idle"
        val p = getSharedPreferences("screensaver", MODE_PRIVATE)
        val sec = p.getInt("seconds", 12)
        val kind = p.getString("source", "photos") ?: "photos"
        val custom = if (fromHome) {
            ArrayList<String>()
        } else {
            ArrayList(p.getStringSet("photos", Collections.emptySet()) ?: emptySet())
        }
        val show = Runnable {
            if (!idle) return@Runnable
            io.execute {
                val b = IdlePhoto.next(this, kind, custom, dir, screenW, screenH)
                if (b != null) {
                    handler.post {
                        if (!idle) return@post
                        iv.setImageBitmap(b)
                        iv.alpha = 0f
                        iv.animate().alpha(1f).setDuration(900).start()
                    }
                }
            }
        }
        val cycle = object : Runnable {
            override fun run() {
                if (!idle) return
                show.run()
                handler.postDelayed(this, sec * 1000L)
            }
        }
        layer.tag = cycle
        root.addView(layer, match())
        layer.alpha = 0f
        layer.animate().alpha(1f).setDuration(600).start()
        if ("none" != kind) handler.post(cycle)
        val sh = sceneHome
        if (Scenes.isScenesLook(this) && sh != null) {
            sh.sceneView.stop()
        } else {
            handler.removeCallbacks(heroAdvance)
        }
    }

    internal fun exitIdle() {
        if (!idle) return
        idle = false
        val layer = if (root.childCount > 0) root.getChildAt(root.childCount - 1) else null
        if (layer != null && layer.tag is Runnable) {
            handler.removeCallbacks(layer.tag as Runnable)
        }
        if (layer != null && layer !== ::scroll.get() && layer !== ::clockBox.get() && layer !== ::weatherCard.get() && layer !== sceneHome?.overlay) {
            layer.animate().alpha(0f).setDuration(250).withEndAction { root.removeView(layer) }.start()
        }
        val sh = sceneHome
        if (Scenes.isScenesLook(this) && sh != null) {
            sh.sceneView.start()
        } else {
            scheduleAdvance()
        }
        resetIdle()
    }

    // ---------------------------------------------------------------- menu & move

    internal fun showMenu(anchor: View?, title: String, labels: List<String>, actions: List<Runnable>, danger: Int) =
        dialogManager.showMenu(anchor, title, labels, actions, danger)

    internal fun closeMenu() = dialogManager.closeMenu()

    internal fun startMove(index: Int) {
        moveIndex = index
        val v = tiles[index]
        v.scaleX = FOCUS_SCALE
        v.scaleY = FOCUS_SCALE
        if (!AdaptiveLayoutEngine.isReducedMotion(this)) {
            val anim = ObjectAnimator.ofFloat(v, "rotation", -2.2f, 2.2f)
            anim.duration = 280L
            anim.repeatCount = ValueAnimator.INFINITE
            anim.repeatMode = ValueAnimator.REVERSE
            anim.interpolator = EASE
            anim.start()
            wiggle = anim
        }
        toast(I18n.resourceString(this, R.string.message_use_d_pad_to_move_ok_when_done))
    }

    internal fun moveTo(target: Int) {
        val cols = Math.max(1, currentDockCols)
        val max = if (hasDock() && moveIndex < cols) Math.min(cols, apps.size) else apps.size
        if (moveIndex < 0 || target < 0 || target >= max || target == moveIndex) return
        val a = apps.removeAt(moveIndex)
        apps.add(target, a)
        saveOrder()
        stopWiggle()
        moveIndex = -1
        buildGrid()
        focusIndex(target)
        startMove(target)
    }

    internal fun endMove() {
        if (moveIndex < 0) return
        val i = moveIndex
        moveIndex = -1
        stopWiggle()
        if (i >= 0 && i < tiles.size) focusIndex(i)
    }

    internal fun stopWiggle() {
        wiggle?.cancel()
        wiggle = null

        for (v in tiles) {
            v.rotation = 0f
        }
    }

    // ---------------------------------------------------------------- helpers

    internal fun text(spSize: Float, font: Typeface?, alpha: Float): TextView {
        val t = TextView(this)
        Ui.textSize(t, spSize)
        t.typeface = font
        t.setTextColor(Color.WHITE)
        t.alpha = alpha
        t.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x66000000)
        return t
    }

    internal fun dp(v: Int): Int = Math.round(v * unit)

    internal fun match(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    internal fun startSafe(i: Intent) {
        try {
            startActivity(i)
        } catch (_: ActivityNotFoundException) {
            toast(I18n.resourceString(this, R.string.message_not_available_on_this_device))
        } catch (_: SecurityException) {
            toast(I18n.resourceString(this, R.string.message_not_available_on_this_device))
        }
    }

    internal fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val COLS = 6
        const val SETTINGS_KEY = "special:settings"
        const val PRESENT_KEY = "special:present"
        const val INPUTS_KEY = "special:inputs"
        const val FOLDER_KEY = "special:folder"
        const val PREF_ORDER = "order"
        const val PREF_HIDDEN = "hidden"
        const val PREF_HIDDEN_MIGRATED = "hidden_apps_migrated_v1"
        const val PREF_OTHER = "other_apps"
        const val PREF_THEME_MODE = "theme_mode"
        const val DEFAULT_THEME_MODE = "Dark Slate"
        const val TV_SETTINGS = "com.android.tv.settings"

        const val DIYTVOS_PREFS = "DIYTVOS_SETTINGS"
        const val DIYTVOS_HIDDEN_KEY = "HIDDEN_APPS"
        const val LEGACY_HIDDEN_KEY = "hidden_apps"

        /** Packages placed first (in this order) until the user rearranges the grid. */
        @JvmField val DEFAULT_ORDER: List<String> = listOf(
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "org.smarttube.stable",
            "in.startv.hotstar",
            "com.apple.atve.androidtv.appletv",
            "com.spotify.tv.android",
            "com.mitv.tvhome.mitvplus",
            "com.google.android.youtube.tv",
            "org.videolan.vlc",
            "io.github.jqssun.airplay"
        )

        @JvmField val EASE: PathInterpolator = PathInterpolator(0.2f, 0f, 0f, 1f)

        /** tvOS focused icon is ~1.2x its resting size (303x183 vs 248x148 px in Apple's reference). */
        const val FOCUS_SCALE = 1.2f

        /** Focus lift with a slight spring, like tvOS. */
        @JvmField val LIFT: OvershootInterpolator = OvershootInterpolator(1.3f)

        internal val POPULAR_ENTERTAINMENT: List<EntertainmentItem> = listOf(
            EntertainmentItem(
                "Movies", "Discover films",
                listOf(androidx.compose.ui.graphics.Color(0xFF7046A5), androidx.compose.ui.graphics.Color(0xFF24153D)), null
            ),
            EntertainmentItem(
                "Series", "Binge your favorites",
                listOf(androidx.compose.ui.graphics.Color(0xFFB04A54), androidx.compose.ui.graphics.Color(0xFF351923)), null
            ),
            EntertainmentItem(
                "Music", "Listen to your favorites",
                listOf(androidx.compose.ui.graphics.Color(0xFF287D91), androidx.compose.ui.graphics.Color(0xFF142C48)), null
            ),
            EntertainmentItem(
                "Sports", "Live the action",
                listOf(androidx.compose.ui.graphics.Color(0xFF39845B), androidx.compose.ui.graphics.Color(0xFF152D25)), null
            ),
            EntertainmentItem(
                "YouTube", "Watch what's trending",
                listOf(androidx.compose.ui.graphics.Color(0xFFB64A36), androidx.compose.ui.graphics.Color(0xFF3A1B20)), null
            )
        )

        @JvmField val WALL_KEYS: Array<String> = arrayOf(
            "photo:tessellated-pavement.jpg",
            "photo:grose-valley.jpg",
            "photo:albury-storm.jpg",
            "photo:aresquiers-beach.jpg",
            "photo:vang-vieng-sunset.jpg",
            "aurora", "midnight", "sunset", "ocean", "graphite"
        )

        @JvmField val WALL_NAME_RESOURCES: IntArray = intArrayOf(
            R.string.wallpaper_tessellated_pavement, R.string.wallpaper_grose_valley,
            R.string.wallpaper_albury_storm, R.string.wallpaper_aresquiers_beach,
            R.string.wallpaper_vang_vieng_sunset, R.string.wallpaper_aurora,
            R.string.wallpaper_midnight, R.string.wallpaper_sunset, R.string.wallpaper_ocean,
            R.string.wallpaper_graphite
        )

        const val CUSTOM_WALL_KEY = "custom"
        const val FOLDER_SHUFFLE_WALL_KEY = "folder_shuffle"

        @JvmField val TVOS_CARD_PKGS: Set<String> = setOf(
            TV_SETTINGS, "com.android.vending", "com.mitv.dream",
            "com.spotify.tv.android", "com.spotify.music"
        )

        @JvmStatic
        fun wallName(c: Context, i: Int): String {
            if (i < 0 || i >= WALL_NAME_RESOURCES.size) return ""
            return I18n.resourceString(c, WALL_NAME_RESOURCES[i])
        }

        @JvmStatic
        internal fun customNamePrefs(c: Context): SharedPreferences =
            c.getSharedPreferences("app_custom_names", Context.MODE_PRIVATE)

        @JvmStatic
        fun getCustomAppName(c: Context, key: String?, pkg: String?, fallback: String?): String? {
            val sp = customNamePrefs(c)
            if (!key.isNullOrEmpty()) {
                val byKey = sp.getString("key:$key", null)
                if (!byKey.isNullOrBlank()) return byKey.trim()
            }
            if (!pkg.isNullOrEmpty()) {
                val byPkg = sp.getString("pkg:$pkg", null)
                if (!byPkg.isNullOrBlank()) return byPkg.trim()
            }
            return fallback
        }

        @JvmStatic
        fun hasCustomAppName(c: Context, key: String?, pkg: String?): Boolean {
            val sp = customNamePrefs(c)
            if (!key.isNullOrEmpty() && sp.contains("key:$key")) return true
            return !pkg.isNullOrEmpty() && sp.contains("pkg:$pkg")
        }

        @JvmStatic
        fun setCustomAppName(c: Context, key: String?, pkg: String?, customName: String?) {
            val ed = customNamePrefs(c).edit()
            val trimmed = customName?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                if (!key.isNullOrEmpty()) ed.remove("key:$key")
                if (!pkg.isNullOrEmpty()) ed.remove("pkg:$pkg")
            } else {
                if (!key.isNullOrEmpty()) ed.putString("key:$key", trimmed)
                if (!pkg.isNullOrEmpty() && pkg != c.packageName) {
                    ed.putString("pkg:$pkg", trimmed)
                }
            }
            ed.apply()
        }

        @JvmField
        var activeInstance: MainActivity? = null

        @Volatile
        private var sLowRam1Gb: Boolean? = null

        @JvmStatic
        internal fun isLowRam1Gb(c: Context?): Boolean {
            sLowRam1Gb?.let { return it }
            var low = false
            try {
                if (c != null) {
                    val am = c.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    if (am != null) {
                        val mi = ActivityManager.MemoryInfo()
                        am.getMemoryInfo(mi)
                        low = mi.totalMem > 0 && mi.totalMem <= 1_100_000_000L
                    }
                }
            } catch (_: Throwable) {
            }
            sLowRam1Gb = low
            return low
        }

        @JvmStatic
        internal fun drawableToBitmap(drawable: Drawable): Bitmap {
            val width = Math.max(1, drawable.intrinsicWidth)
            val height = Math.max(1, drawable.intrinsicHeight)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            return bitmap
        }

        @JvmStatic
        internal fun bakeShade(b: Bitmap): Bitmap {
            val p = Paint(Paint.DITHER_FLAG)
            p.shader = LinearGradient(
                0f, 0f, 0f, b.height.toFloat(),
                intArrayOf(0x14000000, 0x40000000, 0xB3000000.toInt()),
                null, Shader.TileMode.CLAMP
            )
            Canvas(b).drawRect(0f, 0f, b.width.toFloat(), b.height.toFloat(), p)
            return b
        }

        @JvmStatic
        internal fun makeWallpaperBase(style: String): Bitmap {
            val w = 192
            val h = 108
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val base: Int
            val colors: IntArray
            when (style) {
                "midnight" -> {
                    base = 0xFF04060F.toInt()
                    colors = intArrayOf(0xFF1B2A6B.toInt(), 0xFF0F3D63.toInt(), 0xFF2B1B5E.toInt(), 0xFF14254F.toInt(), 0xFF22306E.toInt())
                }
                "sunset" -> {
                    base = 0xFF140812.toInt()
                    colors = intArrayOf(0xFFB0412E.toInt(), 0xFF8E2C6E.toInt(), 0xFFD08A2E.toInt(), 0xFF6B2A8E.toInt(), 0xFFC0563A.toInt())
                }
                "ocean" -> {
                    base = 0xFF031418.toInt()
                    colors = intArrayOf(0xFF0C6E86.toInt(), 0xFF0B8C76.toInt(), 0xFF1A4FA0.toInt(), 0xFF0E5E6E.toInt(), 0xFF2A7FB0.toInt())
                }
                "graphite" -> {
                    base = 0xFF0C0C0E.toInt()
                    colors = intArrayOf(0xFF3A3A42.toInt(), 0xFF2A2C34.toInt(), 0xFF4A4A52.toInt(), 0xFF26262C.toInt(), 0xFF34363E.toInt())
                }
                else -> {
                    base = 0xFF080C1E.toInt()
                    colors = intArrayOf(0xFF4B2DB0.toInt(), 0xFF0B7F8C.toInt(), 0xFFB02F6E.toInt(), 0xFFC27A2C.toInt(), 0xFF2150C0.toInt())
                }
            }
            c.drawColor(base)
            val blobs = arrayOf(
                floatArrayOf(0.14f, 0.18f, 0.62f),
                floatArrayOf(0.88f, 0.22f, 0.50f),
                floatArrayOf(0.72f, 0.92f, 0.55f),
                floatArrayOf(0.20f, 0.95f, 0.42f),
                floatArrayOf(0.50f, 0.45f, 0.38f)
            )
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            for (i in colors.indices) {
                val col = colors[i]
                p.shader = RadialGradient(
                    blobs[i][0] * w, blobs[i][1] * h, blobs[i][2] * w,
                    intArrayOf((col and 0xD9FFFFFF.toInt()), (col and 0x59FFFFFF.toInt()), (col and 0x00FFFFFF)),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
                )
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            }
            return b
        }

        @JvmStatic
        internal fun drawGear(c: Canvas, cx: Float, cy: Float, r: Float, color: Int, holeColor: Int) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = color
            val teeth = 12
            val tw = r * 0.30f
            val th = r * 0.30f
            for (i in 0 until teeth) {
                c.save()
                c.rotate(i * 360f / teeth, cx, cy)
                c.drawRoundRect(cx - tw / 2f, cy - r - th * 0.55f, cx + tw / 2f, cy - r + th, tw * 0.25f, tw * 0.25f, p)
                c.restore()
            }
            c.drawCircle(cx, cy, r, p)
            p.color = holeColor
            c.drawCircle(cx, cy, r * 0.42f, p)
            p.color = color
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.08f
            c.drawCircle(cx, cy, r * 0.62f, p)
        }

        @JvmStatic
        internal fun topShade(c: Canvas, w: Int, h: Int) {
            val p = Paint(Paint.DITHER_FLAG)
            p.shader = LinearGradient(0f, 0f, 0f, h * 0.2f, 0x66000000, 0x00000000, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h * 0.2f, p)
        }

        @JvmStatic
        internal fun mixContinue(base: List<Suggestions.Item>?, cw: List<Suggestions.Item>): List<Suggestions.Item> {
            val out = ArrayList(cw.subList(0, Math.min(6, cw.size)))
            if (base != null) out.addAll(base)
            return out
        }
    }
}