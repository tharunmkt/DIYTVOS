package com.example.diytvos

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathEffect
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.view.View
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Couch-TV multi-layer background scenes with giant refractive glass clock,
 * foreground depth cutouts (mountains, volcano, fog hills, rainforest canopy),
 * waterline reflection, date/weather header, and Look & Scenes settings state.
 */
@Suppress("unused")
object Scenes {

    const val LOOK_SCENES = "scenes"
    const val LOOK_CLASSIC = "classic"
    const val CUSTOM_ID = "custom"
    const val MAX_CUSTOM_SCENES = 5
    @JvmField val CUSTOM_IDS = arrayOf("custom", "custom_2", "custom_3", "custom_4", "custom_5")
    const val FOLDER_SHUFFLE_ID = "folder_shuffle"
    const val REDDIT_WALLPAPER_ID = "reddit_wall"
    const val LOCK_CUSTOM_ID = "lock_custom"
    const val LOCK_FOLDER_SHUFFLE_ID = "lock_folder_shuffle"

    const val CLOCK_POS_DYNAMIC = "dynamic"
    const val CLOCK_POS_LEFT = "left"
    const val CLOCK_POS_CENTER = "center"
    const val CLOCK_POS_RIGHT = "right"
    @JvmField val CLOCK_POSITIONS = arrayOf(CLOCK_POS_LEFT, CLOCK_POS_CENTER, CLOCK_POS_RIGHT)
    @JvmField val DEFAULT_CLOCK_POSITIONS = arrayOf(CLOCK_POS_DYNAMIC, CLOCK_POS_LEFT, CLOCK_POS_CENTER, CLOCK_POS_RIGHT)

    const val CLOCK_STYLE_DUO = "duo"
    const val CLOCK_STYLE_ROUNDED = "rounded"
    const val CLOCK_STYLE_TALL = "tall"
    @JvmField val CLOCK_STYLES = arrayOf(CLOCK_STYLE_DUO, CLOCK_STYLE_ROUNDED, CLOCK_STYLE_TALL)

    @JvmField val STAY_OPTIONS = intArrayOf(
        10, 15, 20, 30, 45,
        60, 120, 180, 300, 600, 900, 1200, 1500, 1800, 3600
    )
    @JvmField val LOCK_IDLE_OPTIONS = intArrayOf(0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 60)

    class Spec(
        @JvmField val id: String,
        private val titleResource: Int,
        @JvmField val bgAsset: String?,
        @JvmField val glassAsset: String?,
        @JvmField val fgAsset: String?, // null for water (uses waterline reflection instead)
        @JvmField val waterSplit: Boolean,
        @JvmField val leftAlign: Boolean,
        @JvmField val darkClock: Boolean,
        @JvmField val clockTopU: Float,
        @JvmField val clockSizeU: Float,
        @JvmField val clockLeftU: Float,
        @JvmField val dateTopU: Float,
        @JvmField val dateLeftU: Float,
        @JvmField val darkDate: Boolean
    ) {
        fun title(c: Context): String {
            val slot = customSlotFromId(id)
            return if (slot > 1) {
                I18n.resourceString(c, titleResource, slot.toString())
            } else {
                I18n.resourceString(c, titleResource)
            }
        }
    }

    @JvmField val ALL = arrayOf(
        Spec(
            "night", R.string.scene_night,
            "backgrounds/scene-night.jpg", "backgrounds/scene-night-glass.jpg", "backgrounds/scene-night-fg.webp",
            waterSplit = false, leftAlign = false, darkClock = false,
            clockTopU = 62f, clockSizeU = 178f, clockLeftU = 0f,
            dateTopU = 42f, dateLeftU = 0f, darkDate = false
        ),
        Spec(
            "golden", R.string.scene_golden_hour,
            "backgrounds/scene-golden.jpg", "backgrounds/scene-golden-glass.jpg", "backgrounds/scene-golden-fg.webp",
            waterSplit = false, leftAlign = false, darkClock = false,
            clockTopU = 76f, clockSizeU = 195f, clockLeftU = 0f,
            dateTopU = 53f, dateLeftU = 0f, darkDate = false
        ),
        Spec(
            "water", R.string.scene_waterline,
            "backgrounds/scene-water.jpg", "backgrounds/scene-water-glass.jpg", null,
            waterSplit = true, leftAlign = false, darkClock = false,
            clockTopU = 134f, clockSizeU = 210f, clockLeftU = 0f,
            dateTopU = 108f, dateLeftU = 0f, darkDate = false
        ),
        Spec(
            "fog", R.string.scene_fog,
            "backgrounds/scene-fog.jpg", "backgrounds/scene-fog-glass.jpg", "backgrounds/scene-fog-fg.webp",
            waterSplit = false, leftAlign = true, darkClock = true,
            clockTopU = 86f, clockSizeU = 235f, clockLeftU = 48f,
            dateTopU = 58f, dateLeftU = 52f, darkDate = true
        ),
        Spec(
            "dawn", R.string.scene_rainforest_dawn,
            "backgrounds/scene-dawn.jpg", "backgrounds/scene-dawn-glass.jpg", "backgrounds/scene-dawn-fg.webp",
            waterSplit = false, leftAlign = false, darkClock = false,
            clockTopU = 115f, clockSizeU = 200f, clockLeftU = 0f,
            dateTopU = 88f, dateLeftU = 0f, darkDate = false
        )
    )

    @JvmField val CUSTOM_SPEC = Spec(
        CUSTOM_ID, R.string.text_custom,
        null, null, null,
        waterSplit = false, leftAlign = false, darkClock = false,
        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f,
        dateTopU = 45f, dateLeftU = 52f, darkDate = false
    )

    @JvmField val CUSTOM_SPECS = arrayOf(
        CUSTOM_SPEC,
        Spec("custom_2", R.string.scene_custom_number, null, null, null, waterSplit = false, leftAlign = false, darkClock = false, clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false),
        Spec("custom_3", R.string.scene_custom_number, null, null, null, waterSplit = false, leftAlign = false, darkClock = false, clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false),
        Spec("custom_4", R.string.scene_custom_number, null, null, null, waterSplit = false, leftAlign = false, darkClock = false, clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false),
        Spec("custom_5", R.string.scene_custom_number, null, null, null, waterSplit = false, leftAlign = false, darkClock = false, clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false)
    )

    @JvmField val FOLDER_SHUFFLE_SPEC = Spec(
        FOLDER_SHUFFLE_ID, R.string.scene_folder_shuffle,
        null, null, null,
        waterSplit = false, leftAlign = false, darkClock = false,
        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f,
        dateTopU = 45f, dateLeftU = 52f, darkDate = false
    )

    @JvmField val REDDIT_WALLPAPER_SPEC = Spec(
        REDDIT_WALLPAPER_ID, R.string.text_reddit_wallpapers,
        null, null, null,
        waterSplit = false, leftAlign = false, darkClock = false,
        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f,
        dateTopU = 45f, dateLeftU = 52f, darkDate = false
    )

    @JvmField val LOCK_CUSTOM_SPEC = Spec(
        LOCK_CUSTOM_ID, R.string.scene_custom_lock_image,
        null, null, null,
        waterSplit = false, leftAlign = false, darkClock = false,
        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f,
        dateTopU = 45f, dateLeftU = 52f, darkDate = false
    )

    @JvmField val LOCK_FOLDER_SHUFFLE_SPEC = Spec(
        LOCK_FOLDER_SHUFFLE_ID, R.string.scene_folder_shuffle,
        null, null, null,
        waterSplit = false, leftAlign = false, darkClock = false,
        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f,
        dateTopU = 45f, dateLeftU = 52f, darkDate = false
    )

    class ClassicWallpaper(
        @JvmField val id: String,
        val titleResource: Int
    ) {
        fun title(c: Context): String = I18n.resourceString(c, titleResource)
    }

    @JvmField val CLASSIC_GRADIENTS = arrayOf(
        ClassicWallpaper("grad:aurora", R.string.scene_gradient_aurora),
        ClassicWallpaper("grad:midnight", R.string.wallpaper_midnight),
        ClassicWallpaper("grad:ocean", R.string.wallpaper_ocean),
        ClassicWallpaper("grad:sunset", R.string.wallpaper_sunset),
        ClassicWallpaper("grad:graphite", R.string.wallpaper_graphite)
    )

    @JvmStatic
    fun customId(slot: Int): String {
        val s = slot.coerceAtLeast(1)
        return if (s == 1) CUSTOM_ID else "custom_$s"
    }

    @JvmStatic
    fun customSlotToId(slot: Int): String = customId(slot)

    @JvmStatic
    fun customSlotFromId(id: String?): Int {
        if (id == null) return 0
        if (CUSTOM_ID == id) return 1
        if (id.startsWith("custom_")) {
            return try {
                id.substring("custom_".length).toInt().coerceAtLeast(1)
            } catch (_: NumberFormatException) {
                0
            }
        }
        return 0
    }

    @JvmStatic
    fun isCustomId(id: String?): Boolean {
        if (id == null) return false
        val base = baseSceneId(id)
        return customSlotFromId(base) > 0 ||
                FOLDER_SHUFFLE_ID == base ||
                REDDIT_WALLPAPER_ID == base ||
                LOCK_CUSTOM_ID == base ||
                LOCK_FOLDER_SHUFFLE_ID == base ||
                base.startsWith("photo:") ||
                base.startsWith("grad:")
    }

    @JvmStatic
    fun isCustomWallpaperSelected(c: Context?): Boolean {
        if (c == null) return false
        for (id in getEnabledSceneIdsRaw(c)) {
            if (customSlotFromId(id) > 0) return true
        }
        return false
    }

    @JvmStatic
    fun isFolderShuffleSelected(c: Context?): Boolean =
        c != null && getEnabledSceneIdsRaw(c).contains(FOLDER_SHUFFLE_ID)

    @JvmStatic
    fun isRedditWallpaperSelected(c: Context?): Boolean =
        c != null && getEnabledSceneIdsRaw(c).contains(REDDIT_WALLPAPER_ID)

    @JvmStatic
    fun setSelected(c: Context?, idOrIdx: Any?) {
        if (c == null || idOrIdx == null) return
        if (idOrIdx is Int) {
            if (idOrIdx in ALL.indices) {
                prefs(c).edit { putString("prefer_scene_id", ALL[idOrIdx].id) }
            }
        } else {
            val id = idOrIdx.toString()
            val enabled = ArrayList(getEnabledSceneIdsRaw(c))
            if (!enabled.contains(id)) enabled.add(id)
            prefs(c).edit {
                putString("scene_enabled", enabled.joinToString(","))
                    .putString("prefer_scene_id", id)
            }
        }
    }

    @JvmStatic
    fun baseSceneId(id: String?): String {
        if (id == null) return ""
        val hash = id.indexOf('#')
        return if (hash >= 0) id.substring(0, hash) else id
    }

    @JvmField val CLASSIC_PHOTOS = arrayOf(
        ClassicWallpaper("tessellated-pavement.jpg", R.string.scene_photo_tessellated),
        ClassicWallpaper("grose-valley.jpg", R.string.wallpaper_grose_valley),
        ClassicWallpaper("albury-storm.jpg", R.string.wallpaper_albury_storm),
        ClassicWallpaper("aresquiers-beach.jpg", R.string.wallpaper_aresquiers_beach),
        ClassicWallpaper("vang-vieng-sunset.jpg", R.string.wallpaper_vang_vieng_sunset)
    )

    @JvmStatic
    fun byId(rawId: String?): Spec {
        val id = baseSceneId(rawId)
        val cSlot = customSlotFromId(id)
        if (cSlot > 0) {
            if (cSlot <= CUSTOM_SPECS.size) return CUSTOM_SPECS[cSlot - 1]
            return Spec(
                customId(cSlot), R.string.scene_custom_number_fallback,
                null, null, null, waterSplit = false, leftAlign = false, darkClock = false,
                clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false
            )
        }
        if (FOLDER_SHUFFLE_ID == id) return FOLDER_SHUFFLE_SPEC
        if (REDDIT_WALLPAPER_ID == id) return REDDIT_WALLPAPER_SPEC
        if (LOCK_CUSTOM_ID == id) return LOCK_CUSTOM_SPEC
        if (LOCK_FOLDER_SHUFFLE_ID == id) return LOCK_FOLDER_SHUFFLE_SPEC
        if (id.startsWith("photo:")) {
            val file = id.substring("photo:".length)
            for (row in CLASSIC_PHOTOS) {
                if (row.id == file) {
                    return Spec(
                        id, row.titleResource, "backgrounds/$file", null, null,
                        waterSplit = false, leftAlign = false, darkClock = false,
                        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false
                    )
                }
            }
        }
        if (id.startsWith("grad:")) {
            for (row in CLASSIC_GRADIENTS) {
                if (row.id == id) {
                    return Spec(
                        id, row.titleResource, null, null, null,
                        waterSplit = false, leftAlign = false, darkClock = false,
                        clockTopU = 68f, clockSizeU = 190f, clockLeftU = 48f, dateTopU = 45f, dateLeftU = 52f, darkDate = false
                    )
                }
            }
        }
        for (s in ALL) {
            if (s.id == id) return s
        }
        return ALL[0]
    }

