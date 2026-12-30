package com.example.diytvos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.widget.FrameLayout
import android.widget.Toast
import java.io.File
import org.json.JSONObject

fun drawEthernet(c: Canvas, s: Int, color: Int) {}
fun drawWifi(c: Canvas, s: Int, bars: Int, on: Int, off: Int) {}
fun navSound(context: Context, ev: KeyEvent) {}

class SearchPanel(val context: Context) {
    val mic: View? = null
    val layer: FrameLayout? = null
    fun listen() {}
    fun release() {}
    fun dispatch(ev: KeyEvent): Boolean = false
    fun show(query: String?, callback: Runnable? = null) {}
}

class WeatherView @JvmOverloads constructor(
    context: Context,
    compact: Boolean = false,
    unit: Float = 1f,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    companion object {
        const val COMPACT_W = 120
        const val COMPACT_H = 60
    }
    fun update(data: Any?) {}
}

object AirPlayGuard {
    @JvmStatic fun check(context: Context, force: Boolean) {}
}

object LocalAdb {
    const val ADB_MODE_PERSISTENT = 1
    const val ADB_MODE_WIFI = 2
    @JvmStatic @Volatile var volWatchConnected: Boolean = false
    @JvmStatic fun scheduleKeepAliveRepair(context: Context, delay: Long) {}
    @JvmStatic fun ensureKeepAliveWatchdog(context: Context) {}
    @JvmStatic fun getAdbMode(context: Context): Int = 0
    @JvmStatic fun grantVolumeLongPressPermissionIfNeeded(context: Context, callback: Runnable?) {}
    @JvmStatic fun shouldAutoRepairAccessibility(context: Context): Boolean = false
    @JvmStatic fun hasWriteSecureSettings(context: Context): Boolean = false
    @JvmStatic fun hasDumpPermission(context: Context): Boolean = false
    @JvmStatic fun hasVolumeLongPressPermission(context: Context): Boolean = false
    fun interface VolumeKeyListener {
        fun onKey(dir: Int, down: Boolean, isRepeat: Boolean)
    }
    fun interface VolumeKeyCondition {
        fun shouldWatch(): Boolean
    }
    @JvmStatic fun watchVolumeKeys(context: Context, listener: VolumeKeyListener, condition: VolumeKeyCondition) {}
}

object AppUpdater {
    @JvmStatic fun cleanupUpdatesFolderOnStartup(context: Context) {
        UpdateCenterEngine.cleanupOldDownloads(context)
    }
    @JvmStatic fun checkAutoUpdateIfNeeded(context: Context) {}
}

object AdbWifi {
    @JvmStatic fun dismissPairingOverlay() {}
}

open class SetupActivity : Activity() {
    companion object {
        @JvmStatic fun done(context: Context): Boolean = true
    }
}

object BootReceiver {
    @JvmStatic fun isLaunchOnBootEnabled(context: Context): Boolean = false
    @JvmStatic fun triggerFastBootSequenceIfNeeded(context: Context) {}
    @JvmStatic fun launchHomeImmediately(context: Context) {}
}

