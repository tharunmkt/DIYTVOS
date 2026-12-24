package com.example.diytvos

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject

/**
 * Handles custom app icons (.jpg, .jpeg, .png, .ico), custom wallpapers for Night Scenes & Classic mode,
 * pure-Java .ico decoding, and a remote-friendly TV file selector dialog.
 */
object CustomMedia {
    const val REQ_SYSTEM_FILE_PICKER = 9401
    const val REQ_SAF_WALLPAPER = 9403

    private const val PREF_NAME = "custom_media"
    private const val KEY_SCENE_WALL_TS = "scene_wall_ts"
    private const val KEY_SCENE_FG_TS = "scene_fg_ts"
    private const val KEY_CLASSIC_WALL_TS = "classic_wall_ts"
    private const val KEY_SAF_WALLPAPER_URI = "saf_wallpaper_uri"
    private const val KEY_SAF_WALLPAPER_PERSISTABLE = "saf_wallpaper_persistable"
    private const val MAX_DECODE_DIM = 2560
    private const val MAX_DECODE_PIXELS = 4L * 1024L * 1024L
    private const val MAX_ICO_BYTES = 4 * 1024 * 1024

    // Lock hierarchy (strict acquisition order): safGrantLock -> safPickerLock -> safCacheLock.
    // Never perform bitmap decoding, stream I/O, or UI callbacks while holding any of these locks.
    // ContentResolver persistable-URI IPC may run under safGrantLock only (never safPickerLock/safCacheLock).
    private val safGrantLock = Any()
    private val safPickerLock = Any()
    private val safCacheLock = Any()
    private val safGen = AtomicLong(0L)
    private var safPickerGen: Long = 0L
    @Volatile
    private var cachedSafWall: Bitmap? = null
    @Volatile
    private var cachedSafWallUri: String? = null
    private var pendingSafWallpaperPick: PendingSafWallpaperPick? = null
    // Guarded by safGrantLock:
    private val activeSafGrantClaims = HashMap<String, Int>()
    private val deferredSafReleaseUris = HashSet<String>()

    private data class PendingSafWallpaperPick(
        val activityRef: WeakReference<Activity>,
        val onApplied: Runnable?,
        val requestGen: Long
    )

