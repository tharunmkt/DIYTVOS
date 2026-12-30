package com.example.diytvos

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.graphics.scale
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Locale
import java.util.TimeZone
import java.util.WeakHashMap
import java.util.concurrent.ExecutorService
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Default Home Dashboard displayed when no application is selected, when focus is on
 * non-app elements (Settings, More, top bar), or when the focused app has no Continue Watching items.
 *
 * Displays 4 customizable Liquid Glass widgets in one horizontal row:
 *  1. Prayer Times: Daily prayer schedule and live countdown to the next prayer.
 *  2. Football Matches: Upcoming matches, live scores, and favorite teams.
 *  3. Latest Releases: Recently released movies and TV series from streaming platforms.
 *  4. Weather: Current conditions and forecast.
 * Further optional cards: cricket, news, top media and Now in Cinemas (films in cinemas, with trailers).
 */
@Suppress("unused")
object HomeDashboard {

    private const val PREF = "home_dashboard_prefs"
    private const val KEY_ENABLED = "dashboard_enabled"
    private const val KEY_SHOW_WHEN_NO_CW = "show_when_no_cw"
    private const val KEY_W_PRAYER = "widget_prayer"
    private const val KEY_W_FOOTBALL = "widget_football"
    private const val KEY_W_RELEASES = "widget_releases"
    private const val KEY_W_WEATHER = "widget_weather"
    private const val KEY_W_CRICKET = "widget_cricket"
    private const val KEY_W_NEWS = "widget_news"
    private const val KEY_W_TOP_MEDIA = "widget_top_media"
    private const val KEY_W_CINEMAS = "widget_now_in_cinemas"
    private const val KEY_W_NOTES = "widget_notes"
    private const val KEY_W_CALENDAR = "widget_calendar"
    private const val KEY_W_CLEANUP = "widget_cleanup"
    private const val KEY_WIDGET_ORDER = "widget_order"
    private const val KEY_CONTEXTUAL_ORDER = "contextual_widget_order_enabled"
    private const val KEY_ALL_DEFAULT_V2 = "widgets_all_default_v2"

    const val WIDGET_PRAYER = "prayer"
    const val WIDGET_FOOTBALL = "football"
    const val WIDGET_RELEASES = "releases"
    const val WIDGET_WEATHER = "weather"
    const val WIDGET_CRICKET = "cricket"
    const val WIDGET_NEWS = "news"
    const val WIDGET_TOP_MEDIA = "top_media"
    const val WIDGET_CINEMAS = "now_in_cinemas"
    const val WIDGET_NOTES = "notes"
    const val WIDGET_CALENDAR = "calendar"
    const val WIDGET_CLEANUP = "cleanup"

    @JvmField
    val DEFAULT_WIDGET_IDS = arrayOf(
        WIDGET_PRAYER, WIDGET_FOOTBALL, WIDGET_RELEASES, WIDGET_WEATHER,
        WIDGET_CRICKET, WIDGET_NEWS, WIDGET_TOP_MEDIA, WIDGET_CINEMAS,
        WIDGET_NOTES, WIDGET_CALENDAR, WIDGET_CLEANUP
    )

    @Volatile
    private var sMovingWidgetId: String? = null
    @Volatile
    private var sLastRenderedOrder: List<String> = emptyList()
    private val sCleanupWidgetRefreshers = WeakHashMap<View, Runnable>()