    @JvmStatic
    fun createGradientBitmap(gradId: String?, w: Int, h: Int): Bitmap {
        val cols = when (gradId) {
            "grad:midnight" -> intArrayOf(0xFF07080F.toInt(), 0xFF0E1326.toInt(), 0xFF06070B.toInt())
            "grad:ocean" -> intArrayOf(0xFF051824.toInt(), 0xFF0B354D.toInt(), 0xFF071B2B.toInt())
            "grad:sunset" -> intArrayOf(0xFF230E24.toInt(), 0xFF3E1828.toInt(), 0xFF150E1E.toInt())
            "grad:graphite" -> intArrayOf(0xFF141519.toInt(), 0xFF22242B.toInt(), 0xFF0D0E11.toInt())
            else -> intArrayOf(0xFF0E1629.toInt(), 0xFF1E1535.toInt(), 0xFF0B1C28.toInt())
        }
        val bmp = createBitmap(w.coerceAtLeast(64), h.coerceAtLeast(64))
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                cols, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
            )
        }
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        return bmp
    }

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @JvmStatic
    fun getLook(c: Context): String =
        prefs(c).getString("look_mode", LOOK_SCENES) ?: LOOK_SCENES

    @JvmStatic
    fun isScenesLook(c: Context): Boolean =
        LOOK_SCENES == getLook(c)

    @JvmStatic
    fun setLook(c: Context, look: String?) {
        prefs(c).edit { putString("look_mode", if (LOOK_CLASSIC == look) LOOK_CLASSIC else LOOK_SCENES) }
    }

    @JvmStatic
    fun getDockScalePercent(c: Context?): Int {
        if (c == null) return 100
        return prefs(c).getInt("dock_scale_pct", 100).coerceIn(50, 150)
    }

    @JvmStatic
    fun setDockScalePercent(c: Context?, pct: Int) {
        if (c == null) return
        prefs(c).edit { putInt("dock_scale_pct", pct.coerceIn(50, 150)) }
    }

    @JvmStatic
    fun getDockRows(c: Context?): Int {
        if (c == null) return 1
        val sp = prefs(c)
        if (sp.contains("dock_rows")) {
            return sp.getInt("dock_rows", 1).coerceIn(1, 3)
        }
        val legacy = c.getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE)
        if (legacy.contains("dock_rows")) {
            val migrated = legacy.getInt("dock_rows", 1).coerceIn(1, 3)
            sp.edit { putInt("dock_rows", migrated) }
            return migrated
        }
        return 1
    }

    @JvmStatic
    fun setDockRows(c: Context?, rows: Int) {
        if (c == null) return
        prefs(c).edit { putInt("dock_rows", rows.coerceIn(1, 3)) }
    }

    @JvmStatic
    fun cycleDockRows(c: Context?): Int {
        val next = (getDockRows(c) % 3) + 1
        setDockRows(c, next)
        return next
    }

    @JvmStatic
    fun dockRowsLabel(c: Context): String {
        val r = getDockRows(c)
        return "$r ${I18n.resourceString(c, if (r == 1) R.string.unit_row_one else R.string.unit_row_other)}"
    }

    private const val PREFIX_APP_DOCK_ROW = "dock_app_row_"

    @JvmStatic
    fun getAppDockRow(c: Context?, appKey: String?): Int {
        if (c == null || appKey.isNullOrEmpty()) return 0
        return Profiles.homePrefs(c).getInt(PREFIX_APP_DOCK_ROW + appKey, 0).coerceIn(0, 2)
    }

    @JvmStatic
    fun setAppDockRow(c: Context?, appKey: String?, row: Int) {
        if (c == null || appKey.isNullOrEmpty()) return
        val clamped = row.coerceIn(0, 2)
        Profiles.homePrefs(c).edit {
            if (clamped == 0) {
                remove(PREFIX_APP_DOCK_ROW + appKey)
            } else {
                putInt(PREFIX_APP_DOCK_ROW + appKey, clamped)
            }
        }
    }

    @JvmStatic
    fun clearAllAppDockRows(c: Context?) {
        if (c == null) return
        val sp = Profiles.homePrefs(c)
        val toRemove = sp.all.keys.filter { it != null && it.startsWith(PREFIX_APP_DOCK_ROW) }
        if (toRemove.isNotEmpty()) {
            sp.edit {
                for (k in toRemove) remove(k)
            }
        }
    }

    @JvmStatic
    fun isSmallClockEnabled(c: Context?): Boolean =
        c != null && prefs(c).getBoolean("scene_small_clock", false)

    @JvmStatic
    fun setSmallClockEnabled(c: Context?, enabled: Boolean) {
        if (c == null) return
        val switchToCenter = enabled && CLOCK_POS_DYNAMIC == prefs(c).getString("default_clock_pos", CLOCK_POS_DYNAMIC)
        prefs(c).edit {
            putBoolean("scene_small_clock", enabled)
            if (switchToCenter) {
                putString("default_clock_pos", CLOCK_POS_CENTER)
            }
        }
    }

    @JvmStatic
    fun isShowGreetingEnabled(c: Context?): Boolean =
        c == null || prefs(c).getBoolean("show_greeting_line", true)

    @JvmStatic
    fun setShowGreetingEnabled(c: Context?, enabled: Boolean) {
        if (c == null) return
        prefs(c).edit { putBoolean("show_greeting_line", enabled) }
    }

    @JvmStatic
    fun getDockScaleFactor(c: Context?): Float =
        getDockScalePercent(c) / 100f

    @JvmStatic
    fun dockScaleLabel(c: Context): String {
        val pct = getDockScalePercent(c)
        val diff = pct - 100
        return when {
            diff == 0 -> "100% (${I18n.resourceString(c, R.string.text_default)})"
            diff > 0 -> "$pct% (+$diff%)"
            else -> "$pct% ($diff%)"
        }
    }

    @JvmStatic
    fun getSceneOrder(c: Context): List<String> {
        val raw = prefs(c).getString(
            "scene_order",
            "night,golden,water,fog,dawn,custom,custom_2,custom_3,custom_4,custom_5,folder_shuffle,reddit_wall"
        ) ?: ""
        val out = ArrayList<String>()
        for (part in raw.split(",")) {
            val p = part.trim()
            if (p.isNotEmpty() && byId(p).id == p && !out.contains(p)) {
                out.add(p)
            }
        }
        for (s in ALL) {
            if (!out.contains(s.id)) out.add(s.id)
        }
        val slotCount = maxOf(MAX_CUSTOM_SCENES, CustomMedia.getCustomSlotCount(c, CustomMedia.SCOPE_SCENE))
        for (i in 1..slotCount) {
            val cid = customId(i)
            if (!out.contains(cid)) out.add(cid)
        }
        if (!out.contains(FOLDER_SHUFFLE_ID)) {
            out.add(FOLDER_SHUFFLE_ID)
        }
        if (!out.contains(REDDIT_WALLPAPER_ID)) {
            out.add(REDDIT_WALLPAPER_ID)
        }
        return out
    }

    @JvmStatic
    fun setSceneOrder(c: Context, order: List<String>) {
        prefs(c).edit { putString("scene_order", order.joinToString(",")) }
    }

    private fun getEnabledSceneIdsRaw(c: Context): List<String> {
        val raw = prefs(c).getString("scene_enabled", "night,golden,water,fog,dawn") ?: ""
        val enabled = ArrayList<String>()
        for (part in raw.split(",")) {
            val p = part.trim()
            if (p.isNotEmpty() && !enabled.contains(p)) enabled.add(p)
        }
        return enabled
    }

    @JvmStatic
    fun getEnabledSceneIds(c: Context): List<String> {
        val customModeOn = CustomMedia.isCustomWallpaperEnabled(c, CustomMedia.SCOPE_SCENE)
        val customSubMode = CustomMedia.getCustomWallpaperSubMode(c, CustomMedia.SCOPE_SCENE)
        if (customModeOn) {
            if (customSubMode == CustomMedia.CUSTOM_MODE_REDDIT) {
                return listOf(REDDIT_WALLPAPER_ID)
            }
            if (customSubMode == CustomMedia.CUSTOM_MODE_FOLDER_SHUFFLE &&
                CustomMedia.hasWallpaperShuffleFolder(c, CustomMedia.SCOPE_SCENE)
            ) {
                return listOf(FOLDER_SHUFFLE_ID)
            }
        }

        val raw = prefs(c).getString("scene_enabled", "night,golden,water,fog,dawn") ?: ""
        val enabled = ArrayList<String>()
        for (part in raw.split(",")) {
            val p = part.trim()
            val cSlot = customSlotFromId(p)
            if (cSlot > 0) {
                if (!customModeOn || customSubMode != CustomMedia.CUSTOM_MODE_SINGLE_MULTI ||
                    !CustomMedia.hasCustomSceneWallpaper(c, cSlot)
                ) {
                    continue
                }
            }
            if (FOLDER_SHUFFLE_ID == p) {
                if (!customModeOn || !CustomMedia.hasWallpaperShuffleFolder(c, CustomMedia.SCOPE_SCENE)) {
                    continue
                }
            }
            if (REDDIT_WALLPAPER_ID == p) {
                continue
            }
            if (p.isNotEmpty() && byId(p).id == p && !enabled.contains(p)) {
                enabled.add(p)
            }
        }
        if (customModeOn && customSubMode == CustomMedia.CUSTOM_MODE_SINGLE_MULTI) {
            val customOnly = ArrayList<String>()
            for (id in enabled) {
                if (customSlotFromId(id) > 0) customOnly.add(id)
            }
            if (customOnly.isEmpty()) {
                val act = CustomMedia.getActiveCustomSlot(c, CustomMedia.SCOPE_SCENE)
                if (CustomMedia.hasCustomSceneWallpaper(c, act)) {
                    customOnly.add(customId(act))
                }
            }
            if (customOnly.isNotEmpty()) {
                return customOnly
            }
        }
        if (enabled.isEmpty()) enabled.add("night")
        val ordered = ArrayList<String>()
        for (id in getSceneOrder(c)) {
            if (enabled.contains(id)) ordered.add(id)
        }
        if (ordered.isEmpty()) ordered.add("night")
        return ordered
    }

    @JvmStatic
    fun isSceneEnabled(c: Context, id: String?): Boolean {
        val cSlot = customSlotFromId(id)
        if (cSlot > 0 && !CustomMedia.hasCustomSceneWallpaper(c, cSlot)) return false
        if (FOLDER_SHUFFLE_ID == id && !CustomMedia.hasWallpaperShuffleFolder(c, CustomMedia.SCOPE_SCENE)) return false
        return getEnabledSceneIds(c).contains(id) || getEnabledSceneIdsRaw(c).contains(id)
    }

    @JvmStatic
    fun isAnyCustomSceneEnabled(c: Context): Boolean {
        if (CustomMedia.isCustomWallpaperEnabled(c, CustomMedia.SCOPE_SCENE)) return true
        for (id in getEnabledSceneIds(c)) {
            if (customSlotFromId(id) > 0 || FOLDER_SHUFFLE_ID == id || REDDIT_WALLPAPER_ID == id) {
                return true
            }
        }
        return false
    }

    @JvmStatic
    fun enableFolderShuffleScene(c: Context, enable: Boolean) {
        val enabled = ArrayList(getEnabledSceneIdsRaw(c))
        if (enable) {
            if (!enabled.contains(FOLDER_SHUFFLE_ID)) enabled.add(FOLDER_SHUFFLE_ID)
            prefs(c).edit { putString("prefer_scene_id", FOLDER_SHUFFLE_ID) }
        } else {
            if (enabled.size <= 1 && enabled.contains(FOLDER_SHUFFLE_ID)) return
            enabled.remove(FOLDER_SHUFFLE_ID)
        }
        prefs(c).edit { putString("scene_enabled", enabled.joinToString(",")) }
    }

    @JvmStatic
    fun enableCustomScene(c: Context, enable: Boolean) {
        enableCustomScene(c, 1, enable)
    }

    @JvmStatic
    fun enableCustomScene(c: Context, slot: Int, enable: Boolean) {
        val cid = customId(slot)
        val enabled = ArrayList(getEnabledSceneIdsRaw(c))
        if (enable) {
            if (!enabled.contains(cid)) enabled.add(cid)
            prefs(c).edit { putString("prefer_scene_id", cid) }
        } else {
            if (enabled.size <= 1 && enabled.contains(cid)) return
            enabled.remove(cid)
        }
        prefs(c).edit { putString("scene_enabled", enabled.joinToString(",")) }
    }

    // ─── Default Night Scenes Clock Alignment (Dynamic / Left / Center / Right) ───

    @JvmStatic
    fun getDefaultClockPos(c: Context): String {
        val pos = prefs(c).getString("default_clock_pos", CLOCK_POS_DYNAMIC)
        if (CLOCK_POS_LEFT == pos || CLOCK_POS_CENTER == pos || CLOCK_POS_RIGHT == pos) {
            return pos
        }
        if (isSmallClockEnabled(c)) {
            return CLOCK_POS_CENTER
        }
        return CLOCK_POS_DYNAMIC
    }

    @JvmStatic
    fun setDefaultClockPos(c: Context, pos: String?) {
        prefs(c).edit { putString("default_clock_pos", pos) }
    }

    @JvmStatic
    fun cycleDefaultClockPos(c: Context): String {
        val opts = if (isSmallClockEnabled(c)) CLOCK_POSITIONS else DEFAULT_CLOCK_POSITIONS
        val cur = getDefaultClockPos(c)
        var next = opts[0]
        for (i in opts.indices) {
            if (opts[i] == cur) {
                next = opts[(i + 1) % opts.size]
                break
            }
        }
        setDefaultClockPos(c, next)
        return next
    }

    @JvmStatic
    fun defaultClockPosLabel(c: Context): String = when (getDefaultClockPos(c)) {
        CLOCK_POS_LEFT -> I18n.resourceString(c, R.string.text_align_left)
        CLOCK_POS_CENTER -> I18n.resourceString(c, R.string.text_align_center)
        CLOCK_POS_RIGHT -> I18n.resourceString(c, R.string.text_align_right)
        else -> I18n.resourceString(c, R.string.text_align_dynamic)
    }

    // ─── Custom Night Scenes Clock Alignment (Left / Center / Right) ───

    @JvmStatic
    fun getCustomClockPos(c: Context): String {
        val pos = prefs(c).getString("custom_clock_pos", CLOCK_POS_CENTER)
        return if (CLOCK_POS_LEFT == pos || CLOCK_POS_RIGHT == pos) pos else CLOCK_POS_CENTER
    }

    @JvmStatic
    fun setCustomClockPos(c: Context, pos: String?) {
        prefs(c).edit { putString("custom_clock_pos", pos) }
    }

    @JvmStatic
    fun cycleCustomClockPos(c: Context): String {
        val cur = getCustomClockPos(c)
        var next = CLOCK_POS_LEFT
        for (i in CLOCK_POSITIONS.indices) {
            if (CLOCK_POSITIONS[i] == cur) {
                next = CLOCK_POSITIONS[(i + 1) % CLOCK_POSITIONS.size]
                break
            }
        }
        setCustomClockPos(c, next)
        return next
    }

    @JvmStatic
    fun customClockPosLabel(c: Context): String = when (getCustomClockPos(c)) {
        CLOCK_POS_LEFT -> I18n.resourceString(c, R.string.text_align_left)
        CLOCK_POS_RIGHT -> I18n.resourceString(c, R.string.text_align_right)
        else -> I18n.resourceString(c, R.string.text_align_center)
    }

    // ─── Classic Appearance Big Clock & Clock Alignment ───

    @JvmStatic
    fun isClassicBigClockEnabled(c: Context): Boolean =
        prefs(c).getBoolean("classic_big_clock", true)

    @JvmStatic
    fun setClassicBigClockEnabled(c: Context, enabled: Boolean) {
        prefs(c).edit { putBoolean("classic_big_clock", enabled) }
    }

    @JvmStatic
    fun getClassicClockPos(c: Context): String {
        val pos = prefs(c).getString("classic_clock_pos", CLOCK_POS_CENTER)
        return if (CLOCK_POS_LEFT == pos || CLOCK_POS_RIGHT == pos) pos else CLOCK_POS_CENTER
    }

    @JvmStatic
    fun setClassicClockPos(c: Context, pos: String?) {
        prefs(c).edit { putString("classic_clock_pos", pos) }
    }

    @JvmStatic
    fun cycleClassicClockPos(c: Context): String {
        val cur = getClassicClockPos(c)
        var next = CLOCK_POS_LEFT
        for (i in CLOCK_POSITIONS.indices) {
            if (CLOCK_POSITIONS[i] == cur) {
                next = CLOCK_POSITIONS[(i + 1) % CLOCK_POSITIONS.size]
                break
            }
        }
        setClassicClockPos(c, next)
        return next
    }

    @JvmStatic
    fun classicClockPosLabel(c: Context): String = when (getClassicClockPos(c)) {
        CLOCK_POS_LEFT -> I18n.resourceString(c, R.string.text_align_left)
        CLOCK_POS_RIGHT -> I18n.resourceString(c, R.string.text_align_right)
        else -> I18n.resourceString(c, R.string.text_align_center)
    }

    /** Returns false if trying to disable the last remaining active scene. */
    @JvmStatic
    fun toggleScene(c: Context, id: String): Boolean {
        val enabled = ArrayList(getEnabledSceneIds(c))
        if (enabled.contains(id)) {
            if (enabled.size <= 1) return false
            enabled.remove(id)
        } else {
            enabled.add(id)
        }
        prefs(c).edit { putString("scene_enabled", enabled.joinToString(",")) }
        return true
    }

    // ─── Lock Screen Settings (Wallpapers, Clock Position, Idle Timer) ──────

    @JvmStatic
    fun getAllLockSceneCandidates(): List<String> {
        val all = ArrayList<String>()
        for (s in ALL) all.add(s.id)
        for (row in CLASSIC_PHOTOS) all.add("photo:${row.id}")
        for (row in CLASSIC_GRADIENTS) all.add(row.id)
        for (cid in CUSTOM_IDS) all.add(cid)
        all.add(LOCK_CUSTOM_ID)
        all.add(LOCK_FOLDER_SHUFFLE_ID)
        return all
    }

    @JvmStatic
    fun getEnabledLockSceneIds(c: Context): List<String> {
        val defaultLock =
            "night,golden,water,fog,dawn,photo:tessellated-pavement.jpg,photo:grose-valley.jpg,photo:albury-storm.jpg,photo:aresquiers-beach.jpg,photo:vang-vieng-sunset.jpg"
        val raw = prefs(c).getString("lock_scene_enabled", defaultLock) ?: defaultLock
        val enabled = ArrayList<String>()
        for (part in raw.split(",")) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val cSlot = customSlotFromId(p)
            if (cSlot > 0 && !CustomMedia.hasCustomSceneWallpaper(c, cSlot)) continue
            if (LOCK_CUSTOM_ID == p && !CustomMedia.hasCustomLockWallpaper(c)) continue
            if (LOCK_FOLDER_SHUFFLE_ID == p && !CustomMedia.hasWallpaperShuffleFolder(c, CustomMedia.SCOPE_LOCK)) continue
            if (!enabled.contains(p)) {
                enabled.add(p)
            }
        }
        if (enabled.isEmpty()) enabled.add("night")
        return enabled
    }

    @JvmStatic
    fun isLockSceneEnabled(c: Context, id: String): Boolean {
        val cSlot = customSlotFromId(id)
        if (cSlot > 0 && !CustomMedia.hasCustomSceneWallpaper(c, cSlot)) return false
        if (LOCK_CUSTOM_ID == id && !CustomMedia.hasCustomLockWallpaper(c)) return false
        if (LOCK_FOLDER_SHUFFLE_ID == id && !CustomMedia.hasWallpaperShuffleFolder(c, CustomMedia.SCOPE_LOCK)) return false
        return getEnabledLockSceneIds(c).contains(id)
    }

    @JvmStatic
    fun toggleLockScene(c: Context, id: String): Boolean {
        val enabled = ArrayList(getEnabledLockSceneIds(c))
        if (enabled.contains(id)) {
            if (enabled.size <= 1) return false
            enabled.remove(id)
        } else {
            enabled.add(id)
        }
        saveLockScenes(c, enabled)
        return true
    }

    @JvmStatic
    fun enableLockScene(c: Context, id: String, enable: Boolean) {
        val enabled = ArrayList(getEnabledLockSceneIds(c))
        if (enable) {
            if (!enabled.contains(id)) enabled.add(id)
            prefs(c).edit { putString("prefer_lock_scene_id", id) }
        } else {
            if (enabled.size <= 1 && enabled.contains(id)) return
            enabled.remove(id)
        }
        saveLockScenes(c, enabled)
    }

    private fun saveLockScenes(c: Context, enabled: List<String>) {
        prefs(c).edit { putString("lock_scene_enabled", enabled.joinToString(",")) }
    }

    @JvmStatic
    fun getLockClockPos(c: Context): String {
        val pos = prefs(c).getString("lock_clock_pos", CLOCK_POS_CENTER)
        return if (CLOCK_POS_LEFT == pos || CLOCK_POS_RIGHT == pos) pos else CLOCK_POS_CENTER
    }

    @JvmStatic
    fun setLockClockPos(c: Context, pos: String?) {
        prefs(c).edit { putString("lock_clock_pos", pos) }
    }

    @JvmStatic
    fun cycleLockClockPos(c: Context): String {
        val cur = getLockClockPos(c)
        var next = CLOCK_POS_LEFT
        for (i in CLOCK_POSITIONS.indices) {
            if (CLOCK_POSITIONS[i] == cur) {
                next = CLOCK_POSITIONS[(i + 1) % CLOCK_POSITIONS.size]
                break
            }
        }
        setLockClockPos(c, next)
        return next
    }

    @JvmStatic
    fun lockClockPosLabel(c: Context): String = when (getLockClockPos(c)) {
        CLOCK_POS_LEFT -> I18n.resourceString(c, R.string.text_left)
        CLOCK_POS_RIGHT -> I18n.resourceString(c, R.string.text_right)
        else -> I18n.resourceString(c, R.string.text_center)
    }

    @JvmStatic
    fun getLockIdleMinutes(c: Context): Int =
        prefs(c).getInt("lock_idle_minutes", 0).coerceAtLeast(0)

    @JvmStatic
    fun setLockIdleMinutes(c: Context, minutes: Int) {
        prefs(c).edit { putInt("lock_idle_minutes", minutes.coerceAtLeast(0)) }
    }

    @JvmStatic
    fun cycleLockIdleMinutes(c: Context): Int {
        val cur = getLockIdleMinutes(c)
        var next = LOCK_IDLE_OPTIONS[0]
        for (i in LOCK_IDLE_OPTIONS.indices) {
            if (LOCK_IDLE_OPTIONS[i] == cur) {
                next = LOCK_IDLE_OPTIONS[(i + 1) % LOCK_IDLE_OPTIONS.size]
                break
            }
        }
        setLockIdleMinutes(c, next)
        return next
    }

    @JvmStatic
    fun lockIdleLabel(c: Context): String {
        val m = getLockIdleMinutes(c)
        if (m <= 0) return I18n.resourceString(c, R.string.status_off)
        return "$m ${I18n.resourceString(c, R.string.text_min_938b57)}"
    }

    @JvmStatic
    fun getStaySeconds(c: Context): Int {
        val p = prefs(c)
        if (!p.getBoolean("scene_seconds_default_60", false)) {
            val updateSeconds = !p.contains("scene_seconds") || p.getInt("scene_seconds", 20) == 20
            p.edit {
                putBoolean("scene_seconds_default_60", true)
                if (updateSeconds) {
                    putInt("scene_seconds", 60)
                }
            }
        }
        val s = p.getInt("scene_seconds", 60)
        return if (s >= 5) s else 60
    }

    @JvmStatic
    fun cycleStaySeconds(c: Context): Int {
        val cur = getStaySeconds(c)
        var next = STAY_OPTIONS[0]
        for (i in STAY_OPTIONS.indices) {
            if (STAY_OPTIONS[i] == cur) {
                next = STAY_OPTIONS[(i + 1) % STAY_OPTIONS.size]
                break
            }
        }
        prefs(c).edit { putInt("scene_seconds", next) }
        return next
    }

    @JvmStatic
    fun getStayIntervalLabel(c: Context): String {
        val sec = getStaySeconds(c)
        if (sec >= 60 && sec % 60 == 0) {
            val mins = sec / 60
            return "$mins ${I18n.resourceString(c, if (mins == 1) R.string.unit_minute_one else R.string.unit_minute_other)}"
        }
        return "$sec ${I18n.resourceString(c, R.string.text_seconds_344f8a)}"
    }

    /** The small app-name bubble above the focused Night Scenes dock icon. On by default. */
    @JvmStatic
    fun isDockNamesShown(c: Context): Boolean =
        prefs(c).getBoolean("dock_names", true)

    @JvmStatic
    fun setDockNamesShown(c: Context, shown: Boolean) {
        prefs(c).edit { putBoolean("dock_names", shown) }
    }

    @JvmStatic
    fun isClock24h(c: Context): Boolean =
        prefs(c).getBoolean("clock_24h", false)

    @JvmStatic
    fun setClock24h(c: Context, is24h: Boolean) {
        prefs(c).edit { putBoolean("clock_24h", is24h) }
    }

    @JvmStatic
    fun getClockStyle(c: Context): String =
        prefs(c).getString("clock_style", CLOCK_STYLE_DUO) ?: CLOCK_STYLE_DUO

    @JvmStatic
    fun setClockStyle(c: Context, style: String?) {
        prefs(c).edit { putString("clock_style", style) }
    }

    @JvmStatic
    fun cycleClockStyle(c: Context): String {
        val cur = getClockStyle(c)
        var next = CLOCK_STYLES[0]
        for (i in CLOCK_STYLES.indices) {
            if (CLOCK_STYLES[i] == cur) {
                next = CLOCK_STYLES[(i + 1) % CLOCK_STYLES.size]
                break
            }
        }
        setClockStyle(c, next)
        return next
    }

    @JvmStatic
    fun clockStyleLabel(c: Context): String = when (getClockStyle(c)) {
        CLOCK_STYLE_ROUNDED -> I18n.resourceString(c, R.string.text_iphone_rounded)
        CLOCK_STYLE_TALL -> I18n.resourceString(c, R.string.text_tall_glass)
        else -> I18n.resourceString(c, R.string.text_iphone_duo)
    }

    @Throws(IOException::class)
    private fun openAssetStream(c: Context, assetPath: String): InputStream {
        return try {
            c.assets.open(assetPath)
        } catch (_: IOException) {
            if (assetPath.lowercase(Locale.US).endsWith(".jpg")) {
                val webpPath = assetPath.substring(0, assetPath.length - 4) + ".webp"
                try {
                    return c.assets.open(webpPath)
                } catch (_: IOException) {
                }
            }
            c.assets.open(assetPath.replace('/', '\\'))
        }
    }

    @JvmStatic
    fun loadAssetBitmap(c: Context, assetPath: String?, reqW: Int, reqH: Int): Bitmap? {
        if (assetPath == null) return null
        return try {
            val opts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            openAssetStream(c, assetPath).use { isBounds ->
                BitmapFactory.decodeStream(isBounds, null, opts)
            }
            var sample = 1
            while (opts.outWidth / (sample * 2) >= reqW && opts.outHeight / (sample * 2) >= reqH) {
                sample *= 2
            }
            opts.inSampleSize = sample
            opts.inJustDecodeBounds = false
            val lower = assetPath.lowercase(Locale.US)

            val isOpaqueBg = lower.endsWith(".jpg") ||
                    lower.endsWith(".jpeg") ||
                    (lower.endsWith(".webp") && !lower.contains("-fg."))

            opts.inPreferredConfig =
                if (isOpaqueBg) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            openAssetStream(c, assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Multi-layer Scene View that renders the active scene (and crossfades to the next scene),
     * including background, shade gradients, refractive glass clock, waterline reflection,
     * foreground mountain/tree cutouts, and the date + weather line.
     */
    class SceneView(c: Context) : View(c) {

        fun setScene(scene: Any?) {}

        fun interface OnSceneChangedListener {
            fun onSceneChanged(currentBgBitmap: Bitmap?)
        }

        private val handler = Handler(Looper.getMainLooper())
        private val cache = HashMap<String, LoadedScene>()
        private var activeIds: List<String> = ArrayList()
        private var activeIdx = 0
        private var currentId = "night"
        private var prevId: String? = null
        private var crossfade = 1f
        private var fadeAnim: ValueAnimator? = null
        private var listener: OnSceneChangedListener? = null
        private var advanceGen = 0
        private val loadStateLock = Any()
        private val inFlightLoads = HashMap<String, Int>()
        @Volatile
        private var loadGen = 0
        @Volatile
        private var viewDisposed = false
        private var redditFallbackForTs: Long? = null

        private var weatherTemp: String? = null
        private var weatherDesc: String? = null
        private var weatherCode = -1
        private var lockScreenMode = false
        private var classicClockOnlyMode = false
        private var folderFlipCounter = 0

        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val crossfadePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val clockFillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val clockWetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val clockFrostPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val clockStrokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val clockShadowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val greetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val srcRect = Rect()
        private val fullDstRect = Rect()
        private val digitBounds = Rect()
        private val dstRect = RectF()
        private val shaderMatrix = Matrix()

        private var lastNotifiedBg: Bitmap? = null
        private var cachedFrameBmp: Bitmap? = null
        private var cachedFrameKey: String? = null
        private var nextFrameBmp: Bitmap? = null
        private var nextFrameKey: String? = null
        private var lastTickSignature: String? = null

        private val rotateTick = Runnable { advanceScene() }

        private val clockTick = object : Runnable {
            override fun run() {
                val ctx = context
                val sig = "${formatTime(ctx)}|${buildGreeting(ctx)}"
                if (sig != lastTickSignature) {
                    lastTickSignature = sig
                    invalidate()
                }
                val now = System.currentTimeMillis()
                val delay = 15000L - (now % 15000L)
                handler.postDelayed(this, delay.coerceAtLeast(1000L))
            }
        }

        private class LoadedScene(val spec: Spec) {
            var safUri: String? = null
            var customTs = 0L
            var customFgTs = 0L
            var redditRequestedTs: Long? = null
            var ownsBg = true
            var ownsFg = true
            var bg: Bitmap? = null
            var fg: Bitmap? = null
            var glassBaked: Bitmap? = null
            var glassWetBaked: Bitmap? = null
            var glassShader: BitmapShader? = null
            var glassWetShader: BitmapShader? = null

            /** Clock uses the same Liquid Glass look as the dock / cards (custom, classic, reddit, folder walls). */
            var dockGlass = false

            /** Average luminance behind the clock region (0..1). */
            var clockLum = 0.35f

            fun recycle() {
                if (ownsBg && bg?.isRecycled == false) bg?.recycle()
                if (ownsFg && fg?.isRecycled == false) fg?.recycle()
                if (glassBaked?.isRecycled == false) glassBaked?.recycle()
                if (glassWetBaked?.isRecycled == false) glassWetBaked?.recycle()
                bg = null
                fg = null
                glassBaked = null
                glassWetBaked = null
                glassShader = null
                glassWetShader = null
            }
        }

        init {
            bmpPaint.isDither = true
            clockFillPaint.style = Paint.Style.FILL
            clockWetPaint.style = Paint.Style.FILL
            clockFrostPaint.style = Paint.Style.FILL

            clockStrokePaint.style = Paint.Style.STROKE
            clockStrokePaint.strokeCap = Paint.Cap.ROUND
            clockStrokePaint.strokeJoin = Paint.Join.ROUND

            clockShadowPaint.style = Paint.Style.FILL

            datePaint.typeface = Ui.font(c, "semibold")
            greetPaint.typeface = Ui.font(c, "semibold")
        }

        fun setOnSceneChangedListener(l: OnSceneChangedListener?) {
            this.listener = l
        }

        fun setWeather(temp: String?, desc: String?, code: Int) {
            val changed = this.weatherTemp != temp ||
                    this.weatherDesc != desc ||
                    this.weatherCode != code
            this.weatherTemp = temp
            this.weatherDesc = desc
            this.weatherCode = code
            if (changed) invalidate()
        }

        fun setLockScreenMode(lockMode: Boolean) {
            if (this.lockScreenMode != lockMode) {
                this.lockScreenMode = lockMode
                this.cachedFrameKey = null
                syncSettings()
            }
        }

        fun isLockScreenMode(): Boolean = lockScreenMode

        fun setClassicClockOnlyMode(clockOnly: Boolean) {
            if (this.classicClockOnlyMode != clockOnly) {
                this.classicClockOnlyMode = clockOnly
                this.cachedFrameKey = null
                invalidate()
            }
        }

        fun isClassicClockOnlyMode(): Boolean = classicClockOnlyMode

        private var classicWallBmp: Bitmap? = null

        fun setClassicWallpaperBitmap(bmp: Bitmap?) {
            if (this.classicWallBmp !== bmp) {
                this.classicWallBmp = bmp
                cache.remove("__classic_wall__")?.recycle()
                this.cachedFrameKey = null
                invalidate()
            }
        }

        fun onRedditWallpaperUpdated() {
            val it = cache.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (REDDIT_WALLPAPER_ID == baseSceneId(e.key)) {
                    e.value.recycle()
                    it.remove()
                }
            }
            if (REDDIT_WALLPAPER_ID == baseSceneId(currentId)) {
                loadGen++
                synchronized(loadStateLock) { inFlightLoads.clear() }
            }
            redditFallbackForTs = null
            val cached = getCachedIfValid(context, currentId)
            if (cached != null) {
                notifySceneBackdrop()
            } else {
                requestAsyncLoad(currentId)
            }
            cachedFrameKey = null
            invalidate()
        }

        fun syncSettings() {
            advanceGen++
            val c = context
            val enabled = if (lockScreenMode) getEnabledLockSceneIds(c) else getEnabledSceneIds(c)
            activeIds = enabled
            val preferKey = if (lockScreenMode) "prefer_lock_scene_id" else "prefer_scene_id"
            val prefer = prefs(c).getString(preferKey, null)
            if (prefer != null) {
                prefs(c).edit { remove(preferKey) }
                if (activeIds.contains(prefer)) {
                    currentId = prefer
                    prevId = null
                    crossfade = 1f
                }
            }
            val curBase = baseSceneId(currentId)
            if (!activeIds.contains(curBase)) {
                currentId = activeIds[0]
                activeIdx = 0
                prevId = null
                crossfade = 1f
            } else {
                activeIdx = activeIds.indexOf(curBase)
            }
            val targetBase = baseSceneId(currentId)
            if (FOLDER_SHUFFLE_ID == targetBase ||
                LOCK_FOLDER_SHUFFLE_ID == targetBase ||
                REDDIT_WALLPAPER_ID == targetBase
            ) {
                cache.remove(currentId)?.recycle()
            }
            val cached = getCachedIfValid(c, currentId)
            if (cached != null) {
                evictUnusedScenes()
                notifySceneBackdrop()
            } else {
                requestAsyncLoad(currentId)
            }
            scheduleNextRotation()
            invalidate()
        }

        private fun evictUnusedScenes() {
            val it = cache.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                val k = e.key
                if (k != currentId && k != prevId) {
                    e.value.recycle()
                    it.remove()
                }
            }
        }

        fun releaseCache() {
            stop()
            loadGen++
            synchronized(loadStateLock) { inFlightLoads.clear() }
            redditFallbackForTs = null
            for (ls in cache.values) {
                ls.recycle()
            }
            cache.clear()
            if (cachedFrameBmp?.isRecycled == false) {
                cachedFrameBmp?.recycle()
            }
            cachedFrameBmp = null
            cachedFrameKey = null
            if (nextFrameBmp?.isRecycled == false) {
                nextFrameBmp?.recycle()
            }
            nextFrameBmp = null
            nextFrameKey = null
            lastNotifiedBg = null
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewDisposed = false
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            viewDisposed = true
            loadGen++
            synchronized(loadStateLock) { inFlightLoads.clear() }
        }

        fun getCurrentBgBitmap(): Bitmap? = getCachedIfValid(context, currentId)?.bg

        private fun notifySceneBackdrop() {
            val cb = listener ?: return
            val ls = getCachedIfValid(context, currentId) ?: return
            if (ls.bg != null && ls.bg !== lastNotifiedBg) {
                lastNotifiedBg = ls.bg
                cb.onSceneChanged(ls.bg)
            }
        }

        fun start() {
            handler.removeCallbacks(clockTick)
            handler.post(clockTick)
            scheduleNextRotation()
        }

        fun stop() {
            advanceGen++
            handler.removeCallbacks(clockTick)
            handler.removeCallbacks(rotateTick)
            fadeAnim?.cancel()
            if (nextFrameBmp?.isRecycled == false) {
                nextFrameBmp?.recycle()
            }
            nextFrameBmp = null
            nextFrameKey = null
            if (prevId != null) {
                prevId = null
                crossfade = 1f
                evictUnusedScenes()
            }
        }

        private fun canRotate(): Boolean {
            if (classicClockOnlyMode) return false
            if (activeIds.size > 1) return true
            for (id in activeIds) {
                val b = baseSceneId(id)
                if (FOLDER_SHUFFLE_ID == b || LOCK_FOLDER_SHUFFLE_ID == b || REDDIT_WALLPAPER_ID == b) {
                    return true
                }
            }
            return false
        }

        private fun scheduleNextRotation() {
            handler.removeCallbacks(rotateTick)
            if (canRotate()) {
                var delayMs = getStaySeconds(context) * 1000L
                if (REDDIT_WALLPAPER_ID == baseSceneId(currentId)) {
                    val mins = CustomMedia.getRedditIntervalMinutes(context, CustomMedia.SCOPE_SCENE)
                    delayMs = maxOf(60_000L, mins * 60_000L)
                }
                handler.postDelayed(rotateTick, delayMs)
            }
        }

        fun advanceScene() {
            if (!canRotate()) return
            val gen = ++advanceGen
            activeIdx = (activeIdx + 1) % activeIds.size
            val nextBase = activeIds[activeIdx]
            if (REDDIT_WALLPAPER_ID == nextBase) {
                CustomMedia.fetchNextRedditWallpaperAsync(context, CustomMedia.SCOPE_SCENE) {
                    if (gen != advanceGen || !isAttachedToWindow) return@fetchNextRedditWallpaperAsync
                    folderFlipCounter = (folderFlipCounter + 1) % 2
                    prepareAndCrossfade("$REDDIT_WALLPAPER_ID#$folderFlipCounter", gen)
                }
                scheduleNextRotation()
                return
            }
            val nextId = if (FOLDER_SHUFFLE_ID == nextBase || LOCK_FOLDER_SHUFFLE_ID == nextBase) {
                folderFlipCounter = (folderFlipCounter + 1) % 2
                val id = "$nextBase#$folderFlipCounter"
                cache.remove(id)?.recycle()
                id
            } else {
                nextBase
            }
            prepareAndCrossfade(nextId, gen)
            scheduleNextRotation()
        }

        private fun prepareAndCrossfade(targetId: String, gen: Int) {
            val w = width
            val h = height
            val fw = (if (w > 0) w else 1920).coerceIn(1, 1920)
            val fh = (if (h > 0) h else 1080).coerceIn(1, 1080)
            val ctx = context.applicationContext
            SCENE_IO.execute {
                if (gen != advanceGen) return@execute
                val nextLs = loadSceneForId(ctx, targetId)
                if (gen != advanceGen || nextLs.bg == null) return@execute
                val targetKey = buildFrameKey(ctx, targetId, fw, fh)
                val cfg = frameBitmapConfig()
                val rendered = createBitmap(fw, fh, cfg)
                drawScene(Canvas(rendered), nextLs, fw, fh)
                handler.post {
                    if (gen != advanceGen || !isAttachedToWindow) {
                        if (!rendered.isRecycled) rendered.recycle()
                        if (!cache.containsValue(nextLs)) nextLs.recycle()
                        return@post
                    }
                    cache[targetId] = nextLs
                    prevId = currentId
                    currentId = targetId
                    if (nextFrameBmp?.isRecycled == false) {
                        nextFrameBmp?.recycle()
                    }
                    nextFrameBmp = rendered
                    nextFrameKey = targetKey
                    notifySceneBackdrop()

                    if (cachedFrameBmp == null || cachedFrameBmp?.isRecycled == true) {
                        cachedFrameBmp = nextFrameBmp
                        cachedFrameKey = nextFrameKey
                        nextFrameBmp = null
                        nextFrameKey = null
                        prevId = null
                        crossfade = 1f
                        evictUnusedScenes()
                        invalidate()
                        return@post
                    }

                    fadeAnim?.cancel()
                    crossfade = 0f
                    fadeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 1200L
                        addUpdateListener { a ->
                            crossfade = a.animatedValue as Float
                            if (crossfade >= 1f) {
                                if (cachedFrameBmp?.isRecycled == false) {
                                    cachedFrameBmp?.recycle()
                                }
                                cachedFrameBmp = nextFrameBmp
                                cachedFrameKey = nextFrameKey
                                nextFrameBmp = null
                                nextFrameKey = null
                                prevId = null
                                evictUnusedScenes()
                            }
                            invalidate()
                        }
                        start()
                    }
                }
            }
        }

        private fun loadSceneForId(c: Context, id: String): LoadedScene {
            val safUriStr = if (CustomMedia.hasSafWallpaper(c)) CustomMedia.getSafWallpaperUri(c) else null
            if (safUriStr != null) {
                val safBmp = CustomMedia.getSafWallpaperBitmap(c, 1920, 1080)
                if (safBmp != null && !safBmp.isRecycled) {
                    val base = baseSceneId(id)
                    val spec = byId(base)
                    return LoadedScene(spec).apply {
                        safUri = safUriStr
                        ownsBg = false
                        bg = safBmp
                        val cSlot = customSlotFromId(base)
                        if (cSlot > 0) {
                            val fgTs = CustomMedia.getCustomSceneForegroundTimestamp(c, cSlot)
                            customFgTs = fgTs
                            ownsFg = false
                            fg = CustomMedia.getCustomSceneForeground(c, cSlot, 1920, 1080)
                        } else if (spec.fgAsset != null) {
                            fg = loadAssetBitmap(c, spec.fgAsset, 1920, 1080)
                        }
                        if (spec.glassAsset != null) {
                            val rawGlass = loadAssetBitmap(c, spec.glassAsset, 480, 270)
                            if (rawGlass != null) {
                                val baked = bakeGlassTexture(rawGlass, spec.darkClock, wetBlur = false)
                                glassBaked = baked
                                glassShader = BitmapShader(baked, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                                if (spec.waterSplit) {
                                    val wetBaked = bakeGlassTexture(rawGlass, darkClock = false, wetBlur = true)
                                    glassWetBaked = wetBaked
                                    glassWetShader = BitmapShader(wetBaked, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                                }
                                rawGlass.recycle()
                            }
                        } else {
                            bakeLoadedGlassFromBg(this, spec.darkClock)
                        }
                    }
                }
            }
            val base = baseSceneId(id)
            val cSlot = customSlotFromId(base)
            if (cSlot > 0) {
                val ts = CustomMedia.getCustomSceneTimestamp(c, cSlot)
                val fgTs = CustomMedia.getCustomSceneForegroundTimestamp(c, cSlot)
                return LoadedScene(byId(base)).apply {
                    customTs = ts
                    customFgTs = fgTs
                    ownsBg = false
                    ownsFg = false
                    bg = CustomMedia.getCustomSceneWallpaper(c, cSlot, 1920, 1080)
                    if (bg == null) {
                        ownsBg = true
                        bg = loadAssetBitmap(c, ALL[0].bgAsset, 1920, 1080)
                    }
                    fg = CustomMedia.getCustomSceneForeground(c, cSlot, 1920, 1080)
                    bakeLoadedGlassFromBg(this, false)
                }
            }
            if (REDDIT_WALLPAPER_ID == base) {
                val rTs = CustomMedia.getRedditWallpaperTimestamp(c, CustomMedia.SCOPE_SCENE)
                val rBmp = CustomMedia.getRedditWallpaperBitmap(c, CustomMedia.SCOPE_SCENE, 1920, 1080)
                return LoadedScene(REDDIT_WALLPAPER_SPEC).apply {
                    if (rBmp != null && !rBmp.isRecycled) {
                        customTs = rTs
                        ownsBg = false
                        bg = rBmp
                    } else {
                        customTs = -1L
                        redditRequestedTs = rTs
                        ownsBg = true
                        bg = loadAssetBitmap(c, ALL[0].bgAsset, 1920, 1080)
                    }
                    bakeLoadedGlassFromBg(this, false)
                }
            }
            if (LOCK_CUSTOM_ID == base) {
                val ts = CustomMedia.getCustomLockTimestamp(c)
                return LoadedScene(LOCK_CUSTOM_SPEC).apply {
                    customTs = ts
                    ownsBg = false
                    bg = CustomMedia.getCustomLockWallpaper(c, 1920, 1080)
                    if (bg == null) {
                        ownsBg = true
                        bg = loadAssetBitmap(c, ALL[0].bgAsset, 1920, 1080)
                    }
                    bakeLoadedGlassFromBg(this, false)
                }
            }
            if (FOLDER_SHUFFLE_ID == base || LOCK_FOLDER_SHUFFLE_ID == base) {
                val scope = if (LOCK_FOLDER_SHUFFLE_ID == base) {
                    CustomMedia.SCOPE_LOCK
                } else {
                    CustomMedia.SCOPE_SCENE
                }
                val spec = if (LOCK_FOLDER_SHUFFLE_ID == base) LOCK_FOLDER_SHUFFLE_SPEC else FOLDER_SHUFFLE_SPEC
                return LoadedScene(spec).apply {
                    customTs = System.currentTimeMillis()
                    ownsBg = false
                    bg = CustomMedia.getNextShuffledFolderBitmap(c, scope, 1920, 1080, true)
                    if (bg == null) {
                        ownsBg = true
                        bg = loadAssetBitmap(c, ALL[0].bgAsset, 1920, 1080)
                    }
                    bakeLoadedGlassFromBg(this, false)
                }
            }
            val spec = byId(base)
            return LoadedScene(spec).apply {
                bg = if (base.startsWith("grad:")) {
                    createGradientBitmap(base, 1920, 1080)
                } else {
                    loadAssetBitmap(c, spec.bgAsset, 1920, 1080)
                }
                if (spec.fgAsset != null) {
                    fg = loadAssetBitmap(c, spec.fgAsset, 1920, 1080)
                }
                if (spec.glassAsset != null) {
                    val rawGlass = loadAssetBitmap(c, spec.glassAsset, 480, 270)
                    if (rawGlass != null) {
                        val baked = bakeGlassTexture(rawGlass, spec.darkClock, wetBlur = false)
                        glassBaked = baked
                        glassShader = BitmapShader(baked, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        if (spec.waterSplit) {
                            val wetBaked = bakeGlassTexture(rawGlass, darkClock = false, wetBlur = true)
                            glassWetBaked = wetBaked
                            glassWetShader = BitmapShader(wetBaked, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        }
                        rawGlass.recycle()
                    }
                } else {
                    bakeLoadedGlassFromBg(this, spec.darkClock)
                }
            }
        }

        private fun buildLoadKey(c: Context, id: String): String {
            val base = baseSceneId(id)
            val cSlot = customSlotFromId(base)
            val safUri = if (CustomMedia.hasSafWallpaper(c)) CustomMedia.getSafWallpaperUri(c) else null
            val safKey = if (!safUri.isNullOrEmpty()) "|saf|$safUri" else ""
            return when {
                cSlot > 0 -> {
                    val ts = CustomMedia.getCustomSceneTimestamp(c, cSlot)
                    val fgTs = CustomMedia.getCustomSceneForegroundTimestamp(c, cSlot)
                    "$id|custom|$ts|$fgTs$safKey"
                }
                REDDIT_WALLPAPER_ID == base -> {
                    val rTs = CustomMedia.getRedditWallpaperTimestamp(c, CustomMedia.SCOPE_SCENE)
                    "$id|reddit|$rTs$safKey"
                }
                LOCK_CUSTOM_ID == base -> {
                    val ts = CustomMedia.getCustomLockTimestamp(c)
                    "$id|lock|$ts$safKey"
                }
                FOLDER_SHUFFLE_ID == base || LOCK_FOLDER_SHUFFLE_ID == base -> "$id|folder$safKey"
                else -> "$id|builtin$safKey"
            }
        }

        private fun getCachedIfValid(c: Context, id: String): LoadedScene? {
            val wallBmp = classicWallBmp
            if (classicClockOnlyMode) {
                if (wallBmp == null || wallBmp.isRecycled) return null
                val cls = cache["__classic_wall__"]
                val genId = wallBmp.generationId.toLong()
                return if (cls != null && cls.bg === wallBmp && cls.customTs == genId && cls.glassBaked != null) {
                    cls
                } else {
                    null
                }
            }
            val ls = cache[id] ?: return null
            if (ls.bg?.isRecycled != false) return null
            val curSafUri = if (CustomMedia.hasSafWallpaper(c)) CustomMedia.getSafWallpaperUri(c) else null
            if (ls.safUri != curSafUri) return null
            val base = baseSceneId(id)
            val cSlot = customSlotFromId(base)
            if (cSlot > 0) {
                val ts = CustomMedia.getCustomSceneTimestamp(c, cSlot)
                val fgTs = CustomMedia.getCustomSceneForegroundTimestamp(c, cSlot)
                return if (ls.customTs == ts && ls.customFgTs == fgTs &&
                    (ls.fg == null || ls.fg?.isRecycled == false)
                ) {
                    ls
                } else {
                    null
                }
            }
            if (REDDIT_WALLPAPER_ID == base) {
                val rTs = CustomMedia.getRedditWallpaperTimestamp(c, CustomMedia.SCOPE_SCENE)
                return if (ls.customTs == rTs ||
                    (ls.customTs == -1L && redditFallbackForTs != null && redditFallbackForTs == rTs)
                ) {
                    ls
                } else {
                    null
                }
            }
            if (LOCK_CUSTOM_ID == base) {
                val ts = CustomMedia.getCustomLockTimestamp(c)
                return if (ls.customTs == ts) ls else null
            }
            return ls
        }

        private fun finishInFlight(loadKey: String, reqGen: Int) {
            synchronized(loadStateLock) {
                if (inFlightLoads[loadKey] == reqGen) {
                    inFlightLoads.remove(loadKey)
                }
            }
        }

        private fun requestAsyncLoad(id: String, classicWallSnapshot: Bitmap? = null) {
            if (viewDisposed) return
            val appCtx = context.applicationContext
            val isClassicClock = classicClockOnlyMode
            if (isClassicClock && (classicWallSnapshot == null || classicWallSnapshot.isRecycled)) return
            val cacheKey = if (isClassicClock) "__classic_wall__" else id
            val loadKey = if (isClassicClock) {
                "__classic_wall__|${classicWallSnapshot!!.generationId}"
            } else {
                buildLoadKey(appCtx, id)
            }
            val reqGen: Int
            synchronized(loadStateLock) {
                if (inFlightLoads.containsKey(loadKey)) return
                reqGen = loadGen
                inFlightLoads[loadKey] = reqGen
            }
            val expectedAdvGen = advanceGen
            val targetIsLock = lockScreenMode
            val task = object : DroppableTask {
                override fun onDropped() {
                    finishInFlight(loadKey, reqGen)
                }

                override fun run() {
                    var loaded: LoadedScene?
                    try {
                        if (viewDisposed || reqGen != loadGen) {
                            finishInFlight(loadKey, reqGen)
                            return
                        }
                        loaded = if (isClassicClock) {
                            val wBmp = classicWallSnapshot!!
                            if (wBmp.isRecycled) {
                                null
                            } else {
                                LoadedScene(ALL[0]).apply {
                                    customTs = wBmp.generationId.toLong()
                                    ownsBg = false
                                    bg = wBmp
                                    bakeLoadedGlassFromBg(this, false)
                                }
                            }
                        } else {
                            loadSceneForId(appCtx, id)
                        }
                    } catch (_: Throwable) {
                        loaded = null
                    }
                    val result = loaded
                    val posted = handler.post {
                        finishInFlight(loadKey, reqGen)
                        if (viewDisposed || !isAttachedToWindow || reqGen != loadGen) {
                            result?.recycle()
                            return@post
                        }
                        if (result == null || result.bg == null || result.bg?.isRecycled == true) {
                            result?.recycle()
                            return@post
                        }
                        if (isClassicClock) {
                            if (!classicClockOnlyMode || classicWallBmp !== classicWallSnapshot) {
                                result.recycle()
                                return@post
                            }
                            cache["__classic_wall__"]?.recycle()
                            cache["__classic_wall__"] = result
                            cachedFrameKey = null
                            invalidate()
                            return@post
                        }
                        if (targetIsLock != lockScreenMode || id != currentId || expectedAdvGen != advanceGen) {
                            result.recycle()
                            return@post
                        }
                        val curSafUri = if (CustomMedia.hasSafWallpaper(appCtx)) CustomMedia.getSafWallpaperUri(appCtx) else null
                        if (result.safUri != curSafUri) {
                            result.recycle()
                            return@post
                        }
                        if (REDDIT_WALLPAPER_ID == baseSceneId(cacheKey)) {
                            val curRTs = CustomMedia.getRedditWallpaperTimestamp(appCtx, CustomMedia.SCOPE_SCENE)
                            if (result.customTs == -1L) {
                                if (result.redditRequestedTs != curRTs) {
                                    result.recycle()
                                    return@post
                                }
                                redditFallbackForTs = result.redditRequestedTs
                            } else {
                                if (result.customTs != curRTs) {
                                    result.recycle()
                                    return@post
                                }
                                redditFallbackForTs = null
                            }
                        }
                        val old = cache.put(cacheKey, result)
                        if (old != null && old !== result) old.recycle()
                        cachedFrameKey = null
                        evictUnusedScenes()
                        notifySceneBackdrop()
                        invalidate()
                    }
                    if (!posted) {
                        finishInFlight(loadKey, reqGen)
                        result?.recycle()
                    }
                }
            }
            try {
                SCENE_IO.execute(task)
            } catch (_: Throwable) {
                task.onDropped()
            }
        }

        private fun frameBitmapConfig(): Bitmap.Config =
            if (classicClockOnlyMode) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565

        private fun buildFrameKey(ctx: Context, sceneId: String, fw: Int, fh: Int): String {
            val cSlot = customSlotFromId(baseSceneId(sceneId)).coerceAtLeast(1)
            val wallBmp = classicWallBmp
            return "$sceneId|$lockScreenMode|$classicClockOnlyMode|" +
                    "${isSmallClockEnabled(ctx)}|" +
                    "${formatTime(ctx)}|" +
                    "${I18n.formatSceneDate(ctx, Date())}|" +
                    "${if (lockScreenMode) "" else (weatherTemp ?: "")}|" +
                    "${if (lockScreenMode) "" else (weatherDesc ?: "")}|" +
                    "${if (lockScreenMode) -1 else weatherCode}|${getClockStyle(ctx)}|" +
                    "${getDefaultClockPos(ctx)}|${getCustomClockPos(ctx)}|" +
                    "${getClassicClockPos(ctx)}|${getLockClockPos(ctx)}|" +
                    "${CustomMedia.getCustomSceneTimestamp(ctx, cSlot)}|" +
                    "${CustomMedia.getCustomSceneForegroundTimestamp(ctx, cSlot)}|" +
                    "${CustomMedia.getRedditWallpaperTimestamp(ctx, CustomMedia.SCOPE_SCENE)}|" +
                    "${if (wallBmp != null && !wallBmp.isRecycled) wallBmp.generationId else 0}|" +
                    "${CustomMedia.getCustomLockTimestamp(ctx)}|" +
                    "${isShowGreetingEnabled(ctx)}|" +
                    "${buildGreeting(ctx)}|${fw}x$fh"
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            fullDstRect.set(0, 0, w, h)

            val prevFrame = cachedFrameBmp
            val nextFrame = nextFrameBmp
            if (prevId != null && crossfade < 1f && !classicClockOnlyMode &&
                prevFrame != null && !prevFrame.isRecycled &&
                nextFrame != null && !nextFrame.isRecycled
            ) {
                canvas.drawBitmap(prevFrame, null, fullDstRect, null)
                crossfadePaint.alpha = (255 * crossfade).roundToInt()
                canvas.drawBitmap(nextFrame, null, fullDstRect, crossfadePaint)
                return
            }

            val cur = getCachedIfValid(context, currentId)
            if (cur == null) {
                if (classicClockOnlyMode) {
                    val wb = classicWallBmp
                    if (wb != null && !wb.isRecycled) {
                        requestAsyncLoad(currentId, wb)
                    }
                    return
                }
                if (prevFrame != null && !prevFrame.isRecycled) {
                    canvas.drawBitmap(prevFrame, null, fullDstRect, null)
                } else {
                    canvas.drawColor(0xFF0A0E1C.toInt())
                }
                requestAsyncLoad(currentId)
                return
            }
            val fw = minOf(w, 1920)
            val fh = minOf(h, 1080)
            val cfg = frameBitmapConfig()
            val frameKey = buildFrameKey(context, currentId, fw, fh)
            var frame = cachedFrameBmp
            if (frameKey != cachedFrameKey || frame == null || frame.isRecycled ||
                frame.width != fw || frame.height != fh || frame.config != cfg
            ) {
                if (frame == null || frame.isRecycled ||
                    frame.width != fw || frame.height != fh || frame.config != cfg
                ) {
                    if (frame?.isRecycled == false) frame.recycle()
                    frame = createBitmap(fw, fh, cfg)
                    cachedFrameBmp = frame
                } else if (cfg == Bitmap.Config.ARGB_8888) {
                    frame.eraseColor(Color.TRANSPARENT)
                }
                drawScene(Canvas(frame), cur, fw, fh)
                cachedFrameKey = frameKey
            }
            canvas.drawBitmap(frame, null, fullDstRect, null)
        }

        private fun drawScene(canvas: Canvas, ls: LoadedScene, w: Int, h: Int) {
            val bgBmp = ls.bg ?: return

            val sp = ls.spec
            if (!classicClockOnlyMode) {
                // 1. Background image (center-crop)
                drawCenterCrop(canvas, bgBmp, w, h)

                // 2. Scene shade gradient
                shadePaint.shader = when (sp.id) {
                    "water" -> LinearGradient(
                        0f, 0f, 0f, h.toFloat(),
                        intArrayOf(
                            Color.argb(56, 14, 22, 40),
                            Color.argb(15, 14, 22, 40),
                            Color.argb(128, 0, 0, 0)
                        ),
                        floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
                    )
                    "dawn" -> LinearGradient(
                        0f, 0f, 0f, h.toFloat(),
                        intArrayOf(
                            Color.argb(66, 30, 18, 12),
                            Color.argb(20, 30, 18, 12),
                            Color.argb(128, 0, 0, 0)
                        ),
                        floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
                    )
                    else -> LinearGradient(
                        0f, 0f, 0f, h.toFloat(),
                        intArrayOf(
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                            Color.argb(128, 0, 0, 0)
                        ),
                        floatArrayOf(0f, 0.60f, 1f), Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shadePaint)
            }

            // 3. Giant Glass Clock (iPhone Duo / Rounded / Tall Glass)
            val u = minOf(w / 960f, h / 540f)
            val ctx = context
            val style = getClockStyle(ctx)
            val isDuo = CLOCK_STYLE_DUO == style
            val isRounded = CLOCK_STYLE_ROUNDED == style

            val tf: Typeface? = when {
                isDuo -> Ui.font(ctx, "clock_duo")
                isRounded -> Ui.font(ctx, "clock_rounded")
                else -> Ui.font(ctx, "clock")
            }
            clockFillPaint.typeface = tf
            clockWetPaint.typeface = tf
            clockFrostPaint.typeface = tf
            clockStrokePaint.typeface = tf
            clockShadowPaint.typeface = tf

            val varSettings = if (isDuo) "'wght' 345, 'wdth' 75" else null
            clockFillPaint.fontVariationSettings = varSettings
            clockWetPaint.fontVariationSettings = varSettings
            clockFrostPaint.fontVariationSettings = varSettings
            clockStrokePaint.fontVariationSettings = varSettings
            clockShadowPaint.fontVariationSettings = varSettings

            val cornerFx: PathEffect? = if (isDuo) CornerPathEffect(3.8f * u) else null
            clockFillPaint.pathEffect = cornerFx
            clockWetPaint.pathEffect = cornerFx
            clockFrostPaint.pathEffect = cornerFx
            clockStrokePaint.pathEffect = cornerFx
            clockShadowPaint.pathEffect = cornerFx

            val timeStr = formatTime(ctx)
            val baseClockSizeU = if (classicClockOnlyMode) 186f else sp.clockSizeU
            val clockPx = (when {
                isRounded -> baseClockSizeU * 0.78f
                isDuo -> baseClockSizeU * 0.84f
                else -> baseClockSizeU
            }) * u
            val scaleY = if (isRounded || isDuo) 1.24f else 1.0f
            val letterSp = when {
                isDuo -> 0.01f
                isRounded -> -0.01f
                else -> -0.02f
            }

            clockFillPaint.textSize = clockPx
            clockFillPaint.letterSpacing = letterSp
            clockWetPaint.textSize = clockPx
            clockWetPaint.letterSpacing = letterSp
            clockFrostPaint.textSize = clockPx
            clockFrostPaint.letterSpacing = letterSp
            clockStrokePaint.textSize = clockPx
            clockStrokePaint.letterSpacing = letterSp
            clockShadowPaint.textSize = clockPx
            clockShadowPaint.letterSpacing = letterSp

            val greetPx = 12.5f * u
            val datePx = 13.5f * u
            val defClockPos = getDefaultClockPos(ctx)
            val useUserClockPos: Boolean
            val activeClockPos: String
            when {
                lockScreenMode -> {
                    useUserClockPos = true
                    activeClockPos = getLockClockPos(ctx)
                }
                classicClockOnlyMode -> {
                    useUserClockPos = true
                    activeClockPos = getClassicClockPos(ctx)
                }
                isCustomId(sp.id) -> {
                    useUserClockPos = true
                    activeClockPos = getCustomClockPos(ctx)
                }
                CLOCK_POS_DYNAMIC != defClockPos -> {
                    useUserClockPos = true
                    activeClockPos = defClockPos
                }
                else -> {
                    useUserClockPos = false
                    activeClockPos = CLOCK_POS_CENTER
                }
            }

            val smallClockMode = !classicClockOnlyMode && !lockScreenMode && isSmallClockEnabled(ctx)
            val isRightAligned = !lockScreenMode && useUserClockPos && CLOCK_POS_RIGHT == activeClockPos
            val topOffsetU = if (isRightAligned) 62f else 19f
            val baseDateTopU = if (classicClockOnlyMode || smallClockMode) 45f else sp.dateTopU
            val baseClockTopU = if (classicClockOnlyMode) 68f else sp.clockTopU
            val dateBaselineY = maxOf((46f + topOffsetU) * u, (baseDateTopU + topOffsetU) * u)
            val greetBaselineY = dateBaselineY - (18.5f * u)

            clockFillPaint.getTextBounds("0847", 0, 4, digitBounds)
            val rawCapH = maxOf(clockPx * 0.68f, (-digitBounds.top).toFloat())
            val visualCapH = rawCapH * scaleY
            val minClockTopY = dateBaselineY + (14f * u)
            val clockVisualTopY = maxOf((baseClockTopU + topOffsetU) * u, minClockTopY)
            val baselineY = clockVisualTopY + visualCapH

            val textW = measureClockWidth(timeStr, clockFillPaint, u, isDuo || isRounded)
            val clockX = if (useUserClockPos) {
                when (activeClockPos) {
                    CLOCK_POS_LEFT -> 48f * u
                    CLOCK_POS_RIGHT -> w - textW - (48f * u)
                    else -> (w - textW) * 0.5f
                }
            } else {
                if (sp.leftAlign) sp.clockLeftU * u else (w - textW) * 0.5f
            }

            val gShader = ls.glassShader
            val gBaked = ls.glassBaked
            if (gShader != null && gBaked != null) {
                shaderMatrix.reset()
                shaderMatrix.setScale(w.toFloat() / gBaked.width, h.toFloat() / gBaked.height)
                gShader.setLocalMatrix(shaderMatrix)
                clockFillPaint.shader = gShader
            }

            val darkClk = !classicClockOnlyMode && sp.darkClock
            val topGradY = baselineY - visualCapH
            clockFrostPaint.shader = LinearGradient(
                0f, topGradY, 0f, baselineY,
                if (darkClk) {
                    intArrayOf(
                        Color.argb(38, 255, 255, 255),
                        Color.argb(68, 255, 255, 255),
                        Color.argb(118, 255, 255, 255)
                    )
                } else {
                    intArrayOf(
                        Color.argb(52, 218, 224, 255),
                        Color.argb(86, 236, 232, 255),
                        Color.argb(138, 255, 242, 252)
                    )
                },
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )

            clockStrokePaint.strokeWidth = maxOf(1.7f, (if (isDuo) 2.1f else 1.2f) * u)
            clockStrokePaint.shader = LinearGradient(
                0f, topGradY, 0f, baselineY,
                if (darkClk) {
                    intArrayOf(
                        Color.argb(210, 255, 255, 255),
                        Color.argb(160, 255, 255, 255),
                        Color.argb(230, 255, 255, 255)
                    )
                } else {
                    intArrayOf(
                        Color.argb(228, 244, 248, 255),
                        Color.argb(185, 232, 236, 255),
                        Color.argb(250, 255, 255, 255)
                    )
                },
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            clockShadowPaint.color = Color.argb(42, 0, 0, 0)

            if (ls.dockGlass && (classicClockOnlyMode || ls.fg == null)) {
                clockFrostPaint.shader = LinearGradient(
                    0f, topGradY, 0f, topGradY + visualCapH * 0.55f,
                    Color.argb(0x1F, 255, 255, 255), Color.argb(0, 255, 255, 255),
                    Shader.TileMode.CLAMP
                )
                val brightBehind = ls.clockLum >= 0.45f
                val k = if (brightBehind) 255 else 235
                clockStrokePaint.strokeWidth = maxOf(1.6f, (if (isDuo) 2.0f else 1.6f) * u)
                clockStrokePaint.shader = LinearGradient(
                    clockX, topGradY, clockX + textW, baselineY,
                    intArrayOf(
                        Color.argb(k, 255, 255, 255),
                        Color.argb((k * 0.55f).roundToInt(), 255, 255, 255),
                        Color.argb((k * 0.32f).roundToInt(), 255, 255, 255),
                        Color.argb((k * 0.42f).roundToInt(), 255, 255, 255),
                        Color.argb((k * 0.85f).roundToInt(), 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f),
                    Shader.TileMode.CLAMP
                )
                clockShadowPaint.color = Color.argb(if (brightBehind) 34 else 46, 0, 0, 0)
            }

            if (!smallClockMode) {
                if (!classicClockOnlyMode && sp.waterSplit) {
                    val waterY = h * 0.55f
                    canvas.withClip(0f, 0f, w.toFloat(), waterY) {
                        drawStylizedClock(
                            this, timeStr, clockX, baselineY, scaleY, rawCapH, clockPx, u,
                            isDuo, isRounded, false, ls
                        )
                    }

                    canvas.withClip(0f, waterY, w.toFloat(), h.toFloat()) {
                        val wetShader = ls.glassWetShader
                        val wetBaked = ls.glassWetBaked
                        if (wetShader != null && wetBaked != null) {
                            shaderMatrix.reset()
                            shaderMatrix.setScale(w.toFloat() / wetBaked.width, h.toFloat() / wetBaked.height)
                            wetShader.setLocalMatrix(shaderMatrix)
                            clockWetPaint.shader = wetShader
                        }
                        drawStylizedClock(
                            this, timeStr, clockX, baselineY, scaleY, rawCapH, clockPx, u,
                            isDuo, isRounded, true, ls
                        )
                    }
                } else {
                    drawStylizedClock(
                        canvas, timeStr, clockX, baselineY, scaleY, rawCapH, clockPx, u,
                        isDuo, isRounded, false, ls
                    )
                }
            }

            // 4. Foreground cutout (mountain ridge / volcano / fog hills / rainforest canopy)
            val fgBmp = ls.fg
            if (!classicClockOnlyMode && fgBmp != null) {
                drawCenterCrop(canvas, fgBmp, w, h)
            }

            // 5. Line 1 (Greeting with person name) + Line 2 (Date & Weather) above the clock
            val darkDt = !classicClockOnlyMode && sp.darkDate
            if (isShowGreetingEnabled(ctx)) {
                val greeting = buildGreeting(ctx)
                greetPaint.textSize = greetPx
                greetPaint.letterSpacing = 0.015f
                if (darkDt) {
                    greetPaint.color = Color.argb(185, 22, 32, 29)
                    greetPaint.clearShadowLayer()
                } else {
                    greetPaint.color = Color.argb(215, 240, 242, 248)
                    greetPaint.setShadowLayer(7f * u, 0f, 1.5f * u, Color.argb(135, 0, 0, 0))
                }
                val greetW = greetPaint.measureText(greeting)
                val greetX = if (useUserClockPos || smallClockMode) {
                    when (activeClockPos) {
                        CLOCK_POS_LEFT -> 52f * u
                        CLOCK_POS_RIGHT -> w - greetW - (52f * u)
                        else -> (w - greetW) * 0.5f
                    }
                } else {
                    if (sp.leftAlign) sp.dateLeftU * u else (w - greetW) * 0.5f
                }
                canvas.drawText(greeting, greetX, greetBaselineY, greetPaint)
            }

            val dateStr = I18n.formatSceneDate(ctx, Date())
            var fullHeader = dateStr
            val tempStr = weatherTemp
            if (!tempStr.isNullOrEmpty()) {
                val wxDesc = if (!weatherDesc.isNullOrEmpty()) " $weatherDesc" else ""
                fullHeader = "$dateStr   ·   $tempStr$wxDesc"
            }
            datePaint.textSize = datePx
            datePaint.letterSpacing = 0.01f
            if (darkDt) {
                datePaint.color = Color.argb(225, 22, 32, 29)
                datePaint.clearShadowLayer()
            } else {
                datePaint.color = Color.argb(246, 248, 248, 252)
                datePaint.setShadowLayer(8f * u, 0f, 1.5f * u, Color.argb(145, 0, 0, 0))
            }
            val dateW = datePaint.measureText(fullHeader)
            val dateX = if (useUserClockPos || smallClockMode) {
                when (activeClockPos) {
                    CLOCK_POS_LEFT -> 52f * u
                    CLOCK_POS_RIGHT -> w - dateW - (52f * u)
                    else -> (w - dateW) * 0.5f
                }
            } else {
                if (sp.leftAlign) sp.dateLeftU * u else (w - dateW) * 0.5f
            }
            canvas.drawText(fullHeader, dateX, dateBaselineY, datePaint)

            if (smallClockMode) {
                val smallClockPx = datePx + (2f * u)
                datePaint.textSize = smallClockPx
                datePaint.letterSpacing = 0.02f
                val smallW = datePaint.measureText(timeStr)
                val smallX = when (activeClockPos) {
                    CLOCK_POS_LEFT -> 52f * u
                    CLOCK_POS_RIGHT -> w - smallW - (52f * u)
                    else -> (w - smallW) * 0.5f
                }
                val smallY = dateBaselineY + (21f * u)
                canvas.drawText(timeStr, smallX, smallY, datePaint)
                datePaint.textSize = datePx
                datePaint.letterSpacing = 0.01f
            }
        }

        private val duoClockPath = Path()
        private val duoSubPath = Path()
        private val duoCharPath = Path()
        private val duoScaleMatrix = Matrix()

        private fun appendDuoTextPath(
            paint: TextPaint,
            str: String,
            destX: Float,
            baselineY: Float,
            scaleY: Float,
            outPath: Path
        ) {
            duoSubPath.reset()
            val len = str.length
            val cBounds = RectF()
            for (i in 0 until len) {
                val advX = if (i == 0) 0f else paint.measureText(str, 0, i)
                val ch = str[i]
                duoCharPath.reset()
                paint.getTextPath(str, i, i + 1, advX, baselineY, duoCharPath)
                if (ch != '0' && ch != '8') {
                    try {
                        val pm = PathMeasure(duoCharPath, false)
                        val contours = ArrayList<Path>()
                        var smallestIdx = -1
                        var smallestArea = Float.MAX_VALUE
                        do {
                            val cp = Path()
                            if (pm.getSegment(0f, pm.length, cp, true)) {
                                cp.close()
                                cp.computeBounds(cBounds, true)
                                val area = cBounds.width() * cBounds.height()
                                if (area > 0f && area < smallestArea) {
                                    smallestArea = area
                                    smallestIdx = contours.size
                                }
                                contours.add(cp)
                            }
                        } while (pm.nextContour())

                        if (contours.size > 1) {
                            val hasHole = ch == '6' || ch == '9'
                            val merged = Path()
                            var first = true
                            for (c in contours.indices) {
                                if (hasHole && c == smallestIdx) continue
                                if (first) {
                                    merged.set(contours[c])
                                    first = false
                                } else {
                                    merged.op(contours[c], Path.Op.UNION)
                                }
                            }
                            if (hasHole && smallestIdx >= 0) {
                                merged.op(contours[smallestIdx], Path.Op.DIFFERENCE)
                            }
                            if (!first) {
                                duoCharPath.set(merged)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
                duoSubPath.addPath(duoCharPath)
            }
            duoScaleMatrix.reset()
            duoScaleMatrix.setScale(DUO_SCALE_X, scaleY, 0f, baselineY)
            duoScaleMatrix.postTranslate(destX, 0f)
            duoSubPath.transform(duoScaleMatrix)
            outPath.addPath(duoSubPath)
        }

        private fun measureClockWidth(timeStr: String, paint: TextPaint, u: Float, customColon: Boolean): Float {
            if (!customColon) return paint.measureText(timeStr)
            val colonIdx = timeStr.indexOf(':')
            if (colonIdx < 0) return paint.measureText(timeStr)
            val hrs = timeStr.substring(0, colonIdx)
            val mins = timeStr.substring(colonIdx + 1)
            val isDuo = paint.pathEffect != null
            val sx = if (isDuo) DUO_SCALE_X else 1f
            val colonSpace = (if (isDuo) 20f else 22f) * u
            return (paint.measureText(hrs) + paint.measureText(mins)) * sx + colonSpace
        }

        /**
         * Renders the clock in iPhone Duo (frosted translucent glass slab + crisp specular rim matching duo.png),
         * iPhone Rounded, or Tall Glass style, with solid circular frosted-glass colon dots.
         */
        private fun drawStylizedClock(
            canvas: Canvas,
            timeStr: String,
            startX: Float,
            baselineY: Float,
            scaleY: Float,
            rawCapH: Float,
            clockPx: Float,
            u: Float,
            isDuo: Boolean,
            isRounded: Boolean,
            wet: Boolean,
            ls: LoadedScene?
        ) {
            val fillP = if (wet) clockWetPaint else clockFillPaint
            val colonIdx = if (isDuo || isRounded) timeStr.indexOf(':') else -1
            val isUncoveredBg = classicClockOnlyMode || ls == null || ls.fg == null

            if (!wet && isUncoveredBg && ls != null && ls.dockGlass) {
                drawDockGlassClock(
                    canvas, timeStr, startX, baselineY, scaleY, rawCapH, clockPx, u,
                    isDuo, colonIdx, fillP
                )
                return
            }

            if (isDuo && colonIdx >= 0) {
                val hrs = timeStr.substring(0, colonIdx)
                val mins = timeStr.substring(colonIdx + 1)
                val hrsW = fillP.measureText(hrs) * DUO_SCALE_X
                val colonSpace = 20f * u
                val colonCx = startX + hrsW + colonSpace * 0.5f
                val minsX = startX + hrsW + colonSpace

                duoClockPath.reset()
                appendDuoTextPath(fillP, hrs, startX, baselineY, scaleY, duoClockPath)
                appendDuoTextPath(fillP, mins, minsX, baselineY, scaleY, duoClockPath)

                val visualCapH = rawCapH * scaleY
                val dotR = visualCapH * 0.048f
                val dotY1 = baselineY - visualCapH * 0.65f
                val dotY2 = baselineY - visualCapH * 0.36f
                duoClockPath.addCircle(colonCx, dotY1, dotR, Path.Direction.CW)
                duoClockPath.addCircle(colonCx, dotY2, dotR, Path.Direction.CW)

                if (!wet) {
                    clockShadowPaint.alpha = if (isUncoveredBg) 74 else 38
                    canvas.withTranslation(0f, 3f * u) {
                        drawPath(duoClockPath, clockShadowPaint)
                    }
                }

                fillP.alpha = if (wet) 155 else (if (isUncoveredBg) 242 else 215)
                canvas.drawPath(duoClockPath, fillP)

                clockFrostPaint.alpha = if (wet) 120 else (if (isUncoveredBg) 152 else 235)
                canvas.drawPath(duoClockPath, clockFrostPaint)
                if (isUncoveredBg && !wet) {
                    clockStrokePaint.strokeWidth = maxOf(1.4f, 1.55f * u)
                    clockStrokePaint.alpha = 150
                    canvas.drawPath(duoClockPath, clockStrokePaint)
                }
                return
            }

            canvas.withSave {
                if (scaleY != 1f) {
                    scale(1f, scaleY, startX, baselineY)
                }

                if (colonIdx < 0) {
                    if (!wet) {
                        clockShadowPaint.alpha = if (isUncoveredBg) 68 else 42
                        drawText(timeStr, startX, baselineY + 4f * u, clockShadowPaint)
                    }
                    fillP.alpha = if (wet) 158 else 255
                    drawText(timeStr, startX, baselineY, fillP)
                    if (isUncoveredBg && !wet) {
                        clockFrostPaint.alpha = 120
                        drawText(timeStr, startX, baselineY, clockFrostPaint)
                    }
                    clockStrokePaint.alpha = if (wet) 60 else (if (isUncoveredBg) 145 else 140)
                    drawText(timeStr, startX, baselineY, clockStrokePaint)
                    return@withSave
                }

                val hrs = timeStr.substring(0, colonIdx)
                val mins = timeStr.substring(colonIdx + 1)
                val hrsW = fillP.measureText(hrs)
                val colonSpace = 24f * u
                val colonCx = startX + hrsW + colonSpace * 0.5f
                val minsX = startX + hrsW + colonSpace

                val dotR = clockPx * 0.048f
                val dotY1 = baselineY - rawCapH * 0.68f
                val dotY2 = baselineY - rawCapH * 0.42f

                if (!wet) {
                    clockShadowPaint.alpha = if (isUncoveredBg) 70 else 46
                    drawText(hrs, startX, baselineY + 3.5f * u, clockShadowPaint)
                    drawText(mins, minsX, baselineY + 3.5f * u, clockShadowPaint)
                }
                fillP.alpha = if (wet) 158 else 255
                drawText(hrs, startX, baselineY, fillP)
                drawText(mins, minsX, baselineY, fillP)
                drawCircle(colonCx, dotY1, dotR, fillP)
                drawCircle(colonCx, dotY2, dotR, fillP)

                if (isUncoveredBg && !wet) {
                    clockFrostPaint.alpha = 120
                    drawText(hrs, startX, baselineY, clockFrostPaint)
                    drawText(mins, minsX, baselineY, clockFrostPaint)
                    drawCircle(colonCx, dotY1, dotR, clockFrostPaint)
                    drawCircle(colonCx, dotY2, dotR, clockFrostPaint)
                }

                clockStrokePaint.strokeWidth = maxOf(1.5f, 1.5f * u)
                clockStrokePaint.alpha = if (wet) 65 else (if (isUncoveredBg) 155 else 165)
                drawText(hrs, startX, baselineY, clockStrokePaint)
                drawText(mins, minsX, baselineY, clockStrokePaint)
                drawCircle(colonCx, dotY1, dotR, clockStrokePaint)
                drawCircle(colonCx, dotY2, dotR, clockStrokePaint)
            }
        }

        /**
         * Clock digits rendered as the same Liquid Glass material used by the dock and the
         * Continue Watching / widget cards: blurred wallpaper body with an adaptive tint, a soft
         * top glow, a diagonal specular rim and a gentle drop shadow for separation.
         */
        private fun drawDockGlassClock(
            canvas: Canvas,
            timeStr: String,
            startX: Float,
            baselineY: Float,
            scaleY: Float,
            rawCapH: Float,
            clockPx: Float,
            u: Float,
            isDuo: Boolean,
            colonIdx: Int,
            fillP: TextPaint
        ) {
            val path = Path()
            if (isDuo && colonIdx >= 0) {
                val hrs = timeStr.substring(0, colonIdx)
                val mins = timeStr.substring(colonIdx + 1)
                val hrsW = fillP.measureText(hrs) * DUO_SCALE_X
                val colonSpace = 20f * u
                val colonCx = startX + hrsW + colonSpace * 0.5f
                val minsX = startX + hrsW + colonSpace
                appendDuoTextPath(fillP, hrs, startX, baselineY, scaleY, path)
                appendDuoTextPath(fillP, mins, minsX, baselineY, scaleY, path)
                val visualCapH = rawCapH * scaleY
                val dotR = visualCapH * 0.048f
                path.addCircle(colonCx, baselineY - visualCapH * 0.65f, dotR, Path.Direction.CW)
                path.addCircle(colonCx, baselineY - visualCapH * 0.36f, dotR, Path.Direction.CW)
            } else if (colonIdx >= 0) {
                val hrs = timeStr.substring(0, colonIdx)
                val mins = timeStr.substring(colonIdx + 1)
                val hrsW = fillP.measureText(hrs)
                val colonSpace = 24f * u
                val colonCx = startX + hrsW + colonSpace * 0.5f
                val minsX = startX + hrsW + colonSpace
                val tmp = Path()
                fillP.getTextPath(hrs, 0, hrs.length, startX, baselineY, tmp)
                path.addPath(tmp)
                tmp.reset()
                fillP.getTextPath(mins, 0, mins.length, minsX, baselineY, tmp)
                path.addPath(tmp)
                val dotR = clockPx * 0.048f
                path.addCircle(colonCx, baselineY - rawCapH * 0.68f, dotR, Path.Direction.CW)
                path.addCircle(colonCx, baselineY - rawCapH * 0.42f, dotR, Path.Direction.CW)
                if (scaleY != 1f) {
                    val sm = Matrix().apply { setScale(1f, scaleY, startX, baselineY) }
                    path.transform(sm)
                }
            } else {
                fillP.getTextPath(timeStr, 0, timeStr.length, startX, baselineY, path)
                if (scaleY != 1f) {
                    val sm = Matrix().apply { setScale(1f, scaleY, startX, baselineY) }
                    path.transform(sm)
                }
            }

            // 1. Soft drop shadow for separation from the wallpaper
            val shA = clockShadowPaint.color ushr 24
            clockShadowPaint.alpha = maxOf(24, shA)
            canvas.withTranslation(0f, 3f * u) {
                drawPath(path, clockShadowPaint)
            }

            // 2. Glass body: blurred wallpaper + adaptive tint (baked into the shader)
            fillP.alpha = 255
            canvas.drawPath(path, fillP)

            // 3. Top glow
            clockFrostPaint.alpha = 255
            canvas.drawPath(path, clockFrostPaint)

            // 4. Specular rim
            clockStrokePaint.alpha = 255
            canvas.drawPath(path, clockStrokePaint)
        }

        private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, viewW: Int, viewH: Int) {
            val bw = bmp.width
            val bh = bmp.height
            val scale = maxOf(viewW.toFloat() / bw, viewH.toFloat() / bh)
            val sw = viewW / scale
            val sh = viewH / scale
            val sx = maxOf(0, ((bw - sw) * 0.5f).roundToInt())
            val sy = maxOf(0, ((bh - sh) * 0.5f).roundToInt())
            srcRect.set(sx, sy, minOf(bw, (sx + sw).roundToInt()), minOf(bh, (sy + sh).roundToInt()))
            dstRect.set(0f, 0f, viewW.toFloat(), viewH.toFloat())
            bmpPaint.alpha = 255
            canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
        }

        companion object {
            private interface DroppableTask : Runnable {
                fun onDropped()
            }

            private val SCENE_IO: ExecutorService = ThreadPoolExecutor(
                1,
                1,
                20L,
                TimeUnit.SECONDS,
                ArrayBlockingQueue(4),
                { runnable ->
                    Thread({
                        try {
                            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                        } catch (_: Throwable) {
                        }
                        runnable.run()
                    }, "scene-io-1").apply {
                        isDaemon = true
                    }
                },
                { r, executor ->
                    if (!executor.isShutdown) {
                        val dropped = executor.queue.poll()
                        if (dropped is DroppableTask) dropped.onDropped()
                        if (!executor.queue.offer(r)) {
                            if (r is DroppableTask) r.onDropped()
                        }
                    } else if (r is DroppableTask) {
                        r.onDropped()
                    }
                }
            ).apply {
                allowCoreThreadTimeOut(true)
            }
            private const val DUO_SCALE_X = 0.86f

            private fun bakeLoadedGlassFromBg(ls: LoadedScene, darkClock: Boolean) {
                val bgBmp = ls.bg
                if (bgBmp != null && !bgBmp.isRecycled) {
                    val w = 480
                    val h = 270
                    val cropped = createBitmap(w, h)
                    val cropCv = Canvas(cropped)
                    val bw = bgBmp.width
                    val bh = bgBmp.height
                    val scale = maxOf(w.toFloat() / bw.coerceAtLeast(1), h.toFloat() / bh.coerceAtLeast(1))
                    val sw = w / scale
                    val sh = h / scale
                    val sx = maxOf(0, ((bw - sw) * 0.5f).roundToInt())
                    val sy = maxOf(0, ((bh - sh) * 0.5f).roundToInt())
                    cropCv.drawBitmap(
                        bgBmp,
                        Rect(sx, sy, minOf(bw, (sx + sw).roundToInt()), minOf(bh, (sy + sh).roundToInt())),
                        Rect(0, 0, w, h),
                        Paint(Paint.FILTER_BITMAP_FLAG)
                    )

                    var sumLum = 0f
                    var count = 0
                    var py = h / 10
                    while (py < (h * 55) / 100) {
                        var px = w / 8
                        while (px < (w * 7) / 8) {
                            val c = cropped[px, py]
                            val r = ((c ushr 16) and 0xFF) / 255f
                            val g = ((c ushr 8) and 0xFF) / 255f
                            val b = (c and 0xFF) / 255f
                            sumLum += (0.2126f * r + 0.7152f * g + 0.0722f * b)
                            count++
                            px += 8
                        }
                        py += 6
                    }
                    val avgLum = if (count > 0) sumLum / count else 0.35f

                    val smallBlur = Ui.blur(cropped, 160, 90, 8, 3)
                    val base = (smallBlur ?: cropped).scale(w, h)
                    if (smallBlur != null && smallBlur !== base && smallBlur !== cropped) smallBlur.recycle()
                    cropped.recycle()

                    val out = createBitmap(w, h)
                    val cv = Canvas(out)
                    val cm = ColorMatrix()
                    if (darkClock) {
                        cm.setSaturation(0.95f)
                        val sc = ColorMatrix(
                            floatArrayOf(
                                0.48f, 0f, 0f, 0f, 0f,
                                0f, 0.48f, 0f, 0f, 0f,
                                0f, 0f, 0.48f, 0f, 0f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                        cm.postConcat(sc)
                    } else {
                        cm.setSaturation(1.6f)
                        cm.postConcat(
                            ColorMatrix(
                                floatArrayOf(
                                    1.05f, 0f, 0f, 0f, 14f,
                                    0f, 1.05f, 0f, 0f, 14f,
                                    0f, 0f, 1.05f, 0f, 14f,
                                    0f, 0f, 0f, 1f, 0f
                                )
                            )
                        )
                    }
                    val p = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                        colorFilter = ColorMatrixColorFilter(cm)
                    }
                    cv.drawBitmap(base, 0f, 0f, p)
                    if (base !== out) base.recycle()

                    if (!darkClock) {
                        val tint = if (avgLum >= 0.45f) {
                            val a = (0x1F + (minOf(avgLum, 0.85f) - 0.45f) / 0.4f * (0x5C - 0x1F)).roundToInt()
                            Color.argb(a, 0, 0, 0)
                        } else {
                            val a = ((0.45f - maxOf(avgLum, 0.05f)) / 0.4f * 0x24).roundToInt()
                            Color.argb(a, 255, 255, 255)
                        }
                        cv.drawColor(tint)
                        ls.dockGlass = true
                        ls.clockLum = avgLum
                    } else {
                        val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            val colors = intArrayOf(
                                Color.argb(46, 255, 255, 255),
                                Color.argb(22, 255, 255, 255),
                                Color.argb(10, 255, 255, 255),
                                Color.argb(26, 255, 255, 255)
                            )
                            shader = LinearGradient(
                                0f, 0f, w * 0.45f, h.toFloat(),
                                colors, floatArrayOf(0f, 0.35f, 0.65f, 1f),
                                Shader.TileMode.CLAMP
                            )
                        }
                        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), sheen)
                    }

                    ls.glassBaked = out
                    ls.glassShader = BitmapShader(out, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                }
            }

            private fun bakeGlassTexture(src: Bitmap, darkClock: Boolean, wetBlur: Boolean): Bitmap {
                val w = 480
                val h = 270
                val base = Ui.blur(src, w, h, if (wetBlur) 4 else 2, 2)
                val out = createBitmap(w, h)
                val cv = Canvas(out)

                val cm = ColorMatrix()
                if (darkClock) {
                    cm.setSaturation(0.9f)
                    val scale = ColorMatrix(
                        floatArrayOf(
                            0.46f, 0f, 0f, 0f, 0f,
                            0f, 0.46f, 0f, 0f, 0f,
                            0f, 0f, 0.46f, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(scale)
                } else {
                    cm.setSaturation(1.25f)
                    val scale = ColorMatrix(
                        floatArrayOf(
                            1.08f, 0f, 0f, 0f, 10f,
                            0f, 1.08f, 0f, 0f, 8f,
                            0f, 0f, 1.08f, 0f, 10f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(scale)
                }
                val p = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(cm)
                }
                if (base != null) {
                    cv.drawBitmap(base, 0f, 0f, p)
                    if (base !== src) base.recycle()
                }

                val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    val colors = if (darkClock) {
                        intArrayOf(
                            Color.argb(65, 255, 255, 255),
                            Color.argb(28, 255, 255, 255),
                            Color.argb(10, 255, 255, 255),
                            Color.argb(25, 255, 255, 255)
                        )
                    } else {
                        intArrayOf(
                            Color.argb(68, 255, 255, 255),
                            Color.argb(28, 255, 255, 255),
                            Color.argb(10, 255, 255, 255),
                            Color.argb(26, 255, 255, 255)
                        )
                    }
                    shader = LinearGradient(
                        0f, 0f, w * 0.45f, h.toFloat(),
                        colors, floatArrayOf(0f, 0.35f, 0.65f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), sheen)
                return out
            }

            private fun buildGreeting(c: Context): String {
                val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val greet = when (hr) {
                    in 5..11 -> I18n.resourceString(c, R.string.text_good_morning)
                    in 12..17 -> I18n.resourceString(c, R.string.text_good_afternoon)
                    in 18..21 -> I18n.resourceString(c, R.string.text_good_evening)
                    else -> I18n.resourceString(c, R.string.text_good_night)
                }
                return try {
                    val cur = Profiles.current(c)
                    val name = I18n.profileName(c, cur.name).trim()
                    if (name.isNotEmpty()) "$greet, $name" else greet
                } catch (_: Exception) {
                    greet
                }
            }

            private fun formatTime(c: Context): String {
                val pattern = if (isClock24h(c)) "HH:mm" else "h:mm"
                return SimpleDateFormat(pattern, Locale.US).format(Date())
            }
        }
    }
}