    private val ICON_CACHE = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return if (value.isRecycled) 1 else value.allocationByteCount.coerceAtLeast(1)
        }
    }
    private val cachedSceneWalls = HashMap<Int, Bitmap>()
    private val cachedSceneWallTs = HashMap<Int, Long>()
    private val cachedSceneFgs = HashMap<Int, Bitmap>()
    private val cachedSceneFgTs = HashMap<Int, Long>()
    private val cachedClassicWalls = HashMap<Int, Bitmap>()
    private val cachedClassicWallTsMap = HashMap<Int, Long>()
    private var cachedClassicWall: Bitmap? = null
    private var cachedClassicWallTs = -1L

    const val CUSTOM_MODE_SINGLE_MULTI = 0
    const val CUSTOM_MODE_FOLDER_SHUFFLE = 1
    const val CUSTOM_MODE_REDDIT = 2

    val DEFAULT_REDDIT_SUBS = arrayOf(
        "wallpapers", "EarthPorn", "CityPorn", "SkyPorn",
        "amoledbackgrounds", "MinimalWallpaper", "SpacePorn", "ArchitecturePorn"
    )
    val REDDIT_INTERVAL_MINS = intArrayOf(1, 2, 3, 5, 10, 15, 20, 25, 30, 60, 180)

    private val redditBmpMap = HashMap<String, Bitmap>()
    private val redditLastFetchMap = HashMap<String, Long>()
    private val redditUrlDeckMap = HashMap<String, MutableList<String>>()
    private val redditDeckIdxMap = HashMap<String, Int>()
    private val redditFetchingMap = HashMap<String, Boolean>()

    private var pendingSystemPick: PendingSystemPick? = null

    fun interface ImagePickedCallback {
        fun onImagePicked(bitmap: Bitmap)
    }

    fun interface FolderPickedCallback {
        fun onFolderPicked(folder: File, imageCount: Int)
    }

    fun interface SimpleFolderPickedCallback {
        fun onFolderSelected(folder: File)
    }

    const val SCOPE_SCENE = "scene"
    const val SCOPE_CLASSIC = "classic"
    const val SCOPE_LOCK = "lock"

    private var cachedLockWall: Bitmap? = null
    private var cachedLockWallTs = -1L

    private val folderDeckMap = HashMap<String, MutableList<File>>()
    private val folderIndexMap = HashMap<String, Int>()
    private val folderPathCacheMap = HashMap<String, String>()
    private val folderCurrentBmpMap = HashMap<String, Bitmap>()
    private val folderCurrentFileMap = HashMap<String, String>()

    private val redditCallbacksMap = HashMap<String, MutableList<Runnable>>()

    private class PendingSystemPick(
        activity: Activity,
        val allowIco: Boolean,
        val maxW: Int,
        val maxH: Int,
        val callback: ImagePickedCallback
    ) {
        val activityRef: WeakReference<Activity> = WeakReference(activity)
    }

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun readAllBytes(input: InputStream): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val r = input.read(buf)
            if (r <= 0) break
            bos.write(buf, 0, r)
        }
        return bos.toByteArray()
    }

    // ---------------------------------------------------------------- Custom App Icons

    private fun safeKey(key: String?, pkg: String?): String {
        val raw = if (!pkg.isNullOrEmpty()) pkg else (if (!key.isNullOrEmpty()) key else "unknown")
        return raw.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
    }

    private fun iconFile(c: Context, key: String?, pkg: String?): File {
        val dir = File(c.filesDir, "custom_icons")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "${safeKey(key, pkg)}.png")
    }

    @JvmStatic
    fun hasCustomAppIcon(c: Context?, key: String?, pkg: String?): Boolean {
        if (c == null) return false
        val f = iconFile(c, key, pkg)
        return f.exists() && f.length() > 0L
    }

    @JvmStatic
    fun getCustomAppIcon(c: Context?, key: String?, pkg: String?): Bitmap? {
        if (c == null) return null
        val sk = safeKey(key, pkg)
        synchronized(ICON_CACHE) {
            val cached = ICON_CACHE[sk]
            if (cached != null && !cached.isRecycled) {
                return cached
            }
        }
        val f = iconFile(c, key, pkg)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            val b = decodeBitmapFromFile(f, 512, 512)
            if (b != null) {
                synchronized(ICON_CACHE) {
                    ICON_CACHE.put(sk, b)
                }
            }
            b
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun setCustomAppIcon(c: Context?, key: String?, pkg: String?, raw: Bitmap?): Boolean {
        if (c == null || raw == null) return false
        val sk = safeKey(key, pkg)

        val scaled: Bitmap = if (
            raw.width == 512 &&
            raw.height == 512 &&
            ((raw.getPixel(0, 0) ushr 24) == 255)
        ) {
            raw
        } else {
            prepareFullBleedAppIcon(raw, 512, 512) ?: return false
        }

        val f = iconFile(c, key, pkg)
        return try {
            FileOutputStream(f).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
            }
            synchronized(ICON_CACHE) {
                ICON_CACHE.put(sk, scaled)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Renders an edited app icon with the user's chosen background color, zoom, and X/Y pan offsets.
     */
    @JvmStatic
    fun renderEditedAppIcon(
        trimmed: Bitmap,
        targetW: Int,
        targetH: Int,
        bgColor: Int,
        baseFillScale: Float,
        zoom: Float,
        offsetX: Float,
        offsetY: Float
    ): Bitmap {
        val sw = trimmed.width.coerceAtLeast(1)
        val sh = trimmed.height.coerceAtLeast(1)
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        cv.drawColor(bgColor or 0xFF000000.toInt())

        val scale = baseFillScale * zoom
        val dw = sw * scale
        val dh = sh * scale
        val dx = (targetW - dw) * 0.5f + (offsetX * targetW)
        val dy = (targetH - dh) * 0.5f + (offsetY * targetH)
        cv.drawBitmap(trimmed, null, RectF(dx, dy, dx + dw, dy + dh), p)
        return out
    }

    /**
     * Interactive App Icon Editor shown after picking an image file:
     * - Live rounded-square preview icon updated on every change
     * - Background color picker (Auto + 13 colors)
     * - Zoom In / Zoom Out / Reset buttons
     * - Move Left / Right / Up / Down buttons
     * - Apply button to save and update the selected app icon
     */
    @JvmStatic
    fun showAppIconEditor(
        activity: Activity?,
        appLabel: String?,
        rawBmp: Bitmap?,
        appFallbackColor: Int,
        onApply: ImagePickedCallback?
    ) {
        if (activity == null || rawBmp == null || rawBmp.isRecycled) return

        val trimmed = trimTransparentPadding(rawBmp)
        val sw = trimmed.width.coerceAtLeast(1)
        val sh = trimmed.height.coerceAtLeast(1)

        val cornerAlpha = minOf(
            minOf(trimmed.getPixel(0, 0) ushr 24, trimmed.getPixel(sw - 1, 0) ushr 24),
            minOf(trimmed.getPixel(0, sh - 1) ushr 24, trimmed.getPixel(sw - 1, sh - 1) ushr 24)
        )
        val midEdgeAlpha = minOf(
            minOf(trimmed.getPixel(sw / 2, 0) ushr 24, trimmed.getPixel(sw / 2, sh - 1) ushr 24),
            minOf(trimmed.getPixel(0, sh / 2) ushr 24, trimmed.getPixel(sw - 1, sh / 2) ushr 24)
        )

        val sampledEdge = sampleDominantEdgeColor(trimmed)
        val autoColor = if (sampledEdge != 0) {
            sampledEdge
        } else if (appFallbackColor != 0) {
            0xFF000000.toInt() or appFallbackColor
        } else {
            0xFF141519.toInt()
        }

        val bgColors = intArrayOf(
            autoColor,
            0xFF141519.toInt(), // Dark
            0xFF000000.toInt(), // Black
            0xFFFFFFFF.toInt(), // White
            0xFF3A3A3C.toInt(), // Gray
            0xFFFF3B30.toInt(), // Red
            0xFFFF9500.toInt(), // Orange
            0xFFFFCC00.toInt(), // Yellow
            0xFF34C759.toInt(), // Green
            0xFF00C7BE.toInt(), // Teal
            0xFF007AFF.toInt(), // Blue
            0xFF5856D6.toInt(), // Indigo
            0xFFAF52DE.toInt(), // Purple
            0xFFFF2D55.toInt()  // Pink
        )
        val bgNames = arrayOf(
            I18n.resourceString(activity, R.string.text_auto),
            I18n.resourceString(activity, R.string.text_dark),
            I18n.resourceString(activity, R.string.text_black),
            I18n.resourceString(activity, R.string.text_white),
            I18n.resourceString(activity, R.string.text_gray),
            I18n.resourceString(activity, R.string.text_red),
            I18n.resourceString(activity, R.string.text_orange),
            I18n.resourceString(activity, R.string.text_yellow),
            I18n.resourceString(activity, R.string.text_green),
            I18n.resourceString(activity, R.string.text_teal),
            I18n.resourceString(activity, R.string.text_blue),
            I18n.resourceString(activity, R.string.text_indigo),
            I18n.resourceString(activity, R.string.text_purple),
            I18n.resourceString(activity, R.string.text_pink)
        )

        val bleedBoost = if (cornerAlpha < 180 && midEdgeAlpha >= 200) 1.06f else 1.0f
        val bgIdx = intArrayOf(0)
        val zoom = floatArrayOf(1.0f)
        val offX = floatArrayOf(0.0f)
        val offY = floatArrayOf(0.0f)

        val screenW = activity.resources.displayMetrics.widthPixels
        val screenH = activity.resources.displayMetrics.heightPixels
        val u = minOf(screenW / 960f, screenH / 540f)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padH = Math.round(22 * u)
            val padV = Math.round(18 * u)
            setPaddingRelative(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                cornerRadius = 20 * u
                setColor(0xFF1C1C22.toInt())
                setStroke(Math.max(1, Math.round(1.2f * u)), 0x26FFFFFF)
            }
        }

        val titleView = TextView(activity).apply {
            text = I18n.resourceString(activity, R.string.text_app_icon_editor) +
                    (if (!appLabel.isNullOrEmpty()) " — $appLabel" else "")
            setTextColor(Color.WHITE)
            typeface = Ui.font(activity, "semibold")
            Ui.textSize(this, 16f)
        }
        val tlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = Math.round(14 * u)
        }
        root.addView(titleView, tlp)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val leftLp = LinearLayout.LayoutParams(
            Math.round(154 * u), ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = Math.round(20 * u)
        }

        val prevSize = Math.round(112 * u)
        val prevRad = 24f * u
        val framePad = Math.round(4 * u)
        val frameBg = GradientDrawable().apply {
            cornerRadius = prevRad + framePad
            setColor(0x18FFFFFF)
            setStroke(Math.max(1, Math.round(1.5f * u)), 0x44FFFFFF)
        }
        val previewFrame = FrameLayout(activity).apply {
            setPaddingRelative(framePad, framePad, framePad, framePad)
            background = frameBg
        }

        val previewIv = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, prevRad)
                }
            }
            clipToOutline = true
        }
        previewFrame.addView(previewIv, FrameLayout.LayoutParams(prevSize, prevSize))
        leftCol.addView(previewFrame, LinearLayout.LayoutParams(prevSize + framePad * 2, prevSize + framePad * 2))

        val previewCap = TextView(activity).apply {
            text = I18n.resourceString(activity, R.string.text_preview)
            setTextColor(0xCCFFFFFF.toInt())
            typeface = Ui.font(activity, "medium")
            Ui.textSize(this, 11.5f)
            gravity = Gravity.CENTER
        }
        val capLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = Math.round(8 * u)
        }
        leftCol.addView(previewCap, capLp)

        val statusText = TextView(activity).apply {
            setTextColor(0x99FFFFFF.toInt())
            typeface = Ui.font(activity, "regular")
            Ui.textSize(this, 10.5f)
            gravity = Gravity.CENTER
        }
        val stLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = Math.round(2 * u)
        }
        leftCol.addView(statusText, stLp)

        body.addView(leftCol, leftLp)

        val rightCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val rightLp = LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        )

        val dotBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke(
                Math.max(1, Math.round(1.2f * u)),
                0x88FFFFFF.toInt()
            )
        }
        val colorDot = View(activity).apply {
            background = dotBg
        }
        val colorValueTv = TextView(activity).apply {
            setTextColor(Color.WHITE)
            typeface = Ui.font(activity, "semibold")
            Ui.textSize(this, 12.5f)
        }

        val updatePreview = Runnable {
            val previewPx = 256
            val baseScale256 = maxOf(previewPx / sw.toFloat(), previewPx / sh.toFloat()) * bleedBoost
            val bmp = renderEditedAppIcon(
                trimmed, previewPx, previewPx,
                bgColors[bgIdx[0]], baseScale256, zoom[0], offX[0], offY[0]
            )
            previewIv.setImageBitmap(bmp)
            dotBg.setColor(bgColors[bgIdx[0]] or 0xFF000000.toInt())
            colorValueTv.text = bgNames[bgIdx[0]]
            val zPct = Math.round(zoom[0] * 100f)
            val xPct = Math.round(offX[0] * 100f)
            val yPct = Math.round(offY[0] * 100f)
            statusText.text = "$zPct%  ·  X:${if (xPct >= 0) "+$xPct" else "$xPct"}  Y:${if (yPct >= 0) "+$yPct" else "$yPct"}"
        }

        // 1. Background Color Row
        val bgRow = createEditorControlRow(
            activity, rightCol, u,
            I18n.resourceString(activity, R.string.text_background_color)
        )
        val prevColorBtn = createEditorButton(activity, u, "◀") {
            bgIdx[0] = (bgIdx[0] - 1 + bgColors.size) % bgColors.size
            updatePreview.run()
        }
        val colorBadge = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(Math.round(10 * u), Math.round(5 * u), Math.round(10 * u), Math.round(5 * u))
        }
        val dotSz = Math.round(14 * u)
        val dlp = LinearLayout.LayoutParams(dotSz, dotSz).apply {
            marginEnd = Math.round(7 * u)
        }
        colorBadge.addView(colorDot, dlp)
        colorBadge.addView(colorValueTv)
        val nextColorBtn = createEditorButton(activity, u, "▶") {
            bgIdx[0] = (bgIdx[0] + 1) % bgColors.size
            updatePreview.run()
        }
        bgRow.addView(prevColorBtn)
        bgRow.addView(colorBadge)
        bgRow.addView(nextColorBtn)

        // 2. Zoom Row
        val zoomRow = createEditorControlRow(
            activity, rightCol, u,
            I18n.resourceString(activity, R.string.text_zoom)
        )
        val zoomOutBtn = createEditorButton(
            activity, u, "－ " + I18n.resourceString(activity, R.string.text_zoom_out)
        ) {
            zoom[0] = maxOf(0.25f, Math.round((zoom[0] - 0.08f) * 100f) / 100f)
            updatePreview.run()
        }
        val zoomInBtn = createEditorButton(
            activity, u, "＋ " + I18n.resourceString(activity, R.string.text_zoom_in)
        ) {
            zoom[0] = minOf(3.00f, Math.round((zoom[0] + 0.08f) * 100f) / 100f)
            updatePreview.run()
        }
        val resetBtn = createEditorButton(
            activity, u, "↺ " + I18n.resourceString(activity, R.string.text_reset_a1f27d)
        ) {
            zoom[0] = 1.0f
            offX[0] = 0.0f
            offY[0] = 0.0f
            bgIdx[0] = 0
            updatePreview.run()
        }
        zoomRow.addView(zoomOutBtn)
        zoomRow.addView(zoomInBtn)
        zoomRow.addView(resetBtn)

        // 3. Move Row
        val moveRow = createEditorControlRow(
            activity, rightCol, u,
            I18n.resourceString(activity, R.string.text_move_icon)
        )
        val moveLeftBtn = createEditorButton(
            activity, u, "← " + I18n.resourceString(activity, R.string.text_left)
        ) {
            offX[0] = maxOf(-0.80f, Math.round((offX[0] - 0.04f) * 100f) / 100f)
            updatePreview.run()
        }
        val moveRightBtn = createEditorButton(
            activity, u, "→ " + I18n.resourceString(activity, R.string.text_right)
        ) {
            offX[0] = minOf(0.80f, Math.round((offX[0] + 0.04f) * 100f) / 100f)
            updatePreview.run()
        }
        val moveUpBtn = createEditorButton(
            activity, u, "↑ " + I18n.resourceString(activity, R.string.text_up)
        ) {
            offY[0] = maxOf(-0.80f, Math.round((offY[0] - 0.04f) * 100f) / 100f)
            updatePreview.run()
        }
        val moveDownBtn = createEditorButton(
            activity, u, "↓ " + I18n.resourceString(activity, R.string.text_down)
        ) {
            offY[0] = minOf(0.80f, Math.round((offY[0] + 0.04f) * 100f) / 100f)
            updatePreview.run()
        }
        moveRow.addView(moveLeftBtn)
        moveRow.addView(moveRightBtn)
        moveRow.addView(moveUpBtn)
        moveRow.addView(moveDownBtn)

        body.addView(rightCol, rightLp)
        root.addView(
            body,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        val actLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = Math.round(16 * u)
        }

        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(root)
            .create()

        val cancelBtn = createEditorButton(activity, u, I18n.resourceString(activity, R.string.text_cancel)) {
            dlg.dismiss()
        }
        val applyBtn = createEditorButton(
            activity, u, "✓  " + I18n.resourceString(activity, R.string.text_apply)
        ) {
            val outPx = 512
            val baseScale512 = maxOf(outPx / sw.toFloat(), outPx / sh.toFloat()) * bleedBoost
            val finalBmp = renderEditedAppIcon(
                trimmed, outPx, outPx,
                bgColors[bgIdx[0]], baseScale512, zoom[0], offX[0], offY[0]
            )
            dlg.dismiss()
            onApply?.onImagePicked(finalBmp)
        }
        actionRow.addView(cancelBtn)
        actionRow.addView(applyBtn)
        root.addView(actionRow, actLp)

        updatePreview.run()
        dlg.show()
        dlg.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(Math.round(580 * u), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        applyBtn.requestFocus()
    }

    private fun createEditorControlRow(
        activity: Activity,
        parent: LinearLayout,
        u: Float,
        label: String
    ): LinearLayout {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val clp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = Math.round(10 * u)
        }

        val lbl = TextView(activity).apply {
            text = label
            setTextColor(0x99FFFFFF.toInt())
            typeface = Ui.font(activity, "medium")
            Ui.textSize(this, 11f)
        }
        val llp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = Math.round(4 * u)
        }
        container.addView(lbl, llp)

        val buttons = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        container.addView(
            buttons,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        parent.addView(container, clp)
        return buttons
    }

    private fun createEditorButton(
        activity: Activity,
        u: Float,
        text: String,
        onClick: Runnable
    ): TextView {
        val bg = GradientDrawable().apply {
            cornerRadius = 10 * u
            setColor(0x22FFFFFF)
            setStroke(Math.max(1, Math.round(1f * u)), 0x28FFFFFF)
        }
        val btn = TextView(activity).apply {
            this.text = text
            setTextColor(0xEBF4F4F6.toInt())
            typeface = Ui.font(activity, "bold")
            Ui.textSize(this, 12f)
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            val ph = Math.round(11 * u)
            val pv = Math.round(6 * u)
            setPaddingRelative(ph, pv, ph, pv)
            background = bg
            setOnFocusChangeListener { v, has ->
                bg.setColor(if (has) Color.WHITE else 0x22FFFFFF)
                setTextColor(if (has) 0xFF111114.toInt() else 0xEBF4F4F6.toInt())
                v.animate()
                    .scaleX(if (has) 1.05f else 1f)
                    .scaleY(if (has) 1.05f else 1f)
                    .setDuration(140)
                    .start()
            }
            setOnClickListener { onClick.run() }
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = Math.round(6 * u)
        }
        btn.layoutParams = lp
        return btn
    }

    /**
     * Trims transparent padding/drop-shadow margins around PNG/ICO app icons and scales the icon
     * to completely fill the target dimensions so custom PNG icons match the full app icon size.
     */
    @JvmStatic
    fun prepareFullBleedAppIcon(raw: Bitmap?, targetW: Int, targetH: Int): Bitmap? {
        if (raw == null || raw.isRecycled) return raw
        val trimmed = trimTransparentPadding(raw)
        val sw = trimmed.width.coerceAtLeast(1)
        val sh = trimmed.height.coerceAtLeast(1)

        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val cornerAlpha = minOf(
            minOf(trimmed.getPixel(0, 0) ushr 24, trimmed.getPixel(sw - 1, 0) ushr 24),
            minOf(trimmed.getPixel(0, sh - 1) ushr 24, trimmed.getPixel(sw - 1, sh - 1) ushr 24)
        )
        val midEdgeAlpha = minOf(
            minOf(trimmed.getPixel(sw / 2, 0) ushr 24, trimmed.getPixel(sw / 2, sh - 1) ushr 24),
            minOf(trimmed.getPixel(0, sh / 2) ushr 24, trimmed.getPixel(sw - 1, sh / 2) ushr 24)
        )

        val bgColor = sampleDominantEdgeColor(trimmed)
        if (bgColor != 0) {
            cv.drawColor(bgColor)
        }

        var baseScale = maxOf(targetW / sw.toFloat(), targetH / sh.toFloat())
        if (cornerAlpha < 180 && midEdgeAlpha >= 200) {
            baseScale *= 1.06f
        }
        val dw = sw * baseScale
        val dh = sh * baseScale
        val dx = (targetW - dw) * 0.5f
        val dy = (targetH - dh) * 0.5f
        cv.drawBitmap(trimmed, null, RectF(dx, dy, dx + dw, dy + dh), p)
        return out
    }

    /**
     * Crops away transparent outer padding (and soft drop-shadow fringes on PNG icons)
     * so the actual icon artwork fills the bounding box edge-to-edge.
     */
    @JvmStatic
    fun trimTransparentPadding(src: Bitmap): Bitmap {
        if (src.isRecycled) return src
        val w = src.width
        val h = src.height
        if (w <= 4 || h <= 4) return src
        return try {
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)

            var box = findAlphaBounds(pixels, w, h, 200)
            if (box == null) {
                box = findAlphaBounds(pixels, w, h, 32)
            }
            if (box == null) return src
            val bw = box[2] - box[0] + 1
            val bh = box[3] - box[1] + 1
            if (bw <= 0 || bh <= 0 || (bw == w && bh == h)) return src
            Bitmap.createBitmap(src, box[0], box[1], bw, bh)
        } catch (_: Throwable) {
            src
        }
    }

    private fun findAlphaBounds(pixels: IntArray, w: Int, h: Int, minAlpha: Int): IntArray? {
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val a = (pixels[rowOff + x] ushr 24) and 0xFF
                if (a >= minAlpha) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return intArrayOf(minX, minY, maxX, maxY)
    }

    private fun sampleDominantEdgeColor(bmp: Bitmap): Int {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return 0
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L
        val insetX = maxOf(1, Math.round(w * 0.08f))
        val insetY = maxOf(1, Math.round(h * 0.08f))
        val stepX = maxOf(1, w / 16)
        val stepY = maxOf(1, h / 16)

        var x = insetX
        while (x < w - insetX) {
            val pTop = bmp.getPixel(x, insetY)
            if (((pTop ushr 24) and 0xFF) >= 200) {
                rSum += ((pTop shr 16) and 0xFF).toLong()
                gSum += ((pTop shr 8) and 0xFF).toLong()
                bSum += (pTop and 0xFF).toLong()
                count++
            }
            val pBot = bmp.getPixel(x, h - 1 - insetY)
            if (((pBot ushr 24) and 0xFF) >= 200) {
                rSum += ((pBot shr 16) and 0xFF).toLong()
                gSum += ((pBot shr 8) and 0xFF).toLong()
                bSum += (pBot and 0xFF).toLong()
                count++
            }
            x += stepX
        }

        var y = insetY
        while (y < h - insetY) {
            val pLeft = bmp.getPixel(insetX, y)
            if (((pLeft ushr 24) and 0xFF) >= 200) {
                rSum += ((pLeft shr 16) and 0xFF).toLong()
                gSum += ((pLeft shr 8) and 0xFF).toLong()
                bSum += (pLeft and 0xFF).toLong()
                count++
            }
            val pRight = bmp.getPixel(w - 1 - insetX, y)
            if (((pRight ushr 24) and 0xFF) >= 200) {
                rSum += ((pRight shr 16) and 0xFF).toLong()
                gSum += ((pRight shr 8) and 0xFF).toLong()
                bSum += (pRight and 0xFF).toLong()
                count++
            }
            y += stepY
        }

        if (count == 0L) return 0
        return 0xFF000000.toInt() or
                (((rSum / count).toInt() and 0xFF) shl 16) or
                (((gSum / count).toInt() and 0xFF) shl 8) or
                ((bSum / count).toInt() and 0xFF)
    }

    @JvmStatic
    fun clearCustomAppIcon(c: Context?, key: String?, pkg: String?) {
        if (c == null) return
        val sk = safeKey(key, pkg)
        synchronized(ICON_CACHE) {
            ICON_CACHE.remove(sk)
        }
        val f = iconFile(c, key, pkg)
        if (f.exists()) f.delete()
    }

    /** Creates a 360x216 banner Bitmap for Classic mode from a custom app icon bitmap. */
    @JvmStatic
    fun buildClassicBannerFromCustomIcon(rawIcon: Bitmap, fallbackColor: Int): Bitmap {
        val icon = trimTransparentPadding(rawIcon)
        val w = 360
        val h = 216
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val bgColor = sampleDominantEdgeColor(icon)
        canvas.drawColor(if (bgColor != 0) bgColor else (if (fallbackColor != 0) fallbackColor else 0xFF1C1C1E.toInt()))
        val scale = maxOf(w / icon.width.coerceAtLeast(1).toFloat(), h / icon.height.coerceAtLeast(1).toFloat())
        val sw = icon.width * scale
        val sh = icon.height * scale
        val dx = (w - sw) * 0.5f
        val dy = (h - sh) * 0.5f
        canvas.drawBitmap(icon, null, RectF(dx, dy, dx + sw, dy + sh), p)
        return out
    }

    // ---------------------------------------------------------------- Custom Wallpapers (Unlimited Slots + 3 Modes)

    @JvmStatic
    fun isCustomWallpaperEnabled(c: Context?, scope: String?): Boolean {
        if (c == null || scope == null) return false
        val sp = prefs(c)
        val key = "custom_wall_enabled_$scope"
        if (sp.contains(key)) {
            return sp.getBoolean(key, false)
        }
        if (SCOPE_SCENE == scope) {
            return Scenes.isCustomWallpaperSelected(c) || Scenes.isFolderShuffleSelected(c)
        } else if (SCOPE_CLASSIC == scope) {
            val cw = c.getSharedPreferences("classic_prefs", Context.MODE_PRIVATE).getInt("classic_wall", 0)
            return cw == -1 || cw == -2
        }
        return false
    }

    @JvmStatic
    fun setCustomWallpaperEnabled(c: Context?, scope: String?, enabled: Boolean) {
        if (c == null || scope == null) return
        prefs(c).edit().putBoolean("custom_wall_enabled_$scope", enabled).apply()
        if (SCOPE_SCENE == scope) {
            if (enabled) {
                val sub = getCustomWallpaperSubMode(c, scope)
                if (sub == CUSTOM_MODE_FOLDER_SHUFFLE) {
                    Scenes.setSelected(c, Scenes.FOLDER_SHUFFLE_ID)
                } else if (sub == CUSTOM_MODE_REDDIT) {
                    Scenes.setSelected(c, Scenes.REDDIT_WALLPAPER_ID)
                } else {
                    val activeSlot = getActiveCustomSlot(c, scope)
                    Scenes.setSelected(c, Scenes.customSlotToId(activeSlot))
                }
            } else if (Scenes.isCustomWallpaperSelected(c) ||
                Scenes.isFolderShuffleSelected(c) ||
                Scenes.isRedditWallpaperSelected(c)
            ) {
                Scenes.setSelected(c, 0)
            }
        } else if (SCOPE_CLASSIC == scope) {
            val cp = c.getSharedPreferences("classic_prefs", Context.MODE_PRIVATE)
            if (enabled) {
                val sub = getCustomWallpaperSubMode(c, scope)
                if (sub == CUSTOM_MODE_FOLDER_SHUFFLE) {
                    cp.edit().putInt("classic_wall", -2).apply()
                } else if (sub == CUSTOM_MODE_REDDIT) {
                    cp.edit().putInt("classic_wall", -3).apply()
                } else {
                    cp.edit().putInt("classic_wall", -1).apply()
                }
            } else {
                val cur = cp.getInt("classic_wall", 0)
                if (cur < 0) cp.edit().putInt("classic_wall", 0).apply()
            }
        }
    }

    @JvmStatic
    fun getCustomWallpaperSubMode(c: Context?, scope: String?): Int {
        if (c == null || scope == null) return CUSTOM_MODE_SINGLE_MULTI
        val sp = prefs(c)
        val key = "custom_wall_submode_$scope"
        if (sp.contains(key)) {
            return sp.getInt(key, CUSTOM_MODE_SINGLE_MULTI)
        }
        if (SCOPE_SCENE == scope && Scenes.isFolderShuffleSelected(c)) {
            return CUSTOM_MODE_FOLDER_SHUFFLE
        }
        if (SCOPE_CLASSIC == scope) {
            val cw = c.getSharedPreferences("classic_prefs", Context.MODE_PRIVATE).getInt("classic_wall", 0)
            if (cw == -2) return CUSTOM_MODE_FOLDER_SHUFFLE
            if (cw == -3) return CUSTOM_MODE_REDDIT
        }
        return CUSTOM_MODE_SINGLE_MULTI
    }

    @JvmStatic
    fun setCustomWallpaperSubMode(c: Context?, scope: String?, mode: Int) {
        if (c == null || scope == null) return
        val m = mode.coerceIn(0, 2)
        prefs(c).edit().putInt("custom_wall_submode_$scope", m).apply()
        if (isCustomWallpaperEnabled(c, scope)) {
            setCustomWallpaperEnabled(c, scope, true)
        }
    }

    @JvmStatic
    fun getCustomWallpaperModeLabel(c: Context, scope: String?): String =
        when (getCustomWallpaperSubMode(c, scope)) {
            CUSTOM_MODE_FOLDER_SHUFFLE -> I18n.resourceString(c, R.string.text_shuffle_folder_dc8ec3)
            CUSTOM_MODE_REDDIT -> I18n.resourceString(c, R.string.text_reddit_wallpapers)
            else -> I18n.resourceString(c, R.string.text_single_multi_wallpapers)
        }

    @JvmStatic
    fun getActiveCustomSlot(c: Context?, scope: String?): Int {
        if (c == null || scope == null) return 1
        return prefs(c).getInt("custom_active_slot_$scope", 1).coerceAtLeast(1)
    }

    @JvmStatic
    fun setActiveCustomSlot(c: Context?, scope: String?, slot: Int) {
        if (c == null || scope == null) return
        val s = slot.coerceAtLeast(1)
        prefs(c).edit().putInt("custom_active_slot_$scope", s).apply()
        if (SCOPE_SCENE == scope && isCustomWallpaperEnabled(c, scope) &&
            getCustomWallpaperSubMode(c, scope) == CUSTOM_MODE_SINGLE_MULTI
        ) {
            Scenes.setSelected(c, Scenes.customSlotToId(s))
        }
    }

    @JvmStatic
    fun getCustomSlotCount(c: Context?, scope: String?): Int {
        if (c == null || scope == null) return 0
        val stored = prefs(c).getInt("custom_slot_count_$scope", -1)
        if (stored >= 0) return stored
        var maxFound = 0
        if (SCOPE_SCENE == scope) {
            for (i in 1..20) {
                if (hasCustomSceneWallpaper(c, i)) maxFound = i
            }
        } else if (SCOPE_CLASSIC == scope) {
            if (hasCustomClassicWallpaper(c, 1)) maxFound = 1
        }
        prefs(c).edit().putInt("custom_slot_count_$scope", maxFound).apply()
        return maxFound
    }

    private fun sceneWallFile(c: Context, slot: Int): File {
        val s = slot.coerceAtLeast(1)
        val name = if (s == 1) "custom_scene_wallpaper.jpg" else "custom_scene_wallpaper_$s.jpg"
        return File(c.filesDir, name)
    }

    private fun sceneWallTsKey(slot: Int): String {
        val s = slot.coerceAtLeast(1)
        return if (s == 1) KEY_SCENE_WALL_TS else "${KEY_SCENE_WALL_TS}_$s"
    }

    private fun sceneFgFile(c: Context, slot: Int): File {
        val s = slot.coerceAtLeast(1)
        val name = if (s == 1) "custom_scene_fg.png" else "custom_scene_fg_$s.png"
        return File(c.filesDir, name)
    }

    private fun sceneFgTsKey(slot: Int): String {
        val s = slot.coerceAtLeast(1)
        return if (s == 1) KEY_SCENE_FG_TS else "${KEY_SCENE_FG_TS}_$s"
    }

    private fun classicWallFile(c: Context, slot: Int = 1): File {
        val s = slot.coerceAtLeast(1)
        val name = if (s == 1) "custom_classic_wallpaper.jpg" else "custom_classic_wallpaper_$s.jpg"
        return File(c.filesDir, name)
    }

    private fun classicWallTsKey(slot: Int): String {
        val s = slot.coerceAtLeast(1)
        return if (s == 1) KEY_CLASSIC_WALL_TS else "${KEY_CLASSIC_WALL_TS}_$s"
    }

    @JvmStatic
    fun hasCustomSceneWallpaper(c: Context?): Boolean = hasCustomSceneWallpaper(c, 1)

    @JvmStatic
    fun hasCustomSceneWallpaper(c: Context?, slot: Int): Boolean {
        if (c == null) return false
        val f = sceneWallFile(c, slot)
        return f.exists() && f.length() > 0L
    }

    @JvmStatic
    fun getCustomSceneTimestamp(c: Context): Long = getCustomSceneTimestamp(c, 1)

    @JvmStatic
    fun getCustomSceneTimestamp(c: Context, slot: Int): Long =
        prefs(c).getLong(sceneWallTsKey(slot), 0L)

    @JvmStatic
    fun setCustomSceneWallpaper(c: Context?, raw: Bitmap?): Boolean = setCustomSceneWallpaper(c, 1, raw)

    @JvmStatic
    fun setCustomSceneWallpaper(c: Context?, slot: Int, raw: Bitmap?): Boolean {
        if (c == null || raw == null) return false
        val s = slot.coerceAtLeast(1)
        val cropped = scaleCenterCropOrFit(raw, 1920, 1080, true)
        val f = sceneWallFile(c, s)
        return try {
            FileOutputStream(f).use { fos ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                fos.flush()
            }
            val ts = System.currentTimeMillis()
            val curCount = getCustomSlotCount(c, SCOPE_SCENE)
            val ed = prefs(c).edit().putLong(sceneWallTsKey(s), ts)
            if (s > curCount) ed.putInt("custom_slot_count_$SCOPE_SCENE", s)
            ed.apply()
            synchronized(cachedSceneWalls) {
                cachedSceneWalls[s] = cropped
                cachedSceneWallTs[s] = ts
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun addCustomWallpaperSlot(c: Context?, scope: String?, raw: Bitmap?): Int {
        if (c == null || raw == null) return 1
        var nextSlot = getCustomSlotCount(c, scope) + 1
        for (i in 1 until nextSlot) {
            val exists = if (SCOPE_SCENE == scope) {
                hasCustomSceneWallpaper(c, i)
            } else {
                hasCustomClassicWallpaper(c, i)
            }
            if (!exists) {
                nextSlot = i
                break
            }
        }
        if (SCOPE_SCENE == scope) {
            setCustomSceneWallpaper(c, nextSlot, raw)
        } else {
            setCustomClassicWallpaper(c, nextSlot, raw)
        }
        setActiveCustomSlot(c, scope, nextSlot)
        return nextSlot
    }

    @JvmStatic
    fun removeCustomWallpaperSlot(c: Context?, scope: String?, slot: Int) {
        if (c == null || slot < 1) return
        val f = if (SCOPE_SCENE == scope) sceneWallFile(c, slot) else classicWallFile(c, slot)
        if (f.exists()) f.delete()
        if (SCOPE_SCENE == scope) {
            synchronized(cachedSceneWalls) {
                cachedSceneWalls.remove(slot)
                cachedSceneWallTs.remove(slot)
            }
            clearCustomSceneForeground(c, slot)
        } else {
            synchronized(cachedClassicWalls) {
                cachedClassicWalls.remove(slot)
                cachedClassicWallTsMap.remove(slot)
            }
            if (slot == 1) {
                cachedClassicWall = null
                cachedClassicWallTs = -1L
            }
        }
        val count = getCustomSlotCount(c, scope)
        var highest = 0
        for (i in 1..count) {
            val ex = if (SCOPE_SCENE == scope) {
                hasCustomSceneWallpaper(c, i)
            } else {
                hasCustomClassicWallpaper(c, i)
            }
            if (ex) highest = i
        }
        prefs(c).edit().putInt("custom_slot_count_$scope", highest).apply()
        if (getActiveCustomSlot(c, scope) == slot && highest > 0) {
            for (i in 1..highest) {
                val ex = if (SCOPE_SCENE == scope) {
                    hasCustomSceneWallpaper(c, i)
                } else {
                    hasCustomClassicWallpaper(c, i)
                }
                if (ex) {
                    setActiveCustomSlot(c, scope, i)
                    break
                }
            }
        }
    }

    @JvmStatic
    fun getCustomSceneWallpaper(c: Context?, reqW: Int, reqH: Int): Bitmap? =
        getCustomSceneWallpaper(c, 1, reqW, reqH)

    @JvmStatic
    fun getCustomSceneWallpaper(c: Context?, slot: Int, reqW: Int, reqH: Int): Bitmap? {
        if (c == null) return null
        val s = slot.coerceAtLeast(1)
        val ts = getCustomSceneTimestamp(c, s)
        synchronized(cachedSceneWalls) {
            val cached = cachedSceneWalls[s]
            val cTs = cachedSceneWallTs[s]
            if (cached != null && !cached.isRecycled && cTs != null && cTs == ts) {
                return cached
            }
        }
        val f = sceneWallFile(c, s)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            val b = decodeBitmapFromFile(f, maxOf(1280, reqW), maxOf(720, reqH))
            if (b != null) {
                synchronized(cachedSceneWalls) {
                    cachedSceneWalls[s] = b
                    cachedSceneWallTs[s] = ts
                }
            }
            b
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun hasCustomSceneForeground(c: Context?, slot: Int): Boolean {
        if (c == null) return false
        val f = sceneFgFile(c, slot)
        return f.exists() && f.length() > 0L
    }

    @JvmStatic
    fun getCustomSceneForegroundTimestamp(c: Context, slot: Int): Long =
        prefs(c).getLong(sceneFgTsKey(slot), 0L)

    @JvmStatic
    fun setCustomSceneForeground(c: Context?, slot: Int, raw: Bitmap?): Boolean {
        if (c == null || raw == null) return false
        val s = slot.coerceAtLeast(1)
        val cropped = scaleCenterCropOrFit(raw, 1920, 1080, true)
        val f = sceneFgFile(c, s)
        return try {
            FileOutputStream(f).use { fos ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
            }
            val ts = System.currentTimeMillis()
            prefs(c).edit().putLong(sceneFgTsKey(s), ts).apply()
            synchronized(cachedSceneFgs) {
                cachedSceneFgs[s] = cropped
                cachedSceneFgTs[s] = ts
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun clearCustomSceneForeground(c: Context?, slot: Int) {
        if (c == null) return
        val s = slot.coerceAtLeast(1)
        val f = sceneFgFile(c, s)
        if (f.exists()) f.delete()
        prefs(c).edit().putLong(sceneFgTsKey(s), System.currentTimeMillis()).apply()
        synchronized(cachedSceneFgs) {
            cachedSceneFgs.remove(s)
            cachedSceneFgTs.remove(s)
        }
    }

    @JvmStatic
    fun getCustomSceneForeground(c: Context?, slot: Int, reqW: Int, reqH: Int): Bitmap? {
        if (c == null) return null
        val s = slot.coerceAtLeast(1)
        val f = sceneFgFile(c, s)
        if (!f.exists() || f.length() == 0L) return null
        val ts = getCustomSceneForegroundTimestamp(c, s)
        synchronized(cachedSceneFgs) {
            val cached = cachedSceneFgs[s]
            val cTs = cachedSceneFgTs[s]
            if (cached != null && !cached.isRecycled && cTs != null && cTs == ts) {
                return cached
            }
        }
        return try {
            val b = decodeBitmapFromFile(f, maxOf(1280, reqW), maxOf(720, reqH))
            if (b != null) {
                synchronized(cachedSceneFgs) {
                    cachedSceneFgs[s] = b
                    cachedSceneFgTs[s] = ts
                }
            }
            b
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun hasCustomClassicWallpaper(c: Context?): Boolean =
        c != null && hasCustomClassicWallpaper(c, getActiveCustomSlot(c, SCOPE_CLASSIC))

    @JvmStatic
    fun hasCustomClassicWallpaper(c: Context?, slot: Int): Boolean {
        if (c == null) return false
        val f = classicWallFile(c, slot)
        return f.exists() && f.length() > 0L
    }

    @JvmStatic
    fun setCustomClassicWallpaper(c: Context?, raw: Bitmap?): Boolean =
        if (c != null) setCustomClassicWallpaper(c, getActiveCustomSlot(c, SCOPE_CLASSIC), raw) else false

    @JvmStatic
    fun setCustomClassicWallpaper(c: Context?, slot: Int, raw: Bitmap?): Boolean {
        if (c == null || raw == null) return false
        val s = slot.coerceAtLeast(1)
        val cropped = scaleCenterCropOrFit(raw, 1920, 1080, true)
        val f = classicWallFile(c, s)
        return try {
            FileOutputStream(f).use { fos ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                fos.flush()
            }
            val ts = System.currentTimeMillis()
            val curCount = getCustomSlotCount(c, SCOPE_CLASSIC)
            val ed = prefs(c).edit().putLong(classicWallTsKey(s), ts)
            if (s > curCount) ed.putInt("custom_slot_count_$SCOPE_CLASSIC", s)
            ed.apply()
            synchronized(cachedClassicWalls) {
                cachedClassicWalls[s] = cropped
                cachedClassicWallTsMap[s] = ts
            }
            if (s == 1) {
                cachedClassicWall = cropped
                cachedClassicWallTs = ts
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun getCustomClassicWallpaper(c: Context?): Bitmap? =
        if (c != null) getCustomClassicWallpaper(c, getActiveCustomSlot(c, SCOPE_CLASSIC)) else null

    @JvmStatic
    fun getCustomClassicWallpaper(c: Context?, slot: Int): Bitmap? {
        if (c == null) return null
        val s = slot.coerceAtLeast(1)
        val ts = prefs(c).getLong(classicWallTsKey(s), 0L)
        synchronized(cachedClassicWalls) {
            val cached = cachedClassicWalls[s]
            val cTs = cachedClassicWallTsMap[s]
            if (cached != null && !cached.isRecycled && cTs != null && cTs == ts) {
                return cached
            }
        }
        var f = classicWallFile(c, s)
        if (!f.exists() || f.length() == 0L) {
            if (s != 1) f = classicWallFile(c, 1)
            if (!f.exists() || f.length() == 0L) return null
        }
        return try {
            val b = decodeBitmapFromFile(f, 1280, 720)
            if (b != null) {
                synchronized(cachedClassicWalls) {
                    cachedClassicWalls[s] = b
                    cachedClassicWallTsMap[s] = ts
                }
            }
            b
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------------------------------------------------------- Lock Screen Custom Wallpaper & Folder Shuffle

    private fun lockWallFile(c: Context): File {
        val dir = File(c.filesDir, "custom_wallpapers")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "lock_wallpaper.jpg")
    }

    @JvmStatic
    fun hasCustomLockWallpaper(c: Context?): Boolean {
        if (c == null) return false
        val f = lockWallFile(c)
        return f.exists() && f.length() > 0L
    }

    @JvmStatic
    fun setCustomLockWallpaper(c: Context?, raw: Bitmap?): Boolean {
        if (c == null || raw == null) return false
        val cropped = scaleCenterCropOrFit(raw, 1920, 1080, true)
        val f = lockWallFile(c)
        return try {
            FileOutputStream(f).use { fos ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                fos.flush()
            }
            val ts = System.currentTimeMillis()
            prefs(c).edit().putLong("lock_wall_ts", ts).apply()
            cachedLockWall = cropped
            cachedLockWallTs = ts
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun getCustomLockTimestamp(c: Context?): Long =
        c?.let { prefs(it).getLong("lock_wall_ts", 0L) } ?: 0L

    @JvmStatic
    fun getCustomLockWallpaper(c: Context?, reqW: Int, reqH: Int): Bitmap? =
        getCustomLockWallpaper(c)

    @JvmStatic
    fun getCustomLockWallpaper(c: Context?): Bitmap? {
        if (c == null) return null
        val ts = prefs(c).getLong("lock_wall_ts", 0L)
        val mem = cachedLockWall
        if (mem != null && !mem.isRecycled && cachedLockWallTs == ts) {
            return mem
        }
        val f = lockWallFile(c)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            val b = decodeBitmapFromFile(f, 1280, 720)
            if (b != null) {
                cachedLockWall = b
                cachedLockWallTs = ts
            }
            b
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun setWallpaperShuffleFolder(c: Context?, scope: String?, folderPath: String?) {
        if (c == null || scope == null) return
        val clean = folderPath?.trim() ?: ""
        prefs(c).edit()
            .putString("shuffle_folder_$scope", clean)
            .putLong("shuffle_folder_ts_$scope", System.currentTimeMillis())
            .apply()
        synchronized(folderDeckMap) {
            folderDeckMap.remove(scope)
            folderIndexMap.remove(scope)
            folderPathCacheMap.remove(scope)
            folderCurrentBmpMap.remove(scope)
            folderCurrentFileMap.remove(scope)
        }
    }

    @JvmStatic
    fun getWallpaperShuffleFolder(c: Context?, scope: String?): String {
        if (c == null || scope == null) return ""
        return prefs(c).getString("shuffle_folder_$scope", "") ?: ""
    }

    @JvmStatic
    fun hasWallpaperShuffleFolder(c: Context?, scope: String?): Boolean {
        val path = getWallpaperShuffleFolder(c, scope)
        if (path.isEmpty()) return false
        val dir = File(path)
        return dir.exists() && dir.isDirectory && countImagesInFolder(dir) > 0
    }

    @JvmStatic
    fun countImagesInFolder(dir: File?): Int = listFolderImages(dir).size

    @JvmStatic
    fun isFolderImageDisabled(c: Context?, scope: String?, absPath: String?): Boolean {
        if (c == null || scope == null || absPath == null) return false
        val set = prefs(c).getStringSet("disabled_folder_imgs_$scope", null)
        return set != null && set.contains(absPath)
    }

    @JvmStatic
    fun setFolderImageDisabled(c: Context?, scope: String?, absPath: String?, disabled: Boolean) {
        if (c == null || scope == null || absPath == null) return
        val sp = prefs(c)
        val key = "disabled_folder_imgs_$scope"
        val cur = sp.getStringSet(key, null)
        val next = if (cur != null) HashSet(cur) else HashSet()
        if (disabled) next.add(absPath) else next.remove(absPath)
        sp.edit()
            .putStringSet(key, next)
            .putLong("shuffle_folder_ts_$scope", System.currentTimeMillis())
            .apply()
        synchronized(folderDeckMap) {
            folderDeckMap.remove(scope)
            folderIndexMap.remove(scope)
            folderCurrentBmpMap.remove(scope)
        }
    }

    @JvmStatic
    fun listEnabledFolderImages(c: Context?, scope: String?, dir: File?): List<File> {
        val all = listFolderImages(dir)
        if (c == null || scope == null || all.isEmpty()) return all
        val disabled = prefs(c).getStringSet("disabled_folder_imgs_$scope", null)
        if (disabled.isNullOrEmpty()) return all
        val enabled = ArrayList<File>()
        for (f in all) {
            if (!disabled.contains(f.absolutePath)) {
                enabled.add(f)
            }
        }
        return if (enabled.isEmpty()) all else enabled
    }

    @JvmStatic
    fun listFolderImages(dir: File?): List<File> {
        val out = ArrayList<File>()
        if (dir == null || !dir.exists() || !dir.isDirectory) return out
        val children = dir.listFiles() ?: return out
        for (f in children) {
            if (f.name.startsWith(".")) continue
            if (f.isFile && matchesImageExtension(f.name, false)) {
                out.add(f)
            } else if (f.isDirectory) {
                val sub = f.listFiles()
                if (sub != null) {
                    for (sf in sub) {
                        if (!sf.name.startsWith(".") && sf.isFile && matchesImageExtension(sf.name, false)) {
                            out.add(sf)
                        }
                    }
                }
            }
            if (out.size >= 500) break
        }
        return out
    }

    @JvmStatic
    fun getWallpaperShuffleFolderSummary(c: Context, scope: String?): String {
        val path = getWallpaperShuffleFolder(c, scope)
        if (path.isEmpty()) {
            return I18n.resourceString(c, R.string.text_not_selected)
        }
        val dir = File(path)
        val all = listFolderImages(dir)
        val count = all.size
        if (count <= 0) {
            return dir.name
        }
        val enabled = listEnabledFolderImages(c, scope, dir)
        return if (enabled.size < count) {
            "${dir.name} (${enabled.size}/$count ${I18n.resourceString(c, R.string.text_images)})"
        } else {
            "${dir.name} ($count ${I18n.resourceString(c, R.string.text_images)})"
        }
    }

    @JvmStatic
    fun getNextShuffledFolderBitmap(c: Context?, scope: String?, reqW: Int, reqH: Int, advance: Boolean): Bitmap? {
        if (c == null || scope == null) return null
        val path = getWallpaperShuffleFolder(c, scope)
        if (path.isEmpty()) return null
        var targetFile: File? = null
        synchronized(folderDeckMap) {
            if (!advance) {
                val cur = folderCurrentBmpMap[scope]
                if (cur != null && !cur.isRecycled) {
                    return cur
                }
            }
            var deck = folderDeckMap[scope]
            val cachedPath = folderPathCacheMap[scope]
            if (deck.isNullOrEmpty() || path != cachedPath) {
                deck = ArrayList(listEnabledFolderImages(c, scope, File(path)))
                if (deck.isEmpty()) return null
                deck.shuffle()
                folderDeckMap[scope] = deck
                folderPathCacheMap[scope] = path
                folderIndexMap[scope] = 0
            }
            var idx = folderIndexMap[scope] ?: 0
            if (advance) {
                idx++
                if (idx >= deck.size) {
                    val lastFile = folderCurrentFileMap[scope]
                    deck.shuffle()
                    if (deck.size > 1 && lastFile != null && deck[0].absolutePath == lastFile) {
                        val lastIdx = deck.size - 1
                        val tmp = deck[0]
                        deck[0] = deck[lastIdx]
                        deck[lastIdx] = tmp
                    }
                    idx = 0
                }
                folderIndexMap[scope] = idx
            }
            if (idx in deck.indices) {
                targetFile = deck[idx]
            }
        }
        val file = targetFile ?: return null
        if (!file.exists()) return null
        val raw = decodeBitmapFromFile(file, maxOf(1280, reqW), maxOf(720, reqH)) ?: return null
        val cropped = scaleCenterCropOrFit(raw, maxOf(1280, reqW), maxOf(720, reqH), true)
        if (cropped !== raw) raw.recycle()
        synchronized(folderDeckMap) {
            folderCurrentBmpMap[scope] = cropped
            folderCurrentFileMap[scope] = file.absolutePath
        }
        return cropped
    }

    // ---------------------------------------------------------------- Reddit Wallpapers Engine

    @JvmStatic
    fun getRedditSubreddits(c: Context?, scope: String?): MutableSet<String> {
        if (c == null || scope == null) return mutableSetOf("wallpapers")
        val raw = prefs(c).getStringSet("reddit_subs_$scope", null)
        if (raw.isNullOrEmpty()) {
            return mutableSetOf("wallpapers", "EarthPorn")
        }
        return HashSet(raw)
    }

    @JvmStatic
    fun getAllKnownRedditSubreddits(c: Context?, scope: String?): List<String> {
        val out = ArrayList<String>().apply { addAll(DEFAULT_REDDIT_SUBS) }
        val selected = getRedditSubreddits(c, scope)
        for (s in selected) {
            var exists = false
            for (d in out) {
                if (d.equals(s, ignoreCase = true)) {
                    exists = true
                    break
                }
            }
            if (!exists) out.add(s)
        }
        return out
    }

    @JvmStatic
    fun toggleRedditSubreddit(c: Context?, scope: String?, sub: String?) {
        if (c == null || scope == null || sub == null) return
        val clean = sub.trim().replaceFirst("^r/".toRegex(), "")
        if (clean.isEmpty()) return
        val cur = getRedditSubreddits(c, scope)
        var match: String? = null
        for (s in cur) {
            if (s.equals(clean, ignoreCase = true)) {
                match = s
                break
            }
        }
        if (match != null) {
            if (cur.size > 1) cur.remove(match)
        } else {
            cur.add(clean)
        }
        prefs(c).edit().putStringSet("reddit_subs_$scope", cur).apply()
        synchronized(redditUrlDeckMap) {
            redditUrlDeckMap.remove(scope)
            redditDeckIdxMap.remove(scope)
        }
    }

    @JvmStatic
    fun addCustomRedditSubreddit(c: Context?, scope: String?, sub: String?) {
        if (c == null || scope == null || sub == null) return
        val clean = sub.trim()
            .replaceFirst("^/?r/".toRegex(), "")
            .replace("[^a-zA-Z0-9_]".toRegex(), "")
        if (clean.isEmpty()) return
        val cur = getRedditSubreddits(c, scope)
        cur.add(clean)
        prefs(c).edit().putStringSet("reddit_subs_$scope", cur).apply()
        synchronized(redditUrlDeckMap) {
            redditUrlDeckMap.remove(scope)
            redditDeckIdxMap.remove(scope)
        }
    }

    @JvmStatic
    fun getRedditSubredditsSummary(c: Context?, scope: String?): String {
        val subs = getRedditSubreddits(c, scope)
        val sb = StringBuilder()
        var i = 0
        for (s in subs) {
            if (i > 0) sb.append(", ")
            sb.append("r/").append(s)
            i++
            if (i >= 3 && subs.size > 3) {
                sb.append(" +").append(subs.size - 3)
                break
            }
        }
        return sb.toString()
    }

    @JvmStatic
    fun getRedditIntervalMinutes(c: Context?, scope: String?): Int {
        if (c == null || scope == null) return 15
        return prefs(c).getInt("reddit_interval_min_$scope", 15)
    }

    @JvmStatic
    fun setRedditIntervalMinutes(c: Context?, scope: String?, mins: Int) {
        if (c == null || scope == null) return
        prefs(c).edit().putInt("reddit_interval_min_$scope", mins).apply()
    }

    @JvmStatic
    fun cycleRedditIntervalMinutes(c: Context?, scope: String?) {
        val cur = getRedditIntervalMinutes(c, scope)
        var next = REDDIT_INTERVAL_MINS[0]
        for (i in REDDIT_INTERVAL_MINS.indices) {
            if (REDDIT_INTERVAL_MINS[i] == cur) {
                next = REDDIT_INTERVAL_MINS[(i + 1) % REDDIT_INTERVAL_MINS.size]
                break
            }
        }
        setRedditIntervalMinutes(c, scope, next)
    }

    @JvmStatic
    fun getRedditIntervalLabel(c: Context, scope: String?): String {
        val mins = getRedditIntervalMinutes(c, scope)
        if (mins >= 60 && mins % 60 == 0) {
            val hrs = mins / 60
            return "$hrs ${I18n.resourceString(c, if (hrs == 1) R.string.unit_hour_one else R.string.unit_hour_other)}"
        }
        return "$mins ${I18n.resourceString(c, if (mins == 1) R.string.unit_minute_one else R.string.unit_minute_other)}"
    }

    @JvmStatic
    fun isRedditChangeDue(c: Context?, scope: String?): Boolean {
        if (c == null || scope == null) return false
        val last = prefs(c).getLong("reddit_wall_ts_$scope", 0L)
        val intervalMs = maxOf(1, getRedditIntervalMinutes(c, scope)) * 60_000L
        return (System.currentTimeMillis() - last) >= intervalMs
    }

    @JvmStatic
    fun getRedditWallpaperTimestamp(c: Context?, scope: String?): Long {
        if (c == null || scope == null) return 0L
        return prefs(c).getLong("reddit_wall_ts_$scope", 0L)
    }

    private fun redditCacheFile(c: Context, scope: String): File {
        val dir = File(c.filesDir, "reddit_wallpapers")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "reddit_wall_$scope.jpg")
    }

    @JvmStatic
    fun getRedditWallpaperBitmap(c: Context?, scope: String?, reqW: Int, reqH: Int): Bitmap? {
        if (c == null || scope == null) return null
        val now = System.currentTimeMillis()
        val intervalMin = getRedditIntervalMinutes(c, scope)
        val intervalMs = maxOf(1, intervalMin) * 60_000L
        var lastFetch: Long?
        var mem: Bitmap?
        synchronized(redditBmpMap) {
            mem = redditBmpMap[scope]
            lastFetch = redditLastFetchMap[scope]
        }
        if (mem == null || mem.isRecycled) {
            val f = redditCacheFile(c, scope)
            if (f.exists() && f.length() > 0L) {
                val disk = decodeBitmapFromFile(f, maxOf(1280, reqW), maxOf(720, reqH))
                if (disk != null) {
                    val diskTs = prefs(c).getLong("reddit_wall_ts_$scope", f.lastModified())
                    synchronized(redditBmpMap) {
                        redditBmpMap[scope] = disk
                        if (lastFetch == null) redditLastFetchMap[scope] = diskTs
                    }
                    mem = disk
                    lastFetch = diskTs
                }
            }
        }
        if (mem == null || lastFetch == null || (now - lastFetch >= intervalMs)) {
            fetchNextRedditWallpaperAsync(c, scope, null)
        }
        return mem
    }

    private fun notifyActiveLauncherWallpaperUpdated(appCtx: Context, scope: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post {
                notifyActiveLauncherWallpaperUpdatedOnMain(scope)
            }
            return
        }
        notifyActiveLauncherWallpaperUpdatedOnMain(scope)
    }

    private fun notifyActiveLauncherWallpaperUpdatedOnMain(scope: String) {
        val act = MainActivity.activeInstance ?: return
        if (act.isFinishing || act.isDestroyed) return
        if (SCOPE_SCENE == scope && Scenes.isScenesLook(act)) {
            act.sceneHome?.sceneView?.onRedditWallpaperUpdated()
        } else if (SCOPE_CLASSIC == scope && !Scenes.isScenesLook(act)) {
            act.setWallpaper(act.wallStyle)
        }
    }

    @JvmStatic
    fun fetchNextRedditWallpaperAsync(c: Context?, scope: String?, onLoaded: Runnable?) {
        if (c == null || scope == null) return
        synchronized(redditFetchingMap) {
            if (onLoaded != null) {
                val q = redditCallbacksMap.getOrPut(scope) { ArrayList() }
                q.add(onLoaded)
            }
            if (redditFetchingMap[scope] == true) return
            redditFetchingMap[scope] = true
        }
        val appCtx = c.applicationContext
        Thread({
            try {
                var deck: MutableList<String>?
                var idx: Int
                synchronized(redditUrlDeckMap) {
                    deck = redditUrlDeckMap[scope]
                    idx = redditDeckIdxMap[scope] ?: 0
                }
                if (deck.isNullOrEmpty() || idx >= deck.size) {
                    deck = ArrayList(fetchRedditImageUrls(appCtx, scope))
                    deck.shuffle()
                    idx = 0
                    synchronized(redditUrlDeckMap) {
                        redditUrlDeckMap[scope] = deck
                        redditDeckIdxMap[scope] = 0
                    }
                }
                var downloaded: Bitmap? = null
                var attempts = 0
                val activeDeck = deck
                while (activeDeck != null && idx < activeDeck.size && attempts < 8) {
                    val imgUrl = activeDeck[idx]
                    idx++
                    attempts++
                    synchronized(redditUrlDeckMap) {
                        redditDeckIdxMap[scope] = idx
                    }
                    downloaded = downloadWallpaperUrl(imgUrl)
                    if (downloaded != null) break
                }
                if (downloaded == null) {
                    val fallbackUrls = ArrayList(getFallbackRedditWallpaperUrls())
                    fallbackUrls.shuffle()
                    for (i in 0 until minOf(4, fallbackUrls.size)) {
                        downloaded = downloadWallpaperUrl(fallbackUrls[i])
                        if (downloaded != null) break
                    }
                }
                if (downloaded != null) {
                    val cropped = scaleCenterCropOrFit(downloaded, 1920, 1080, true)
                    if (cropped !== downloaded) downloaded.recycle()
                    val out = redditCacheFile(appCtx, scope)
                    FileOutputStream(out).use { fos ->
                        cropped.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                        fos.flush()
                    }
                    val ts = System.currentTimeMillis()
                    prefs(appCtx).edit().putLong("reddit_wall_ts_$scope", ts).apply()
                    synchronized(redditBmpMap) {
                        redditBmpMap[scope] = cropped
                        redditLastFetchMap[scope] = ts
                    }
                    val toRun: List<Runnable>
                    synchronized(redditFetchingMap) {
                        val q = redditCallbacksMap.remove(scope)
                        toRun = if (q != null) ArrayList(q) else emptyList()
                    }
                    Handler(Looper.getMainLooper()).post {
                        for (r in toRun) {
                            try {
                                r.run()
                            } catch (_: Throwable) {
                            }
                        }
                        notifyActiveLauncherWallpaperUpdated(appCtx, scope)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                synchronized(redditFetchingMap) {
                    redditFetchingMap[scope] = false
                }
            }
        }, "reddit-wallpaper-fetch").start()
    }

    private fun fetchRedditImageUrls(c: Context, scope: String): List<String> {
        val urls = ArrayList<String>()
        val subs = getRedditSubreddits(c, scope)
        val joined = StringBuilder()
        for (s in subs) {
            if (joined.isNotEmpty()) joined.append("+")
            joined.append(s.trim())
        }
        if (joined.isEmpty()) joined.append("wallpapers+EarthPorn")
        val endpoints = arrayOf(
            "https://www.reddit.com/r/$joined/hot.json?raw_json=1&limit=75",
            "https://old.reddit.com/r/$joined/top.json?t=month&raw_json=1&limit=75",
            "https://api.reddit.com/r/$joined/hot?raw_json=1&limit=75"
        )
        for (apiUrl in endpoints) {
            if (urls.isNotEmpty()) break
            var conn: HttpURLConnection? = null
            try {
                conn = URL(apiUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
                conn.setRequestProperty("Accept", "application/json,text/plain,*/*")
                val bytes = conn.inputStream.use { input -> readAllBytes(input) }
                val raw = String(bytes, StandardCharsets.UTF_8)
                val root = JSONObject(raw)
                val data = root.optJSONObject("data") ?: continue
                val children = data.optJSONArray("children") ?: continue
                for (i in 0 until children.length()) {
                    val postWrap = children.optJSONObject(i) ?: continue
                    val post = postWrap.optJSONObject("data") ?: continue
                    if (post.optBoolean("over_18", false)) continue
                    var candidate: String? = null
                    val preview = post.optJSONObject("preview")
                    if (preview != null) {
                        val imgs = preview.optJSONArray("images")
                        if (imgs != null && imgs.length() > 0) {
                            val firstImg = imgs.optJSONObject(0)
                            val source = firstImg?.optJSONObject("source")
                            if (source != null) {
                                val w = source.optInt("width", 0)
                                val h = source.optInt("height", 0)
                                if (w >= 1000 && w >= h) {
                                    candidate = source.optString("url", "")
                                }
                            }
                        }
                    }
                    if (candidate.isNullOrEmpty()) {
                        val directUrl = post.optString("url_overridden_by_dest", post.optString("url", ""))
                        val lower = directUrl.lowercase(Locale.US)
                        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                            lower.endsWith(".png") || lower.endsWith(".webp") ||
                            lower.contains("i.redd.it/") || lower.contains("i.imgur.com/")
                        ) {
                            candidate = directUrl
                        }
                    }
                    if (!candidate.isNullOrEmpty()) {
                        urls.add(candidate.replace("&amp;", "&"))
                    }
                }
            } catch (_: Throwable) {
            } finally {
                conn?.disconnect()
            }
        }
        if (urls.isEmpty()) {
            urls.addAll(getFallbackRedditWallpaperUrls())
        }
        return urls
    }

    private fun getFallbackRedditWallpaperUrls(): List<String> = listOf(
        "https://images.unsplash.com/photo-1506744038136-46273834b3fb?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1464822759023-fed622ff2c3b?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1519681393784-d120267933ba?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1477959858617-67f85cf4f1df?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1451187580459-43490279c0fa?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1493246507139-91e8fad9978e?w=1920&q=85&fit=crop",
        "https://images.unsplash.com/photo-1507525428034-b723cf961d3e?w=1920&q=85&fit=crop"
    )

    private fun downloadWallpaperUrl(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
            )
            val data = conn.inputStream.use { input -> readAllBytes(input) }
            if (data.size < 1024) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 2560 || bounds.outHeight / sample > 1440) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    @JvmStatic
    fun isRedditWallpaperActiveOnCurrentLook(c: Context?): Boolean {
        if (c == null) return false
        val scope = if (Scenes.isScenesLook(c)) SCOPE_SCENE else SCOPE_CLASSIC
        return isCustomWallpaperEnabled(c, scope) &&
                getCustomWallpaperSubMode(c, scope) == CUSTOM_MODE_REDDIT
    }

    @JvmStatic
    fun skipToNextRedditWallpaperOnCurrentLook(c: Context?, onUpdated: Runnable?) {
        if (c == null) return
        val scope = if (Scenes.isScenesLook(c)) SCOPE_SCENE else SCOPE_CLASSIC
        fetchNextRedditWallpaperAsync(c, scope, onUpdated)
    }

    private fun scaleCenterCropOrFit(src: Bitmap, targetW: Int, targetH: Int, centerCrop: Boolean): Bitmap {
        val sw = src.width
        val sh = src.height
        if (sw <= 0 || sh <= 0) return src
        return if (centerCrop) {
            val scale = maxOf(targetW / sw.toFloat(), targetH / sh.toFloat())
            val dw = sw * scale
            val dh = sh * scale
            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val dx = (targetW - dw) * 0.5f
            val dy = (targetH - dh) * 0.5f
            c.drawBitmap(src, null, RectF(dx, dy, dx + dw, dy + dh), p)
            out
        } else {
            if (sw <= targetW && sh <= targetH) {
                return src.copy(Bitmap.Config.ARGB_8888, false)
            }
            val scale = minOf(targetW / sw.toFloat(), targetH / sh.toFloat())
            val nw = (sw * scale).toInt().coerceAtLeast(1)
            val nh = (sh * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(src, nw, nh, true)
        }
    }

    // ---------------------------------------------------------------- Image & .ICO Decoding

    @JvmStatic
    fun decodeImageOrIco(file: File?, maxW: Int, maxH: Int): Bitmap? {
        if (file == null || !file.exists() || !file.isFile) return null
        val name = file.name.lowercase(Locale.US)
        if (name.endsWith(".ico")) {
            try {
                val bytes = readFileBytes(file, 16 * 1024 * 1024)
                val ico = decodeIcoBytes(bytes)
                if (ico != null) return ico
            } catch (_: Throwable) {
            }
        }
        val b = decodeBitmapFromFile(file, maxW, maxH)
        if (b != null) return b
        return try {
            val bytes = readFileBytes(file, 16 * 1024 * 1024)
            decodeIcoBytes(bytes)
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun decodeImageOrIcoFromUri(c: Context?, uri: Uri?, maxW: Int, maxH: Int): Bitmap? {
        if (c == null || uri == null || maxW <= 0 || maxH <= 0) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            val stream = c.contentResolver.openInputStream(uri) ?: return null
            stream.use { s ->
                BitmapFactory.decodeStream(s, null, bounds)
            }
        } catch (_: SecurityException) {
            return null
        } catch (_: FileNotFoundException) {
            return null
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }

        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sample = calculateSafeSampleSize(bounds.outWidth, bounds.outHeight, maxW, maxH)
            var decoded: Bitmap? = null
            var hitOom = false
            try {
                decoded = decodeStreamWithSample(c, uri, sample)
            } catch (_: OutOfMemoryError) {
                hitOom = true
            } catch (_: SecurityException) {
                return null
            } catch (_: FileNotFoundException) {
                return null
            } catch (_: IOException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }

            if (hitOom) {
                val retrySample = (sample.toLong() * 2L).coerceAtMost(1L shl 30).toInt()
                if (retrySample <= sample) return null
                decoded = try {
                    decodeStreamWithSample(c, uri, retrySample)
                } catch (_: OutOfMemoryError) {
                    return null
                } catch (_: SecurityException) {
                    return null
                } catch (_: FileNotFoundException) {
                    return null
                } catch (_: IOException) {
                    return null
                } catch (_: IllegalArgumentException) {
                    return null
                }
            }

            if (decoded == null) return null
            if (!isDecodedBitmapValid(decoded)) {
                if (!decoded.isRecycled) decoded.recycle()
                return null
            }
            return decoded
        }

        return decodeIcoFromUri(c, uri)
    }

    private fun decodeStreamWithSample(c: Context, uri: Uri, sample: Int): Bitmap? {
        val stream = c.contentResolver.openInputStream(uri) ?: return null
        return stream.use { s ->
            val opts = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeStream(s, null, opts)
        }
    }

    private fun calculateSafeSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1L
        val targetW = reqW.toLong().coerceAtLeast(1L)
        val targetH = reqH.toLong().coerceAtLeast(1L)
        val w = srcW.toLong()
        val h = srcH.toLong()
        val maxSample = 1L shl 30

        while (sample < maxSample &&
            (w / (sample * 2L)) >= targetW &&
            (h / (sample * 2L)) >= targetH
        ) {
            sample *= 2L
        }

        while (sample < maxSample) {
            val estW = (w + sample - 1L) / sample
            val estH = (h + sample - 1L) / sample
            if (estW <= MAX_DECODE_DIM && estH <= MAX_DECODE_DIM && estW * estH <= MAX_DECODE_PIXELS) {
                break
            }
            sample *= 2L
        }

        return sample.toInt()
    }

    private fun isDecodedBitmapValid(bmp: Bitmap?): Boolean {
        if (bmp == null || bmp.isRecycled) return false
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        if (w > MAX_DECODE_DIM || h > MAX_DECODE_DIM) return false
        return w.toLong() * h.toLong() <= MAX_DECODE_PIXELS
    }

    private fun decodeIcoFromUri(c: Context, uri: Uri): Bitmap? {
        return try {
            val stream = c.contentResolver.openInputStream(uri) ?: return null
            stream.use { s ->
                val header = ByteArray(6)
                var headerRead = 0
                while (headerRead < header.size) {
                    val r = s.read(header, headerRead, header.size - headerRead)
                    if (r <= 0) return null
                    headerRead += r
                }
                val hbuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val reserved = hbuf.getShort(0).toInt() and 0xFFFF
                val type = hbuf.getShort(2).toInt() and 0xFFFF
                val count = hbuf.getShort(4).toInt() and 0xFFFF
                if (reserved != 0 || (type != 1 && type != 2) || count <= 0 || count > 256) {
                    return null
                }
                val rest = readStreamBytes(s, MAX_ICO_BYTES - header.size) ?: return null
                if (rest.isEmpty()) return null
                val combined = ByteArray(header.size + rest.size)
                System.arraycopy(header, 0, combined, 0, header.size)
                System.arraycopy(rest, 0, combined, header.size, rest.size)
                decodeIcoBytes(combined)
            }
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: FileNotFoundException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun decodeBitmapFromFile(f: File, maxW: Int, maxH: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxW && bounds.outHeight / (sample * 2) >= maxH) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(f.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readFileBytes(f: File, maxBytes: Int): ByteArray? {
        val len = f.length()
        if (len <= 0L || len > maxBytes) return null
        val data = ByteArray(len.toInt())
        FileInputStream(f).use { fis ->
            var off = 0
            while (off < data.size) {
                val r = fis.read(data, off, data.size - off)
                if (r <= 0) break
                off += r
            }
        }
        return data
    }

    private fun readStreamBytes(input: InputStream, maxBytes: Int): ByteArray? {
        if (maxBytes < 0) return null
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var total = 0L
        val limit = maxBytes.toLong()
        return try {
            while (true) {
                val remaining = limit - total
                val toRead = minOf(buf.size.toLong(), remaining + 1L).toInt()
                val r = input.read(buf, 0, toRead)
                if (r <= 0) break
                if (r.toLong() > remaining) {
                    return null
                }
                bos.write(buf, 0, r)
                total += r.toLong()
            }
            if (total == 0L) ByteArray(0) else bos.toByteArray()
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Pure-Java Windows .ICO decoder: picks the highest-resolution directory entry and decodes
     * either embedded PNG data or BMP DIB (32-bit BGRA, 24-bit BGR, 8-bit / 4-bit / 1-bit paletted).
     */
    @JvmStatic
    fun decodeIcoBytes(data: ByteArray?): Bitmap? {
        if (data == null || data.size < 22) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val reserved = buf.getShort(0).toInt() and 0xFFFF
        val type = buf.getShort(2).toInt() and 0xFFFF
        val count = buf.getShort(4).toInt() and 0xFFFF
        if (reserved != 0 || (type != 1 && type != 2) || count <= 0 || count > 256) {
            return null
        }
        var bestOffset = -1
        var bestSize = -1
        var bestScore = -1
        for (i in 0 until count) {
            val dirPos = 6 + i * 16
            if (dirPos + 16 > data.size) break
            var w = data[dirPos].toInt() and 0xFF
            if (w == 0) w = 256
            var h = data[dirPos + 1].toInt() and 0xFF
            if (h == 0) h = 256
            val bpp = buf.getShort(dirPos + 6).toInt() and 0xFFFF
            val bytesInRes = buf.getInt(dirPos + 8)
            val imgOffset = buf.getInt(dirPos + 12)
            if (imgOffset < 0 || imgOffset > data.size || bytesInRes <= 0 || bytesInRes > data.size - imgOffset) continue
            val score = w * h * maxOf(1, bpp)
            if (score > bestScore) {
                bestScore = score
                bestOffset = imgOffset
                bestSize = bytesInRes
            }
        }
        if (bestOffset < 0 || bestSize <= 0) return null

        val direct = BitmapFactory.decodeByteArray(data, bestOffset, bestSize)
        if (direct != null) return direct

        if (bestSize < 40) return null
        val hdrSize = buf.getInt(bestOffset)
        if (hdrSize < 40 || hdrSize > data.size - bestOffset) return null
        val width = buf.getInt(bestOffset + 4)
        val heightTotal = buf.getInt(bestOffset + 8)
        val height = Math.abs(heightTotal) / 2
        if (height <= 0 || width <= 0 || width > 2048 || height > 2048) return null
        val bpp = buf.getShort(bestOffset + 14).toInt() and 0xFFFF
        val compression = buf.getInt(bestOffset + 16)
        val colorsUsed = buf.getInt(bestOffset + 32)
        if (compression != 0) return null

        val paletteEntries = if (bpp <= 8) {
            if (colorsUsed > 0) colorsUsed else (1 shl bpp)
        } else {
            0
        }
        val paletteOffset = bestOffset + hdrSize
        val pixelOffset = paletteOffset + paletteEntries * 4
        if (pixelOffset > bestOffset + bestSize) return null

        val palette: IntArray? = if (paletteEntries > 0) {
            IntArray(paletteEntries) { i ->
                if (paletteOffset + i * 4 + 3 < data.size) {
                    val b = data[paletteOffset + i * 4].toInt() and 0xFF
                    val g = data[paletteOffset + i * 4 + 1].toInt() and 0xFF
                    val r = data[paletteOffset + i * 4 + 2].toInt() and 0xFF
                    0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                } else {
                    0xFF000000.toInt()
                }
            }
        } else {
            null
        }

        val rowStride = ((width * bpp + 31) / 32) * 4
        val xorBytes = rowStride * height
        val andRowStride = ((width + 31) / 32) * 4
        val andOffset = pixelOffset + xorBytes

        val pixels = IntArray(width * height)
        var hasAnyAlpha = false

        for (y in 0 until height) {
            val srcY = if (heightTotal > 0) (height - 1 - y) else y
            val rowPos = pixelOffset + srcY * rowStride
            if (rowPos + rowStride > data.size) break
            for (x in 0 until width) {
                var argb = 0xFF000000.toInt()
                when {
                    bpp == 32 -> {
                        val p = rowPos + x * 4
                        val b = data[p].toInt() and 0xFF
                        val g = data[p + 1].toInt() and 0xFF
                        val r = data[p + 2].toInt() and 0xFF
                        val a = data[p + 3].toInt() and 0xFF
                        if (a > 0) hasAnyAlpha = true
                        argb = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    bpp == 24 -> {
                        val p = rowPos + x * 3
                        val b = data[p].toInt() and 0xFF
                        val g = data[p + 1].toInt() and 0xFF
                        val r = data[p + 2].toInt() and 0xFF
                        argb = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                    }
                    bpp == 8 && palette != null -> {
                        val idx = data[rowPos + x].toInt() and 0xFF
                        if (idx < palette.size) argb = palette[idx]
                    }
                    bpp == 4 && palette != null -> {
                        val byteVal = data[rowPos + (x ushr 1)].toInt() and 0xFF
                        val idx = if ((x and 1) == 0) (byteVal ushr 4) else (byteVal and 0x0F)
                        if (idx < palette.size) argb = palette[idx]
                    }
                    bpp == 1 && palette != null -> {
                        val byteVal = data[rowPos + (x ushr 3)].toInt() and 0xFF
                        val idx = (byteVal ushr (7 - (x and 7))) and 1
                        if (idx < palette.size) argb = palette[idx]
                    }
                }

                if (bpp < 32 && andOffset + (srcY * andRowStride) + (x ushr 3) < data.size) {
                    val maskByte = data[andOffset + (srcY * andRowStride) + (x ushr 3)].toInt() and 0xFF
                    val maskBit = (maskByte ushr (7 - (x and 7))) and 1
                    if (maskBit == 1) {
                        argb = 0x00000000
                    }
                }
                pixels[y * width + x] = argb
            }
        }

        if (bpp == 32 && !hasAnyAlpha) {
            for (i in pixels.indices) {
                pixels[i] = pixels[i] or 0xFF000000.toInt()
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    // ---------------------------------------------------------------- File Selector Dialog

    private fun tryGrantPermissionsViaLocalAdb(a: Activity) {
        try {
            val cls = Class.forName("com.example.diytvos.LocalAdb")
            val isPaired = cls.getMethod("isPaired", Context::class.java).invoke(null, a) as? Boolean ?: false
            val mode = cls.getMethod("getAdbMode", Context::class.java).invoke(null, a) as? Int ?: -1
            val persistentMode = cls.getField("ADB_MODE_PERSISTENT").getInt(null)
            val wifiMode = cls.getField("ADB_MODE_WIFI").getInt(null)
            if (isPaired && (mode == persistentMode || mode == wifiMode)) {
                Thread {
                    try {
                        val pkg = a.packageName
                        cls.getMethod("execShellOutput", Context::class.java, String::class.java).invoke(
                            null,
                            a,
                            "pm grant $pkg android.permission.READ_EXTERNAL_STORAGE 2>/dev/null; " +
                                    "pm grant $pkg android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null; " +
                                    "pm grant $pkg android.permission.READ_MEDIA_IMAGES 2>/dev/null; " +
                                    "appops set $pkg MANAGE_EXTERNAL_STORAGE allow 2>/dev/null; " +
                                    "appops set $pkg READ_EXTERNAL_STORAGE allow 2>/dev/null; " +
                                    "appops set $pkg READ_MEDIA_IMAGES allow 2>/dev/null"
                        )
                    } catch (_: Throwable) {
                    }
                }.start()
            }
        } catch (_: Throwable) {
            // Optional LocalAdb helper not present in this build
        }
    }

    private fun notifyPowerServiceVolumeHoldFix() {
        try {
            val cls = Class.forName("com.example.diytvos.PowerService")
            val inst = cls.getField("instance").get(null)
            inst?.javaClass?.getMethod("syncVolumeHoldFix")?.invoke(inst)
        } catch (_: Throwable) {
            // Optional PowerService helper not present in this build
        }
    }

    @JvmStatic
    fun ensureStoragePermissions(a: Activity?) {
        if (a == null) return
        tryGrantPermissionsViaLocalAdb(a)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                if (a.checkSelfPermission("android.permission.READ_MEDIA_IMAGES") != PackageManager.PERMISSION_GRANTED) {
                    a.requestPermissions(
                        arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_EXTERNAL_STORAGE"),
                        9402
                    )
                }
            } else {
                if (a.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED ||
                    a.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    a.requestPermissions(
                        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                        9402
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun normalizeSafUriKey(uri: Uri): String = uri.toString()

    private fun normalizeSafUriKey(uriStr: String): String =
        try {
            Uri.parse(uriStr).toString()
        } catch (_: Throwable) {
            uriStr
        }

    /** Returns true if held, false if confirmed not held, or null if inspection failed. */
    private fun hasPersistedReadGrant(resolver: ContentResolver, uri: Uri): Boolean? {
        return try {
            val perms = resolver.persistedUriPermissions
            for (p in perms) {
                if (p.isReadPermission && p.uri == uri) return true
            }
            false
        } catch (_: Throwable) {
            null
        }
    }

    /** Must be called while holding safGrantLock. */
    private fun tryReleaseGrantIfUnusedLocked(appCtx: Context, uri: Uri, uriKey: String) {
        if ((activeSafGrantClaims[uriKey] ?: 0) > 0) return
        val isCurrentlyActive = synchronized(safCacheLock) {
            val curUri = getSafWallpaperUri(appCtx)
            curUri != null && normalizeSafUriKey(curUri) == uriKey
        }
        if (isCurrentlyActive) return
        try {
            appCtx.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Throwable) {
        }
    }

    /** Must be called while holding safGrantLock. */
    private fun scheduleOrReleaseOldGrantLocked(appCtx: Context, uriStr: String?, wasPersistable: Boolean) {
        if (uriStr.isNullOrEmpty() || !wasPersistable) return
        val uriKey = normalizeSafUriKey(uriStr)
        val uri = try {
            Uri.parse(uriStr)
        } catch (_: Throwable) {
            null
        } ?: return
        if ((activeSafGrantClaims[uriKey] ?: 0) > 0) {
            deferredSafReleaseUris.add(uriKey)
        } else {
            deferredSafReleaseUris.remove(uriKey)
            tryReleaseGrantIfUnusedLocked(appCtx, uri, uriKey)
        }
    }

    /** Must be called while holding safGrantLock. */
    private fun releaseSafClaimAndCleanupLocked(
        appCtx: Context,
        uri: Uri,
        uriKey: String,
        newlyAcquiredGrant: Boolean,
        publishedThisUri: Boolean
    ) {
        val prevCount = activeSafGrantClaims[uriKey] ?: 0
        val nextCount = (prevCount - 1).coerceAtLeast(0)
        if (nextCount == 0) {
            activeSafGrantClaims.remove(uriKey)
        } else {
            activeSafGrantClaims[uriKey] = nextCount
        }
        if (publishedThisUri) {
            deferredSafReleaseUris.remove(uriKey)
            return
        }
        val shouldAttemptRelease = newlyAcquiredGrant || deferredSafReleaseUris.contains(uriKey)
        if (!shouldAttemptRelease) return
        if (nextCount > 0) {
            deferredSafReleaseUris.add(uriKey)
            return
        }
        deferredSafReleaseUris.remove(uriKey)
        tryReleaseGrantIfUnusedLocked(appCtx, uri, uriKey)
    }

    @JvmStatic
    fun launchSafWallpaperPicker(activity: Activity?, onApplied: Runnable?) {
        if (activity == null || activity.isFinishing) return
        val reqGen: Long? = synchronized(safPickerLock) {
            if (pendingSafWallpaperPick != null) {
                null
            } else {
                val nextGen = ++safPickerGen
                pendingSafWallpaperPick = PendingSafWallpaperPick(WeakReference(activity), onApplied, nextGen)
                nextGen
            }
        }
        if (reqGen == null) {
            Toast.makeText(
                activity,
                "A file picker is already active. Please close it first.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("image/jpeg", "image/png", "image/webp")
                )
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            activity.startActivityForResult(intent, REQ_SAF_WALLPAPER)
        } catch (_: Throwable) {
            synchronized(safPickerLock) {
                if (pendingSafWallpaperPick?.requestGen == reqGen) {
                    pendingSafWallpaperPick = null
                }
            }
            Toast.makeText(
                activity,
                I18n.resourceString(activity, R.string.text_no_system_file_picker_available_on_this),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    @JvmStatic
    fun getSafWallpaperUri(c: Context?): String? {
        if (c == null) return null
        return prefs(c).getString(KEY_SAF_WALLPAPER_URI, null)?.takeIf { it.isNotBlank() }
    }

    @JvmStatic
    fun hasSafWallpaper(c: Context?): Boolean = getSafWallpaperUri(c) != null

    @JvmStatic
    fun clearSafWallpaper(c: Context?) {
        if (c == null) return
        val appCtx = c.applicationContext
        var oldUriStr: String? = null
        var oldWasPersistable = false
        synchronized(safGrantLock) {
            synchronized(safPickerLock) {
                safPickerGen++
                // Keep pendingSafWallpaperPick intact until Android delivers the outstanding
                // REQ_SAF_WALLPAPER callback so a delayed result is consumed as stale before
                // another picker can reuse the request code.
                synchronized(safCacheLock) {
                    oldUriStr = getSafWallpaperUri(appCtx)
                    oldWasPersistable = prefs(appCtx).getBoolean(KEY_SAF_WALLPAPER_PERSISTABLE, false)
                    prefs(appCtx).edit()
                        .remove(KEY_SAF_WALLPAPER_URI)
                        .remove(KEY_SAF_WALLPAPER_PERSISTABLE)
                        .apply()
                    safGen.incrementAndGet()
                    cachedSafWall = null
                    cachedSafWallUri = null
                }
            }
            scheduleOrReleaseOldGrantLocked(appCtx, oldUriStr, oldWasPersistable)
        }
        notifyActiveLauncherWallpaperUpdated(appCtx, SCOPE_CLASSIC)
        notifyActiveLauncherWallpaperUpdated(appCtx, SCOPE_SCENE)
    }

    @JvmStatic
    fun getSafWallpaperBitmap(c: Context?, maxW: Int, maxH: Int): Bitmap? {
        if (c == null) return null
        val uriStr = getSafWallpaperUri(c) ?: return null
        val startGen: Long
        synchronized(safCacheLock) {
            val cached = cachedSafWall
            if (cached != null && !cached.isRecycled && cachedSafWallUri == uriStr) {
                return cached
            }
            startGen = safGen.get()
        }
        val decoded = try {
            val uri = Uri.parse(uriStr)
            decodeImageOrIcoFromUri(c, uri, maxW, maxH)
        } catch (_: SecurityException) {
            // Permission revoked or USB disconnected; fall back cleanly to default wallpaper
            null
        } catch (_: Throwable) {
            null
        }

        if (decoded == null) return null

        synchronized(safCacheLock) {
            val curUri = getSafWallpaperUri(c)
            if (safGen.get() == startGen && curUri == uriStr) {
                cachedSafWall = decoded
                cachedSafWallUri = uriStr
                return decoded
            } else {
                if (!decoded.isRecycled) {
                    try { decoded.recycle() } catch (_: Throwable) {}
                }
                val cached = cachedSafWall
                if (cached != null && !cached.isRecycled && curUri != null && cachedSafWallUri == curUri) {
                    return cached
                }
                return null
            }
        }
    }

    @JvmStatic
    fun onActivityResult(reqCode: Int, resCode: Int, data: Intent?): Boolean {
        if (reqCode == REQ_SAF_WALLPAPER) {
            val pick: PendingSafWallpaperPick
            val reqGen: Long
            val isCurrentGen: Boolean
            synchronized(safPickerLock) {
                val cur = pendingSafWallpaperPick ?: return true
                pendingSafWallpaperPick = null
                pick = cur
                reqGen = cur.requestGen
                isCurrentGen = (cur.requestGen == safPickerGen)
            }
            if (!isCurrentGen) {
                return true
            }
            val act = pick.activityRef.get()
            val uri = data?.data
            if (act == null || resCode != Activity.RESULT_OK || uri == null) {
                return true
            }
            val appCtx = act.applicationContext
            val uriStr = uri.toString()
            val uriKey = normalizeSafUriKey(uri)
            var persistableGranted = false
            var newlyAcquiredGrant = false
            var startGen = 0L
            synchronized(safGrantLock) {
                val stillCurrentBeforeTake = synchronized(safPickerLock) { safPickerGen == reqGen }
                if (!stillCurrentBeforeTake) {
                    return true
                }
                val alreadyHeld = hasPersistedReadGrant(appCtx.contentResolver, uri)
                try {
                    appCtx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    persistableGranted = true
                    newlyAcquiredGrant = (alreadyHeld == false)
                } catch (_: SecurityException) {
                    // Provider does not support persistable permissions; still allow current-session display
                } catch (_: Throwable) {
                }
                val claimed = synchronized(safPickerLock) {
                    if (safPickerGen != reqGen) {
                        false
                    } else {
                        synchronized(safCacheLock) {
                            startGen = safGen.incrementAndGet()
                        }
                        true
                    }
                }
                if (!claimed) {
                    if (newlyAcquiredGrant) {
                        if ((activeSafGrantClaims[uriKey] ?: 0) > 0) {
                            deferredSafReleaseUris.add(uriKey)
                        } else {
                            deferredSafReleaseUris.remove(uriKey)
                            tryReleaseGrantIfUnusedLocked(appCtx, uri, uriKey)
                        }
                    }
                    return true
                }
                activeSafGrantClaims[uriKey] = (activeSafGrantClaims[uriKey] ?: 0) + 1
            }
            try {
                Thread({
                    var bmp: Bitmap? = null
                    var published = false
                    var unpublishedBmpToRecycle: Bitmap? = null
                    var claimReleased = false
                    try {
                        bmp = try {
                            decodeImageOrIcoFromUri(appCtx, uri, 1280, 720)
                        } catch (_: Throwable) {
                            null
                        }
                        var oldUriStr: String? = null
                        var oldWasPersistable = false
                        synchronized(safGrantLock) {
                            if (bmp != null) {
                                synchronized(safPickerLock) {
                                    synchronized(safCacheLock) {
                                        if (safGen.get() == startGen && safPickerGen == reqGen) {
                                            oldUriStr = getSafWallpaperUri(appCtx)
                                            oldWasPersistable = prefs(appCtx).getBoolean(KEY_SAF_WALLPAPER_PERSISTABLE, false)
                                            cachedSafWall = bmp
                                            cachedSafWallUri = uriStr
                                            prefs(appCtx).edit()
                                                .putString(KEY_SAF_WALLPAPER_URI, uriStr)
                                                .putBoolean(KEY_SAF_WALLPAPER_PERSISTABLE, persistableGranted)
                                                .apply()
                                            published = true
                                        } else {
                                            unpublishedBmpToRecycle = bmp
                                        }
                                    }
                                }
                            }
                            claimReleased = true
                            releaseSafClaimAndCleanupLocked(
                                appCtx = appCtx,
                                uri = uri,
                                uriKey = uriKey,
                                newlyAcquiredGrant = newlyAcquiredGrant,
                                publishedThisUri = published
                            )
                            if (published && !oldUriStr.isNullOrEmpty() &&
                                normalizeSafUriKey(oldUriStr!!) != uriKey
                            ) {
                                scheduleOrReleaseOldGrantLocked(appCtx, oldUriStr, oldWasPersistable)
                            }
                        }
                    } finally {
                        if (!claimReleased) {
                            synchronized(safGrantLock) {
                                releaseSafClaimAndCleanupLocked(
                                    appCtx = appCtx,
                                    uri = uri,
                                    uriKey = uriKey,
                                    newlyAcquiredGrant = newlyAcquiredGrant,
                                    publishedThisUri = published
                                )
                            }
                        }
                        val toRecycle = unpublishedBmpToRecycle
                        if (toRecycle != null && !toRecycle.isRecycled) {
                            try { toRecycle.recycle() } catch (_: Throwable) {}
                        }
                    }
                    val decodeFailed = (bmp == null)
                    val didPublish = published
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                        if (didPublish) {
                            if (!persistableGranted) {
                                Toast.makeText(
                                    act,
                                    "Wallpaper applied for this session (provider does not allow persistent access).",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                Toast.makeText(act, "Wallpaper updated", Toast.LENGTH_SHORT).show()
                            }
                            pick.onApplied?.run()
                        } else if (decodeFailed) {
                            Toast.makeText(
                                act,
                                I18n.resourceString(act, R.string.text_could_not_load_selected_image),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }, "decode-saf-wallpaper").start()
            } catch (_: Throwable) {
                synchronized(safGrantLock) {
                    releaseSafClaimAndCleanupLocked(
                        appCtx = appCtx,
                        uri = uri,
                        uriKey = uriKey,
                        newlyAcquiredGrant = newlyAcquiredGrant,
                        publishedThisUri = false
                    )
                }
            }
            return true
        }
        if (reqCode != REQ_SYSTEM_FILE_PICKER) return false
        val pick = pendingSystemPick
        pendingSystemPick = null
        val uri = data?.data
        val act = pick?.activityRef?.get()
        if (pick == null || act == null || resCode != Activity.RESULT_OK || uri == null) {
            return true
        }
        Thread({
            val b = decodeImageOrIcoFromUri(act, uri, pick.maxW, pick.maxH)
            act.runOnUiThread {
                if (b != null) {
                    pick.callback.onImagePicked(b)
                } else {
                    Toast.makeText(
                        act,
                        I18n.resourceString(act, R.string.text_could_not_load_selected_image),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }, "decode-uri").start()
        return true
    }

    @JvmStatic
    fun showImageFilePicker(
        activity: Activity?,
        title: String,
        allowIco: Boolean,
        maxW: Int,
        maxH: Int,
        resetLabel: String?,
        onReset: Runnable?,
        callback: ImagePickedCallback
    ) {
        if (activity == null || activity.isFinishing) return
        ensureStoragePermissions(activity)
        showDirectoryBrowser(activity, title, null, allowIco, maxW, maxH, resetLabel, onReset, callback)
    }

    private fun getStorageRoots(c: Context): Map<String, File> {
        val roots = LinkedHashMap<String, File>()
        var ext: File? = Environment.getExternalStorageDirectory()
        if (ext == null || !ext.exists()) {
            ext = File("/storage/emulated/0")
        }
        if (!ext.exists()) {
            ext = File("/sdcard")
        }
        if (ext.exists()) {
            val dl = File(ext, "Download")
            if (dl.exists() && dl.isDirectory) {
                roots["\uD83D\uDCE5  ${I18n.resourceString(c, R.string.text_download)} (${dl.absolutePath})"] = dl
            }
            val pics = File(ext, "Pictures")
            if (pics.exists() && pics.isDirectory) {
                roots["\uD83D\uDDBC\uFE0F  ${I18n.resourceString(c, R.string.text_pictures)} (${pics.absolutePath})"] = pics
            }
            val dcim = File(ext, "DCIM")
            if (dcim.exists() && dcim.isDirectory) {
                roots["📷  DCIM (${dcim.absolutePath})"] = dcim
            }
            roots["\uD83D\uDCBE  ${I18n.resourceString(c, R.string.text_internal_storage)} (${ext.absolutePath})"] = ext
        }
        val mountParents = arrayOf("/storage", "/mnt/media_rw", "/mnt/usb", "/mnt/usb_storage")
        for (mp in mountParents) {
            val parent = File(mp)
            val children = parent.listFiles() ?: continue
            for (ch in children) {
                val n = ch.name
                if ("emulated" == n || "self" == n || "enc_emulated" == n) continue
                if (ch.isDirectory && ch.canRead()) {
                    roots["\uD83D\uDD0C  ${I18n.resourceString(c, R.string.text_usb_storage)} (${ch.absolutePath})"] = ch
                }
            }
        }
        return roots
    }

    private fun matchesImageExtension(name: String, allowIco: Boolean): Boolean {
        val low = name.lowercase(Locale.US)
        if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png")) return true
        return allowIco && low.endsWith(".ico")
    }

    private fun showDirectoryBrowser(
        activity: Activity,
        title: String,
        currentDir: File?,
        allowIco: Boolean,
        maxW: Int,
        maxH: Int,
        resetLabel: String?,
        onReset: Runnable?,
        callback: ImagePickedCallback
    ) {
        if (activity.isFinishing) return

        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()

        if (currentDir == null) {
            if (resetLabel != null && onReset != null) {
                labels.add("↺  $resetLabel")
                actions.add(onReset)
            }
            val roots = getStorageRoots(activity)
            for ((k, dir) in roots) {
                labels.add(k)
                actions.add(Runnable {
                    showDirectoryBrowser(activity, title, dir, allowIco, maxW, maxH, resetLabel, onReset, callback)
                })
            }
            labels.add("📂  ${I18n.resourceString(activity, R.string.text_open_system_file_picker)}")
            actions.add(Runnable {
                try {
                    pendingSystemPick = PendingSystemPick(activity, allowIco, maxW, maxH, callback)
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "image/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                    activity.startActivityForResult(
                        Intent.createChooser(intent, title),
                        REQ_SYSTEM_FILE_PICKER
                    )
                } catch (_: Throwable) {
                    pendingSystemPick = null
                    Toast.makeText(
                        activity,
                        I18n.resourceString(activity, R.string.text_no_system_file_picker_available_on_this),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            })
            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                labels.add("🔓  ${I18n.resourceString(activity, R.string.text_grant_all_files_access)}")
                actions.add(Runnable {
                    try {
                        val i = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(i)
                    } catch (_: Throwable) {
                        try {
                            activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Throwable) {
                        }
                    }
                })
            }
        } else {
            labels.add("⬆️  .. (${I18n.resourceString(activity, R.string.text_back_to_folders)})")
            actions.add(Runnable {
                val parent = currentDir.parentFile
                if (parent != null && parent.canRead() &&
                    currentDir.absolutePath != "/storage/emulated/0" &&
                    currentDir.absolutePath != "/sdcard"
                ) {
                    showDirectoryBrowser(activity, title, parent, allowIco, maxW, maxH, resetLabel, onReset, callback)
                } else {
                    showDirectoryBrowser(activity, title, null, allowIco, maxW, maxH, resetLabel, onReset, callback)
                }
            })

            val files = currentDir.listFiles()
            if (files != null && files.isNotEmpty()) {
                val dirs = ArrayList<File>()
                val imgs = ArrayList<File>()
                for (f in files) {
                    if (f.name.startsWith(".")) continue
                    if (f.isDirectory) {
                        dirs.add(f)
                    } else if (f.isFile && matchesImageExtension(f.name, allowIco)) {
                        imgs.add(f)
                    }
                }
                dirs.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
                imgs.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }

                for (d in dirs) {
                    labels.add("📁  ${d.name}")
                    actions.add(Runnable {
                        showDirectoryBrowser(activity, title, d, allowIco, maxW, maxH, resetLabel, onReset, callback)
                    })
                }
                for (img in imgs) {
                    val kb = maxOf(1L, img.length() / 1024L)
                    labels.add("🖼️  ${img.name}  ($kb KB)")
                    actions.add(Runnable {
                        Thread({
                            val decoded = decodeImageOrIco(img, maxW, maxH)
                            activity.runOnUiThread {
                                if (decoded != null) {
                                    callback.onImagePicked(decoded)
                                } else {
                                    Toast.makeText(
                                        activity,
                                        I18n.resourceString(activity, R.string.text_could_not_decode_image_file),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }, "decode-file").start()
                    })
                }
            }
            if (labels.size == 1) {
                val exts = if (allowIco) ".jpg, .jpeg, .png, .ico" else ".jpg, .jpeg, .png"
                labels.add("ℹ️  ${I18n.resourceString(activity, R.string.folder_no_image_files, exts)}")
                actions.add(Runnable {
                    showDirectoryBrowser(activity, title, currentDir, allowIco, maxW, maxH, resetLabel, onReset, callback)
                })
            }
        }

        val dlgTitle = if (currentDir == null) {
            "$title (${if (allowIco) "JPG, PNG, ICO" else "JPG, PNG"})"
        } else {
            currentDir.absolutePath
        }

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(dlgTitle)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which in actions.indices) {
                    actions[which].run()
                }
            }
            .setNegativeButton(I18n.resourceString(activity, R.string.text_cancel), null)
            .show()
    }

    @JvmStatic
    fun showFolderPicker(
        activity: Activity?,
        scope: String?,
        title: String,
        callback: SimpleFolderPickedCallback?
    ) {
        showFolderPicker(activity, title) { folder, _ ->
            setWallpaperShuffleFolder(activity, scope, folder.absolutePath)
            callback?.onFolderSelected(folder)
        }
    }

    @JvmStatic
    fun showFolderPicker(
        activity: Activity?,
        title: String,
        callback: FolderPickedCallback
    ) {
        if (activity == null || activity.isFinishing) return
        ensureStoragePermissions(activity)
        showFolderBrowser(activity, title, null, callback)
    }

    private fun showFolderBrowser(
        activity: Activity,
        title: String,
        currentDir: File?,
        callback: FolderPickedCallback
    ) {
        if (activity.isFinishing) return

        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()

        if (currentDir == null) {
            val roots = getStorageRoots(activity)
            for ((k, dir) in roots) {
                labels.add(k)
                actions.add(Runnable { showFolderBrowser(activity, title, dir, callback) })
            }
            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                labels.add("🔓  ${I18n.resourceString(activity, R.string.text_grant_all_files_access)}")
                actions.add(Runnable {
                    try {
                        val i = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(i)
                    } catch (_: Throwable) {
                        try {
                            activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Throwable) {
                        }
                    }
                })
            }
        } else {
            val imgCount = countImagesInFolder(currentDir)
            if (imgCount > 0) {
                labels.add("✓  ${I18n.resourceString(activity, R.string.folder_select_shuffle_count, imgCount)}")
                actions.add(Runnable { callback.onFolderPicked(currentDir, imgCount) })
            } else {
                labels.add("ℹ️  ${I18n.resourceString(activity, R.string.text_no_images_in_this_folder_open_a_subfolde)}")
                actions.add(Runnable { showFolderBrowser(activity, title, currentDir, callback) })
            }

            labels.add("⬆️  .. (${I18n.resourceString(activity, R.string.text_back_to_parent_folder)})")
            actions.add(Runnable {
                val parent = currentDir.parentFile
                if (parent != null && parent.canRead() &&
                    currentDir.absolutePath != "/storage/emulated/0" &&
                    currentDir.absolutePath != "/sdcard"
                ) {
                    showFolderBrowser(activity, title, parent, callback)
                } else {
                    showFolderBrowser(activity, title, null, callback)
                }
            })

            val files = currentDir.listFiles()
            if (files != null && files.isNotEmpty()) {
                val dirs = ArrayList<File>()
                for (f in files) {
                    if (!f.name.startsWith(".") && f.isDirectory) {
                        dirs.add(f)
                    }
                }
                dirs.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
                for (d in dirs) {
                    val subCount = countImagesInFolder(d)
                    val badge = if (subCount > 0) {
                        "  ($subCount ${I18n.resourceString(activity, R.string.text_images)})"
                    } else {
                        ""
                    }
                    labels.add("📁  ${d.name}$badge")
                    actions.add(Runnable { showFolderBrowser(activity, title, d, callback) })
                }
            }
        }

        val dlgTitle = currentDir?.absolutePath ?: title

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(dlgTitle)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which in actions.indices) {
                    actions[which].run()
                }
            }
            .setNegativeButton(I18n.resourceString(activity, R.string.text_cancel), null)
            .show()
    }

    // ---------------------------------------------------------------- Settings Backup & Restore

    const val SETTINGS_BACKUP_FILENAME = "tvos-launcher-settings.json"

    private val KNOWN_PREF_NAMES = arrayOf(
        "settings", "setup", "profiles", "home", "home_default",
        "app_custom_names", "button_mapper", "control_panel",
        "weather", "suggestions", "inputs", "clicks",
        "media_watch", "cleanyourtv", "cleanyourtv_prefs", "local_adb", "present",
        "custom_media", "app_updater", "screensaver"
    )

    private fun resolveDownloadFolder(): File {
        var dl: File? = null
        try {
            dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        } catch (_: Throwable) {
        }
        if (dl == null) {
            var ext: File? = Environment.getExternalStorageDirectory()
            if (ext == null || !ext.exists()) {
                ext = File("/storage/emulated/0")
            }
            if (!ext.exists()) {
                ext = File("/sdcard")
            }
            dl = File(ext, "Download")
        }
        if (!dl.exists()) {
            dl.mkdirs()
        }
        return dl
    }

    @JvmStatic
    @Throws(Exception::class)
    fun buildSettingsBackupJson(c: Context): String {
        val root = JSONObject().apply {
            put("format", "tvos-launcher-backup")
            put("version", 1)
            put("timestamp", System.currentTimeMillis())
        }

        val prefNames = LinkedHashSet<String>().apply { addAll(KNOWN_PREF_NAMES) }
        try {
            val spDir = File(c.applicationInfo.dataDir, "shared_prefs")
            val files = spDir.listFiles()
            if (files != null) {
                for (f in files) {
                    val n = f.name
                    if (n.endsWith(".xml")) {
                        prefNames.add(n.substring(0, n.length - 4))
                    }
                }
            }
        } catch (_: Throwable) {
        }

        val prefsObj = JSONObject()
        for (pName in prefNames) {
            if (pName.isEmpty()) continue
            val sp = c.getSharedPreferences(pName, Context.MODE_PRIVATE)
            val all = sp.all
            if (all.isNullOrEmpty()) continue

            val entriesObj = JSONObject()
            for ((k, v) in all) {
                if (v == null) continue
                val item = JSONObject()
                when (v) {
                    is Boolean -> {
                        item.put("t", "bool")
                        item.put("v", v)
                    }
                    is Int -> {
                        item.put("t", "int")
                        item.put("v", v)
                    }
                    is Long -> {
                        item.put("t", "long")
                        item.put("v", v)
                    }
                    is Float -> {
                        item.put("t", "float")
                        item.put("v", v.toDouble())
                    }
                    is String -> {
                        item.put("t", "string")
                        item.put("v", v)
                    }
                    is Set<*> -> {
                        item.put("t", "set")
                        val arr = JSONArray()
                        for (elem in v) {
                            if (elem != null) arr.put(elem.toString())
                        }
                        item.put("v", arr)
                    }
                    else -> continue
                }
                entriesObj.put(k, item)
            }
            if (entriesObj.length() > 0) {
                prefsObj.put(pName, entriesObj)
            }
        }
        root.put("prefs", prefsObj)
        return root.toString(2)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun applySettingsBackupJson(c: Context, jsonText: String?): Boolean {
        if (jsonText.isNullOrBlank()) return false
        val root = JSONObject(jsonText)
        val prefsObj = root.optJSONObject("prefs") ?: return false

        val prefKeys = prefsObj.keys()
        var restoredFiles = 0
        while (prefKeys.hasNext()) {
            val pName = prefKeys.next()
            val entriesObj = prefsObj.optJSONObject(pName) ?: continue

            val ed = c.getSharedPreferences(pName, Context.MODE_PRIVATE).edit()
            ed.clear()
            val entryKeys = entriesObj.keys()
            while (entryKeys.hasNext()) {
                val k = entryKeys.next()
                val item = entriesObj.optJSONObject(k) ?: continue
                when (item.optString("t", "")) {
                    "bool" -> ed.putBoolean(k, item.optBoolean("v", false))
                    "int" -> ed.putInt(k, item.optInt("v", 0))
                    "long" -> ed.putLong(k, item.optLong("v", 0L))
                    "float" -> ed.putFloat(k, item.optDouble("v", 0.0).toFloat())
                    "string" -> ed.putString(k, item.optString("v", ""))
                    "set" -> {
                        val arr = item.optJSONArray("v")
                        val set = LinkedHashSet<String>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                set.add(arr.optString(i, ""))
                            }
                        }
                        ed.putStringSet(k, set)
                    }
                }
            }
            ed.commit()
            restoredFiles++
        }
        I18n.resetCache()
        notifyPowerServiceVolumeHoldFix()
        return restoredFiles > 0
    }

    @JvmStatic
    fun backupSettingsToDownload(activity: Activity?, onDone: Runnable?) {
        if (activity == null || activity.isFinishing) return
        ensureStoragePermissions(activity)
        Thread({
            val dlDir = resolveDownloadFolder()
            val outFile = File(dlDir, SETTINGS_BACKUP_FILENAME)
            var ok = false
            var errMsg: String? = null
            try {
                val json = buildSettingsBackupJson(activity)
                val bytes = json.toByteArray(StandardCharsets.UTF_8)
                try {
                    if (!dlDir.exists()) dlDir.mkdirs()
                    FileOutputStream(outFile, false).use { fos ->
                        fos.write(bytes)
                        fos.flush()
                    }
                    ok = outFile.exists() && outFile.length() > 0L
                } catch (writeErr: Throwable) {
                    errMsg = writeErr.message
                    if (Build.VERSION.SDK_INT >= 29) {
                        try {
                            val cr: ContentResolver = activity.contentResolver
                            try {
                                cr.delete(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                                    arrayOf(SETTINGS_BACKUP_FILENAME)
                                )
                            } catch (_: Throwable) {
                            }
                            val cv = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, SETTINGS_BACKUP_FILENAME)
                                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            }
                            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                            if (uri != null) {
                                cr.openOutputStream(uri, "w")?.use { os ->
                                    os.write(bytes)
                                    os.flush()
                                    ok = true
                                }
                            }
                        } catch (msErr: Throwable) {
                            errMsg = msErr.message
                        }
                    }
                }
            } catch (e: Throwable) {
                errMsg = e.message
            }

            val success = ok
            val finalPath = "Download/$SETTINGS_BACKUP_FILENAME\n(${outFile.absolutePath})"
            val finalErr = errMsg
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                onDone?.run()
                if (success) {
                    AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(I18n.resourceString(activity, R.string.text_settings_backed_up))
                        .setMessage(
                            I18n.resourceString(
                                activity,
                                R.string.message_your_current_tvos_launcher_settings_have_been_sa,
                                finalPath
                            )
                        )
                        .setPositiveButton(I18n.resourceString(activity, R.string.text_ok), null)
                        .show()
                } else {
                    AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(I18n.resourceString(activity, R.string.text_backup_failed))
                        .setMessage(
                            I18n.resourceString(
                                activity,
                                R.string.settings_backup_write_failed,
                                if (finalErr != null) "\n\n$finalErr" else "",
                                SETTINGS_BACKUP_FILENAME
                            )
                        )
                        .setPositiveButton(I18n.resourceString(activity, R.string.text_grant_storage_access)) { _, _ ->
                            if (Build.VERSION.SDK_INT >= 30) {
                                try {
                                    activity.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:${activity.packageName}")
                                        )
                                    )
                                    return@setPositiveButton
                                } catch (_: Throwable) {
                                }
                            }
                            ensureStoragePermissions(activity)
                        }
                        .setNegativeButton(I18n.resourceString(activity, R.string.text_cancel), null)
                        .show()
                }
            }
        }, "settings-backup").start()
    }

    @JvmStatic
    fun showRestoreSettingsPicker(activity: Activity?, onRestored: Runnable?) {
        if (activity == null || activity.isFinishing) return
        ensureStoragePermissions(activity)
        showRestoreFolderBrowser(activity, null, onRestored)
    }

    private fun showRestoreFolderBrowser(activity: Activity, currentDir: File?, onRestored: Runnable?) {
        if (activity.isFinishing) return

        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()

        if (currentDir == null) {
            val dl = resolveDownloadFolder()
            val defaultBackup = File(dl, SETTINGS_BACKUP_FILENAME)
            if (defaultBackup.exists() && defaultBackup.isFile) {
                labels.add("⚡  ${I18n.resourceString(activity, R.string.settings_restore_from_download, SETTINGS_BACKUP_FILENAME)}")
                actions.add(Runnable { restoreSettingsFromFile(activity, defaultBackup, onRestored) })
            }
            val roots = getStorageRoots(activity)
            for ((k, dir) in roots) {
                labels.add(k)
                actions.add(Runnable { showRestoreFolderBrowser(activity, dir, onRestored) })
            }
            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                labels.add("🔓  ${I18n.resourceString(activity, R.string.text_grant_all_files_access)}")
                actions.add(Runnable {
                    try {
                        val i = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(i)
                    } catch (_: Throwable) {
                        try {
                            activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Throwable) {
                        }
                    }
                })
            }
        } else {
            val defaultInFolder = File(currentDir, SETTINGS_BACKUP_FILENAME)
            if (defaultInFolder.exists() && defaultInFolder.isFile) {
                labels.add("✓  ${I18n.resourceString(activity, R.string.settings_restore_from_folder, SETTINGS_BACKUP_FILENAME)}")
                actions.add(Runnable { restoreSettingsFromFile(activity, defaultInFolder, onRestored) })
            }

            labels.add("⬆️  .. (${I18n.resourceString(activity, R.string.text_back_to_parent_folder)})")
            actions.add(Runnable {
                val parent = currentDir.parentFile
                if (parent != null && parent.canRead() &&
                    currentDir.absolutePath != "/storage/emulated/0" &&
                    currentDir.absolutePath != "/sdcard"
                ) {
                    showRestoreFolderBrowser(activity, parent, onRestored)
                } else {
                    showRestoreFolderBrowser(activity, null, onRestored)
                }
            })

            val files = currentDir.listFiles()
            if (files != null && files.isNotEmpty()) {
                val dirs = ArrayList<File>()
                val jsons = ArrayList<File>()
                for (f in files) {
                    if (f.name.startsWith(".")) continue
                    if (f.isDirectory) {
                        dirs.add(f)
                    } else if (f.isFile && f.name.lowercase(Locale.US).endsWith(".json")) {
                        jsons.add(f)
                    }
                }
                dirs.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
                jsons.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }

                for (jf in jsons) {
                    val kb = maxOf(1L, jf.length() / 1024L)
                    labels.add("📄  ${jf.name}  ($kb KB)")
                    actions.add(Runnable { restoreSettingsFromFile(activity, jf, onRestored) })
                }
                for (d in dirs) {
                    val subBackup = File(d, SETTINGS_BACKUP_FILENAME)
                    val badge = if (subBackup.exists() && subBackup.isFile) {
                        "  ($SETTINGS_BACKUP_FILENAME)"
                    } else {
                        ""
                    }
                    labels.add("📁  ${d.name}$badge")
                    actions.add(Runnable { showRestoreFolderBrowser(activity, d, onRestored) })
                }
            }
            if (labels.size == 1) {
                labels.add("ℹ️  ${I18n.resourceString(activity, R.string.text_no_settings_backup_json_found_in_this_fo)}")
                actions.add(Runnable { showRestoreFolderBrowser(activity, currentDir, onRestored) })
            }
        }

        val dlgTitle = currentDir?.absolutePath
            ?: I18n.resourceString(activity, R.string.text_choose_folder_to_restore_settings)

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(dlgTitle)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which in actions.indices) {
                    actions[which].run()
                }
            }
            .setNegativeButton(I18n.resourceString(activity, R.string.text_cancel), null)
            .show()
    }

    private fun restoreSettingsFromFile(activity: Activity, file: File, onRestored: Runnable?) {
        Thread({
            var ok = false
            var errMsg: String? = null
            try {
                val bytes = FileInputStream(file).use { fis -> readAllBytes(fis) }
                val json = String(bytes, StandardCharsets.UTF_8)
                ok = applySettingsBackupJson(activity, json)
            } catch (e: Throwable) {
                errMsg = e.message
            }
            val success = ok
            val finalErr = errMsg
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                if (success) {
                    PinnedAppsManager.invalidateCache()
                    onRestored?.run()
                    AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(I18n.resourceString(activity, R.string.text_settings_restored))
                        .setMessage(
                            I18n.resourceString(
                                activity,
                                R.string.settings_restored_from_path,
                                file.absolutePath
                            )
                        )
                        .setPositiveButton(I18n.resourceString(activity, R.string.text_ok)) { _, _ -> activity.recreate() }
                        .setOnCancelListener { activity.recreate() }
                        .show()
                } else {
                    AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(I18n.resourceString(activity, R.string.text_restore_failed))
                        .setMessage(
                            I18n.resourceString(
                                activity,
                                R.string.settings_restore_failed_from_path,
                                file.absolutePath + (if (finalErr != null) "\n\n$finalErr" else "")
                            )
                        )
                        .setPositiveButton(I18n.resourceString(activity, R.string.text_ok), null)
                        .show()
                }
            }
        }, "settings-restore").start()
    }

    /** Drops cached static bitmap references on memory trim so GC can reclaim them when backgrounded. */
    @JvmStatic
    fun clearTransientCaches() {
        synchronized(ICON_CACHE) { ICON_CACHE.evictAll() }
        synchronized(cachedSceneWalls) {
            cachedSceneWalls.clear()
            cachedSceneWallTs.clear()
        }
        synchronized(cachedSceneFgs) {
            cachedSceneFgs.clear()
            cachedSceneFgTs.clear()
        }
        synchronized(cachedClassicWalls) {
            cachedClassicWalls.clear()
            cachedClassicWallTsMap.clear()
        }
        cachedClassicWall = null
        cachedClassicWallTs = -1L
        cachedLockWall = null
        cachedLockWallTs = -1L
        synchronized(safCacheLock) {
            safGen.incrementAndGet()
            cachedSafWall = null
            cachedSafWallUri = null
        }
        synchronized(redditBmpMap) { redditBmpMap.clear() }
        synchronized(folderCurrentBmpMap) { folderCurrentBmpMap.clear() }
    }
}