    @JvmStatic
    fun notifyMemoryCleaned() {
        MAIN.post {
            for (r in ArrayList(sCleanupWidgetRefreshers.values)) {
                try {
                    r.run()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private const val KEY_PRAYER_METHOD = "prayer_method" // Default 13 (Diyanet / Turkey & region)
    private const val KEY_PRAYER_LOC_AUTO = "prayer_loc_auto"
    private const val KEY_PRAYER_LOC_NAME = "prayer_loc_name"
    private const val KEY_PRAYER_LOC_LAT = "prayer_loc_lat"
    private const val KEY_PRAYER_LOC_LON = "prayer_loc_lon"
    private const val KEY_PRAYER_CACHE_JSON = "prayer_cache_json"
    private const val KEY_PRAYER_CACHE_DAY = "prayer_cache_day"
    private const val KEY_PRAYER_CACHE_CITY = "prayer_cache_city"

    /** Popular quick-pick cities for Prayer Times: { "City, Country", "lat", "lon" }. */
    @JvmField
    val PRAYER_POPULAR_CITIES = arrayOf(
        arrayOf("Istanbul, Turkey", "41.0082", "28.9784"),
        arrayOf("Ankara, Turkey", "39.9334", "32.8597"),
        arrayOf("Izmir, Turkey", "38.4237", "27.1428"),
        arrayOf("Baku, Azerbaijan", "40.4093", "49.8671"),
        arrayOf("Mecca, Saudi Arabia", "21.3891", "39.8579"),
        arrayOf("Medina, Saudi Arabia", "24.5247", "39.5692"),
        arrayOf("Riyadh, Saudi Arabia", "24.7136", "46.6753"),
        arrayOf("Dubai, UAE", "25.2048", "55.2708"),
        arrayOf("Cairo, Egypt", "30.0444", "31.2357"),
        arrayOf("London, United Kingdom", "51.5074", "-0.1278"),
        arrayOf("Berlin, Germany", "52.5200", "13.4050"),
        arrayOf("Paris, France", "48.8566", "2.3522"),
        arrayOf("New York, United States", "40.7128", "-74.0060"),
        arrayOf("Toronto, Canada", "43.6532", "-79.3832"),
        arrayOf("Jakarta, Indonesia", "-6.2088", "106.8456"),
        arrayOf("Kuala Lumpur, Malaysia", "3.1390", "101.6869"),
        arrayOf("Karachi, Pakistan", "24.8607", "67.0011"),
        arrayOf("Dhaka, Bangladesh", "23.8103", "90.4125"),
        arrayOf("Sarajevo, Bosnia", "43.8563", "18.4131"),
        arrayOf("S\u00e3o Paulo, Brazil", "-23.5505", "-46.6333")
    )

    private const val KEY_FAV_TEAMS = "football_fav_teams"
    private const val KEY_FOOTBALL_LEAGUE = "football_league"
    private const val KEY_FOOTBALL_CACHE_JSON = "football_cache_json"
    private const val KEY_FOOTBALL_CACHE_TS = "football_cache_ts"

    private const val KEY_RELEASES_AUTO = "releases_countries_auto"
    private const val KEY_RELEASES_SET = "releases_countries_set"
    private const val KEY_RELEASES_CACHE_JSON = "releases_cache_json"
    private const val KEY_RELEASES_CACHE_SIG = "releases_cache_sig"
    private const val KEY_RELEASES_CACHE_TS = "releases_cache_ts"
    private const val KEY_NEWS_COUNTRY = "news_country"
    private const val KEY_NEWS_CACHE_JSON = "news_cache_json"
    private const val KEY_NEWS_CACHE_SIG = "news_cache_sig"

    /**
     * Supported countries for Latest Releases widget: { ISO-3166 alpha-2 code, Display Name, UI language code }.
     */
    @JvmField
    val RELEASES_COUNTRIES = arrayOf(
        arrayOf("TR", "Türkiye (Turkey)", "tr"),
        arrayOf("AZ", "Azərbaycan (Azerbaijan)", "az"),
        arrayOf("US", "United States", "en"),
        arrayOf("GB", "United Kingdom", "en"),
        arrayOf("DE", "Deutschland (Germany)", "de"),
        arrayOf("FR", "France", "fr"),
        arrayOf("ES", "España (Spain)", "es"),
        arrayOf("IT", "Italia (Italy)", "it"),
        arrayOf("PT", "Portugal", "pt"),
        arrayOf("BR", "Brasil (Brazil)", "pt"),
        arrayOf("RU", "Россия (Russia)", "ru"),
        arrayOf("UA", "Україна (Ukraine)", "uk"),
        arrayOf("SA", "السعودية (Saudi Arabia)", "ar"),
        arrayOf("EG", "مصر (Egypt)", "ar"),
        arrayOf("IN", "India", "en"),
        arrayOf("KR", "South Korea", "en"),
        arrayOf("JP", "Japan", "en")
    )

    /**
     * Supported countries/editions for Live News widget: { ISO code (gl), Display Name, Google News hl, ceid }.
     */
    @JvmField
    val NEWS_COUNTRIES = arrayOf(
        arrayOf("US", "\uD83C\uDDFA\uD83C\uDDF8  United States", "en-US", "US:en"),
        arrayOf("GB", "\uD83C\uDDEC\uD83C\uDDE7  United Kingdom", "en-GB", "GB:en"),
        arrayOf("CA", "\uD83C\uDDE8\uD83C\uDDE6  Canada", "en-CA", "CA:en"),
        arrayOf("AU", "\uD83C\uDDE6\uD83C\uDDFA  Australia", "en-AU", "AU:en"),
        arrayOf("TR", "\uD83C\uDDF9\uD83C\uDDF7  Türkiye (Turkey)", "tr", "TR:tr"),
        arrayOf("BR", "\uD83C\uDDE7\uD83C\uDDF7  Brasil (Brazil)", "pt-BR", "BR:pt-419"),
        arrayOf("PT", "\uD83C\uDDF5\uD83C\uDDF9  Portugal", "pt-PT", "PT:pt-150"),
        arrayOf("DE", "\uD83C\uDDE9\uD83C\uDDEA  Deutschland (Germany)", "de", "DE:de"),
        arrayOf("FR", "\uD83C\uDDEB\uD83C\uDDF7  France", "fr", "FR:fr"),
        arrayOf("ES", "\uD83C\uDDEA\uD83C\uDDF8  España (Spain)", "es", "ES:es"),
        arrayOf("MX", "\uD83C\uDDF2\uD83C\uDDFD  México (Mexico)", "es-419", "MX:es-419"),
        arrayOf("IT", "\uD83C\uDDEE\uD83C\uDDF9  Italia (Italy)", "it", "IT:it"),
        arrayOf("RU", "\uD83C\uDDF7\uD83C\uDDFA  Россия (Russia)", "ru", "RU:ru"),
        arrayOf("UA", "\uD83C\uDDFA\uD83C\uDDE6  Україна (Ukraine)", "uk", "UA:uk"),
        arrayOf("PL", "\uD83C\uDDF5\uD83C\uDDF1  Polska (Poland)", "pl", "PL:pl"),
        arrayOf("SE", "\uD83C\uDDF8\uD83C\uDDEA  Sverige (Sweden)", "sv", "SE:sv"),
        arrayOf("IN", "\uD83C\uDDEE\uD83C\uDDF3  India", "en-IN", "IN:en"),
        arrayOf("AZ", "\uD83C\uDDE6\uD83C\uDDFF  Azərbaycan (Azerbaijan)", "az", "AZ:az"),
        arrayOf("SA", "\uD83C\uDDF8\uD83C\uDDE6  السعودية (Saudi Arabia)", "ar", "SA:ar"),
        arrayOf("EG", "\uD83C\uDDEA\uD83C\uDDEC  مصر (Egypt)", "ar", "EG:ar"),
        arrayOf("IL", "\uD83C\uDDEE\uD83C\uDDF1  ישראל (Israel)", "he", "IL:he"),
        arrayOf("JP", "\uD83C\uDDEF\uD83C\uDDF5  日本 (Japan)", "ja", "JP:ja"),
        arrayOf("KR", "\uD83C\uDDF0\uD83C\uDDF7  대한민국 (South Korea)", "ko", "KR:ko"),
        arrayOf("TW", "\uD83C\uDDF9\uD83C\uDDFC  台灣 (Taiwan)", "zh-TW", "TW:zh-Hant"),
        arrayOf("CN", "\uD83C\uDDE8\uD83C\uDDF3  中国 (China)", "zh-CN", "CN:zh-Hans"),
        arrayOf("VN", "\uD83C\uDDFB\uD83C\uDDF3  Vi\u1ec7t Nam (Vietnam)", "vi", "VN:vi")
    )

    private val EXEC: ExecutorService = Ui.newIdlePool(3, 20L, "dash-io")
    private val NEWS_EXEC: ExecutorService = Ui.newIdlePool(1, 20L, "dash-news")
    private val MAIN = Handler(Looper.getMainLooper())

    private fun prefs(c: Context): SharedPreferences {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!sp.getBoolean(KEY_ALL_DEFAULT_V2, false)) {
            sp.edit {
                putBoolean(KEY_ALL_DEFAULT_V2, true)
                putBoolean(KEY_W_CRICKET, true)
                putBoolean(KEY_W_NEWS, true)
                putBoolean(KEY_W_TOP_MEDIA, true)
            }
        }
        return sp
    }

    @JvmStatic
    fun isEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_ENABLED, true)

    @JvmStatic
    fun setEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_ENABLED, en) }
    }

    @JvmStatic
    fun isShowWhenNoCw(c: Context): Boolean = prefs(c).getBoolean(KEY_SHOW_WHEN_NO_CW, true)

    @JvmStatic
    fun setShowWhenNoCw(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_SHOW_WHEN_NO_CW, en) }
    }

    @JvmStatic
    fun isWidgetPrayerEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_PRAYER, true)

    @JvmStatic
    fun setWidgetPrayerEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_PRAYER, en) }
    }

    @JvmStatic
    fun isWidgetFootballEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_FOOTBALL, true)

    @JvmStatic
    fun setWidgetFootballEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_FOOTBALL, en) }
    }

    @JvmStatic
    fun isWidgetReleasesEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_RELEASES, true)

    @JvmStatic
    fun setWidgetReleasesEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_RELEASES, en) }
    }

    @JvmStatic
    fun isWidgetWeatherEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_WEATHER, true)

    @JvmStatic
    fun setWidgetWeatherEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_WEATHER, en) }
    }

    @JvmStatic
    fun isWidgetCricketEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_CRICKET, true)

    @JvmStatic
    fun setWidgetCricketEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_CRICKET, en) }
    }

    @JvmStatic
    fun isWidgetNewsEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_NEWS, true)

    @JvmStatic
    fun setWidgetNewsEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_NEWS, en) }
    }

    @JvmStatic
    fun isWidgetTopMediaEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_TOP_MEDIA, true)

    @JvmStatic
    fun setWidgetTopMediaEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_TOP_MEDIA, en) }
    }

    @JvmStatic
    fun isWidgetCinemasEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_CINEMAS, true)

    @JvmStatic
    fun setWidgetCinemasEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_CINEMAS, en) }
    }

    @JvmStatic
    fun isWidgetNotesEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_NOTES, true)

    @JvmStatic
    fun setWidgetNotesEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_NOTES, en) }
    }

    @JvmStatic
    fun isWidgetCalendarEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_CALENDAR, true)

    @JvmStatic
    fun setWidgetCalendarEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_CALENDAR, en) }
    }

    @JvmStatic
    fun isWidgetCleanupEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_W_CLEANUP, true)

    @JvmStatic
    fun setWidgetCleanupEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_W_CLEANUP, en) }
    }

    @JvmStatic
    fun getWidgetOrder(c: Context): List<String> {
        val raw = prefs(c).getString(KEY_WIDGET_ORDER, "").orEmpty()
        val out = ArrayList<String>()
        if (raw.isNotEmpty()) {
            for (part in raw.split(",")) {
                val p = part.trim()
                if (p.isNotEmpty() && !out.contains(p) && DEFAULT_WIDGET_IDS.contains(p)) {
                    out.add(p)
                }
            }
        }
        for (def in DEFAULT_WIDGET_IDS) {
            if (!out.contains(def)) {
                out.add(def)
            }
        }
        return out
    }

    @JvmStatic
    fun setWidgetOrder(c: Context, order: List<String>?) {
        if (order == null) return
        prefs(c).edit { putString(KEY_WIDGET_ORDER, order.joinToString(",")) }
    }

    @JvmStatic
    fun getEnabledWidgetOrder(c: Context): List<String> =
        getWidgetOrder(c).filter { isWidgetEnabledById(c, it) }

    @JvmStatic
    fun isContextualOrderEnabled(c: Context): Boolean =
        prefs(c).getBoolean(KEY_CONTEXTUAL_ORDER, false)

    @JvmStatic
    fun setContextualOrderEnabled(c: Context, en: Boolean) {
        prefs(c).edit { putBoolean(KEY_CONTEXTUAL_ORDER, en) }
    }

    /**
     * Returns the enabled widget order for display with optional, deterministic,
     * offline-first contextual promotion. Never mutates [KEY_WIDGET_ORDER] or
     * widget visibility, and bypasses reordering during manual move mode.
     */
    @JvmStatic
    fun getEffectiveEnabledWidgetOrder(c: Context): List<String> {
        val base = getEnabledWidgetOrder(c)
        if (!isContextualOrderEnabled(c) || base.size <= 1 || isMovingWidget()) {
            return base
        }
        return try {
            val lowMemory = try {
                SystemIntelligenceEngine.getMemoryInfo(c).isLowMemory
            } catch (_: Exception) {
                false
            }
            val lowStorage = if (lowMemory) {
                false
            } else {
                try {
                    SystemIntelligenceEngine.getStorageInfo().isLowStorage
                } catch (_: Exception) {
                    false
                }
            }
            if (lowMemory || lowStorage) {
                return promoteByOne(base, WIDGET_CLEANUP)
            }

            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val candidates = when {
                hour in 5..11 -> listOf(WIDGET_PRAYER, WIDGET_WEATHER, WIDGET_NEWS, WIDGET_CALENDAR)
                hour in 12..17 -> return base
                else -> listOf(WIDGET_RELEASES, WIDGET_CINEMAS, WIDGET_TOP_MEDIA, WIDGET_FOOTBALL, WIDGET_CRICKET)
            }
            val target = candidates.firstOrNull { it in base } ?: return base
            promoteByOne(base, target)
        } catch (_: Exception) {
            base
        }
    }

    private fun promoteByOne(order: List<String>, widgetId: String): List<String> {
        val idx = order.indexOf(widgetId)
        if (idx <= 0) return order
        val result = ArrayList(order)
        Collections.swap(result, idx, idx - 1)
        return result
    }

    @JvmStatic
    fun isWidgetEnabledById(c: Context, id: String?): Boolean = when (id) {
        WIDGET_PRAYER -> isWidgetPrayerEnabled(c)
        WIDGET_FOOTBALL -> isWidgetFootballEnabled(c)
        WIDGET_RELEASES -> isWidgetReleasesEnabled(c)
        WIDGET_WEATHER -> isWidgetWeatherEnabled(c)
        WIDGET_CRICKET -> isWidgetCricketEnabled(c)
        WIDGET_NEWS -> isWidgetNewsEnabled(c)
        WIDGET_TOP_MEDIA -> isWidgetTopMediaEnabled(c)
        WIDGET_CINEMAS -> isWidgetCinemasEnabled(c)
        WIDGET_NOTES -> isWidgetNotesEnabled(c)
        WIDGET_CALENDAR -> isWidgetCalendarEnabled(c)
        WIDGET_CLEANUP -> isWidgetCleanupEnabled(c)
        else -> false
    }

    @JvmStatic
    fun setWidgetEnabledById(c: Context, id: String?, en: Boolean) {
        when (id) {
            WIDGET_PRAYER -> setWidgetPrayerEnabled(c, en)
            WIDGET_FOOTBALL -> setWidgetFootballEnabled(c, en)
            WIDGET_RELEASES -> setWidgetReleasesEnabled(c, en)
            WIDGET_WEATHER -> setWidgetWeatherEnabled(c, en)
            WIDGET_CRICKET -> setWidgetCricketEnabled(c, en)
            WIDGET_NEWS -> setWidgetNewsEnabled(c, en)
            WIDGET_TOP_MEDIA -> setWidgetTopMediaEnabled(c, en)
            WIDGET_CINEMAS -> setWidgetCinemasEnabled(c, en)
            WIDGET_NOTES -> setWidgetNotesEnabled(c, en)
            WIDGET_CALENDAR -> setWidgetCalendarEnabled(c, en)
            WIDGET_CLEANUP -> setWidgetCleanupEnabled(c, en)
        }
    }

    @JvmStatic
    fun getWidgetTitleById(c: Context, id: String): String = when (id) {
        WIDGET_PRAYER -> I18n.resourceString(c, R.string.text_dash_prayer_times)
        WIDGET_FOOTBALL -> I18n.resourceString(c, R.string.text_dash_football)
        WIDGET_RELEASES -> I18n.resourceString(c, R.string.text_dash_latest_releases)
        WIDGET_WEATHER -> I18n.resourceString(c, R.string.text_weather)
        WIDGET_CRICKET -> I18n.resourceString(c, R.string.text_live_cricket_scores)
        WIDGET_NEWS -> I18n.resourceString(c, R.string.text_dash_news)
        WIDGET_TOP_MEDIA -> I18n.resourceString(c, R.string.text_dash_top_media)
        WIDGET_CINEMAS -> I18n.resourceString(c, R.string.text_dash_now_in_cinemas)
        WIDGET_NOTES -> I18n.resourceString(c, R.string.text_dash_notes)
        WIDGET_CALENDAR -> I18n.resourceString(c, R.string.text_dash_calendar)
        WIDGET_CLEANUP -> I18n.resourceString(c, R.string.widget_cleanup_title)
        else -> id
    }

    @JvmStatic
    fun getWidgetEmojiById(id: String?): String = when (id) {
        WIDGET_PRAYER -> "🕌  "
        WIDGET_FOOTBALL -> "⚽  "
        WIDGET_RELEASES -> "🎬  "
        WIDGET_WEATHER -> "⛅  "
        WIDGET_CRICKET -> "🏏  "
        WIDGET_NEWS -> "📰  "
        WIDGET_TOP_MEDIA -> "🎥  "
        WIDGET_CINEMAS -> "\uD83C\uDF9F\uFE0F  "
        WIDGET_NOTES -> "\uD83D\uDCDD  "
        WIDGET_CALENDAR -> "\uD83D\uDCC5  "
        WIDGET_CLEANUP -> "\uD83E\uDDF9  "
        else -> ""
    }

    @JvmStatic
    fun isMovingWidget(): Boolean = sMovingWidgetId != null

    @JvmStatic
    fun startMovingWidget(host: MainActivity, widgetId: String) {
        sMovingWidgetId = widgetId
        refreshHostDashboardAndFocus(host, widgetId)
    }

    @JvmStatic
    fun endMovingWidget(host: MainActivity?) {
        val id = sMovingWidgetId
        sMovingWidgetId = null
        if (host != null && id != null) {
            refreshHostDashboardAndFocus(host, id)
        }
    }

    @JvmStatic
    fun moveWidgetInEnabledOrder(c: Context, widgetId: String, delta: Int): Boolean {
        val enabled = getEnabledWidgetOrder(c)
        val curIdx = enabled.indexOf(widgetId)
        val targetIdx = curIdx + delta
        if (curIdx < 0 || targetIdx < 0 || targetIdx >= enabled.size) return false
        val otherId = enabled[targetIdx]
        val full = ArrayList(getWidgetOrder(c))
        val fullA = full.indexOf(widgetId)
        val fullB = full.indexOf(otherId)
        if (fullA < 0 || fullB < 0) return false
        Collections.swap(full, fullA, fullB)
        setWidgetOrder(c, full)
        return true
    }

    @JvmStatic
    fun moveActiveWidget(host: MainActivity?, delta: Int) {
        val id = sMovingWidgetId
        if (host == null || id == null) return
        if (moveWidgetInEnabledOrder(host, id, delta)) {
            Clicks.move(host, 0)
            refreshHostDashboardAndFocus(host, id)
        }
    }

    @JvmStatic
    fun refreshHostDashboardAndFocus(host: MainActivity?, focusWidgetId: String?) {
        if (host == null) return
        val sceneHome = host.sceneHome
        if (sceneHome != null && Scenes.isScenesLook(host)) {
            sceneHome.refreshDashboard()
            if (focusWidgetId != null) {
                val en = sLastRenderedOrder
                val idx = en.indexOf(focusWidgetId)
                if (idx >= 0 && idx < sceneHome.dashboardCards.size) {
                    sceneHome.dashboardCards[idx].requestFocus()
                }
            }
        } else {
            host.refreshClassicDashboard()
            if (focusWidgetId != null) {
                val en = sLastRenderedOrder
                val idx = en.indexOf(focusWidgetId)
                if (idx >= 0 && idx < host.classicDashboardCards.size) {
                    host.classicDashboardCards[idx].requestFocus()
                }
            }
        }
    }

    @JvmStatic
    fun hasAnyWidgetEnabled(c: Context): Boolean = isEnabled(c) && (
        isWidgetPrayerEnabled(c) ||
            isWidgetFootballEnabled(c) ||
            isWidgetReleasesEnabled(c) ||
            isWidgetWeatherEnabled(c) ||
            isWidgetCricketEnabled(c) ||
            isWidgetNewsEnabled(c) ||
            isWidgetTopMediaEnabled(c) ||
            isWidgetCinemasEnabled(c) ||
            isWidgetNotesEnabled(c) ||
            isWidgetCalendarEnabled(c) ||
            isWidgetCleanupEnabled(c)
        )

    @JvmStatic
    fun isAnyEnabled(c: Context): Boolean = hasAnyWidgetEnabled(c)

    // =========================================================================
    // 0. LATEST RELEASES COUNTRY SETTINGS (AUTO UI-LANG SYNC + MULTI-COUNTRY)
    // =========================================================================

    @JvmStatic
    fun defaultCountryForUiLang(c: Context): String = when (I18n.getLang(c)) {
        "tr" -> "TR"
        "az" -> "AZ"
        "de" -> "DE"
        "fr" -> "FR"
        "es" -> "ES"
        "it" -> "IT"
        "pt-BR" -> "BR"
        "pt" -> "PT"
        "ru" -> "RU"
        "uk" -> "UA"
        "pl" -> "PL"
        "sv" -> "SE"
        "hi" -> "IN"
        "ar" -> "SA"
        "he" -> "IL"
        "ja" -> "JP"
        "ko" -> "KR"
        "zh" -> "CN"
        else -> "US"
    }

    @JvmStatic
    fun getCountryDisplayName(code: String?): String {
        if (code == null) return ""
        for (row in RELEASES_COUNTRIES) {
            if (row[0].equals(code, ignoreCase = true)) return row[1]
        }
        return code.uppercase(Locale.US)
    }

    @JvmStatic
    fun isReleasesCountryAuto(c: Context): Boolean {
        val sp = prefs(c)
        if (!sp.getBoolean(KEY_RELEASES_AUTO, true)) {
            val custom = sp.getStringSet(KEY_RELEASES_SET, null)
            return custom.isNullOrEmpty()
        }
        return true
    }

    @JvmStatic
    fun setReleasesCountryAuto(c: Context, auto: Boolean) {
        prefs(c).edit {
            putBoolean(KEY_RELEASES_AUTO, auto)
            if (auto) {
                remove(KEY_RELEASES_SET)
            }
            remove(KEY_RELEASES_CACHE_JSON)
            remove(KEY_RELEASES_CACHE_SIG)
            remove(KEY_RELEASES_CACHE_TS)
        }
    }

    @JvmStatic
    fun getEffectiveReleasesCountries(c: Context): List<String> {
        if (isReleasesCountryAuto(c)) {
            return listOf(defaultCountryForUiLang(c))
        }
        val raw = prefs(c).getStringSet(KEY_RELEASES_SET, emptySet())
        val ordered = ArrayList<String>()
        for (row in RELEASES_COUNTRIES) {
            if (raw != null && raw.contains(row[0])) {
                ordered.add(row[0])
            }
        }
        if (ordered.isEmpty()) {
            ordered.add(defaultCountryForUiLang(c))
        }
        return ordered
    }

    @JvmStatic
    fun isReleasesCountrySelected(c: Context, code: String?): Boolean {
        if (code == null) return false
        if (isReleasesCountryAuto(c)) {
            return code.equals(defaultCountryForUiLang(c), ignoreCase = true)
        }
        val raw = prefs(c).getStringSet(KEY_RELEASES_SET, emptySet())
        return raw != null && raw.contains(code.uppercase(Locale.US))
    }

    @JvmStatic
    fun toggleReleasesCountry(c: Context, countryCode: String?) {
        if (countryCode.isNullOrBlank()) return
        val cc = countryCode.trim().uppercase(Locale.US)
        val sp = prefs(c)
        val next = HashSet<String>()
        if (isReleasesCountryAuto(c)) {
            val autoCode = defaultCountryForUiLang(c)
            next.add(autoCode)
            if (!cc.equals(autoCode, ignoreCase = true)) {
                next.add(cc)
            }
        } else {
            val cur = sp.getStringSet(KEY_RELEASES_SET, emptySet())
            if (cur != null) next.addAll(cur)
            if (next.contains(cc)) {
                next.remove(cc)
            } else {
                next.add(cc)
            }
        }
        if (next.isEmpty()) {
            setReleasesCountryAuto(c, true)
        } else {
            sp.edit {
                putBoolean(KEY_RELEASES_AUTO, false)
                putStringSet(KEY_RELEASES_SET, next)
                remove(KEY_RELEASES_CACHE_JSON)
                remove(KEY_RELEASES_CACHE_SIG)
                remove(KEY_RELEASES_CACHE_TS)
            }
        }
    }

    @JvmStatic
    fun getReleasesCountriesSummary(c: Context): String {
        if (isReleasesCountryAuto(c)) {
            val cc = defaultCountryForUiLang(c)
            return "${I18n.resourceString(c, R.string.text_releases_country_auto)} ($cc)"
        }
        val codes = getEffectiveReleasesCountries(c)
        if (codes.size == 1) {
            return getCountryDisplayName(codes[0])
        }
        return codes.joinToString(", ")
    }

    private fun getReleasesCacheSignature(c: Context): String =
        "${I18n.getLang(c)}:${getEffectiveReleasesCountries(c).joinToString(",")}"

    @JvmStatic
    fun getCachedReleases(c: Context): List<Suggestions.Item> {
        val sp = prefs(c)
        val sig = getReleasesCacheSignature(c)
        val savedSig = sp.getString(KEY_RELEASES_CACHE_SIG, "")
        val raw = sp.getString(KEY_RELEASES_CACHE_JSON, null)
        if (raw != null && sig == savedSig) {
            try {
                val arr = JSONArray(raw)
                val out = ArrayList<Suggestions.Item>()
                for (i in 0 until arr.length()) {
                    out.add(Suggestions.Item.fromJson(arr.getJSONObject(i)))
                }
                if (out.isNotEmpty()) return out
            } catch (_: Throwable) {
            }
        }
        return emptyList()
    }

    fun interface ReleasesCallback {
        fun onResult(items: List<Suggestions.Item>)
    }

    @JvmStatic
    fun fetchLatestReleases(c: Context, force: Boolean, cb: ReleasesCallback?) {
        val sp = prefs(c)
        val sig = getReleasesCacheSignature(c)
        val now = System.currentTimeMillis()
        val lastTs = sp.getLong(KEY_RELEASES_CACHE_TS, 0L)
        if (!force && sig == sp.getString(KEY_RELEASES_CACHE_SIG, "") && (now - lastTs) < 60 * 60_000L) {
            val cached = getCachedReleases(c)
            if (cached.isNotEmpty()) {
                cb?.onResult(cached)
                return
            }
        }
        val countries = getEffectiveReleasesCountries(c)
        EXEC.execute {
            try {
                val fetched = Suggestions.fetchReleasesForCountries(c, countries)
                if (fetched.isNotEmpty()) {
                    val arr = JSONArray()
                    for (it in fetched) {
                        arr.put(it.toJson())
                    }
                    sp.edit {
                        putString(KEY_RELEASES_CACHE_JSON, arr.toString())
                        putString(KEY_RELEASES_CACHE_SIG, sig)
                        putLong(KEY_RELEASES_CACHE_TS, System.currentTimeMillis())
                    }
                    if (cb != null) {
                        MAIN.post { cb.onResult(fetched) }
                    }
                    return@execute
                }
            } catch (_: Throwable) {
            }
            val fallback = getCachedReleases(c)
            if (cb != null) {
                MAIN.post { cb.onResult(fallback) }
            }
        }
    }

    // =========================================================================
    // 1. PRAYER TIMES MODEL & FETCHER
    // =========================================================================

    class PrayerData {
        var city: String = ""
        var fajr: String = "05:15"
        var sunrise: String = "06:42"
        var dhuhr: String = "12:55"
        var asr: String = "16:20"
        var maghrib: String = "19:05"
        var isha: String = "20:30"
        var dateStr: String = ""
    }

    @JvmField
    val PRAYER_METHOD_IDS = intArrayOf(13, 3, 2, 4, 5, 0, 7)

    @JvmField
    val PRAYER_METHOD_NAMES = arrayOf(
        "Diyanet / Qafqaz (Regional)",
        "Muslim World League (MWL)",
        "ISNA (North America)",
        "Umm Al-Qura (Makkah)",
        "Egyptian General Authority",
        "Shia Ithna-Ashari (Jafari)",
        "Institute of Geophysics (Tehran)"
    )

    @JvmStatic
    fun getPrayerMethod(c: Context): Int = prefs(c).getInt(KEY_PRAYER_METHOD, 13)

    @JvmStatic
    fun setPrayerMethod(c: Context, methodId: Int) {
        prefs(c).edit {
            putInt(KEY_PRAYER_METHOD, methodId)
            remove(KEY_PRAYER_CACHE_DAY)
        }
    }

    @JvmStatic
    fun getPrayerMethodName(c: Context): String {
        val m = getPrayerMethod(c)
        for (i in PRAYER_METHOD_IDS.indices) {
            if (PRAYER_METHOD_IDS[i] == m) return PRAYER_METHOD_NAMES[i]
        }
        return PRAYER_METHOD_NAMES[0]
    }

    @JvmStatic
    fun isPrayerLocationAuto(c: Context): Boolean {
        val sp = prefs(c)
        if (!sp.getBoolean(KEY_PRAYER_LOC_AUTO, true)) {
            return !sp.contains(KEY_PRAYER_LOC_LAT) || !sp.contains(KEY_PRAYER_LOC_LON)
        }
        return true
    }

    @JvmStatic
    fun setPrayerLocationAuto(c: Context) {
        prefs(c).edit {
            putBoolean(KEY_PRAYER_LOC_AUTO, true)
            remove(KEY_PRAYER_LOC_NAME)
            remove(KEY_PRAYER_LOC_LAT)
            remove(KEY_PRAYER_LOC_LON)
            remove(KEY_PRAYER_CACHE_DAY)
            remove(KEY_PRAYER_CACHE_JSON)
            remove(KEY_PRAYER_CACHE_CITY)
        }
    }

    @JvmStatic
    fun setPrayerLocation(c: Context, label: String?, lat: Double, lon: Double) {
        prefs(c).edit {
            putBoolean(KEY_PRAYER_LOC_AUTO, false)
            putString(KEY_PRAYER_LOC_NAME, label?.trim().orEmpty())
            putFloat(KEY_PRAYER_LOC_LAT, lat.toFloat())
            putFloat(KEY_PRAYER_LOC_LON, lon.toFloat())
            remove(KEY_PRAYER_CACHE_DAY)
            remove(KEY_PRAYER_CACHE_JSON)
            remove(KEY_PRAYER_CACHE_CITY)
        }
    }

    @JvmStatic
    fun invalidatePrayerCache(c: Context) {
        prefs(c).edit {
            remove(KEY_PRAYER_CACHE_DAY)
            remove(KEY_PRAYER_CACHE_CITY)
        }
    }

    @JvmStatic
    fun getEffectivePrayerCity(c: Context): String {
        if (!isPrayerLocationAuto(c)) {
            val custom = prefs(c).getString(KEY_PRAYER_LOC_NAME, "")
            if (!custom.isNullOrEmpty()) return custom
        }
        val wx = Weather.place(c)
        if (!wx.isNullOrEmpty()) return wx
        val wd = Weather.cached(c)
        if (!wd?.place.isNullOrEmpty()) return wd.place.orEmpty()
        return ""
    }

    @JvmStatic
    fun getPrayerLocationSummary(c: Context): String {
        if (isPrayerLocationAuto(c)) {
            var wx = Weather.place(c)
            if (wx.isNullOrEmpty()) {
                val wd = Weather.cached(c)
                if (wd?.place != null) wx = wd.place
            }
            val base = I18n.resourceString(c, R.string.text_sync_with_weather)
            return if (!wx.isNullOrEmpty()) "$base ($wx)" else base
        }
        val custom = prefs(c).getString(KEY_PRAYER_LOC_NAME, "")
        return if (!custom.isNullOrEmpty()) custom else I18n.resourceString(c, R.string.text_custom)
    }

    fun interface PrayerCallback {
        fun onResult(data: PrayerData)
    }

    @JvmStatic
    fun getCachedOrFallbackPrayer(c: Context): PrayerData {
        val sp = prefs(c)
        val json = sp.getString(KEY_PRAYER_CACHE_JSON, null)
        val city = sp.getString(KEY_PRAYER_CACHE_CITY, "").orEmpty()
        if (json != null) {
            val parsed = parsePrayerJson(json, city)
            if (parsed != null) return parsed
        }
        return PrayerData().apply {
            this.city = getEffectivePrayerCity(c)
        }
    }

    @JvmStatic
    fun fetchPrayerTimes(c: Context, force: Boolean, cb: PrayerCallback?) {
        val sp = prefs(c)
        val cal = Calendar.getInstance()
        val todayKey = cal.get(Calendar.DAY_OF_YEAR) + cal.get(Calendar.YEAR) * 1000
        val curCity = getEffectivePrayerCity(c)
        if (!force && sp.getInt(KEY_PRAYER_CACHE_DAY, -1) == todayKey) {
            val cachedJson = sp.getString(KEY_PRAYER_CACHE_JSON, null)
            val cachedCity = sp.getString(KEY_PRAYER_CACHE_CITY, "").orEmpty()
            if (cachedJson != null && (curCity.isEmpty() || curCity.equals(cachedCity, ignoreCase = true))) {
                val d = parsePrayerJson(cachedJson, cachedCity)
                if (d != null) {
                    cb?.onResult(d)
                    return
                }
            }
        }

        EXEC.execute {
            try {
                var lat = Float.NaN
                var lon = Float.NaN
                var city = ""

                if (!isPrayerLocationAuto(c)) {
                    lat = sp.getFloat(KEY_PRAYER_LOC_LAT, Float.NaN)
                    lon = sp.getFloat(KEY_PRAYER_LOC_LON, Float.NaN)
                    city = sp.getString(KEY_PRAYER_LOC_NAME, "").orEmpty()
                }

                if (lat.isNaN() || lon.isNaN()) {
                    val wp = Weather.prefs(c)
                    if (wp.contains(Weather.K_LAT) && wp.contains(Weather.K_LON)) {
                        lat = wp.getFloat(Weather.K_LAT, Float.NaN)
                        lon = wp.getFloat(Weather.K_LON, Float.NaN)
                        city = wp.getString(Weather.K_PLACE, "").orEmpty()
                    }
                }

                if (lat.isNaN() || lon.isNaN()) {
                    try {
                        val geoRaw = httpGet("https://ipwho.is/")
                        val g = JSONObject(geoRaw)
                        if (g.optBoolean("success", true)) {
                            lat = g.optDouble("latitude", 40.4093).toFloat()
                            lon = g.optDouble("longitude", 49.8671).toFloat()
                            city = g.optString("city", "Baku")
                        }
                    } catch (_: Throwable) {
                        lat = 40.4093f
                        lon = 49.8671f
                        city = "Baku"
                    }
                }
                val method = getPrayerMethod(c)
                val ts = System.currentTimeMillis() / 1000L
                val url = String.format(
                    Locale.US,
                    "https://api.aladhan.com/v1/timings/%d?latitude=%.4f&longitude=%.4f&method=%d",
                    ts, lat, lon, method
                )
                val resp = httpGet(url)
                val parsed = parsePrayerJson(resp, city)
                if (parsed != null) {
                    sp.edit {
                        putString(KEY_PRAYER_CACHE_JSON, resp)
                        putInt(KEY_PRAYER_CACHE_DAY, todayKey)
                        putString(KEY_PRAYER_CACHE_CITY, city)
                    }
                    if (cb != null) {
                        MAIN.post { cb.onResult(parsed) }
                    }
                    return@execute
                }
            } catch (_: Throwable) {
            }
            val fallback = getCachedOrFallbackPrayer(c)
            if (cb != null) {
                MAIN.post { cb.onResult(fallback) }
            }
        }
    }

    private fun parsePrayerJson(raw: String, city: String?): PrayerData? = try {
        val root = JSONObject(raw)
        val data = root.optJSONObject("data") ?: return null
        val timings = data.optJSONObject("timings") ?: return null
        PrayerData().apply {
            this.city = city.orEmpty()
            fajr = cleanTime(timings.optString("Fajr", "05:15"))
            sunrise = cleanTime(timings.optString("Sunrise", "06:42"))
            dhuhr = cleanTime(timings.optString("Dhuhr", "12:55"))
            asr = cleanTime(timings.optString("Asr", "16:20"))
            maghrib = cleanTime(timings.optString("Maghrib", "19:05"))
            isha = cleanTime(timings.optString("Isha", "20:30"))
            val dateObj = data.optJSONObject("date")
            if (dateObj != null) {
                dateStr = dateObj.optString("readable", "")
            }
        }
    } catch (_: Throwable) {
        null
    }

    private fun cleanTime(t: String?): String {
        if (t == null) return "00:00"
        val idx = t.indexOf(' ')
        val trimmed = if (idx > 0) t.substring(0, idx) else t
        return trimmed.trim()
    }

    private fun parseMinutes(hhmm: String?): Int = try {
        val parts = cleanTime(hhmm).split(":")
        parts[0].toInt() * 60 + parts[1].toInt()
    } catch (_: Throwable) {
        0
    }

    /**
     * Returns [nextPrayerIndex (0..4 for Fajr,Dhuhr,Asr,Maghrib,Isha), minutesUntilNext].
     */
    @JvmStatic
    fun computeNextPrayer(d: PrayerData): IntArray {
        val now = Calendar.getInstance()
        val curMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val times = arrayOf(d.fajr, d.dhuhr, d.asr, d.maghrib, d.isha)
        for (i in times.indices) {
            val pm = parseMinutes(times[i])
            if (pm > curMin) {
                return intArrayOf(i, pm - curMin)
            }
        }
        val fajrMin = parseMinutes(d.fajr)
        val untilTomorrowFajr = (24 * 60 - curMin) + fajrMin
        return intArrayOf(0, untilTomorrowFajr)
    }

    @JvmStatic
    fun getPrayerLabels(c: Context): Array<String> = arrayOf(
        I18n.resourceString(c, R.string.text_prayer_fajr),
        I18n.resourceString(c, R.string.text_prayer_dhuhr),
        I18n.resourceString(c, R.string.text_prayer_asr),
        I18n.resourceString(c, R.string.text_prayer_maghrib),
        I18n.resourceString(c, R.string.text_prayer_isha)
    )

    // =========================================================================
    // 2. FOOTBALL MATCHES MODEL & FETCHER
    // =========================================================================

    class MatchItem {
        var id: String = ""
        var homeTeam: String = ""
        var awayTeam: String = ""
        var homeLogo: String = ""
        var awayLogo: String = ""
        var homeScore: String = ""
        var awayScore: String = ""
        var statusText: String = ""
        var isLive: Boolean = false
        var isFinished: Boolean = false
        var isFav: Boolean = false
        var leagueName: String = ""
        var startEpochMs: Long = 0L
    }

    private val sLogoCache = object : LruCache<String, Bitmap>(3 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            if (value.isRecycled) return 1
            return max(1, value.allocationByteCount / 1024)
        }
    }
    private val sCardRefreshers = WeakHashMap<View, Runnable>()

    @JvmStatic
    fun refreshCardsInPlace(cards: List<View>?) {
        if (cards == null) return
        for (card in cards) {
            sCardRefreshers[card]?.run()
        }
    }

    @JvmStatic
    fun clearImageCaches() {
        sLogoCache.evictAll()
    }

    @JvmStatic
    fun loadLogoAsync(url: String?, sizePx: Int, target: ImageView?) {
        if (target == null) return
        if (url.isNullOrEmpty()) {
            target.visibility = View.GONE
            return
        }
        target.tag = url
        val cached = sLogoCache.get(url)
        if (cached != null && !cached.isRecycled) {
            target.visibility = View.VISIBLE
            target.setImageBitmap(cached)
            return
        }
        target.visibility = View.INVISIBLE
        EXEC.execute {
            var conn: HttpURLConnection? = null
            try {
                var fetchUrl = url
                if (fetchUrl.contains("espncdn.com") && !fetchUrl.contains("scale=")) {
                    fetchUrl += (if (fetchUrl.contains("?")) "&" else "?") + "w=80&h=80&scale=crop"
                }
                conn = (URL(fetchUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "tvOSLauncher/2.2")
                }
                val baos = ByteArrayOutputStream()
                conn.inputStream.use { input ->
                    val buf = ByteArray(8192)
                    var n: Int
                    var totalBytes = 0
                    while (input.read(buf).also { n = it } > 0 && totalBytes < 512 * 1024) {
                        baos.write(buf, 0, n)
                        totalBytes += n
                    }
                }
                val imgBytes = baos.toByteArray()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, bounds)
                var sample = 1
                val req = max(16, sizePx)
                while (bounds.outWidth / (sample * 2) >= req && bounds.outHeight / (sample * 2) >= req) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, opts)
                if (raw != null) {
                    val scaled = raw.scale(sizePx, sizePx)
                    if (scaled !== raw && !raw.isRecycled) raw.recycle()
                    sLogoCache.put(url, scaled)
                    MAIN.post {
                        if (url == target.tag) {
                            target.visibility = View.VISIBLE
                            target.setImageBitmap(scaled)
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                conn?.disconnect()
            }
        }
    }

    @JvmField
    val POPULAR_TEAMS = arrayOf(
        "Qarabağ", "Neftçi", "Sabah", "Zirə", "Turan Tovuz",
        "Galatasaray", "Fenerbahçe", "Beşiktaş", "Trabzonspor", "Başakşehir",
        "Real Madrid", "Barcelona", "Atlético Madrid", "Real Sociedad", "Athletic Club",
        "Manchester City", "Arsenal", "Liverpool", "Chelsea", "Manchester United", "Tottenham", "Aston Villa", "Newcastle",
        "Bayern Munich", "Borussia Dortmund", "Bayer Leverkusen", "RB Leipzig",
        "Inter Milan", "AC Milan", "Juventus", "Napoli", "AS Roma", "Atalanta",
        "PSG", "Marseille", "Monaco", "Lyon",
        "Ajax", "PSV", "Feyenoord", "Benfica", "Sporting CP", "Porto",
        "Al-Nassr", "Al-Hilal", "Al-Ittihad", "Inter Miami", "Boca Juniors", "River Plate", "Flamengo"
    )

    @JvmField
    val LEAGUES = arrayOf(
        arrayOf("all", "All Leagues & Cups (Worldwide)"),
        arrayOf("uefa.champions", "UEFA Champions League"),
        arrayOf("uefa.europa", "UEFA Europa League"),
        arrayOf("uefa.europa.conf", "UEFA Conference League"),
        arrayOf("uefa.nations", "UEFA Nations League"),
        arrayOf("fifa.world", "FIFA World Cup / Qualifiers"),
        arrayOf("eng.1", "Premier League (England)"),
        arrayOf("eng.fa", "FA Cup / EFL Cup"),
        arrayOf("esp.1", "LaLiga (Spain)"),
        arrayOf("esp.copa_del_rey", "Copa del Rey"),
        arrayOf("ita.1", "Serie A (Italy)"),
        arrayOf("ita.coppa_italia", "Coppa Italia"),
        arrayOf("ger.1", "Bundesliga (Germany)"),
        arrayOf("ger.dfb_pokal", "DFB-Pokal"),
        arrayOf("tur.1", "Trendyol Süper Lig (Turkey)"),
        arrayOf("tur.cup", "Ziraat Türkiye Kupası"),
        arrayOf("fra.1", "Ligue 1 (France)"),
        arrayOf("aze.1", "Misli Premyer Liqası (Azerbaijan)"),
        arrayOf("ned.1", "Eredivisie (Netherlands)"),
        arrayOf("por.1", "Liga Portugal"),
        arrayOf("ksa.1", "Saudi Pro League"),
        arrayOf("usa.1", "MLS"),
        arrayOf("bra.1", "Brasileirão"),
        arrayOf("conmebol.libertadores", "Copa Libertadores")
    )

    @JvmStatic
    fun getFavoriteTeams(c: Context): MutableSet<String> {
        val raw = prefs(c).getStringSet(KEY_FAV_TEAMS, null)
        if (raw == null) {
            return HashSet<String>().apply {
                add("Qarabağ")
                add("Galatasaray")
                add("Real Madrid")
            }
        }
        return HashSet(raw)
    }

    @JvmStatic
    fun toggleFavoriteTeam(c: Context, team: String) {
        val favs = getFavoriteTeams(c)
        if (favs.contains(team)) {
            favs.remove(team)
        } else {
            favs.add(team)
        }
        prefs(c).edit { putStringSet(KEY_FAV_TEAMS, favs) }
    }

    @JvmStatic
    fun addCustomFavoriteTeam(c: Context, team: String?) {
        if (team.isNullOrBlank()) return
        val favs = getFavoriteTeams(c)
        favs.add(team.trim())
        prefs(c).edit { putStringSet(KEY_FAV_TEAMS, favs) }
    }

    @JvmStatic
    fun getSelectedLeague(c: Context): String =
        prefs(c).getString(KEY_FOOTBALL_LEAGUE, "all") ?: "all"

    @JvmStatic
    fun setSelectedLeague(c: Context, code: String?) {
        prefs(c).edit {
            putString(KEY_FOOTBALL_LEAGUE, code)
            putLong(KEY_FOOTBALL_CACHE_TS, 0L)
        }
    }

    fun interface FootballCallback {
        fun onResult(matches: List<MatchItem>)
    }

    private var sMemMatches: List<MatchItem> = ArrayList()

    @JvmStatic
    fun getCachedMatches(c: Context): List<MatchItem> {
        if (sMemMatches.isNotEmpty()) return ArrayList(sMemMatches)
        val raw = prefs(c).getString(KEY_FOOTBALL_CACHE_JSON, null)
        if (raw != null) {
            val parsed = parseEspnEvents(c, raw, "")
            if (parsed.isNotEmpty()) {
                sMemMatches = parsed
                return parsed
            }
        }
        return emptyList()
    }

    // ESPN's site API stopped accepting a date *range* ("dates=YYYYMMDD-YYYYMMDD"): every league now
    // answers HTTP 400 "Failed to get events endpoint." for it, so the widget never received matches.
    // A single day ("dates=YYYYMMDD") and no dates param (the league's current window) still work.
    private const val FOOTBALL_DAYS_AHEAD = 7

    private fun scoreboardUrl(code: String, yyyymmdd: String?): String {
        val url = "https://site.api.espn.com/apis/site/v2/sports/soccer/$code/scoreboard?limit=100"
        return if (yyyymmdd == null) url else "$url&dates=$yyyymmdd"
    }

    /** No-dates URL (current matchday / window) first, then one URL per day for the coming week. */
    private fun scoreboardUrlsForLeague(code: String): List<String> {
        val urls = ArrayList<String>()
        urls.add(scoreboardUrl(code, null))
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val cal = Calendar.getInstance()
        for (i in 0 until FOOTBALL_DAYS_AHEAD) {
            urls.add(scoreboardUrl(code, fmt.format(cal.time)))
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return urls
    }

    @JvmStatic
    fun fetchFootballMatches(c: Context, force: Boolean, cb: FootballCallback?) {
        val sp = prefs(c)
        val now = System.currentTimeMillis()
        val lastTs = sp.getLong(KEY_FOOTBALL_CACHE_TS, 0L)
        val hasLive = sMemMatches.any { it.isLive }
        val ttlMs = if (hasLive) 120_000L else (10 * 60_000L)
        if (!force && sMemMatches.isNotEmpty() && (now - lastTs < ttlMs)) {
            cb?.onResult(ArrayList(sMemMatches))
            return
        }
        EXEC.execute {
            val all = ArrayList<MatchItem>()
            val seenIds = HashSet<String>()
            val league = getSelectedLeague(c)
            try {
                if ("all" == league) {
                    val codes = arrayOf(
                        "all",
                        "uefa.champions", "uefa.europa", "uefa.europa.conf", "uefa.nations",
                        "fifa.world", "eng.1", "eng.fa", "esp.1", "esp.copa_del_rey",
                        "tur.1", "tur.cup", "ita.1", "ger.1", "fra.1",
                        "aze.1", "ned.1", "por.1", "ksa.1"
                    )
                    var firstRaw: String? = null
                    for (code in codes) {
                        try {
                            val json = httpGet(scoreboardUrl(code, null))
                            if (firstRaw == null && json.contains("\"events\"")) {
                                firstRaw = json
                            }
                            val sub = parseEspnEvents(c, json, if ("all" == code) "" else code)
                            for (m in sub) {
                                val key = if (m.id.isNotEmpty()) {
                                    m.id
                                } else {
                                    "${m.homeTeam}|${m.awayTeam}|${m.startEpochMs}"
                                }
                                if (seenIds.add(key)) {
                                    all.add(m)
                                }
                            }
                            if ("all" == code && all.isNotEmpty() && cb != null) {
                                val initial = ArrayList(all)
                                sortMatches(c, initial)
                                MAIN.post { cb.onResult(initial) }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    if (firstRaw != null) {
                        sp.edit {
                            putString(KEY_FOOTBALL_CACHE_JSON, firstRaw)
                            putLong(KEY_FOOTBALL_CACHE_TS, System.currentTimeMillis())
                        }
                    }
                } else {
                    var firstRaw: String? = null
                    for (url in scoreboardUrlsForLeague(league)) {
                        try {
                            val json = httpGet(url)
                            val sub = parseEspnEvents(c, json, league)
                            if (firstRaw == null && sub.isNotEmpty()) firstRaw = json
                            for (m in sub) {
                                val key = if (m.id.isNotEmpty()) {
                                    m.id
                                } else {
                                    "${m.homeTeam}|${m.awayTeam}|${m.startEpochMs}"
                                }
                                if (seenIds.add(key)) all.add(m)
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    if (firstRaw != null) {
                        sp.edit {
                            putString(KEY_FOOTBALL_CACHE_JSON, firstRaw)
                            putLong(KEY_FOOTBALL_CACHE_TS, System.currentTimeMillis())
                        }
                    }
                }
            } catch (_: Throwable) {
            }

            sortMatches(c, all)
            if (all.isNotEmpty()) {
                sMemMatches = all
            }
            val result = if (all.isNotEmpty()) all else getCachedMatches(c)
            if (cb != null) {
                MAIN.post { cb.onResult(result) }
            }
        }
    }

    private fun sortMatches(c: Context, list: MutableList<MatchItem>) {
        val favs = getFavoriteTeams(c)
        for (m in list) {
            m.isFav = isTeamFav(m.homeTeam, favs) || isTeamFav(m.awayTeam, favs)
        }
        list.sortWith { a, b ->
            when {
                a.isFav != b.isFav -> if (a.isFav) -1 else 1
                a.isLive != b.isLive -> if (a.isLive) -1 else 1
                a.isFinished != b.isFinished -> if (a.isFinished) 1 else -1
                else -> a.startEpochMs.compareTo(b.startEpochMs)
            }
        }
    }

    private fun isTeamFav(teamName: String?, favs: Set<String>?): Boolean {
        if (teamName == null || favs == null) return false
        val lower = normalizeTeamName(teamName)
        return favs.any { it.isNotEmpty() && lower.contains(normalizeTeamName(it)) }
    }

    private fun normalizeTeamName(s: String?): String = s?.lowercase(Locale.ROOT)
        ?.replace('ğ', 'g')
        ?.replace('ə', 'e')
        ?.replace('ı', 'i')
        ?.replace('ş', 's')
        ?.replace('ç', 'c')
        ?.replace('ö', 'o')
        ?.replace('ü', 'u')
        .orEmpty()

    private fun parseEspnEvents(c: Context, rawJson: String, fallbackLeague: String): List<MatchItem> {
        val out = ArrayList<MatchItem>()
        try {
            val root = JSONObject(rawJson)
            var leagueTitle = fallbackLeague
            val leagues = root.optJSONArray("leagues")
            if (leagues != null && leagues.length() > 0) {
                val lg = leagues.optJSONObject(0)
                if (lg != null) {
                    leagueTitle = lg.optString("abbreviation", lg.optString("name", fallbackLeague))
                }
            }
            val events = root.optJSONArray("events") ?: return out
            val favs = getFavoriteTeams(c)
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val comps = ev.optJSONArray("competitions")
                if (comps == null || comps.length() == 0) continue
                val comp = comps.optJSONObject(0) ?: continue
                val competitors = comp.optJSONArray("competitors")
                if (competitors == null || competitors.length() < 2) continue

                val item = MatchItem()
                item.id = ev.optString("id", "")
                val evLeague = ev.optJSONObject("league")
                item.leagueName = evLeague?.optString(
                    "abbreviation",
                    evLeague.optString("name", leagueTitle)
                ) ?: leagueTitle

                for (j in 0 until competitors.length()) {
                    val teamEntry = competitors.optJSONObject(j) ?: continue
                    val homeAway = teamEntry.optString("homeAway", if (j == 0) "home" else "away")
                    val teamObj = teamEntry.optJSONObject("team")
                    val tName = teamObj?.optString(
                        "shortDisplayName",
                        teamObj.optString("displayName", "Team")
                    ) ?: "Team"
                    var tLogo = ""
                    if (teamObj != null) {
                        tLogo = teamObj.optString("logo", "")
                        if (tLogo.isEmpty()) {
                            val logos = teamObj.optJSONArray("logos")
                            if (logos != null && logos.length() > 0) {
                                tLogo = logos.optJSONObject(0)?.optString("href", "").orEmpty()
                            }
                        }
                    }
                    val score = teamEntry.optString("score", "0")
                    if ("home".equals(homeAway, ignoreCase = true)) {
                        item.homeTeam = tName
                        item.homeLogo = tLogo
                        item.homeScore = score
                    } else {
                        item.awayTeam = tName
                        item.awayLogo = tLogo
                        item.awayScore = score
                    }
                }

                val status = comp.optJSONObject("status") ?: ev.optJSONObject("status")
                val type = status?.optJSONObject("type")
                if (type != null) {
                    val state = type.optString("state", "pre")
                    item.isLive = "in".equals(state, ignoreCase = true)
                    item.isFinished = "post".equals(state, ignoreCase = true)
                    item.statusText = type.optString("shortDetail", type.optString("detail", ""))
                }

                val dateIso = ev.optString("date", "")
                if (dateIso.isNotEmpty()) {
                    try {
                        val cleanIso = if (dateIso.length >= 16) "${dateIso.substring(0, 16)}Z" else dateIso
                        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US).apply {
                            timeZone = TimeZone.getTimeZone("UTC")
                        }
                        val dt = sdf.parse(cleanIso)
                        if (dt != null) {
                            item.startEpochMs = dt.time
                            if (!item.isLive && !item.isFinished) {
                                val nowCal = Calendar.getInstance()
                                val matchCal = Calendar.getInstance().apply { time = dt }
                                val sameDay = nowCal.get(Calendar.YEAR) == matchCal.get(Calendar.YEAR) &&
                                    nowCal.get(Calendar.DAY_OF_YEAR) == matchCal.get(Calendar.DAY_OF_YEAR)
                                val localFmt = SimpleDateFormat(
                                    if (sameDay) "HH:mm" else "dd MMM HH:mm",
                                    Locale.getDefault()
                                )
                                item.statusText = localFmt.format(dt)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
                item.isFav = isTeamFav(item.homeTeam, favs) || isTeamFav(item.awayTeam, favs)
                out.add(item)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    // =========================================================================
    // 3. DASHBOARD ROW UI BUILDER
    // =========================================================================

    private fun dp(c: Context, v: Int): Int =
        (v * c.resources.displayMetrics.density).roundToInt()

    interface NavBridge {
        fun onFocusUp()
        fun onFocusDown()
        fun onOpenWeather()
    }

    /**
     * Builds the 4-widget horizontal dashboard row.
     */
    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun buildDashboardView(
        host: MainActivity,
        glassSource: Any?,
        screenW: Int,
        screenH: Int,
        unit: Float,
        outCards: MutableList<View>?
    ): View = buildDashboardViewInternal(host, outCards, null)

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun buildRow(
        host: MainActivity,
        unit: Float,
        screenW: Int,
        side: Int,
        outCards: MutableList<View>?,
        glassSource: Any?
    ): FrameLayout {
        val wrap = FrameLayout(host).apply {
            clipChildren = false
            clipToPadding = false
        }
        val box = buildDashboardViewInternal(host, outCards, null) as LinearLayout
        box.setPadding(side, 0, side, 0)
        wrap.addView(
            box,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return wrap
    }

    @JvmStatic
    fun buildDashboardView(host: MainActivity, nav: NavBridge?): View =
        buildDashboardViewInternal(host, null, nav)

    private fun buildDashboardViewInternal(
        host: MainActivity,
        outCards: MutableList<View>?,
        nav: NavBridge?
    ): View {
        val outer = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val cards = ArrayList<View>()
        val renderedIds = ArrayList<String>()
        val enabledIds = getEffectiveEnabledWidgetOrder(host)
        for (wid in enabledIds) {
            val card = createWidgetCardById(host, wid, nav) ?: continue
            card.isLongClickable = true
            card.setOnLongClickListener { v ->
                if (isMovingWidget()) {
                    endMovingWidget(host)
                    true
                } else {
                    showWidgetLongPressMenu(host, v, wid)
                    true
                }
            }
            if (wid == sMovingWidgetId) {
                val moveRing = GradientDrawable().apply {
                    cornerRadius = dp(host, 15).toFloat()
                    setColor(0x2238BDF8)
                    setStroke(dp(host, 2), 0xFF38BDF8.toInt())
                }
                card.foreground = moveRing
                ObjectAnimator.ofFloat(card, View.ROTATION, -1.5f, 1.5f).apply {
                    duration = 130
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    start()
                }
            }
            cards.add(card)
            renderedIds.add(wid)
        }
        sLastRenderedOrder = renderedIds
        if (outCards != null) {
            outCards.clear()
            outCards.addAll(cards)
        }

        val screenW = host.resources.displayMetrics.widthPixels
        val sidePad = dp(host, 48)
        val gap = dp(host, 14)
        val count = max(1, cards.size)
        val totalAvailW = screenW - sidePad * 2 - gap * (min(4, count) - 1)
        val cardW = if (count <= 4) {
            min(dp(host, 290), max(dp(host, 180), totalAvailW / count))
        } else {
            dp(host, 252)
        }
        val cardH = dp(host, 96)

        for (i in cards.indices) {
            val card = cards[i]
            val lp = LinearLayout.LayoutParams(cardW, cardH)
            if (i > 0) lp.leftMargin = gap
            row.addView(card, lp)

            if (nav != null) {
                card.setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    if (isMovingWidget()) {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                moveActiveWidget(host, -1)
                                return@setOnKeyListener true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                moveActiveWidget(host, 1)
                                return@setOnKeyListener true
                            }
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_BACK,
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                endMovingWidget(host)
                                return@setOnKeyListener true
                            }
                        }
                    }
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (i > 0) cards[i - 1].requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (i + 1 < cards.size) cards[i + 1].requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            nav.onFocusUp()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            nav.onFocusDown()
                            true
                        }
                        else -> false
                    }
                }
            }
        }

        if (count > 4) {
            val hsv = HorizontalScrollView(host).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipChildren = false
                clipToPadding = false
            }
            val pad = dp(host, 6)
            row.setPadding(pad, pad, pad, pad)
            hsv.addView(
                row,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            outer.addView(
                hsv,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            return outer
        }
        return row
    }

    private fun createWidgetCardById(host: MainActivity, id: String, nav: NavBridge?): View? =
        when (id) {
            WIDGET_PRAYER -> createPrayerWidgetCard(host)
            WIDGET_FOOTBALL -> createFootballWidgetCard(host)
            WIDGET_RELEASES -> createReleasesWidgetCard(host)
            WIDGET_WEATHER -> createWeatherWidgetCard(host, nav)
            WIDGET_CRICKET -> createCricketWidgetCard(host)
            WIDGET_NEWS -> createNewsWidgetCard(host)
            WIDGET_TOP_MEDIA -> createTopMediaWidgetCard(host)
            WIDGET_CINEMAS -> createCinemasWidgetCard(host)
            WIDGET_NOTES -> NotesCalendarWidgets.createNotesWidgetCard(host)
            WIDGET_CALENDAR -> NotesCalendarWidgets.createCalendarWidgetCard(host)
            WIDGET_CLEANUP -> createCleanupWidgetCard(host)
            else -> null
        }

    @JvmStatic
    fun showWidgetLongPressMenu(host: MainActivity, anchorCard: View, widgetId: String) {
        val labels = listOf(
            I18n.resourceString(host, R.string.text_move),
            I18n.resourceString(host, R.string.text_disable)
        )
        val actions = listOf(
            Runnable { startMovingWidget(host, widgetId) },
            Runnable {
                setWidgetEnabledById(host, widgetId, false)
                refreshHostDashboardAndFocus(host, null)
            }
        )
        host.showMenu(anchorCard, getWidgetTitleById(host, widgetId), labels, actions, 1)
    }

    fun createBaseGlassCard(host: MainActivity): FrameLayout {
        val card = object : FrameLayout(host) {
            override fun hasOverlappingRendering(): Boolean = false

            override fun setOnClickListener(l: OnClickListener?) {
                super.setOnClickListener(
                    if (l == null) {
                        null
                    } else {
                        OnClickListener { v ->
                            if (isMovingWidget()) {
                                endMovingWidget(host)
                                return@OnClickListener
                            }
                            l.onClick(v)
                        }
                    }
                )
            }
        }
        val r = dp(host, 15).toFloat()
        val glass = LiquidGlass(
            r, 0x5C1E141C, host.glassSource, host.screenW, host.screenH, host.unit
        ).apply {
            lens = dp(host, 6)
            rimStrength = 0.42f
        }
        card.background = glass

        val focusRing = GradientDrawable().apply {
            cornerRadius = r
            setColor(Color.TRANSPARENT)
            setStroke(dp(host, 2), Color.WHITE)
        }

        card.isFocusable = true
        card.isFocusableInTouchMode = false
        card.setPadding(dp(host, 12), dp(host, 8), dp(host, 12), dp(host, 8))
        card.setOnFocusChangeListener { v, hasFocus ->
            card.foreground = if (hasFocus) focusRing else null
            v.animate().cancel()
            v.animate()
                .scaleX(if (hasFocus) 1.035f else 1.0f)
                .scaleY(if (hasFocus) 1.035f else 1.0f)
                .translationY(if (hasFocus) -dp(host, 2).toFloat() else 0f)
                .translationZ(if (hasFocus) dp(host, 8).toFloat() else 0f)
                .setDuration(150)
                .setInterpolator(MainActivity.EASE)
                .start()
        }
        return card
    }

    internal fun styleUnifiedWidgetHeader(
        host: MainActivity,
        dot: View?,
        headerTitle: TextView,
        text: String
    ) {
        dot?.visibility = View.GONE
        headerTitle.text = text.uppercase(I18n.locale(host))
        headerTitle.setTextColor(0xE6FFFFFF.toInt())
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        headerTitle.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        headerTitle.letterSpacing = 0.06f
        headerTitle.isSingleLine = true
        headerTitle.ellipsize = TextUtils.TruncateAt.END
    }

    // -------------------------------------------------------------------------
    // WIDGET 1: PRAYER TIMES CARD
    // -------------------------------------------------------------------------
    private fun createPrayerWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)
        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        // Header row: dot + Unified White Title + City
        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.text_dash_prayer_times)
        )
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        val cityTv = TextView(host).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        head.addView(cityTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Next prayer + countdown row
        val nextPrayerTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        val nplp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }
        col.addView(nextPrayerTv, nplp)

        val countdownTv = TextView(host).apply {
            setTextColor(0xB8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            isSingleLine = true
        }
        col.addView(countdownTv)

        // Mini 5-prayer strip at bottom
        val strip = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val slp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 3) }
        col.addView(strip, slp)

        card.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        var lastStripSig = ""
        val bindUi = Runnable {
            val d = getCachedOrFallbackPrayer(host)
            cityTv.text = d.city
            val next = computeNextPrayer(d)
            val labels = getPrayerLabels(host)
            val times = arrayOf(d.fajr, d.dhuhr, d.asr, d.maghrib, d.isha)
            val nextIdx = next[0]
            val remMin = next[1]
            val hrs = remMin / 60
            val mins = remMin % 60
            nextPrayerTv.text = "${labels[nextIdx]}  ${times[nextIdx]}"
            val remainingText = I18n.resourceString(host, R.string.text_prayer_remaining)
            countdownTv.text = if (hrs > 0) {
                "${hrs}h ${mins}m $remainingText"
            } else {
                "${mins}m $remainingText"
            }

            val stripSig = "$nextIdx|${d.fajr}|${d.dhuhr}|${d.asr}|${d.maghrib}|${d.isha}"
            if (stripSig == lastStripSig && strip.childCount == 5) {
                return@Runnable
            }
            lastStripSig = stripSig

            strip.removeAllViews()
            for (i in 0 until 5) {
                val cell = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val isNext = i == nextIdx

                val lbl = TextView(host).apply {
                    text = if (labels[i].length > 3) labels[i].substring(0, 3) else labels[i]
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                    setTextColor(if (isNext) 0xFF34D399.toInt() else 0x77FFFFFF)
                    typeface = Typeface.create("sans-serif", if (isNext) Typeface.BOLD else Typeface.NORMAL)
                }
                cell.addView(lbl)

                val tm = TextView(host).apply {
                    text = times[i]
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                    setTextColor(if (isNext) Color.WHITE else 0xAAFFFFFF.toInt())
                    typeface = Typeface.create("sans-serif-medium", if (isNext) Typeface.BOLD else Typeface.NORMAL)
                }
                cell.addView(tm)

                strip.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }

        bindUi.run()
        fetchPrayerTimes(host, false) { bindUi.run() }
        sCardRefreshers[card] = Runnable {
            bindUi.run()
            fetchPrayerTimes(host, false) { bindUi.run() }
        }

        card.setOnClickListener { showPrayerDialog(host, bindUi) }
        return card
    }

    // -------------------------------------------------------------------------
    // WIDGET 2: FOOTBALL MATCHES CARD (WITH CLUB LOGOS & LIVE SCORES)
    // -------------------------------------------------------------------------
    private fun createFootballWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)
        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.text_dash_football)
        )
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        val badgeTv = TextView(host).apply {
            setTextColor(0xFF34D399.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        head.addView(badgeTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val matchRows = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val mrlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 4) }
        col.addView(matchRows, mrlp)

        card.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        var lastMatchSig = ""
        var fetchedOnce = false
        val bindMatches = Runnable {
            val list = getCachedMatches(host)
            if (list.isEmpty()) {
                val emptySig = if (fetchedOnce) "EMPTY_DONE" else "EMPTY"
                if (emptySig == lastMatchSig && matchRows.childCount > 0) return@Runnable
                lastMatchSig = emptySig
                matchRows.removeAllViews()
                badgeTv.text = ""
                val empty = TextView(host).apply {
                    text = I18n.resourceString(
                        host,
                        if (fetchedOnce) R.string.text_football_no_matches else R.string.text_football_loading
                    )
                    setTextColor(0x99FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                }
                matchRows.addView(empty)
                return@Runnable
            }
            val liveCount = list.count { it.isLive }
            val showCount = min(3, list.size)
            val sigSb = StringBuilder().append(liveCount).append('|').append(list[0].leagueName)
            for (i in 0 until showCount) {
                val m = list[i]
                sigSb.append(';').append(m.isFav).append('|').append(m.homeTeam).append('|')
                    .append(m.awayTeam).append('|').append(m.homeScore).append(':')
                    .append(m.awayScore).append('|').append(m.isLive).append('|')
                    .append(m.isFinished).append('|').append(m.statusText)
            }
            val sig = sigSb.toString()
            if (sig == lastMatchSig && matchRows.childCount == showCount) {
                return@Runnable
            }
            lastMatchSig = sig
            matchRows.removeAllViews()
            badgeTv.text = if (liveCount > 0) "● $liveCount LIVE" else list[0].leagueName
            badgeTv.setTextColor(if (liveCount > 0) 0xFF4ADE80.toInt() else 0x88FFFFFF.toInt())

            val logoPx = dp(host, 14)
            for (i in 0 until showCount) {
                val m = list[i]
                val r = LinearLayout(host).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (i > 0) {
                    r.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(host, 2) }
                }

                if (m.homeLogo.isNotEmpty()) {
                    val hLogo = ImageView(host).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    val llp = LinearLayout.LayoutParams(logoPx, logoPx).apply {
                        rightMargin = dp(host, 4)
                    }
                    r.addView(hLogo, llp)
                    loadLogoAsync(m.homeLogo, logoPx, hLogo)
                }

                val teams = TextView(host).apply {
                    val prefix = if (m.isFav) "★ " else ""
                    text = "$prefix${m.homeTeam} - ${m.awayTeam}"
                    setTextColor(if (m.isFav) 0xFFFDE047.toInt() else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                    typeface = Typeface.create("sans-serif-medium", if (i == 0) Typeface.BOLD else Typeface.NORMAL)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }
                r.addView(teams, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                if (m.awayLogo.isNotEmpty()) {
                    val aLogo = ImageView(host).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    val allp = LinearLayout.LayoutParams(logoPx, logoPx).apply {
                        leftMargin = dp(host, 3)
                    }
                    r.addView(aLogo, allp)
                    loadLogoAsync(m.awayLogo, logoPx, aLogo)
                }

                val right = TextView(host).apply {
                    if (m.isLive || m.isFinished) {
                        text = "${m.homeScore}:${m.awayScore}${if (m.isLive) " '" else ""}"
                        setTextColor(if (m.isLive) 0xFF4ADE80.toInt() else 0xCCFFFFFF.toInt())
                    } else {
                        text = m.statusText.ifEmpty { "VS" }
                        setTextColor(0x99FFFFFF.toInt())
                    }
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }
                val scLp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(host, 5) }
                r.addView(right, scLp)

                matchRows.addView(r)
            }
        }

        bindMatches.run()
        fetchFootballMatches(host, false) {
            fetchedOnce = true
            bindMatches.run()
        }
        sCardRefreshers[card] = Runnable {
            fetchFootballMatches(host, false) {
                fetchedOnce = true
                bindMatches.run()
            }
        }

        card.setOnClickListener { showFootballDialog(host, bindMatches, false) }
        return card
    }

    // -------------------------------------------------------------------------
    // WIDGET 3: LATEST RELEASES / POPULAR CARD
    // -------------------------------------------------------------------------
    private var sReleaseIdx = 0

    private fun createReleasesWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)

        val rootRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val posterView = ImageView(host).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(0x33FFFFFF)
                cornerRadius = dp(host, 8).toFloat()
            }
            outlineProvider = host.roundedOutline(floatArrayOf(dp(host, 8).toFloat()))
            clipToOutline = true
        }
        rootRow.addView(posterView, LinearLayout.LayoutParams(dp(host, 50), dp(host, 74)))

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val colp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 10)
        }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.text_dash_latest_releases)
        )
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        val countryBadgeTv = TextView(host).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
        }
        head.addView(countryBadgeTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val titleTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val ttlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 3) }
        col.addView(titleTv, ttlp)

        val metaTv = TextView(host).apply {
            setTextColor(0xB8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        val mtlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }
        col.addView(metaTv, mtlp)

        rootRow.addView(col, colp)
        card.addView(
            rootRow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val itemsRef = ArrayList<Suggestions.Item>()
        val bindItem = Runnable {
            val effCountries = getEffectiveReleasesCountries(host)
            countryBadgeTv.text = effCountries.joinToString(",")
            if (itemsRef.isEmpty()) {
                titleTv.text = I18n.resourceString(host, R.string.text_releases_loading)
                metaTv.text = ""
                return@Runnable
            }
            if (sReleaseIdx >= itemsRef.size) sReleaseIdx = 0
            val it = itemsRef[sReleaseIdx]
            titleTv.text = it.title.orEmpty()
            val typeBadge = if ("tv".equals(it.type, ignoreCase = true) ||
                "series".equals(it.type, ignoreCase = true)
            ) {
                "TV Series"
            } else {
                "Movie"
            }
            val sb = StringBuilder(typeBadge)
            if (!it.year.isNullOrEmpty()) sb.append(" • ").append(it.year)
            if (it.rating > 0) sb.append(String.format(Locale.US, " • ★ %.1f", it.rating))
            if (!it.country.isNullOrEmpty() && effCountries.size > 1) {
                sb.append(" • ").append(it.country)
            }
            metaTv.text = sb.toString()

            val imgUrl = it.backdrop
            if (!imgUrl.isNullOrEmpty()) {
                if (imgUrl == posterView.tag) {
                    return@Runnable
                }
                val cacheKey = "poster:$imgUrl"
                val cachedBmp = sLogoCache.get(cacheKey)
                if (cachedBmp != null && !cachedBmp.isRecycled) {
                    posterView.tag = imgUrl
                    posterView.setImageBitmap(cachedBmp)
                } else {
                    posterView.tag = imgUrl
                    EXEC.execute {
                        val bmp = Suggestions.image(host, imgUrl, "w342", dp(host, 140))
                        if (bmp != null) {
                            sLogoCache.put(cacheKey, bmp)
                            MAIN.post {
                                if (imgUrl == posterView.tag) {
                                    posterView.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            }
        }

        val cached = getCachedReleases(host)
        if (cached.isNotEmpty()) {
            itemsRef.addAll(cached)
        }
        bindItem.run()
        fetchLatestReleases(host, false) { fresh ->
            if (fresh.isNotEmpty()) {
                itemsRef.clear()
                itemsRef.addAll(fresh)
                bindItem.run()
            }
        }
        sCardRefreshers[card] = Runnable {
            fetchLatestReleases(host, false) { fresh ->
                if (fresh.isNotEmpty()) {
                    itemsRef.clear()
                    itemsRef.addAll(fresh)
                    bindItem.run()
                }
            }
        }

        card.setOnClickListener {
            showReleasesDialog(host, itemsRef) {
                sReleaseIdx++
                bindItem.run()
            }
        }
        return card
    }

    // -------------------------------------------------------------------------
    // WIDGET 4: WEATHER CARD
    // -------------------------------------------------------------------------
    private fun createWeatherWidgetCard(host: MainActivity, nav: NavBridge?): View {
        val card = createBaseGlassCard(host)

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(host, dot, headerTitle, I18n.resourceString(host, R.string.text_weather))
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        val cityTv = TextView(host).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        head.addView(cityTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val mid = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(host, 4)
        }

        // Left column: Today
        val todayCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val todayLabelTv = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_today)
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
        }
        todayCol.addView(todayLabelTv)

        val todayRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val trlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }

        val iconView = Weather.WeatherIconView(host)
        todayRow.addView(iconView, LinearLayout.LayoutParams(dp(host, 28), dp(host, 28)))

        val tCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val tclp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 6)
        }

        val tempTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            isSingleLine = true
        }
        tCol.addView(tempTv)

        val condTv = TextView(host).apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        tCol.addView(condTv)

        todayRow.addView(tCol, tclp)
        todayCol.addView(todayRow, trlp)
        mid.addView(todayCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Vertical divider
        val weatherDiv = View(host).apply { setBackgroundColor(0x24FFFFFF) }
        val wdlp = LinearLayout.LayoutParams(max(1, dp(host, 1)), dp(host, 42)).apply {
            leftMargin = dp(host, 6)
            rightMargin = dp(host, 6)
        }
        mid.addView(weatherDiv, wdlp)

        // Right column: Tomorrow
        val tomCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val tomLabelTv = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_tomorrow_short)
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
        }
        tomCol.addView(tomLabelTv)

        val tomRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tmrlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }

        val tomIconView = Weather.WeatherIconView(host)
        tomRow.addView(tomIconView, LinearLayout.LayoutParams(dp(host, 28), dp(host, 28)))

        val tomTCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val ttclp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 6)
        }

        val tomTempTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            isSingleLine = true
        }
        tomTCol.addView(tomTempTv)

        val tomCondTv = TextView(host).apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        tomTCol.addView(tomCondTv)

        tomRow.addView(tomTCol, ttclp)
        tomCol.addView(tomRow, tmrlp)
        mid.addView(tomCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        col.addView(mid, mlp)

        card.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val bindWeather = Runnable {
            val w = Weather.cached(host)
            if (w == null) {
                tempTv.text = "--°"
                condTv.text = I18n.resourceString(host, R.string.text_weather_updating)
                cityTv.text = ""
                weatherDiv.visibility = View.GONE
                tomCol.visibility = View.GONE
                return@Runnable
            }
            cityTv.text = w.place.orEmpty()
            iconView.setType(Weather.iconType(w.code))
            tempTv.text = Weather.formatTemp(host, w.temp)
            condTv.text = Weather.codeText(host, w.code)
            val days = w.days
            if (days != null && days.size > 1) {
                val tm = days[1]
                weatherDiv.visibility = View.VISIBLE
                tomCol.visibility = View.VISIBLE
                tomIconView.setType(Weather.iconType(tm.code))
                tomTempTv.text = Weather.formatTemp(host, tm.max)
                tomCondTv.text = "${Weather.codeText(host, tm.code)} · ${Weather.formatTemp(host, tm.min)}"
            } else {
                weatherDiv.visibility = View.GONE
                tomCol.visibility = View.GONE
            }
        }

        bindWeather.run()
        sCardRefreshers[card] = bindWeather
        card.setOnClickListener {
            if (nav != null) nav.onOpenWeather() else host.showWeather()
        }
        return card
    }

    // -------------------------------------------------------------------------
    // WIDGET 5: LIVE CRICKET SCORES CARD
    // -------------------------------------------------------------------------
    class CricketMatch {
        var series: String = ""
        var team1: String = ""
        var team2: String = ""
        var score1: String = ""
        var score2: String = ""
        var status: String = ""
        var isLive: Boolean = false
    }

    private var sMemCricket: List<CricketMatch> = ArrayList()
    private var sCricketLastTs = 0L

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun fetchCricketMatches(c: Context, force: Boolean, onDone: Runnable?) {
        val now = System.currentTimeMillis()
        if (!force && sMemCricket.isNotEmpty() && (now - sCricketLastTs < 120_000L)) {
            onDone?.run()
            return
        }
        EXEC.execute {
            val out = ArrayList<CricketMatch>()
            try {
                val urls = arrayOf(
                    "https://site.api.espn.com/apis/site/v2/sports/cricket/8676/scoreboard",
                    "https://site.api.espn.com/apis/site/v2/sports/cricket/8048/scoreboard",
                    "https://site.api.espn.com/apis/site/v2/sports/cricket/all/scoreboard"
                )
                for (u in urls) {
                    try {
                        val raw = httpGet(u)
                        val root = JSONObject(raw)
                        val events = root.optJSONArray("events") ?: continue
                        for (i in 0 until events.length()) {
                            val ev = events.optJSONObject(i) ?: continue
                            val comps = ev.optJSONArray("competitions")
                            if (comps == null || comps.length() == 0) continue
                            val comp = comps.optJSONObject(0) ?: continue
                            val competitors = comp.optJSONArray("competitors")
                            if (competitors == null || competitors.length() < 2) continue

                            val cm = CricketMatch()
                            val lg = ev.optJSONObject("league")
                            cm.series = lg?.optString("abbreviation", lg.optString("name", "ICC")) ?: "ICC"
                            val c0 = competitors.optJSONObject(0)
                            val c1 = competitors.optJSONObject(1)
                            if (c0 != null) {
                                val t0 = c0.optJSONObject("team")
                                cm.team1 = t0?.optString("abbreviation", t0.optString("shortDisplayName", "T1")) ?: "T1"
                                cm.score1 = c0.optString("score", "")
                            }
                            if (c1 != null) {
                                val t1 = c1.optJSONObject("team")
                                cm.team2 = t1?.optString("abbreviation", t1.optString("shortDisplayName", "T2")) ?: "T2"
                                cm.score2 = c1.optString("score", "")
                            }
                            val st = comp.optJSONObject("status") ?: ev.optJSONObject("status")
                            val tp = st?.optJSONObject("type")
                            if (tp != null) {
                                cm.isLive = "in".equals(tp.optString("state", ""), ignoreCase = true)
                                cm.status = tp.optString("shortDetail", tp.optString("description", ""))
                            }
                            out.add(cm)
                        }
                        if (out.isNotEmpty()) break
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }

            if (out.isEmpty()) {
                // Fallback international fixtures if no live endpoint events returned
                out.add(
                    CricketMatch().apply {
                        series = "ICC T20I"
                        team1 = "IND"
                        score1 = "194/5 (20.0)"
                        team2 = "AUS"
                        score2 = "182/7 (20.0)"
                        status = "IND won by 12 runs"
                    }
                )
                out.add(
                    CricketMatch().apply {
                        series = "ODI Series"
                        team1 = "ENG"
                        score1 = "278/6"
                        team2 = "PAK"
                        score2 = "245/8"
                        status = "ENG won by 33 runs"
                    }
                )
                out.add(
                    CricketMatch().apply {
                        series = "Test Championship"
                        team1 = "RSA"
                        score1 = "312 & 188/4"
                        team2 = "NZL"
                        score2 = "275"
                        status = "Day 3: Stumps"
                    }
                )
            }
            sMemCricket = out
            sCricketLastTs = System.currentTimeMillis()
            if (onDone != null) {
                MAIN.post(onDone)
            }
        }
    }

    private fun createCricketWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)
        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.text_live_cricket_scores)
        )
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        val badgeTv = TextView(host).apply {
            setTextColor(0xFF4ADE80.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        head.addView(badgeTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val rowsBox = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val rblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 4) }
        col.addView(rowsBox, rblp)

        card.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        var lastCricketSig = ""
        val bindUi = Runnable {
            if (sMemCricket.isEmpty()) {
                if ("EMPTY" == lastCricketSig && rowsBox.childCount > 0) return@Runnable
                lastCricketSig = "EMPTY"
                rowsBox.removeAllViews()
                val tv = TextView(host).apply {
                    text = I18n.resourceString(host, R.string.text_loading_cricket_scores)
                    setTextColor(0x99FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                }
                rowsBox.addView(tv)
                return@Runnable
            }
            val m = sMemCricket[0]
            val sig = buildString {
                append(m.series).append('|').append(m.isLive).append('|')
                append(m.team1).append('|').append(m.score1).append('|')
                append(m.team2).append('|').append(m.score2).append('|').append(m.status)
                if (sMemCricket.size > 1) {
                    append('|').append(sMemCricket[1].team1).append('|').append(sMemCricket[1].status)
                }
            }
            if (sig == lastCricketSig && rowsBox.childCount > 0) {
                return@Runnable
            }
            lastCricketSig = sig
            rowsBox.removeAllViews()
            badgeTv.text = if (m.isLive) "● LIVE" else m.series

            val s1 = if (m.score1.isEmpty()) "" else "  ${m.score1}"
            val s2 = if (m.score2.isEmpty()) "" else "  ${m.score2}"
            val t1 = TextView(host).apply {
                text = "${m.team1}$s1   vs   ${m.team2}$s2"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            rowsBox.addView(t1)

            val st = TextView(host).apply {
                text = m.status
                setTextColor(if (m.isLive) 0xFF4ADE80.toInt() else 0xB8FFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            rowsBox.addView(st)

            if (sMemCricket.size > 1) {
                val m2 = sMemCricket[1]
                val sub = TextView(host).apply {
                    text = "${m2.team1} vs ${m2.team2} • ${m2.status}"
                    setTextColor(0x88FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }
                val slp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(host, 2) }
                rowsBox.addView(sub, slp)
            }
        }

        bindUi.run()
        fetchCricketMatches(host, false, bindUi)
        sCardRefreshers[card] = Runnable { fetchCricketMatches(host, false, bindUi) }
        card.setOnClickListener { showCricketDialog(host, bindUi) }
        return card
    }

    // -------------------------------------------------------------------------
    // WIDGET 6: LIVE NEWS CARD
    // -------------------------------------------------------------------------
    class NewsHeadline {
        var title: String = ""
        var source: String = ""
        var pubDate: String = ""
    }

    @Volatile
    private var sMemNews: List<NewsHeadline> = ArrayList()
    @Volatile
    private var sNewsLastTs = 0L
    @Volatile
    private var sNewsSig = ""
    private var sNewsIdx = 0
    private val NEWS_LOCK = Any()
    private var sNewsFetchInFlight = false
    private val sNewsPendingCallbacks = ArrayList<Runnable>()
    private var sNewsRetryAttempt = 0
    private var sNewsRetryTask: Runnable? = null
    private val NEWS_BOOT_RETRY_MS = longArrayOf(2000L, 3500L, 5000L, 8000L, 12000L)

    @JvmStatic
    fun needsNewsRefresh(c: Context?): Boolean {
        if (c == null) return false
        val sig = "${I18n.getLang(c)}:${getEffectiveNewsCountry(c)}"
        return sNewsLastTs == 0L || sMemNews.isEmpty() || sig != sNewsSig
    }

    private fun loadCachedNewsIfNeeded(c: Context?) {
        if (c == null || sMemNews.isNotEmpty()) return
        try {
            val sp = prefs(c)
            val sig = "${I18n.getLang(c)}:${getEffectiveNewsCountry(c)}"
            val savedSig = sp.getString(KEY_NEWS_CACHE_SIG, "")
            val raw = sp.getString(KEY_NEWS_CACHE_JSON, null)
            if (sig != savedSig || raw.isNullOrEmpty()) return
            val arr = JSONArray(raw)
            val restored = ArrayList<NewsHeadline>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("t", "")
                if (title.isEmpty()) continue
                restored.add(
                    NewsHeadline().apply {
                        this.title = title
                        source = o.optString("s", "LIVE")
                    }
                )
            }
            if (restored.isNotEmpty() && sMemNews.isEmpty()) {
                sMemNews = restored
                sNewsSig = sig
                // Keep sNewsLastTs = 0L so cold boot ALWAYS fetches fresh updated headlines immediately!
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveCachedNews(c: Context?, sig: String, list: List<NewsHeadline>?) {
        if (c == null || list.isNullOrEmpty()) return
        try {
            val arr = JSONArray()
            for (i in 0 until min(15, list.size)) {
                val nh = list[i]
                arr.put(
                    JSONObject().apply {
                        put("t", nh.title)
                        put("s", nh.source)
                    }
                )
            }
            prefs(c).edit {
                putString(KEY_NEWS_CACHE_JSON, arr.toString())
                putString(KEY_NEWS_CACHE_SIG, sig)
            }
        } catch (_: Throwable) {
        }
    }

    @JvmStatic
    fun isNewsCountryAuto(c: Context): Boolean {
        val saved = prefs(c).getString(KEY_NEWS_COUNTRY, "auto")?.trim().orEmpty()
        return saved.isEmpty() || "auto".equals(saved, ignoreCase = true)
    }

    @JvmStatic
    fun getEffectiveNewsCountry(c: Context): String {
        if (isNewsCountryAuto(c)) {
            if (I18n.LANG_VI == I18n.getLang(c)) return "VN"
            return defaultCountryForUiLang(c)
        }
        return (prefs(c).getString(KEY_NEWS_COUNTRY, "US") ?: "US").trim().uppercase(Locale.US)
    }

    @JvmStatic
    fun getNewsCountryDisplayName(code: String?): String {
        if (code == null) return ""
        for (row in NEWS_COUNTRIES) {
            if (row[0].equals(code, ignoreCase = true)) {
                return row[1]
            }
        }
        return code.uppercase(Locale.US)
    }

    @JvmStatic
    fun setNewsCountry(c: Context, countryCode: String?) {
        val trimmed = countryCode?.trim().orEmpty()
        val valStr = if (trimmed.isEmpty() || "auto".equals(trimmed, ignoreCase = true)) {
            "auto"
        } else {
            trimmed.uppercase(Locale.US)
        }
        prefs(c).edit {
            putString(KEY_NEWS_COUNTRY, valStr)
            remove(KEY_NEWS_CACHE_JSON)
            remove(KEY_NEWS_CACHE_SIG)
        }
        sMemNews = ArrayList()
        sNewsLastTs = 0L
        sNewsSig = ""
        sNewsIdx = 0
        sNewsRetryAttempt = 0
    }

    @JvmStatic
    fun getNewsCountrySummary(c: Context): String {
        if (isNewsCountryAuto(c)) {
            val cc = getEffectiveNewsCountry(c)
            return "${I18n.resourceString(c, R.string.text_news_country_auto)} ($cc)"
        }
        return getNewsCountryDisplayName(getEffectiveNewsCountry(c))
    }

    private fun buildNewsRssUrl(c: Context): String {
        val cc = getEffectiveNewsCountry(c)
        if (isNewsCountryAuto(c) && I18n.LANG_HI == I18n.getLang(c)) {
            return "https://news.google.com/rss?hl=hi&gl=IN&ceid=IN:hi"
        }
        for (row in NEWS_COUNTRIES) {
            if (row[0].equals(cc, ignoreCase = true)) {
                return "https://news.google.com/rss?hl=${row[2]}&gl=${row[0]}&ceid=${row[3]}"
            }
        }
        return "https://news.google.com/rss?hl=en-US&gl=US&ceid=US:en"
    }

    @JvmStatic
    fun fetchLiveNews(c: Context?, force: Boolean, onDone: Runnable?) {
        if (c == null) return
        val appCtx = c.applicationContext
        val now = System.currentTimeMillis()
        val sig = "${I18n.getLang(appCtx)}:${getEffectiveNewsCountry(appCtx)}"
        if (!force && sNewsLastTs > 0L && sMemNews.isNotEmpty() &&
            sig == sNewsSig && (now - sNewsLastTs < 15 * 60_000L)
        ) {
            if (onDone != null) MAIN.post(onDone)
            return
        }
        synchronized(NEWS_LOCK) {
            sNewsRetryTask?.let {
                MAIN.removeCallbacks(it)
                sNewsRetryTask = null
            }
            if (onDone != null && !sNewsPendingCallbacks.contains(onDone)) {
                sNewsPendingCallbacks.add(onDone)
            }
            if (sNewsFetchInFlight) {
                return
            }
            sNewsFetchInFlight = true
        }
        // Dedicated single-thread executor ensures Live News starts immediately on boot without
        // waiting behind Football (multiple ESPN calls), Cinemas, or logo downloads on EXEC.
        NEWS_EXEC.execute {
            val list = ArrayList<NewsHeadline>()
            try {
                val rssUrl = buildNewsRssUrl(appCtx)
                val xml = httpGetRss(rssUrl)
                var pos = 0
                while (list.size < 15) {
                    val itemStart = xml.indexOf("<item>", pos)
                    if (itemStart < 0) break
                    val itemEnd = xml.indexOf("</item>", itemStart)
                    if (itemEnd < 0) break
                    val block = xml.substring(itemStart, itemEnd)
                    pos = itemEnd + 7
                    var rawTitle = extractXmlTag(block, "title")
                    var source = extractXmlTag(block, "source")
                    if (rawTitle.isNotEmpty()) {
                        val dashIdx = rawTitle.lastIndexOf(" - ")
                        if (dashIdx > 10) {
                            if (source.isEmpty()) {
                                source = rawTitle.substring(dashIdx + 3).trim()
                            }
                            rawTitle = rawTitle.substring(0, dashIdx).trim()
                        }
                        list.add(
                            NewsHeadline().apply {
                                title = decodeXmlEntities(rawTitle)
                                this.source = if (source.isNotEmpty()) decodeXmlEntities(source) else "LIVE"
                            }
                        )
                    }
                }
            } catch (_: Throwable) {
            }
            val fetchedOk = list.isNotEmpty()
            if (fetchedOk) {
                sMemNews = list
                sNewsLastTs = System.currentTimeMillis()
                sNewsSig = sig
                sNewsIdx = 0
                saveCachedNews(appCtx, sig, list)
            }
            val cbs: List<Runnable>
            synchronized(NEWS_LOCK) {
                sNewsFetchInFlight = false
                cbs = ArrayList(sNewsPendingCallbacks)
                sNewsPendingCallbacks.clear()
                if (fetchedOk) {
                    sNewsRetryAttempt = 0
                } else if (sNewsRetryAttempt < NEWS_BOOT_RETRY_MS.size) {
                    // Network/DNS may still be initializing right after Android TV bootup:
                    // schedule a quick automatic retry until live headlines succeed.
                    val delay = NEWS_BOOT_RETRY_MS[sNewsRetryAttempt++]
                    val retryCb = if (cbs.isEmpty()) onDone else cbs[cbs.size - 1]
                    val task = Runnable {
                        synchronized(NEWS_LOCK) {
                            sNewsRetryTask = null
                        }
                        fetchLiveNews(appCtx, true, retryCb)
                    }
                    sNewsRetryTask = task
                    MAIN.postDelayed(task, delay)
                }
            }
            if (cbs.isNotEmpty()) {
                MAIN.post {
                    for (r in cbs) {
                        try {
                            r.run()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
    }

    private fun extractXmlTag(xml: String, tag: String): String {
        val s = xml.indexOf("<$tag")
        if (s < 0) return ""
        val gt = xml.indexOf('>', s)
        if (gt < 0) return ""
        val e = xml.indexOf("</$tag>", gt)
        if (e < 0) return ""
        var inner = xml.substring(gt + 1, e).trim()
        if (inner.startsWith("<![CDATA[") && inner.endsWith("]]>")) {
            inner = inner.substring(9, inner.length - 3).trim()
        }
        return inner
    }

    private fun decodeXmlEntities(s: String?): String {
        if (s == null) return ""
        return s.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }

    private fun createNewsWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)
        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(host, dot, headerTitle, I18n.resourceString(host, R.string.text_dash_news))
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        val srcBadge = TextView(host).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
        }
        head.addView(srcBadge)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val headlineTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val hllp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 4) }
        col.addView(headlineTv, hllp)

        val newsDivider = View(host).apply { setBackgroundColor(0x26FFFFFF) }
        val ndlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            max(1, dp(host, 1))
        ).apply {
            topMargin = dp(host, 4)
            bottomMargin = dp(host, 3)
        }
        col.addView(newsDivider, ndlp)

        val subTv = TextView(host).apply {
            setTextColor(0xAAFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(
            subTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        card.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val bindNews = Runnable {
            if (sMemNews.isEmpty()) {
                headlineTv.text = I18n.resourceString(host, R.string.text_loading_top_headlines)
                srcBadge.text = "● LIVE"
                newsDivider.visibility = View.GONE
                subTv.text = ""
                return@Runnable
            }
            if (sNewsIdx >= sMemNews.size) sNewsIdx = 0
            val nh = sMemNews[sNewsIdx]
            srcBadge.text = nh.source
            headlineTv.text = nh.title
            if (sMemNews.size > 1) {
                val next = sMemNews[(sNewsIdx + 1) % sMemNews.size]
                newsDivider.visibility = View.VISIBLE
                subTv.text = "${I18n.resourceString(host, R.string.text_next_b8f003)}${next.title}"
            } else {
                newsDivider.visibility = View.GONE
                subTv.text = ""
            }
        }

        loadCachedNewsIfNeeded(host)
        bindNews.run()
        fetchLiveNews(host, false, bindNews)
        sCardRefreshers[card] = Runnable { fetchLiveNews(host, false, bindNews) }
        card.setOnClickListener {
            showNewsDialog(host) {
                sNewsIdx++
                bindNews.run()
            }
        }
        return card
    }

    // -------------------------------------------------------------------------
    // WIDGET 7: TOP MOVIES / WEB SERIES CARD
    // -------------------------------------------------------------------------
    private var sMemTopMedia: List<Suggestions.Item> = ArrayList()
    private var sTopMediaLastTs = 0L
    private var sTopMediaIdx = 0

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun fetchTopMedia(c: Context, force: Boolean, onDone: Runnable?) {
        val now = System.currentTimeMillis()
        if (!force && sMemTopMedia.isNotEmpty() && (now - sTopMediaLastTs < 60 * 60_000L)) {
            onDone?.run()
            return
        }
        EXEC.execute {
            val out = ArrayList<Suggestions.Item>()
            try {
                val urls = arrayOf(
                    "https://v3-cinemeta.strem.io/catalog/series/top.json",
                    "https://v3-cinemeta.strem.io/catalog/movie/top.json"
                )
                for (uIdx in urls.indices) {
                    try {
                        val raw = httpGet(urls[uIdx])
                        val root = JSONObject(raw)
                        val metas = root.optJSONArray("metas") ?: continue
                        for (i in 0 until min(12, metas.length())) {
                            val m = metas.optJSONObject(i) ?: continue
                            val it = Suggestions.Item().apply {
                                key = m.optString("id", "")
                                title = m.optString("name", "")
                                type = if (uIdx == 0) "series" else "movie"
                                year = m.optString("releaseInfo", "")
                                backdrop = m.optString("poster", m.optString("background", ""))
                                try {
                                    rating = m.optString("imdbRating", "0").toFloat()
                                } catch (_: Throwable) {
                                }
                            }
                            if (!it.title.isNullOrEmpty()) {
                                out.add(it)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
            if (out.isNotEmpty()) {
                sMemTopMedia = out
                sTopMediaLastTs = System.currentTimeMillis()
            }
            if (onDone != null) {
                MAIN.post(onDone)
            }
        }
    }

    private fun createTopMediaWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)

        val rootRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val posterView = ImageView(host).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(0x33FFFFFF)
                cornerRadius = dp(host, 8).toFloat()
            }
            outlineProvider = host.roundedOutline(floatArrayOf(dp(host, 8).toFloat()))
            clipToOutline = true
        }
        rootRow.addView(posterView, LinearLayout.LayoutParams(dp(host, 50), dp(host, 74)))

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val colp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 10)
        }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(host, dot, headerTitle, I18n.resourceString(host, R.string.text_dash_top_media))
        val htlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = 0
        }
        head.addView(headerTitle, htlp)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val titleTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val ttlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 3) }
        col.addView(titleTv, ttlp)

        val metaTv = TextView(host).apply {
            setTextColor(0xB8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        val mtlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }
        col.addView(metaTv, mtlp)

        rootRow.addView(col, colp)
        card.addView(
            rootRow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val bindTop = Runnable {
            if (sMemTopMedia.isEmpty()) {
                titleTv.text = I18n.resourceString(host, R.string.text_loading_imdb_top)
                metaTv.text = ""
                return@Runnable
            }
            if (sTopMediaIdx >= sMemTopMedia.size) sTopMediaIdx = 0
            val it = sMemTopMedia[sTopMediaIdx]
            titleTv.text = it.title.orEmpty()
            val badge = if ("series".equals(it.type, ignoreCase = true)) {
                I18n.resourceString(host, R.string.text_web_series)
            } else {
                I18n.resourceString(host, R.string.text_movie)
            }
            val sb = StringBuilder(badge)
            if (!it.year.isNullOrEmpty()) sb.append(" • ").append(it.year)
            if (it.rating > 0) sb.append(String.format(Locale.US, " • ★ %.1f", it.rating))
            metaTv.text = sb.toString()

            val imgUrl = it.backdrop
            if (!imgUrl.isNullOrEmpty()) {
                if (imgUrl == posterView.tag) {
                    return@Runnable
                }
                val cacheKey = "poster:$imgUrl"
                val cachedBmp = sLogoCache.get(cacheKey)
                if (cachedBmp != null && !cachedBmp.isRecycled) {
                    posterView.tag = imgUrl
                    posterView.setImageBitmap(cachedBmp)
                } else {
                    posterView.tag = imgUrl
                    EXEC.execute {
                        val bmp = Suggestions.image(host, imgUrl, "w342", dp(host, 140))
                        if (bmp != null) {
                            sLogoCache.put(cacheKey, bmp)
                            MAIN.post {
                                if (imgUrl == posterView.tag) {
                                    posterView.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            }
        }

        bindTop.run()
        fetchTopMedia(host, false, bindTop)
        sCardRefreshers[card] = Runnable { fetchTopMedia(host, false, bindTop) }
        card.setOnClickListener {
            showTopMediaDialog(host) {
                sTopMediaIdx++
                bindTop.run()
            }
        }
        return card
    }

    // =========================================================================
    // 4. INTERACTIVE DETAIL DIALOGS FOR WIDGETS
    // =========================================================================

    private fun showPrayerDialog(host: MainActivity, onUpdated: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 520))
        // Use MainActivity.LiquidGlass directly (top-level SceneStubs.LiquidGlass is a no-op GradientDrawable stub)
        // with higher opacity scoped only to Prayer Times so underlying dimmed widgets do not bleed through.
        panel.background = MainActivity.LiquidGlass(
            dp(host, 24).toFloat(),
            0xE8181A22.toInt(),
            host.glassSource,
            host.screenW,
            host.screenH,
            host.unit
        ).apply {
            lens = dp(host, 10).toFloat()
            rimStrength = 0.45f
        }
        val pd = getCachedOrFallbackPrayer(host)

        val title = TextView(host).apply {
            val citySuffix = if (pd.city.isNotEmpty()) " — ${pd.city}" else ""
            text = "${I18n.resourceString(host, R.string.text_dash_prayer_times)}$citySuffix"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        val next = computeNextPrayer(pd)
        val labels = arrayOf(
            I18n.resourceString(host, R.string.text_prayer_fajr),
            I18n.resourceString(host, R.string.text_prayer_sunrise),
            I18n.resourceString(host, R.string.text_prayer_dhuhr),
            I18n.resourceString(host, R.string.text_prayer_asr),
            I18n.resourceString(host, R.string.text_prayer_maghrib),
            I18n.resourceString(host, R.string.text_prayer_isha)
        )
        val times = arrayOf(pd.fajr, pd.sunrise, pd.dhuhr, pd.asr, pd.maghrib, pd.isha)
        val highlightIdx = if (next[0] == 0) 0 else next[0] + 1

        val table = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val tlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 14) }
        for (i in labels.indices) {
            val hi = i == highlightIdx
            val r = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(host, 14), dp(host, 10), dp(host, 14), dp(host, 10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(host, 10).toFloat()
                    setColor(if (hi) 0x3334D399 else 0x14FFFFFF)
                }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (i > 0) topMargin = dp(host, 6) }

            val nl = TextView(host).apply {
                text = labels[i]
                setTextColor(if (hi) 0xFF34D399.toInt() else Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", if (hi) Typeface.BOLD else Typeface.NORMAL)
            }
            r.addView(nl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val tl = TextView(host).apply {
                text = times[i]
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            r.addView(tl)
            table.addView(r, rlp)
        }
        panel.addView(table, tlp)

        // Location selector button (Country / City or Sync with Weather)
        val locBtn = createActionPill(
            host,
            "${I18n.resourceString(host, R.string.text_location_eeea97)}: ${getPrayerLocationSummary(host)}"
        )
        val lblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 14) }
        locBtn.setOnClickListener {
            d.dismiss()
            showPrayerLocationDialog(host, onUpdated)
        }
        panel.addView(locBtn, lblp)

        // Calculation method cycle button
        val methodBtn = createActionPill(
            host,
            "${I18n.resourceString(host, R.string.text_prayer_method_label)}: ${getPrayerMethodName(host)}"
        )
        val mblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 8) }
        methodBtn.setOnClickListener {
            val cur = getPrayerMethod(host)
            var nextIdx = 0
            for (i in PRAYER_METHOD_IDS.indices) {
                if (PRAYER_METHOD_IDS[i] == cur) {
                    nextIdx = (i + 1) % PRAYER_METHOD_IDS.size
                    break
                }
            }
            setPrayerMethod(host, PRAYER_METHOD_IDS[nextIdx])
            methodBtn.text = "${I18n.resourceString(host, R.string.text_prayer_method_label)}: ${getPrayerMethodName(host)}"
            fetchPrayerTimes(host, true) {
                onUpdated?.run()
                d.dismiss()
                showPrayerDialog(host, onUpdated)
            }
        }
        panel.addView(methodBtn, mblp)

        presentNativeGlassDialog(host, d, panel)
        locBtn.requestFocus()
    }

    private fun showPrayerLocationDialog(host: MainActivity, onUpdated: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 560))

        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_prayer_times_location_01fe75)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        val applyAndReopen = Runnable {
            fetchPrayerTimes(host, true) {
                onUpdated?.run()
                showPrayerDialog(host, onUpdated)
            }
        }

        // Search input row for any City / Country worldwide
        val searchRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val srlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 12) }

        val input = EditText(host).apply {
            hint = I18n.resourceString(host, R.string.text_search_city_or_country_e_g_istanbul_lond)
            setHintTextColor(0x88FFFFFF.toInt())
            setTextColor(Color.WHITE)
            isSingleLine = true
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(host, 14), dp(host, 10), dp(host, 14), dp(host, 10))
            background = GradientDrawable().apply {
                cornerRadius = dp(host, 12).toFloat()
                setColor(0x22FFFFFF)
                setStroke(dp(host, 1), 0x33FFFFFF)
            }
        }
        searchRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val searchBtn = createActionPill(host, I18n.resourceString(host, R.string.text_search_946f53))
        val sblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(host, 10) }
        searchRow.addView(searchBtn, sblp)
        panel.addView(searchRow, srlp)

        val listCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        addModalScrollList(host, panel, listCol, 270, 10)

        val populateDefaults = Runnable {
            listCol.removeAllViews()
            val isAuto = isPrayerLocationAuto(host)
            val wxCity = Weather.place(host)
            val autoLbl = (if (isAuto) "✓ " else "") +
                I18n.resourceString(host, R.string.text_sync_with_weather_location) +
                (if (!wxCity.isNullOrEmpty()) " ($wxCity)" else "")
            val autoRow = createActionPill(host, autoLbl).apply {
                setOnClickListener {
                    setPrayerLocationAuto(host)
                    d.dismiss()
                    applyAndReopen.run()
                }
            }
            listCol.addView(
                autoRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            val curCustom = prefs(host).getString(KEY_PRAYER_LOC_NAME, "").orEmpty()
            for (cityEntry in PRAYER_POPULAR_CITIES) {
                val cName = cityEntry[0]
                val cLat = cityEntry[1].toDouble()
                val cLon = cityEntry[2].toDouble()
                val sel = !isAuto && cName.equals(curCustom, ignoreCase = true)
                val row = createActionPill(host, "${if (sel) "✓ " else ""}$cName").apply {
                    setOnClickListener {
                        setPrayerLocation(host, cName, cLat, cLon)
                        d.dismiss()
                        applyAndReopen.run()
                    }
                }
                val rlp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(host, 6) }
                listCol.addView(row, rlp)
            }
        }
        populateDefaults.run()

        searchBtn.setOnClickListener {
            val q = input.text.toString().trim()
            if (q.isEmpty()) {
                populateDefaults.run()
                return@setOnClickListener
            }
            listCol.removeAllViews()
            val loading = TextView(host).apply {
                text = I18n.resourceString(host, R.string.text_searching)
                setTextColor(0xB8FFFFFF.toInt())
                setPadding(dp(host, 8), dp(host, 12), dp(host, 8), dp(host, 12))
            }
            listCol.addView(loading)
            EXEC.execute {
                var found: List<Weather.Place>? = null
                try {
                    found = Weather.search(q)
                } catch (_: Throwable) {
                }
                val res = found
                MAIN.post {
                    if (!d.isShowing) return@post
                    listCol.removeAllViews()
                    if (res.isNullOrEmpty()) {
                        val empty = TextView(host).apply {
                            text = I18n.resourceString(
                                host,
                                if (res == null) {
                                    R.string.text_search_failed_check_internet_connection
                                } else {
                                    R.string.text_no_matching_city_or_country_found
                                }
                            )
                            setTextColor(0xB8FFFFFF.toInt())
                            setPadding(dp(host, 8), dp(host, 12), dp(host, 8), dp(host, 12))
                        }
                        listCol.addView(empty)
                        return@post
                    }
                    for (i in res.indices) {
                        val pl = res[i]
                        val label = if (!pl.detail.isNullOrEmpty()) "${pl.name}, ${pl.detail}" else pl.name
                        val row = createActionPill(host, label).apply {
                            setOnClickListener {
                                setPrayerLocation(host, label, pl.lat, pl.lon)
                                d.dismiss()
                                applyAndReopen.run()
                            }
                        }
                        val rlp = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { if (i > 0) topMargin = dp(host, 6) }
                        listCol.addView(row, rlp)
                    }
                    if (listCol.childCount > 0) listCol.getChildAt(0).requestFocus()
                }
            }
        }

        presentNativeGlassDialog(host, d, panel)
        if (listCol.childCount > 0) listCol.getChildAt(0).requestFocus()
    }

    private fun showFootballDialog(host: MainActivity, onUpdated: Runnable?, favOnlyFilter: Boolean) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 680))

        val headerRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_dash_football)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        headerRow.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val refreshPill = createActionPill(
            host,
            "↻ ${I18n.resourceString(host, R.string.text_refresh)}"
        ).apply {
            setOnClickListener {
                fetchFootballMatches(host, true) {
                    onUpdated?.run()
                    d.dismiss()
                    showFootballDialog(host, onUpdated, favOnlyFilter)
                }
            }
        }
        headerRow.addView(refreshPill)
        panel.addView(headerRow)

        // Top actions row: [All / ★ Favorites filter] + [Competition picker] + [★ Favorite Teams]
        val actions = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val alp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 10) }

        val filterBtn = createActionPill(
            host,
            I18n.resourceString(
                host,
                if (favOnlyFilter) R.string.text_filter_favorites else R.string.text_filter_all_matches
            )
        ).apply {
            setOnClickListener {
                d.dismiss()
                showFootballDialog(host, onUpdated, !favOnlyFilter)
            }
        }
        actions.addView(filterBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val curLeague = getSelectedLeague(host)
        val curLeagueLabel = LEAGUES.firstOrNull { it[0] == curLeague }?.get(1) ?: LEAGUES[0][1]
        val leagueBtn = createActionPill(host, curLeagueLabel).apply {
            setOnClickListener {
                val cLg = getSelectedLeague(host)
                var ni = 0
                for (i in LEAGUES.indices) {
                    if (LEAGUES[i][0] == cLg) {
                        ni = (i + 1) % LEAGUES.size
                        break
                    }
                }
                setSelectedLeague(host, LEAGUES[ni][0])
                fetchFootballMatches(host, true) {
                    onUpdated?.run()
                    d.dismiss()
                    showFootballDialog(host, onUpdated, favOnlyFilter)
                }
            }
        }
        val lgLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply {
            leftMargin = dp(host, 8)
        }
        actions.addView(leagueBtn, lgLp)

        val favBtn = createActionPill(
            host,
            "★ ${I18n.resourceString(host, R.string.text_football_fav_teams)}"
        ).apply {
            setOnClickListener {
                d.dismiss()
                showFavoriteTeamsDialog(host, onUpdated)
            }
        }
        val fblp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 8)
        }
        actions.addView(favBtn, fblp)
        panel.addView(actions, alp)

        val listCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val matches = getCachedMatches(host).filter { !favOnlyFilter || it.isFav }

        if (matches.isEmpty()) {
            val empty = TextView(host).apply {
                text = I18n.resourceString(
                    host,
                    if (favOnlyFilter) {
                        R.string.text_no_upcoming_or_live_matches_found_for_yo
                    } else {
                        R.string.text_football_no_matches
                    }
                )
                setTextColor(0x99FFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, dp(host, 20), 0, dp(host, 20))
            }
            listCol.addView(empty)
        } else {
            val logoPx = dp(host, 22)
            for (i in 0 until min(45, matches.size)) {
                val m = matches[i]
                val baseColor = if (m.isFav) 0x28FDE047 else 0x16FFFFFF
                val rbg = GradientDrawable().apply {
                    cornerRadius = dp(host, 10).toFloat()
                    setColor(baseColor)
                    setStroke(dp(host, 1), if (m.isFav) 0x55FDE047 else 0x22FFFFFF)
                }
                val row = LinearLayout(host).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(host, 14), dp(host, 10), dp(host, 14), dp(host, 10))
                    background = rbg
                    isFocusable = true
                    isClickable = true
                    setOnFocusChangeListener { _, hasFocus ->
                        rbg.setColor(if (hasFocus) 0x3DFFFFFF else baseColor)
                        rbg.setStroke(
                            dp(host, if (hasFocus) 2 else 1),
                            when {
                                hasFocus -> 0xEEFFFFFF.toInt()
                                m.isFav -> 0x55FDE047
                                else -> 0x22FFFFFF
                            }
                        )
                    }
                }
                val rlp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(host, 6) }

                if (m.leagueName.isNotEmpty()) {
                    val lgBadge = TextView(host).apply {
                        text = m.leagueName
                        setTextColor(0x99FFFFFF.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    }
                    val lglp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(host, 8) }
                    row.addView(lgBadge, lglp)
                }

                if (m.homeLogo.isNotEmpty()) {
                    val hLogo = ImageView(host).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    val llp = LinearLayout.LayoutParams(logoPx, logoPx).apply {
                        rightMargin = dp(host, 6)
                    }
                    row.addView(hLogo, llp)
                    loadLogoAsync(m.homeLogo, logoPx, hLogo)
                }

                val tms = TextView(host).apply {
                    text = "${if (m.isFav) "★ " else ""}${m.homeTeam}  vs  ${m.awayTeam}"
                    setTextColor(if (m.isFav) 0xFFFDE047.toInt() else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }
                row.addView(tms, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                if (m.awayLogo.isNotEmpty()) {
                    val aLogo = ImageView(host).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    val allp = LinearLayout.LayoutParams(logoPx, logoPx).apply {
                        leftMargin = dp(host, 6)
                        rightMargin = dp(host, 8)
                    }
                    row.addView(aLogo, allp)
                    loadLogoAsync(m.awayLogo, logoPx, aLogo)
                }

                val st = TextView(host).apply {
                    text = if (m.isLive || m.isFinished) {
                        "${m.homeScore} - ${m.awayScore}  (${m.statusText})"
                    } else {
                        m.statusText
                    }
                    setTextColor(if (m.isLive) 0xFF4ADE80.toInt() else 0xCCFFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }
                row.addView(st)

                row.setOnClickListener {
                    toggleFavoriteTeam(host, m.homeTeam)
                    fetchFootballMatches(host, true) {
                        onUpdated?.run()
                        d.dismiss()
                        showFootballDialog(host, onUpdated, favOnlyFilter)
                    }
                }
                listCol.addView(row, rlp)
            }
        }

        addModalScrollList(host, panel, listCol, 300, 10)

        presentNativeGlassDialog(host, d, panel)
        filterBtn.requestFocus()
    }

    private fun showFavoriteTeamsDialog(host: MainActivity, onUpdated: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 560))

        val title = TextView(host).apply {
            text = "★ ${I18n.resourceString(host, R.string.text_football_fav_teams)}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        // Custom team input row
        val customRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val crlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 10) }

        val input = EditText(host).apply {
            hint = I18n.resourceString(host, R.string.text_enter_any_club_or_national_team)
            setHintTextColor(0x77FFFFFF)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(host, 12), dp(host, 9), dp(host, 12), dp(host, 9))
            background = GradientDrawable().apply {
                cornerRadius = dp(host, 10).toFloat()
                setColor(0x22FFFFFF)
                setStroke(dp(host, 1), 0x44FFFFFF)
            }
        }
        customRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val addBtn = createActionPill(host, "+ ${I18n.resourceString(host, R.string.text_add)}").apply {
            setOnClickListener {
                val t = input.text?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) {
                    addCustomFavoriteTeam(host, t)
                    fetchFootballMatches(host, true) { onUpdated?.run() }
                    d.dismiss()
                    showFavoriteTeamsDialog(host, onUpdated)
                }
            }
        }
        val ablp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(host, 8) }
        customRow.addView(addBtn, ablp)
        panel.addView(customRow, crlp)

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val favs = getFavoriteTeams(host)
        val allTeams = ArrayList<String>()
        for (f in favs) {
            if (!allTeams.contains(f)) allTeams.add(f)
        }
        for (p in POPULAR_TEAMS) {
            if (!allTeams.contains(p)) allTeams.add(p)
        }

        for (team in allTeams) {
            val isFav = favs.contains(team)
            val row = createActionPill(host, "${if (isFav) "★  " else "☆  "}$team").apply {
                setTextColor(if (isFav) 0xFFFDE047.toInt() else Color.WHITE)
                setOnClickListener {
                    toggleFavoriteTeam(host, team)
                    val nowFav = getFavoriteTeams(host).contains(team)
                    text = "${if (nowFav) "★  " else "☆  "}$team"
                    setTextColor(if (nowFav) 0xFFFDE047.toInt() else Color.WHITE)
                    fetchFootballMatches(host, true) { onUpdated?.run() }
                }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 6) }
            col.addView(row, rlp)
        }

        addModalScrollList(host, panel, col, 270, 10)

        presentNativeGlassDialog(host, d, panel)
    }

    private fun showCricketDialog(host: MainActivity, onUpdated: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 600))
        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_live_cricket_scores)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        for (cm in sMemCricket) {
            val s1 = if (cm.score1.isEmpty()) "" else " ${cm.score1}"
            val s2 = if (cm.score2.isEmpty()) "" else " ${cm.score2}"
            val line = "[${cm.series}]  ${cm.team1}$s1  vs  ${cm.team2}$s2   —   ${cm.status}"
            val row = createActionPill(host, line)
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 6) }
            col.addView(row, rlp)
        }

        addModalScrollList(host, panel, col, 290, 10)

        val refreshBtn = createActionPill(
            host,
            "↻ ${I18n.resourceString(host, R.string.text_refresh_scores)}"
        ).apply {
            setOnClickListener {
                fetchCricketMatches(host, true) {
                    onUpdated?.run()
                    d.dismiss()
                    showCricketDialog(host, onUpdated)
                }
            }
        }
        val rblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 12) }
        panel.addView(refreshBtn, rblp)

        presentNativeGlassDialog(host, d, panel)
        refreshBtn.requestFocus()
    }

    private fun showNewsDialog(host: MainActivity, onCycle: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 620))
        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_live_news_headlines)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        for (i in sMemNews.indices) {
            val nh = sMemNews[i]
            val row = createActionPill(host, "[${nh.source}]  ${nh.title}").apply {
                setOnClickListener {
                    sNewsIdx = i
                    onCycle?.run()
                    d.dismiss()
                }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 6) }
            col.addView(row, rlp)
        }

        addModalScrollList(host, panel, col, 310, 10)

        presentNativeGlassDialog(host, d, panel)
        if (col.childCount > 0) {
            val firstRow = col.getChildAt(0)
            firstRow.post { firstRow.requestFocus() }
        }
    }

    private fun showTopMediaDialog(host: MainActivity, onCycle: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 580))
        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_top_movies_web_series)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        for (i in sMemTopMedia.indices) {
            val it = sMemTopMedia[i]
            val badge = I18n.resourceString(
                host,
                if ("series".equals(it.type, ignoreCase = true)) R.string.text_series else R.string.text_movie
            )
            val yearPart = if (!it.year.isNullOrEmpty()) " (${it.year})" else ""
            val ratingPart = if (it.rating > 0) String.format(Locale.US, "   ★ %.1f", it.rating) else ""
            val label = "[$badge]  ${it.title}$yearPart$ratingPart"
            val row = createActionPill(host, label).apply {
                setOnClickListener {
                    sTopMediaIdx = i
                    onCycle?.run()
                    d.dismiss()
                }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 6) }
            col.addView(row, rlp)
        }

        addModalScrollList(host, panel, col, 310, 10)

        presentNativeGlassDialog(host, d, panel)
        if (col.childCount > 0) {
            val firstRow = col.getChildAt(0)
            firstRow.post { firstRow.requestFocus() }
        }
    }

    private fun showReleasesDialog(host: MainActivity, items: List<Suggestions.Item>, onCycle: Runnable?) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 560))

        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_dash_latest_releases)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(title)

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until min(20, items.size)) {
            val it = items[i]
            val yearPart = if (!it.year.isNullOrEmpty()) " (${it.year})" else ""
            val ratingPart = if (it.rating > 0) String.format(Locale.US, "  ★ %.1f", it.rating) else ""
            val label = "${it.title}$yearPart$ratingPart"
            val row = createActionPill(host, label).apply {
                setOnClickListener {
                    sReleaseIdx = i
                    onCycle?.run()
                    d.dismiss()
                }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 6) }
            col.addView(row, rlp)
        }

        addModalScrollList(host, panel, col, 310, 10)

        presentNativeGlassDialog(host, d, panel)
        if (col.childCount > 0) {
            val firstRow = col.getChildAt(0)
            firstRow.post { firstRow.requestFocus() }
        }
    }

    // -------------------------------------------------------------------------
    // WIDGET: NOW IN CINEMAS (data in NowInCinemas)
    // -------------------------------------------------------------------------

    /** Empty results are not asked again for this long (per country/language/source). */
    @Volatile
    private var sCinemaEmptySig: String? = null
    @Volatile
    private var sCinemaEmptyTs = 0L
    @Volatile
    private var sCinemaEmptyFailed = false

    /** Delivers the films (possibly empty, never "still loading") on the main thread. */
    fun interface CinemasCallback {
        fun onResult(films: List<NowInCinemas.Film>, failed: Boolean)
    }

    @JvmStatic
    fun fetchNowInCinemas(c: Context, force: Boolean, cb: CinemasCallback?) {
        val sig = NowInCinemas.signature(c)
        if (!force && NowInCinemas.isFresh(c)) {
            val cached = NowInCinemas.cached(c)
            NowInCinemas.syncTrailers(c, cached, false)
            cb?.onResult(cached, false)
            return
        }
        if (!force && sig == sCinemaEmptySig &&
            System.currentTimeMillis() - sCinemaEmptyTs < NowInCinemas.EMPTY_RETRY_MS
        ) {
            val stale = NowInCinemas.cached(c)
            cb?.onResult(stale, stale.isEmpty() && sCinemaEmptyFailed)
            return
        }
        val app = c.applicationContext
        EXEC.execute {
            val r = NowInCinemas.fetch(app)
            var films = r.films
            var failed = r.failed
            if (films.isNotEmpty()) {
                NowInCinemas.store(app, sig, films)
                sCinemaEmptySig = null
                NowInCinemas.syncTrailers(app, films, true)
            } else {
                sCinemaEmptySig = sig
                sCinemaEmptyTs = System.currentTimeMillis()
                sCinemaEmptyFailed = failed
                films = NowInCinemas.cached(app) // keep showing the last good list, if any
                if (films.isNotEmpty()) failed = false
            }
            val out = films
            val outFailed = failed
            if (cb != null) MAIN.post { cb.onResult(out, outFailed) }
        }
    }

    /** Short meta line: "15 Jul 2026 \u2022 \u2605 8.4". */
    private fun cinemaMeta(c: Context, f: NowInCinemas.Film): String {
        val sb = StringBuilder(NowInCinemas.displayDate(c, f))
        if (f.rating > 0) {
            if (sb.isNotEmpty()) sb.append(" \u2022 ")
            sb.append(String.format(Locale.US, "\u2605 %.1f", f.rating))
            if (f.ratingMax != 10) sb.append('/').append(f.ratingMax)
        }
        return sb.toString()
    }

    /** Text for an empty list: { title, detail for the dialog, short detail for the card }. */
    private fun cinemaEmptyText(c: Context, failed: Boolean): Array<String> {
        val detail = I18n.resourceString(
            c,
            if (failed) R.string.cinema_failed_detail else R.string.cinema_unavailable_detail
        )
        return arrayOf(I18n.resourceString(c, R.string.cinema_unavailable), detail, detail)
    }

    /** Loads a poster URL into the view, memory- and disk-cached. */
    private fun bindCinemaPoster(host: MainActivity, view: ImageView, poster: String?, maxW: Int) {
        if (poster.isNullOrEmpty()) {
            view.tag = null
            view.setImageDrawable(null)
            return
        }
        if (poster == view.tag) return
        view.tag = poster
        view.setImageDrawable(null)
        val key = "cinema:$maxW:$poster"
        val cachedBmp = sLogoCache.get(key)
        if (cachedBmp != null && !cachedBmp.isRecycled) {
            view.setImageBitmap(cachedBmp)
            return
        }
        EXEC.execute {
            val bmp = Suggestions.image(host, poster, "w185", maxW) ?: return@execute
            sLogoCache.put(key, bmp)
            MAIN.post {
                if (poster == view.tag) view.setImageBitmap(bmp)
            }
        }
    }

    private fun createCinemasWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)

        val rootRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val posterView = ImageView(host).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(0x33FFFFFF)
                cornerRadius = dp(host, 8).toFloat()
            }
            outlineProvider = host.roundedOutline(floatArrayOf(dp(host, 8).toFloat()))
            clipToOutline = true
        }
        rootRow.addView(posterView, LinearLayout.LayoutParams(dp(host, 50), dp(host, 74)))

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val colp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 10)
        }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))
        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.text_dash_now_in_cinemas)
        )
        head.addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val countryTv = TextView(host).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
        }
        head.addView(countryTv)
        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val titleTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val ttlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 3) }
        col.addView(titleTv, ttlp)

        val metaTv = TextView(host).apply {
            setTextColor(0xB8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        val mtlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }
        col.addView(metaTv, mtlp)

        val nextTv = TextView(host).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(
            nextTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        rootRow.addView(col, colp)
        card.addView(
            rootRow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val films = ArrayList<NowInCinemas.Film>()
        // [0] = a fetch has answered, [1] = it failed: an empty list only shows "Loading" before the first answer.
        val state = BooleanArray(2)
        val bind = Runnable {
            countryTv.text = NowInCinemas.country(host)
            if (films.isEmpty()) {
                bindCinemaPoster(host, posterView, null, 0)
                if (!state[0]) {
                    titleTv.text = I18n.resourceString(host, R.string.cinema_loading)
                    metaTv.text = ""
                } else {
                    val msg = cinemaEmptyText(host, state[1])
                    titleTv.text = msg[0]
                    metaTv.text = msg[2]
                }
                nextTv.text = ""
                return@Runnable
            }
            val f = films[0]
            titleTv.text = f.title
            metaTv.text = cinemaMeta(host, f)
            val next = StringBuilder()
            for (i in 1 until min(4, films.size)) {
                if (next.isNotEmpty()) next.append(", ")
                next.append(films[i].title)
            }
            nextTv.text = if (next.isNotEmpty()) "+ $next" else ""
            bindCinemaPoster(host, posterView, f.poster, dp(host, 100))
        }
        val onFilms = CinemasCallback { fresh, failed ->
            state[0] = true
            state[1] = failed
            films.clear()
            films.addAll(fresh)
            bind.run()
        }

        films.addAll(NowInCinemas.cached(host))
        if (films.isNotEmpty()) state[0] = true
        bind.run()
        fetchNowInCinemas(host, false, onFilms)
        sCardRefreshers[card] = Runnable { fetchNowInCinemas(host, false, onFilms) }

        card.setOnClickListener { showCinemasDialog(host, films, state[0], state[1], onFilms) }
        return card
    }

    /** One focusable film row: poster, title, date/rating and what OK does (trailer or YouTube search). */
    private fun createCinemaRow(host: MainActivity, f: NowInCinemas.Film): LinearLayout {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(host, 13).toFloat()
            setColor(0x1AFFFFFF)
            setStroke(dp(host, 1), 0x28FFFFFF)
        }
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(host, 10), dp(host, 7), dp(host, 14), dp(host, 7))
            isFocusable = true
            isClickable = true
            background = bg
        }

        val poster = ImageView(host).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(0x33FFFFFF)
                cornerRadius = dp(host, 5).toFloat()
            }
            outlineProvider = host.roundedOutline(floatArrayOf(dp(host, 5).toFloat()))
            clipToOutline = true
        }
        row.addView(poster, LinearLayout.LayoutParams(dp(host, 32), dp(host, 48)))
        bindCinemaPoster(host, poster, f.poster, dp(host, 64))

        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 12)
        }
        val title = TextView(host).apply {
            text = f.title
            setTextColor(0xFFF4F4F6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(title)
        val meta = TextView(host).apply {
            text = cinemaMeta(host, f)
            setTextColor(0xB8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            isSingleLine = true
        }
        col.addView(meta)
        row.addView(col, clp)

        val action = TextView(host).apply {
            text = "\u25B6  ${I18n.resourceString(host, R.string.cinema_trailer)}"
            setTextColor(0xB8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            isSingleLine = true
        }
        val alp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(host, 10) }
        row.addView(action, alp)

        row.setOnFocusChangeListener { v, hasFocus ->
            bg.setColor(if (hasFocus) 0xF2FFFFFF.toInt() else 0x1AFFFFFF)
            bg.setStroke(dp(host, 1), if (hasFocus) 0xFFFFFFFF.toInt() else 0x28FFFFFF)
            title.setTextColor(if (hasFocus) 0xFF111114.toInt() else 0xFFF4F4F6.toInt())
            meta.setTextColor(if (hasFocus) 0xB8111114.toInt() else 0xB8FFFFFF.toInt())
            action.setTextColor(if (hasFocus) 0xFF111114.toInt() else 0xB8FFFFFF.toInt())
            v.animate()
                .scaleX(if (hasFocus) 1.02f else 1f)
                .scaleY(if (hasFocus) 1.02f else 1f)
                .setDuration(150)
                .start()
        }
        return row
    }

    private fun showCinemasDialog(
        host: MainActivity,
        films: List<NowInCinemas.Film>,
        answered: Boolean,
        failed: Boolean,
        onFilms: CinemasCallback
    ) {
        val d = createNativeGlassDialog(host)
        val panel = createModalContainer(host, dp(host, 580)).apply {
            // Keep horizontal breathing room inside the ScrollView so 1.02x focused rows never crop their rounded corners.
            setPadding(dp(host, 14), dp(host, 22), dp(host, 14), dp(host, 22))
        }

        val title = TextView(host).apply {
            text = I18n.resourceString(host, R.string.text_dash_now_in_cinemas)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(host, 10), 0, dp(host, 10), 0)
        }
        panel.addView(title)

        var allocineHost = ""
        var hasJw = false
        for (fl in films) {
            if (NowInCinemas.SRC_ALLOCINE == fl.source && allocineHost.isEmpty() && fl.page.isNotEmpty()) {
                val h = fl.page.toUri().host
                if (h != null) allocineHost = h.replace("www.", "")
            } else if (NowInCinemas.SRC_JUSTWATCH == fl.source) {
                hasJw = true
            }
        }
        val src = when {
            allocineHost.isNotEmpty() && hasJw -> "$allocineHost + JustWatch"
            allocineHost.isNotEmpty() -> allocineHost
            hasJw -> "JustWatch"
            else -> ""
        }
        val sub = TextView(host).apply {
            val srcPart = if (src.isEmpty()) "" else "  \u2022  $src"
            text = "${NowInCinemas.country(host)}$srcPart"
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(host, 10), 0, dp(host, 10), 0)
        }
        panel.addView(sub)

        if (films.isEmpty()) {
            val msg = if (answered) {
                cinemaEmptyText(host, failed)
            } else {
                arrayOf(I18n.resourceString(host, R.string.cinema_loading), "")
            }
            val body = TextView(host).apply {
                text = if (msg[1].isEmpty()) msg[0] else "${msg[0]}\n${msg[1]}"
                setTextColor(0xE6FFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(host, 10), 0, dp(host, 10), 0)
            }
            val blp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 12) }
            panel.addView(body, blp)

            val refresh = createActionPill(host, I18n.resourceString(host, R.string.text_refresh)).apply {
                setOnClickListener {
                    d.dismiss()
                    fetchNowInCinemas(host, true, onFilms)
                }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(host, 14)
                leftMargin = dp(host, 10)
            }
            panel.addView(refresh, rlp)
            presentNativeGlassDialog(host, d, panel)
            refresh.post { refresh.requestFocus() }
            return
        }

        val sv = ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(host, 10), dp(host, 4), dp(host, 10), dp(host, 10))
        }
        var first: View? = null
        for (f in films) {
            val row = createCinemaRow(host, f).apply {
                setOnClickListener { openCinemaTrailer(host, f) }
            }
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(host, 6) }
            col.addView(row, rlp)
            if (first == null) first = row
        }
        sv.addView(col)
        val svlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(host, 310)).apply {
            topMargin = dp(host, 10)
        }
        panel.addView(sv, svlp)

        presentNativeGlassDialog(host, d, panel)
        val focusFirst = first
        focusFirst?.post { focusFirst.requestFocus() }
    }

    /**
     * Plays the film's trailer: the downloaded file in the in-app player, else the site's MP4
     * streamed (and downloaded in the background), else its YouTube trailer in the YouTube app.
     */
    private fun openCinemaTrailer(host: MainActivity, f: NowInCinemas.Film) {
        val local = NowInCinemas.localTrailer(host, f)
        if (local != null) {
            NowInCinemas.playInApp(host, f, local, null)
            return
        }
        val app = host.applicationContext
        EXEC.execute {
            val mp4 = NowInCinemas.trailerMp4(app, f)
            val yt = if (mp4.isEmpty()) NowInCinemas.youtubeId(app, f) else ""
            MAIN.post {
                if (mp4.isNotEmpty() && NowInCinemas.playInApp(host, f, null, mp4)) return@post
                NowInCinemas.openYoutube(host, f, yt)
            }
        }
    }

    fun createModalContainer(host: MainActivity, widthPx: Int): LinearLayout {
        val glass = LiquidGlass(
            dp(host, 24).toFloat(),
            0xB8181A22.toInt(),
            host.glassSource,
            host.screenW,
            host.screenH,
            host.unit
        ).apply {
            lens = dp(host, 10)
            rimStrength = 0.45f
        }
        return LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(host, 24), dp(host, 22), dp(host, 24), dp(host, 22))
            clipToPadding = false
            isClickable = true
            background = glass
            outlineProvider = host.roundedOutline(floatArrayOf(dp(host, 24).toFloat()))
            clipToOutline = true
            elevation = dp(host, 28).toFloat()
            tag = widthPx
            layoutParams = FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    /**
     * Adds a vertical scrollable list inside a glass modal with extra horizontal & vertical
     * breathing room so focused rows scaling to 1.02x never clip their rounded corners,
     * while strictly clipping scrolled content to the ScrollView viewport.
     */
    fun addModalScrollList(
        host: MainActivity,
        panel: LinearLayout,
        col: LinearLayout,
        heightDp: Int,
        topMarginDp: Int
    ): ScrollView {
        val sv = ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = true
            clipToPadding = true
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
        }
        col.clipChildren = false
        col.clipToPadding = false
        val hPad = dp(host, 10)
        col.setPadding(hPad, dp(host, 6), hPad, dp(host, 12))
        sv.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val svlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(host, heightDp)
        ).apply {
            topMargin = dp(host, topMarginDp)
            leftMargin = -hPad
            rightMargin = -hPad
        }
        panel.addView(sv, svlp)
        return sv
    }

    private var sActiveDialog: Dialog? = null

    @JvmStatic
    fun dismissActiveDialog() {
        val d = sActiveDialog
        sActiveDialog = null
        if (d != null) {
            try {
                if (d.isShowing) d.dismiss()
            } catch (_: Throwable) {
            }
        }
    }

    @JvmStatic
    fun clearActiveDialogRef(d: Dialog) {
        if (sActiveDialog === d) sActiveDialog = null
    }

    fun createNativeGlassDialog(host: MainActivity): Dialog =
        Dialog(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.let { win ->
                win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                win.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
                )
            }
        }

    fun presentNativeGlassDialog(host: MainActivity, d: Dialog, panel: LinearLayout) {
        dismissActiveDialog()
        sActiveDialog = d
        d.setOnDismissListener { dialog ->
            if (sActiveDialog === dialog) sActiveDialog = null
        }
        d.setOnKeyListener { dialog, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_HOME) {
                if (event.action == KeyEvent.ACTION_UP) dialog.dismiss()
                true
            } else {
                false
            }
        }

        val layer = FrameLayout(host).apply {
            isClickable = true
            host.addBlurredBackdrop(this, 0x66000000)
            setOnClickListener { d.dismiss() }
        }

        val widthPx = (panel.tag as? Int) ?: dp(host, 560)
        val maxW = min(widthPx, max(dp(host, 360), host.screenW - dp(host, 64)))
        val plp = FrameLayout.LayoutParams(
            maxW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ).apply {
            topMargin = dp(host, 24)
            bottomMargin = dp(host, 24)
        }
        layer.addView(panel, plp)

        d.setContentView(layer)
        d.show()

        layer.alpha = 0f
        panel.scaleX = 0.94f
        panel.scaleY = 0.94f
        layer.animate().alpha(1f).setDuration(180).start()
        panel.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(MainActivity.LIFT).start()
    }

    fun createActionPill(c: Context, text: String): TextView {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(c, 13).toFloat()
            setColor(0x1AFFFFFF)
            setStroke(dp(c, 1), 0x28FFFFFF)
        }
        return TextView(c).apply {
            this.text = text
            setTextColor(0xFFF4F4F6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10))
            isFocusable = true
            isClickable = true
            background = bg
            setOnFocusChangeListener { v, hasFocus ->
                bg.setColor(if (hasFocus) 0xF2FFFFFF.toInt() else 0x1AFFFFFF)
                bg.setStroke(dp(c, 1), if (hasFocus) 0xFFFFFFFF.toInt() else 0x28FFFFFF)
                setTextColor(if (hasFocus) 0xFF111114.toInt() else 0xFFF4F4F6.toInt())
                v.animate()
                    .scaleX(if (hasFocus) 1.02f else 1f)
                    .scaleY(if (hasFocus) 1.02f else 1f)
                    .setDuration(150)
                    .start()
            }
        }
    }

    private fun httpGetRss(urlStr: String): String {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "tvOSLauncher/2.2 (Android TV)")
                setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml, */*")
            }
            return BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { br ->
                buildString {
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        append(line)
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
    }

    // -------------------------------------------------------------------------
    // WIDGET 11: RAM CLEANUP & USAGE CARD
    // -------------------------------------------------------------------------
    private class RamRingView(c: Context) : View(c) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcRect = RectF()
        private var progress = 0f // 0..1
        private var anim: ValueAnimator? = null

        init {
            val stroke = dp(c, 5).toFloat()
            trackPaint.style = Paint.Style.STROKE
            trackPaint.strokeWidth = stroke
            trackPaint.color = 0x30FFFFFF

            arcPaint.style = Paint.Style.STROKE
            arcPaint.strokeWidth = stroke
            arcPaint.strokeCap = Paint.Cap.ROUND
            arcPaint.color = 0xFF34D399.toInt()

            textPaint.color = Color.WHITE
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            textPaint.textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                11.5f,
                c.resources.displayMetrics
            )
        }

        fun setProgress(target: Float, animate: Boolean) {
            val clamped = max(0f, min(1f, target))
            if (abs(clamped - progress) < 0.005f) {
                return
            }
            anim?.cancel()
            anim = null
            if (!animate) {
                progress = clamped
                updateArcColor()
                invalidate()
                return
            }
            anim = ValueAnimator.ofFloat(progress, clamped).apply {
                duration = 420L
                addUpdateListener { a ->
                    progress = a.animatedValue as Float
                    updateArcColor()
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            anim?.cancel()
            anim = null
        }

        private fun updateArcColor() {
            arcPaint.color = when {
                progress > 0.85f -> 0xFFF87171.toInt()
                progress > 0.70f -> 0xFFFBBF24.toInt()
                else -> 0xFF34D399.toInt()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            val pad = trackPaint.strokeWidth * 0.65f + 1f
            val size = min(w, h) - pad * 2f
            val left = (w - size) * 0.5f
            val top = (h - size) * 0.5f
            arcRect.set(left, top, left + size, top + size)
            canvas.drawOval(arcRect, trackPaint)
            canvas.drawArc(arcRect, -90f, max(6f, 360f * progress), false, arcPaint)
            val pct = "${(progress * 100f).roundToInt()}%"
            val fm = textPaint.fontMetrics
            val textY = h * 0.5f - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(pct, w * 0.5f, textY, textPaint)
        }
    }

    private fun formatRamBytes(bytes: Long): String {
        val safeBytes = max(0L, bytes)
        if (safeBytes >= 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f GB", safeBytes / 1073741824.0)
        }
        return "${safeBytes / (1024L * 1024L)} MB"
    }

    private fun createCleanupWidgetCard(host: MainActivity): View {
        val card = createBaseGlassCard(host)
        val col = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6), dp(host, 6)))

        val headerTitle = TextView(host)
        styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.widget_cleanup_title)
        )
        head.addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val freeBadgeTv = TextView(host).apply {
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        head.addView(freeBadgeTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val mid = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(host, 4)
        }

        val ring = RamRingView(host)
        val ringSize = dp(host, 46)
        mid.addView(ring, LinearLayout.LayoutParams(ringSize, ringSize))

        val infoCol = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iclp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 10)
        }

        val usageTv = TextView(host).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        infoCol.addView(usageTv)

        val statusTv = TextView(host).apply {
            setTextColor(0xBBFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val stlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(host, 2) }
        infoCol.addView(statusTv, stlp)

        mid.addView(infoCol, iclp)
        col.addView(mid, mlp)

        card.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        var isCleaning = false
        var cleanupGen = 0
        var statusOverrideUntilMs = 0L
        var animateNextBind = false
        var pendingStatusMsg: String? = null
        var pendingStatusColor: Int = 0
        var pendingAnimateNextBind = false

        val bindRam = Runnable {
            val doAnim = animateNextBind
            animateNextBind = false
            try {
                val am = host.getSystemService(ActivityManager::class.java) ?: return@Runnable
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val total = max(1L, mi.totalMem)
                val avail = max(0L, min(total, mi.availMem))
                val used = max(0L, total - avail)
                val frac = used.toFloat() / total.toFloat()
                ring.setProgress(frac, doAnim)
                val usageStr = I18n.resourceString(
                    host,
                    R.string.widget_cleanup_used_of,
                    formatRamBytes(used),
                    formatRamBytes(total)
                )
                if (usageStr != usageTv.text.toString()) {
                    usageTv.text = usageStr
                }
                val freeStr = I18n.resourceString(
                    host,
                    R.string.widget_cleanup_free_short,
                    formatRamBytes(avail)
                )
                if (freeStr != freeBadgeTv.text.toString()) {
                    freeBadgeTv.text = freeStr
                }
                if (!isCleaning && System.currentTimeMillis() >= statusOverrideUntilMs) {
                    statusOverrideUntilMs = 0L
                    pendingStatusMsg = null
                    pendingAnimateNextBind = false
                    statusTv.setTextColor(0xBBFFFFFF.toInt())
                    val hintStr = I18n.resourceString(host, R.string.widget_cleanup_tap_clean)
                    if (hintStr != statusTv.text.toString()) {
                        statusTv.text = hintStr
                    }
                }
            } catch (_: Throwable) {
            }
        }

        val delayedBindRam = Runnable {
            if (!card.isAttachedToWindow || host.isFinishing || host.isDestroyed) return@Runnable
            bindRam.run()
        }

        // Initial non-animated bind so card draws crisp immediately
        try {
            val am = host.getSystemService(ActivityManager::class.java)
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val total = max(1L, mi.totalMem)
                val avail = max(0L, min(total, mi.availMem))
                val used = max(0L, total - avail)
                ring.setProgress(used.toFloat() / total.toFloat(), false)
                usageTv.text = I18n.resourceString(
                    host,
                    R.string.widget_cleanup_used_of,
                    formatRamBytes(used),
                    formatRamBytes(total)
                )
                freeBadgeTv.text = I18n.resourceString(
                    host,
                    R.string.widget_cleanup_free_short,
                    formatRamBytes(avail)
                )
                statusTv.text = I18n.resourceString(host, R.string.widget_cleanup_tap_clean)
            }
        } catch (_: Throwable) {
        }

        sCardRefreshers[card] = bindRam
        sCleanupWidgetRefreshers[card] = bindRam

        val periodicTick = object : Runnable {
            override fun run() {
                if (!card.isAttachedToWindow || host.isFinishing || host.isDestroyed) return
                val active = MainActivity.activeInstance
                if (!isCleaning && active != null && active.resumed) {
                    bindRam.run()
                }
                MAIN.postDelayed(this, 10000L)
            }
        }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (host.isFinishing || host.isDestroyed) return
                sCleanupWidgetRefreshers[card] = bindRam
                MAIN.removeCallbacks(periodicTick)
                MAIN.postDelayed(periodicTick, 10000L)
                MAIN.removeCallbacks(delayedBindRam)
                if (statusOverrideUntilMs > 0L) {
                    val remainingMs = (statusOverrideUntilMs + 100L) - System.currentTimeMillis()
                    if (remainingMs > 0L) {
                        val deferredMsg = pendingStatusMsg
                        if (deferredMsg != null) {
                            statusTv.setTextColor(pendingStatusColor)
                            statusTv.text = deferredMsg
                            pendingStatusMsg = null
                        }
                        if (pendingAnimateNextBind) {
                            pendingAnimateNextBind = false
                            animateNextBind = true
                            bindRam.run()
                        }
                        MAIN.postDelayed(delayedBindRam, remainingMs)
                    } else {
                        pendingStatusMsg = null
                        pendingAnimateNextBind = false
                        statusOverrideUntilMs = 0L
                        bindRam.run()
                    }
                } else {
                    pendingStatusMsg = null
                    pendingAnimateNextBind = false
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                sCleanupWidgetRefreshers.remove(card)
                MAIN.removeCallbacks(periodicTick)
                MAIN.removeCallbacks(delayedBindRam)
            }
        })

        card.setOnClickListener {
            if (isCleaning) return@setOnClickListener
            val gen = ++cleanupGen
            isCleaning = true
            pendingStatusMsg = null
            pendingAnimateNextBind = false
            Clicks.select(host)
            statusTv.setTextColor(0xFF5EEAD4.toInt())
            statusTv.text = I18n.resourceString(host, R.string.widget_cleanup_cleaning)

            ControlPanelOverlay.cleanMemoryWithResult(host, false, null) { result, freedMb ->
                if (gen != cleanupGen) return@cleanMemoryWithResult
                isCleaning = false
                MAIN.removeCallbacks(delayedBindRam)

                if (host.isFinishing || host.isDestroyed) {
                    statusOverrideUntilMs = 0L
                    pendingStatusMsg = null
                    pendingAnimateNextBind = false
                    return@cleanMemoryWithResult
                }

                val (msg, color) = when (result) {
                    PowerService.ForceStopResult.COMPLETED -> {
                        val m = if (freedMb > 0L) {
                            I18n.resourceString(host, R.string.widget_cleanup_freed_mb, freedMb.toInt())
                        } else {
                            I18n.resourceString(host, R.string.widget_cleanup_optimized)
                        }
                        m to 0xFF34D399.toInt()
                    }
                    PowerService.ForceStopResult.BUSY ->
                        "Cleanup already in progress" to 0xFFFBBF24.toInt()
                    PowerService.ForceStopResult.DISCONNECTED ->
                        "Cleanup interrupted" to 0xFFFBBF24.toInt()
                    PowerService.ForceStopResult.FAILED ->
                        "Cleanup unavailable" to 0xFFF87171.toInt()
                }
                statusOverrideUntilMs = System.currentTimeMillis() + 4500L
                pendingStatusMsg = msg
                pendingStatusColor = color
                pendingAnimateNextBind = (result == PowerService.ForceStopResult.COMPLETED)

                if (card.isAttachedToWindow) {
                    statusTv.setTextColor(color)
                    statusTv.text = msg
                    pendingStatusMsg = null
                    if (pendingAnimateNextBind) {
                        pendingAnimateNextBind = false
                        animateNextBind = true
                        bindRam.run()
                    }
                    Toast.makeText(host, msg, Toast.LENGTH_SHORT).show()
                    MAIN.postDelayed(delayedBindRam, 4600L)
                }
            }
        }

        return card
    }

    private fun httpGet(urlStr: String): String = homeDashboardHttpGet(urlStr)
}

// Provisional global response-size ceiling for HomeDashboard JSON API requests (2 MiB).
internal const val HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES = 2 * 1024 * 1024
internal const val HOME_DASHBOARD_HTTP_CONNECT_TIMEOUT_MS = 7000
internal const val HOME_DASHBOARD_HTTP_READ_TIMEOUT_MS = 7000

/**
 * Streams UTF-8 bytes from [input] up to [maxBytes], throwing [IOException] immediately
 * if the stream exceeds the byte limit. Does not rely on Content-Length and never returns
 * truncated response text. Preserves raw line endings and UTF-8 replacement decoding.
 */
internal fun readBoundedUtf8(
    input: InputStream,
    maxBytes: Int = HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES
): String {
    require(maxBytes >= 0) { "maxBytes must be non-negative" }
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    val limit = maxBytes.toLong()
    var total = 0L
    while (true) {
        val read = input.read(buf)
        if (read == -1) break
        if (read == 0) continue
        if (read.toLong() > limit - total) {
            throw IOException("HTTP response exceeded maximum size of $maxBytes bytes")
        }
        total += read.toLong()
        out.write(buf, 0, read)
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

internal fun homeDashboardHttpGet(
    urlStr: String,
    maxBytes: Int = HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES,
    connectTimeoutMs: Int = HOME_DASHBOARD_HTTP_CONNECT_TIMEOUT_MS,
    readTimeoutMs: Int = HOME_DASHBOARD_HTTP_READ_TIMEOUT_MS
): String {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("User-Agent", "tvOSLauncher/2.2 (Android TV)")
            setRequestProperty("Accept", "application/json")
        }
        return conn.inputStream.use { readBoundedUtf8(it, maxBytes) }
    } finally {
        conn?.disconnect()
    }
}