object Perms {
    @JvmStatic fun isDefaultHome(context: Context): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
            val ri = context.packageManager.resolveActivity(
                intent,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
            )
            ri?.activityInfo?.packageName == context.packageName
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic fun requestDefaultHome(context: Context) {
        val actions = arrayOf(
            android.provider.Settings.ACTION_HOME_SETTINGS,
            android.provider.Settings.ACTION_SETTINGS
        )
        for (action in actions) {
            try {
                context.startActivity(
                    Intent(action)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return
            } catch (_: android.content.ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        val appContext = context.applicationContext ?: context
        val showFailureToast = Runnable {
            Toast.makeText(
                appContext,
                "Unable to open Android Settings. Set DIYTVOS as your default launcher from system Settings.",
                Toast.LENGTH_SHORT
            ).show()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showFailureToast.run()
        } else {
            Handler(Looper.getMainLooper()).post(showFailureToast)
        }
    }
    @JvmStatic fun listenerSupported(context: Context): Boolean = false
    @JvmStatic fun requestListener(context: Context) {}
    @JvmStatic fun isAnySystemLauncherPackage(context: Context, pkg: String?): Boolean = false
}

object ButtonMapper {
    const val VOLUME_FIX_MODE_1 = 1
    const val VOLUME_FIX_MODE_2 = 2
    const val VOLUME_FIX_MODE_3 = 3

    @JvmStatic fun getVolumeHoldFixMode(context: Context): Int = VOLUME_FIX_MODE_1
    @JvmStatic fun isVolumeHoldFixEnabled(context: Context): Boolean = false
    @JvmStatic fun isKeyCustomMapped(context: Context, keyCode: Int): Boolean = false
    @JvmStatic fun handleKeyEvent(context: Context, event: KeyEvent): Boolean = false
    @JvmStatic fun isHomeFixEnabled(context: Context): Boolean = false
}

object LockScreen {
    @JvmStatic fun getAutoLockMinutes(context: Context): Int = 0
    @JvmStatic fun isLocked(context: Context): Boolean = false
}

open class LockScreenActivity : Activity()

object IdlePhoto {
    @JvmStatic fun next(context: Context, kind: Any?, custom: Any?, dir: Any?, w: Int, h: Int): Bitmap? = null
}

open class LiquidGlass(
    radius: Float,
    color: Int,
    source: Any?,
    screenW: Int,
    screenH: Int,
    unit: Float
) : GradientDrawable() {
    constructor(
        radius: Int,
        color: Int,
        source: Any?,
        screenW: Int,
        screenH: Int,
        unit: Float
    ) : this(radius.toFloat(), color, source, screenW, screenH, unit)

    var lens: Number = 0f
    var rimStrength: Number = 0f
    fun adaptive(): LiquidGlass = this
}

open class WatchCloud {
    class Item {
        var contentId: String? = null
        var title: String? = null
        @get:JvmName("getIsSeries")
        var isSeries: Boolean = false
        var season: Int = -1
        var episode: Int = -1
        var duration: Long = 0L
        var position: Long = 0L
        var upNext: Boolean = false
        var fraction: Float = 0f
        var baseId: String? = null
        var poster: String? = null
        var backdrop: String? = null
        fun fraction(): Float = fraction
        fun baseId(): String? = baseId
        fun isSeries(): Boolean = isSeries
    }
    var profile: Any? = null
    open fun profile(): Any? = profile
    open fun loadCache(p: Any?): MutableList<Item>? = null
    open fun continueWatching(p: Any?, limit: Int): MutableList<Item>? = null
    open fun name(): String = "Cloud"
    open fun popupEnabled(): Boolean = false
    open fun isSignedIn(): Boolean = false
    open fun ownsPackage(pkg: String?): Boolean = false
}

class WatchPopup(val sceneHome: Any, val cloud: Any?) {
    fun owns(pkg: String?): Boolean = false
    fun focusRow(tile: View?): Boolean = false
    fun onLauncherResume(owned: Boolean) {}
    fun onLauncherPause() {}
    fun invalidateGlass() {}
    fun clearTransientMemory() {}
    fun release() {}
    fun isShowing(): Boolean = false
    fun isTopRowFocus(f: View?): Boolean = false
    fun onTileFocus(tile: View?, pkg: String?, enabled: Boolean) {}
}

class NuvioCloud(context: Context) : WatchCloud() {
    override fun ownsPackage(pkg: String?): Boolean = false
    override fun popupEnabled(): Boolean = false
    override fun isSignedIn(): Boolean = false
    override fun profile(): Any? = null
    override fun loadCache(p: Any?): MutableList<Item>? = null
    override fun continueWatching(p: Any?, limit: Int): MutableList<Item>? = null
    override fun name(): String = "Nuvio"

    companion object {
        fun installedApps(c: Context): List<String> {
            val out = mutableListOf<String>()
            if (Suggestions.installed(c, "com.nuvio.tv")) out.add("com.nuvio.tv")
            return out
        }

        fun titleLinks(isSeries: Boolean, imdbId: String): List<String> {
            val type = if (isSeries) "series" else "movie"
            return listOf(
                "nuvio://detail/$type/$imdbId",
                "stremio:///detail/$type/$imdbId" + (if (!isSeries) "/$imdbId" else ""),
                "https://www.imdb.com/title/$imdbId/"
            )
        }
    }
}

class StremioCloud(context: Context) : WatchCloud() {
    override fun ownsPackage(pkg: String?): Boolean = false
    override fun popupEnabled(): Boolean = false
    override fun isSignedIn(): Boolean = false
    override fun profile(): Any? = null
    override fun loadCache(p: Any?): MutableList<Item>? = null
    override fun continueWatching(p: Any?, limit: Int): MutableList<Item>? = null
    override fun name(): String = "Stremio"
}

@Suppress("UNUSED_PARAMETER", "unused")
object NowInCinemas {
    const val EMPTY_RETRY_MS = 15 * 60_000L
    const val SRC_ALLOCINE = "allocine"
    const val SRC_JUSTWATCH = "justwatch"

    class Film {
        var title: String = ""
        var poster: String? = null
        var rating: Float = 0f
        var ratingMax: Int = 10
        var source: String = ""
        var page: String = ""
    }

    class Result(
        val films: List<Film> = emptyList(),
        val failed: Boolean = false
    )

    fun signature(c: Context): String = ""
    fun isFresh(c: Context): Boolean = false
    fun cached(c: Context): List<Film> = emptyList()
    fun syncTrailers(c: Context, films: List<Film>, force: Boolean) {}
    fun fetch(c: Context): Result = Result()
    fun store(c: Context, sig: String, films: List<Film>) {}
    fun displayDate(c: Context, f: Film): String = ""
    fun country(c: Context): String = ""
    fun localTrailer(c: Context, f: Film): File? = null
    fun playInApp(host: MainActivity, f: Film, local: File?, mp4: String?): Boolean = false
    fun trailerMp4(c: Context, f: Film): String = ""
    fun youtubeId(c: Context, f: Film): String = ""
    fun openYoutube(host: MainActivity, f: Film, yt: String) {}
}



object MediaWatchService {
    @JvmStatic val instance: MediaWatchService? = null
    @JvmStatic fun ensureSessionTracking(context: Context) {}
    @JvmStatic fun pollActiveSessionsAsync(context: Context) {}
    @JvmStatic fun pollActiveSessionsImmediate(context: Context) {}
    @JvmStatic fun granted(context: Context): Boolean = true
    @JvmStatic fun requestInterruptionFilter(filter: Int) {}
    object Store {
        class Item {
            var key: String? = null
            var remainingMin: Int = 0
            var overview: String? = null
            var progress: Float = 0f
            var backdrop: String? = null
            var title: String? = null
            var pkg: String? = null
        }
        @JvmStatic fun listForPackage(context: Context, pkg: String?, limit: Int): MutableList<Item> = ArrayList()
        @JvmStatic @JvmOverloads fun remove(context: Context, key: String? = null, pkg: String? = null, title: String? = null) {}
        @JvmStatic fun openContinueItem(context: Context, item: Any?, callback: Runnable?) {}
    }
}

object SleepReceiver {
    fun timerLeft(context: Context): Int = 0
    fun setTimer(context: Context, minutes: Int) {}
}

open class SettingsActivity : Activity() {
    companion object {
        const val BUTTON_MAPPER = "button_mapper"
        const val PROFILES = "profiles"
        @JvmStatic fun clearPrewarmCache() {}
    }
}

// Extension properties and methods on MainActivity for SceneHome compatibility
val MainActivity.prefs: SharedPreferences
    get() = getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE)

fun MainActivity.dp(u: Float): Int =
    (u * resources.displayMetrics.density).toInt()

val MainActivity.glassSource: Any?
    get() = null

val MainActivity.screenW: Int
    get() = resources.displayMetrics.widthPixels

val MainActivity.screenH: Int
    get() = resources.displayMetrics.heightPixels

val MainActivity.unit: Float
    get() = resources.displayMetrics.density

val MainActivity.menuLayer: ViewGroup?
    get() = null

fun MainActivity.cwEnabled(): Boolean = true

val MainActivity.handler: Handler
    get() = Handler(Looper.getMainLooper())

var MainActivity.glassBg: Bitmap?
    get() = null
    set(value) {}

fun MainActivity.invalidateGlass() {}

fun MainActivity.roundedOutline(radii: FloatArray): android.view.ViewOutlineProvider? = null

fun MainActivity.openHeroItem(item: Any?) {}

val MainActivity.all: Map<String, Any>
    get() = emptyMap()

fun MainActivity.launchAnimated(v: View?, e: Any?) {}

fun MainActivity.showLaunchDim() {}

fun MainActivity.noteLaunched(pkg: String?) {}

fun MainActivity.clearLaunchDim() {}

internal val MainActivity.apps: MutableList<MainActivity.AppEntry>
    get() = ArrayList()

val MainActivity.classicCwCards: MutableList<Any>
    get() = ArrayList()

fun MainActivity.refreshClassicCwAfterRemove(pkg: String?, idx: Int) {}

fun MainActivity.showMenu(anchor: View?, title: String?, labels: List<String?>, actions: List<Runnable?>, destructive: Int) {}

internal val MainActivity.otherApps: MutableList<MainActivity.AppEntry?>
    get() = ArrayList()

fun MainActivity.match(): ViewGroup.LayoutParams =
    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

fun MainActivity.setOtherApp(v: View?, b: Boolean) {}
internal fun MainActivity.setOtherApp(a: MainActivity.AppEntry?, b: Boolean) {}

fun MainActivity.saveOrder() {}

fun MainActivity.addBlurredBackdrop(parent: ViewGroup, color: Int) {}

fun MainActivity.buildGrid() {}

fun MainActivity.isSettings(a: Any?): Boolean = false

fun MainActivity.promptRenameApp(a: Any?, onRenamed: Runnable) {}

fun MainActivity.promptChangeAppIcon(a: Any?, onIconChanged: Runnable) {}

fun MainActivity.setHidden(a: Any?, hidden: Boolean) {}

fun MainActivity.startSafe(intent: Intent?) {}

fun MainActivity.goTop() {}

var MainActivity.returningFromSettings: Boolean
    get() = false
    set(value) {}

val MainActivity.wallStyle: Int
    get() = 0

fun MainActivity.setWallpaper(style: Int) {}

fun MainActivity.switchProfile(id: String) {}

fun MainActivity.showProfilePicker(show: Boolean) {}

fun MainActivity.showWeather() {}

fun MainActivity.showSearch(query: String?) {}

fun MainActivity.showControlCenter() {}

fun MainActivity.loadApps() {}

val MainActivity.root: ViewGroup?
    get() = window.decorView as? ViewGroup

fun MainActivity.toast(message: String?) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

fun MainActivity.appLabel(pkg: String?): String? = pkg

val MainActivity.LIFT: Interpolator
    get() = DecelerateInterpolator(1.5f)

val MainActivity.EASE: Interpolator
    get() = AccelerateDecelerateInterpolator()

val MainActivity.SETTINGS_KEY: String
    get() = "settings"

val MainActivity.TV_SETTINGS: String
    get() = "tv_settings"

val MainActivity.INPUTS_KEY: String
    get() = "inputs"

val MainActivity.PRESENT_KEY: String
    get() = "present"

val MainActivity.PREF_ORDER: String
    get() = "pref_order"

val MainActivity.PREF_OTHER: String
    get() = "pref_other"

internal val MainActivity.sceneHome: SceneHome?
    get() = null

val MainActivity.classicDashboardCards: MutableList<View>
    get() = ArrayList()

fun MainActivity.refreshClassicDashboard() {}
