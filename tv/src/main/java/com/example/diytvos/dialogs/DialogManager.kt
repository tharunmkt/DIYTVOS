package com.example.diytvos.dialogs

import com.example.diytvos.HighContrastFocus
import com.example.diytvos.PinnedAppsManager
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.diytvos.ControlPanelOverlay
import com.example.diytvos.CustomMedia
import com.example.diytvos.Glyphs
import com.example.diytvos.I18n
import com.example.diytvos.Inputs
import com.example.diytvos.LiquidGlass
import com.example.diytvos.MainActivity
import com.example.diytvos.Profiles
import com.example.diytvos.R
import com.example.diytvos.Scenes
import com.example.diytvos.SearchPanel
import com.example.diytvos.Ui
import com.example.diytvos.Weather
import com.example.diytvos.WeatherView
import java.util.ArrayList

/**
 * Coordinator for MainActivity overlays, dialogs, quick settings panels,
 * contextual popups, and profile pickers.
 */
class DialogManager(private val activity: MainActivity) {

    internal var pickerLayer: FrameLayout? = null
    internal var pickerCells: List<View>? = null
    internal var pickerCols: Int = 0
    internal var menuLayer: FrameLayout? = null
    internal var popoverReturn: View? = null
    internal var weatherOpen: Boolean = false
    internal var hiddenUnderOverlay: MutableList<View>? = null
    internal var search: SearchPanel? = null
    internal var backDownAt: Long = 0L
    internal var backFired: Boolean = false
    internal var replayingBack: Boolean = false

    fun isAnyOverlayShowing(): Boolean {
        return pickerLayer != null || menuLayer != null || search != null
    }

    fun dismissAllOverlays() {
        closeMenu()
        dropPicker()
    }

    // ---------------------------------------------------------------- Control Center

    fun showControlCenter() {
        ControlPanelOverlay.dismiss()
        dropPicker()
        activity.stopSway(null)
        popoverReturn = if (Scenes.isScenesLook(activity)) activity.sceneHome?.moonBtn ?: activity.ccButton else activity.ccButton
        val layer = FrameLayout(activity)
        layer.isClickable = true
        layer.clipChildren = true
        val blurryBg = ControlPanelOverlay.isBlurryBgMode(activity)
        if (blurryBg) {
            addBlurredBackdrop(layer, 0x80000000.toInt())
        } else {
            val dim = View(activity)
            dim.setBackgroundColor(0x38000000)
            layer.addView(dim, activity.match())
        }

        val cells = ArrayList<View>()
        val panel = ControlPanelOverlay.buildControlPanelView(
            activity,
            activity.screenW,
            activity.screenH,
            activity.unit,
            activity.glassSource,
            cells,
            Runnable {
                closeProfilePicker()
                ControlPanelOverlay.openInputs(activity) { showInputs(popoverReturn ?: activity.ccButton) }
            },
            Runnable {
                dropPicker()
                pickerLayer = null
                popoverReturn = null
                weatherOpen = false
                activity.returningFromSettings = true
                activity.startSafe(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            },
            Runnable {
                val ret = popoverReturn ?: activity.ccButton
                dropPicker()
                pickerLayer = null
                popoverReturn = null
                weatherOpen = false
                val sh = activity.sceneHome
                if (sh != null) {
                    sh.showGearSheet(ret)
                } else {
                    ControlPanelOverlay.showPersonalizationHubDialog(activity)
                }
            },
            Runnable {
                closeProfilePicker()
                showSearch(null)
            }
        )

        if (panel != null) {
            val topMargin = activity.dp(58)
            val maxH = computeControlCenterMaxHeight(
                screenH = activity.screenH,
                topMargin = topMargin,
                fallbackMaxMargin = activity.dp(100),
                fallbackMinH = activity.dp(250),
                dockGap = activity.dp(12),
                dockClearTop = activity.sceneHome?.dockClearTopPx
            )
            val plp = panel.layoutParams as? FrameLayout.LayoutParams
                ?: FrameLayout.LayoutParams(
                    activity.dp(380),
                    maxH
                )
            plp.gravity = Gravity.TOP or Gravity.END
            plp.topMargin = topMargin
            plp.rightMargin = activity.dockOuter
            plp.height = maxH
            panel.layoutParams = plp
            layer.addView(panel, plp)
        }

        activity.root.addView(layer, activity.match())
        pickerLayer = layer
        pickerCells = cells
        pickerCols = 2
        layer.alpha = 0f
        panel?.translationY = -activity.dp(10).toFloat()
        layer.animate().alpha(1f).setDuration(200).withEndAction {
            if (blurryBg) hideUnderOverlay(layer)
        }.start()
        panel?.animate()?.translationY(0f)?.setDuration(260)?.setInterpolator(MainActivity.EASE)?.start()
        if (cells.isNotEmpty()) cells[0].requestFocus()
    }

    internal fun ccTile(
        panel: FrameLayout,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        glyph: String,
        title: String?,
        status: MainActivity.Status?,
        square: Boolean,
        click: View.OnClickListener
    ): View {
        val circle = title == null
        val radius = if (circle) h / 2f else if (square) activity.dp(26).toFloat() else h / 2f
        val glass = MainActivity.LiquidGlass(radius, 0x24FFFFFF, activity.glassSource, activity.screenW, activity.screenH, activity.unit).adaptive().darker(0x59)
        glass.lens = activity.dp(7).toFloat()
        val t = LinearLayout(activity)
        t.orientation = if (square) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        t.gravity = Gravity.CENTER
        t.background = glass
        t.isFocusable = true
        t.isClickable = true
        t.setPadding(if (circle) 0 else activity.dp(16), 0, if (circle) 0 else activity.dp(14), 0)
        val gs = if (square) activity.dp(54) else if (circle) activity.dp(30) else activity.dp(28)
        val gi = ImageView(activity)
        gi.setImageBitmap(Glyphs.get(glyph, gs, if (glyph == "wifi") 0xFF0A84FF.toInt() else Color.WHITE))
        t.addView(gi, LinearLayout.LayoutParams(gs, gs))
        var sub: TextView? = null
        var titleView: TextView? = null
        if (!circle) {
            val texts = LinearLayout(activity)
            texts.orientation = LinearLayout.VERTICAL
            texts.gravity = if (square) Gravity.CENTER_HORIZONTAL else Gravity.START
            val tt = activity.text(
                ControlPanelOverlay.scaledTextUnits(activity, if (square) 13.5f else 13f),
                Ui.font(activity, "medium"),
                1f
            )
            titleView = tt
            tt.text = title
            tt.setShadowLayer(activity.dp(4).toFloat(), 0f, activity.dp(1).toFloat(), 0x99000000.toInt())
            tt.maxLines = 2
            texts.addView(tt)
            if (status != null) {
                val subTv = activity.text(
                    ControlPanelOverlay.scaledTextUnits(activity, 11.5f),
                    Ui.font(activity, "regular"),
                    0.85f
                )
                subTv.setShadowLayer(activity.dp(4).toFloat(), 0f, activity.dp(1).toFloat(), 0x99000000.toInt())
                subTv.text = status.get()
                subTv.isSingleLine = true
                subTv.ellipsize = TextUtils.TruncateAt.END
                texts.addView(subTv)
                sub = subTv
            }
            val tlp = LinearLayout.LayoutParams(
                if (square) ViewGroup.LayoutParams.WRAP_CONTENT else 0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                if (square) 0f else 1f
            )
            if (square) tlp.topMargin = activity.dp(12)
            else tlp.leftMargin = activity.dp(10)
            t.addView(texts, tlp)
        }
        val subRef = sub
        val white = GradientDrawable()
        white.cornerRadius = radius
        white.setColor(0xF7FFFFFF.toInt())
        val glyphColor = if (glyph == "wifi") 0xFF0A84FF.toInt() else Color.WHITE
        t.setOnFocusChangeListener { v, has ->
            t.background = if (has) white else glass
            HighContrastFocus.applyViewForeground(v, radius, has)
            gi.setImageBitmap(
                Glyphs.get(
                    glyph,
                    gs,
                    if (has) (if (glyph == "wifi") 0xFF0A84FF.toInt() else 0xFF111114.toInt()) else glyphColor
                )
            )
            titleView?.let { tt ->
                tt.setTextColor(if (has) 0xFF111114.toInt() else Color.WHITE)
                tt.setShadowLayer(if (has) 0f else activity.dp(4).toFloat(), 0f, if (has) 0f else activity.dp(1).toFloat(), 0x99000000.toInt())
            }
            subRef?.let { sr ->
                sr.setTextColor(if (has) 0xB3111114.toInt() else Color.WHITE)
                sr.setShadowLayer(if (has) 0f else activity.dp(4).toFloat(), 0f, if (has) 0f else activity.dp(1).toFloat(), 0x99000000.toInt())
            }
            val mf = activity.memBarFill
            val mfParent = mf?.parent as? View
            val mfGrandParent = mfParent?.parent as? View
            if (mf != null && mfParent != null && v === mfGrandParent?.parent) {
                (mfParent.background as? GradientDrawable)?.setColor(if (has) 0x33111114 else 0x40FFFFFF)
                (mf.background as? GradientDrawable)?.setColor(
                    if (has) 0xFF111114.toInt() else if (activity.memoryUsed() > 0.85f) 0xFFFF9F0A.toInt() else Color.WHITE
                )
            }
            v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f)
                .setDuration(200).setInterpolator(MainActivity.LIFT).start()
        }
        t.setOnClickListener { v ->
            click.onClick(v)
            if (subRef != null && status != null) subRef.text = status.get()
        }
        val lp = FrameLayout.LayoutParams(w, h)
        lp.leftMargin = x
        lp.topMargin = y
        panel.addView(t, lp)
        return t
    }

    // ---------------------------------------------------------------- inputs

    fun showInputs(from: View?) {
        val list = Inputs.list(activity)
        if (list.isEmpty()) {
            ControlPanelOverlay.showInputsOverlay(activity)
            return
        }
        dropPicker()
        activity.stopSway(null)
        popoverReturn = from
        val layer = FrameLayout(activity)
        layer.isClickable = true
        layer.clipChildren = false
        val shadeView = View(activity)
        shadeView.background = GradientDrawable(
            GradientDrawable.Orientation.RIGHT_LEFT,
            intArrayOf(0x99000000.toInt(), 0x40000000, 0x00000000)
        )
        layer.addView(shadeView, FrameLayout.LayoutParams(activity.screenW * 3 / 5, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))

        val col = activity.dp(141)
        val gap = activity.dp(13)
        val cap = (col - gap) / 2
        val panel = FrameLayout(activity)
        panel.clipChildren = false
        val cells = ArrayList<View>()
        val title = activity.text(
            ControlPanelOverlay.scaledTextUnits(activity, 13f),
            Ui.font(activity, "semibold"),
            0.75f
        )
        title.text = I18n.resourceString(activity, R.string.text_inputs)
        panel.addView(title, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(20)))
        val top = activity.dp(26)
        for (i in list.indices) {
            val inputItem = list[i]
            val x = (i % 2) * (col + gap)
            val y = top + (i / 2) * (cap + gap)
            cells.add(
                ccTile(
                    panel,
                    x,
                    y,
                    col,
                    cap,
                    Inputs.glyph(inputItem),
                    inputItem.label,
                    if (inputItem.disconnected) {
                        MainActivity.Status { I18n.resourceString(activity, R.string.text_not_connected_ebd8d2) }
                    } else {
                        null
                    },
                    false
                ) {
                    closeProfilePicker()
                    if (!Inputs.open(activity, inputItem)) {
                        activity.toast(I18n.resourceString(activity, R.string.message_cannot_switch_input, inputItem.label))
                    }
                }
            )
        }
        val rows = (list.size + 1) / 2
        val plp = FrameLayout.LayoutParams(
            2 * col + gap,
            top + rows * cap + (rows - 1) * gap,
            Gravity.TOP or Gravity.END
        )
        plp.topMargin = activity.dp(72)
        plp.rightMargin = activity.dockOuter
        layer.addView(panel, plp)

        activity.root.addView(layer, activity.match())
        pickerLayer = layer
        pickerCells = cells
        layer.alpha = 0f
        panel.translationY = -activity.dp(10).toFloat()
        layer.animate().alpha(1f).setDuration(200).start()
        panel.animate().translationY(0f).setDuration(260).setInterpolator(MainActivity.EASE).start()
        cells[0].requestFocus()
    }

    // ---------------------------------------------------------------- weather

    fun showWeather() {
        if (weatherOpen || !Weather.enabled(activity)) return
        dropPicker()
        activity.stopSway(null)
        weatherOpen = true
        popoverReturn = if (Scenes.isScenesLook(activity)) activity.sceneHome?.weatherBtn ?: activity.weatherCard else activity.weatherCard
        val layer = FrameLayout(activity)
        layer.isClickable = true
        addBlurredBackdrop(layer, 0x80000000.toInt())
        val full = WeatherView(activity, true, activity.unit)
        full.update(Weather.cached(activity))
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        )
        layer.addView(full, lp)
        activity.root.addView(layer, activity.match())
        pickerLayer = layer
        pickerCells = emptyList()
        layer.alpha = 0f
        full.scaleX = 0.92f
        full.scaleY = 0.92f
        layer.animate().alpha(1f).setDuration(220).withEndAction { hideUnderOverlay(layer) }.start()
        full.animate().scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(MainActivity.LIFT).start()
        Weather.refresh(activity, true) {
            full.update(Weather.cached(activity))
            activity.updateWeather()
        }
    }

    // ---------------------------------------------------------------- profiles

    fun showProfilePicker(wake: Boolean) {
        val list = Profiles.list(activity)
        if (list.isEmpty()) return
        dropPicker()
        activity.stopSway(null)
        popoverReturn = activity.avatarView
        val layer = FrameLayout(activity)
        layer.isClickable = true
        addBlurredBackdrop(layer, if (wake) 0xA6000000.toInt() else 0x80000000.toInt())

        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        val title = activity.text(
            ControlPanelOverlay.scaledTextUnits(activity, 26f),
            Ui.font(activity, "display"),
            1f
        )
        title.text = I18n.resourceString(activity, R.string.text_who_s_watching)
        box.addView(title)
        if (wake) {
            val sub = activity.text(
                ControlPanelOverlay.scaledTextUnits(activity, 14f),
                Ui.font(activity, "regular"),
                0.7f
            )
            sub.text = I18n.resourceString(activity, R.string.text_welcome_back)
            val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            slp.topMargin = activity.dp(4)
            box.addView(sub, slp)
        }

        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        row.clipChildren = false
        val sz = activity.dp(112)
        val gap = activity.dp(28)
        val cur = Profiles.current(activity)
        var focusMe: View? = null
        val cells = ArrayList<View>()
        for (p in list) {
            val cell = LinearLayout(activity)
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.clipChildren = false

            val av = ImageView(activity)
            av.setImageBitmap(Profiles.avatar(activity, p, sz))
            av.isFocusable = true
            av.isClickable = true
            av.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setOval(0, 0, v.width, v.height)
                }
            }
            av.clipToOutline = true
            cell.addView(av, LinearLayout.LayoutParams(sz, sz))
            cells.add(av)

            val name = activity.text(
                ControlPanelOverlay.scaledTextUnits(activity, 15f),
                Ui.font(activity, "medium"),
                if (p.id == cur.id) 1f else 0.75f
            )
            name.text = p.name
            val nlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            nlp.topMargin = activity.dp(10)
            cell.addView(name, nlp)

            val ring = GradientDrawable()
            ring.shape = GradientDrawable.OVAL
            if (HighContrastFocus.isEnabled(activity)) {
                ring.setColor(HighContrastFocus.FOCUS_FILL_TINT)
                ring.setStroke(
                    (HighContrastFocus.FOCUS_BORDER_DP * activity.resources.displayMetrics.density).toInt().coerceAtLeast(3),
                    HighContrastFocus.FOCUS_BORDER_COLOR
                )
            } else {
                ring.setColor(Color.TRANSPARENT)
                ring.setStroke(activity.dp(3), Color.WHITE)
            }
            av.setOnFocusChangeListener { v, has ->
                av.foreground = if (has) ring else null
                name.alpha = if (has || p.id == Profiles.current(activity).id) 1f else 0.75f
                v.animate().scaleX(if (has) 1.12f else 1f).scaleY(if (has) 1.12f else 1f)
                    .setDuration(200).setInterpolator(MainActivity.LIFT).start()
            }
            av.setOnClickListener { pickProfile(p.id, wake) }
            if (p.id == cur.id) focusMe = av

            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (row.childCount > 0) clp.leftMargin = gap
            row.addView(cell, clp)
        }
        val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = activity.dp(32)
        box.addView(row, rlp)

        if (!wake) {
            val manage = activity.text(
                ControlPanelOverlay.scaledTextUnits(activity, 14f),
                Ui.font(activity, "medium"),
                0.8f
            )
            manage.text = I18n.resourceString(activity, R.string.text_manage_profiles)
            manage.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(8))
            manage.isFocusable = true
            manage.isClickable = true
            val pill = GradientDrawable()
            pill.cornerRadius = activity.dp(16).toFloat()
            pill.setColor(0x26FFFFFF)
            val pillFocus = GradientDrawable()
            pillFocus.cornerRadius = activity.dp(16).toFloat()
            pillFocus.setColor(Color.WHITE)
            manage.background = pill
            manage.setOnFocusChangeListener { v, has ->
                manage.background = if (has) pillFocus else pill
                HighContrastFocus.applyViewForeground(v, activity.dp(16).toFloat(), has)
                manage.setTextColor(if (has) 0xFF111114.toInt() else Color.WHITE)
                v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f)
                    .setDuration(180).setInterpolator(MainActivity.LIFT).start()
            }
            manage.setOnClickListener {
                closeProfilePicker()
                ControlPanelOverlay.showProfilesManagerDialog(activity)
            }
            val mlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            mlp.topMargin = activity.dp(28)
            box.addView(manage, mlp)
            cells.add(manage)
        }

        layer.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        activity.root.addView(layer, activity.match())
        pickerLayer = layer
        pickerCells = cells
        layer.alpha = 0f
        box.scaleX = 0.94f
        box.scaleY = 0.94f
        layer.animate().alpha(1f).setDuration(220).withEndAction { hideUnderOverlay(layer) }.start()
        box.animate().scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(MainActivity.LIFT).start()
        if (focusMe != null) focusMe.requestFocus()
        else if (cells.isNotEmpty()) cells[0].requestFocus()
    }

    fun profileMenu(cell: View?) {
        val pc = pickerCells ?: return
        val i = pc.indexOf(cell)
        val list = Profiles.list(activity)
        if (i < 0 || i >= list.size) return
        val p = list[i]
        val l = ArrayList<String>()
        val act = ArrayList<Runnable>()
        l.add(I18n.resourceString(activity, R.string.text_switch_to_profile))
        act.add(Runnable { pickProfile(p.id, false) })
        l.add(I18n.resourceString(activity, R.string.text_manage_profiles))
        act.add(
            Runnable {
                closeProfilePicker()
                ControlPanelOverlay.showProfilesManagerDialog(activity)
            }
        )
        showMenu(cell, p.name, l, act, -1)
    }

    fun pickProfile(id: String, wake: Boolean) {
        if (Profiles.hasPin(activity, id)) {
            askPin(id, wake)
        } else {
            applyProfileSwitch(id, wake)
        }
    }

    fun askPin(id: String, wake: Boolean) {
        val input = EditText(activity)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        input.hint = I18n.resourceString(activity, R.string.hint_pin)
        input.keyListener = DigitsKeyListener.getInstance("0123456789")
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(I18n.resourceString(activity, R.string.text_enter_pin, Profiles.name(activity, id)))
            .setView(input)
            .setPositiveButton(I18n.resourceString(activity, R.string.text_unlock)) { _, _ ->
                if (Profiles.checkPin(activity, id, input.text.toString())) applyProfileSwitch(id, wake)
                else {
                    activity.toast(I18n.resourceString(activity, R.string.message_wrong_pin))
                    askPin(id, wake)
                }
            }
            .setNegativeButton(I18n.resourceString(activity, R.string.text_cancel), null)
            .show()
        Ui.setupDialogEditText(input, dlg)
        input.requestFocus()
    }

    fun applyProfileSwitch(id: String, wake: Boolean) {
        Profiles.setCurrent(activity, id)
        activity.prefs = Profiles.homePrefs(activity)
        activity.refreshAvatar()
        if (wake) {
            closeProfilePicker()
            activity.resetIdle()
            return
        }
        activity.recreate()
    }

    fun restoreFocusSafe(targetView: View? = popoverReturn) {
        val target = targetView
        popoverReturn = null
        if (target != null && target.visibility == View.VISIBLE && target.alpha > 0f && target.windowToken != null && target.isFocusable) {
            target.requestFocus()
            return
        }
        val sh = activity.sceneHome
        if (Scenes.isScenesLook(activity) && sh != null) {
            sh.focusDock(sh.focusedDockIdx)
            return
        }
        if (activity.tiles.isNotEmpty()) {
            val clamped = activity.focusedIndex.coerceIn(0, activity.tiles.size - 1)
            activity.focusIndex(clamped)
            return
        }
        if (activity.ccButton.windowToken != null) {
            activity.ccButton.requestFocus()
        } else {
            activity.root.requestFocus()
        }
    }

    fun closeProfilePicker() {
        val layer = pickerLayer ?: return
        val ret = popoverReturn
        releaseSearch()
        pickerLayer = null
        pickerCells = null
        pickerCols = 0
        weatherOpen = false
        restoreUnderOverlay()
        if (activity.weatherCard.windowToken != null) {
            activity.weatherCard.alpha = activity.weatherAlpha()
        }
        layer.animate().alpha(0f).setDuration(180)
            .withEndAction { activity.root.removeView(layer) }.start()
        restoreFocusSafe(ret)
    }

    fun dropPicker() {
        val pl = pickerLayer ?: return
        restoreUnderOverlay()
        releaseSearch()
        activity.root.removeView(pl)
        pickerLayer = null
        pickerCells = null
        pickerCols = 0
        weatherOpen = false
        if (activity.weatherCard.windowToken != null) {
            activity.weatherCard.alpha = activity.weatherAlpha()
        }
        restoreFocusSafe(null)
    }

    fun hideUnderOverlay(overlay: View?) {
        if (hiddenUnderOverlay != null) return
        val hidden = ArrayList<View>()
        for (i in 0 until activity.root.childCount) {
            val child = activity.root.getChildAt(i)
            if (child === overlay || child === activity.launchDimView || child === activity.composeCatalogView || child === activity.composeAmbientView) {
                continue
            }
            if (child.visibility == View.VISIBLE) {
                child.visibility = View.INVISIBLE
                hidden.add(child)
            }
        }
        hiddenUnderOverlay = hidden
    }

    fun restoreUnderOverlay() {
        val list = hiddenUnderOverlay ?: return
        for (child in list) {
            if (child.parent === activity.root) {
                child.visibility = View.VISIBLE
            }
        }
        hiddenUnderOverlay = null
    }

    fun releaseSearch() {
        val sp = search ?: return
        sp.release()
        if (sp.layer === pickerLayer) search = null
    }

    fun addBlurredBackdrop(layer: FrameLayout, scrim: Int) {
        val iv = ImageView(activity)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        val src = if (activity.wallView.windowToken != null && activity.wallView.drawable is BitmapDrawable) {
            (activity.wallView.drawable as BitmapDrawable).bitmap
        } else {
            activity.wallBlur
        }
        val blur = if (src != null) Ui.glassBackdrop(src, 120, 68) else null
        if (blur != null) iv.setImageBitmap(blur)
        layer.addView(iv, activity.match())
        val dim = View(activity)
        dim.setBackgroundColor(scrim)
        layer.addView(dim, activity.match())
    }

    fun pickerMove(k: Int) {
        val pc = pickerCells
        if (pc.isNullOrEmpty()) return
        val cur = activity.currentFocus
        val from = if (cur != null) pc.indexOf(cur) else -1
        if (from < 0) {
            pc[0].requestFocus()
            return
        }
        val cols = when {
            pickerCols > 0 -> pickerCols
            pc.size in 4..6 -> 2
            else -> pc.size
        }
        val step = when (k) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            KeyEvent.KEYCODE_DPAD_UP -> -cols
            KeyEvent.KEYCODE_DPAD_DOWN -> cols
            else -> 0
        }
        val to = from + step
        if (to >= 0 && to < pc.size && (step != 1 && step != -1 || from / cols == to / cols)) {
            pc[to].requestFocus()
        }
    }

    // ---------------------------------------------------------------- search

    fun showSearch(query: String?) {
        dropPicker()
        activity.stopSway(null)
        popoverReturn = if (Scenes.isScenesLook(activity)) activity.sceneHome?.searchBtn ?: activity.searchButton else activity.searchButton
        search = null
        pickerLayer = null
        pickerCells = emptyList()
        activity.showComposeHome("APPS", query)
    }

    fun keyboardSearch(ev: KeyEvent): Boolean {
        if (ev.action != KeyEvent.ACTION_DOWN) return false
        if (ev.isCtrlPressed || ev.isAltPressed || ev.isMetaPressed) return false
        if (ev.keyCode == KeyEvent.KEYCODE_BACK || ev.keyCode == KeyEvent.KEYCODE_MENU
            || ev.keyCode == KeyEvent.KEYCODE_HOME || ev.keyCode == KeyEvent.KEYCODE_ESCAPE
            || ev.keyCode == KeyEvent.KEYCODE_SEARCH || ev.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            || ev.keyCode == KeyEvent.KEYCODE_VOLUME_UP || ev.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            || ev.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            return false
        }
        val ch = ev.unicodeChar
        if (ch == 0 || Character.isISOControl(ch)) return false
        showSearch(ch.toChar().toString())
        return true
    }

    fun holdBackSearch(ev: KeyEvent): Boolean {
        if (replayingBack) return false
        if (ev.keyCode != KeyEvent.KEYCODE_BACK) return false
        val hasBackStack = activity.folderMode
        if (ev.action == KeyEvent.ACTION_DOWN) {
            if (ev.repeatCount == 0) {
                backDownAt = SystemClock.uptimeMillis()
                backFired = false
            }
            if (!backFired && !hasBackStack && SystemClock.uptimeMillis() - backDownAt >= 650L) {
                backFired = true
                showSearch(null)
            }
            return true
        }
        if (ev.action == KeyEvent.ACTION_UP) {
            val wasLong = backFired
            backDownAt = 0L
            backFired = false
            if (wasLong) return true
            val down = KeyEvent(ev.downTime, ev.eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0)
            val up = KeyEvent(ev.downTime, ev.eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)
            replayingBack = true
            try {
                activity.dispatchKeyEvent(down)
                activity.dispatchKeyEvent(up)
            } finally {
                replayingBack = false
            }
            return true
        }
        return false
    }

    // ---------------------------------------------------------------- options & menu

    fun showOptions(index: Int) {
        val a = activity.shown[index]
        val tile = activity.tiles[index]
        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()
        labels.add(I18n.resourceString(activity, R.string.text_open_4f0000))
        actions.add(Runnable { activity.launchAnimated(tile, a) })
        if (MainActivity.FOLDER_KEY != a.key) {
            labels.add(I18n.resourceString(activity, R.string.text_rename_f9a6a6))
            actions.add(Runnable { activity.promptRenameApp(a) { activity.reload(a.key) } })
            labels.add(I18n.resourceString(activity, R.string.text_change_app_icon))
            actions.add(Runnable { activity.promptChangeAppIcon(a) { activity.reload(a.key) } })
            if (!a.pkg.isNullOrBlank()) {
                val pinned = PinnedAppsManager.isPinned(activity, a.pkg)
                if (pinned) {
                    labels.add("Unpin from Quick Bar")
                    actions.add(Runnable {
                        PinnedAppsManager.unpin(activity, a.pkg)
                        activity.toast("Unpinned ${a.label ?: a.pkg}")
                        activity.reload(a.key)
                    })
                } else {
                    labels.add("Pin to Quick Bar")
                    actions.add(Runnable {
                        when (PinnedAppsManager.pin(activity, a.pkg)) {
                            PinnedAppsManager.PinResult.PINNED -> {
                                activity.toast("Pinned ${a.label ?: a.pkg}")
                                activity.reload(a.key)
                            }
                            PinnedAppsManager.PinResult.LIMIT_REACHED -> {
                                activity.toast("Pinned bar is full (max ${PinnedAppsManager.MAX_PINNED} apps). Unpin an app first.")
                            }
                            PinnedAppsManager.PinResult.ALREADY_PINNED -> {
                                activity.toast("${a.label ?: a.pkg} is already pinned")
                            }
                            PinnedAppsManager.PinResult.INVALID -> {
                                activity.toast("Cannot pin this item")
                            }
                        }
                    })
                }
            }
        }
        labels.add("Category & Filter Browser")
        actions.add(Runnable { activity.showComposeHome("APPS") })
        if (activity.folderMode) {
            labels.add(I18n.resourceString(activity, R.string.text_show_on_home_screen))
            actions.add(Runnable { activity.setOtherApp(a, false) })
            if (!activity.isSettings(a)) {
                labels.add(I18n.resourceString(activity, R.string.text_hide))
                actions.add(Runnable { activity.setHidden(a, true) })
            }
        } else {
            labels.add(I18n.resourceString(activity, R.string.text_move))
            actions.add(Runnable { activity.startMove(index) })
            if (!activity.isSettings(a)) {
                labels.add(I18n.resourceString(activity, R.string.text_move_to_other_apps))
                actions.add(Runnable { activity.setOtherApp(a, true) })
                labels.add(I18n.resourceString(activity, R.string.text_hide))
                actions.add(Runnable { activity.setHidden(a, true) })
            }
        }
        val uninstLabel = I18n.resourceString(activity, R.string.text_uninstall_3fd78c)
        if (!activity.isSettings(a) && MainActivity.INPUTS_KEY != a.key) {
            labels.add(I18n.resourceString(activity, R.string.text_app_info_c575c9))
            actions.add(
                Runnable {
                    activity.startSafe(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${a.pkg}")))
                }
            )
            if (!a.system) {
                labels.add(uninstLabel)
                actions.add(Runnable { activity.startSafe(Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:${a.pkg}"))) })
            }
        }
        if (!activity.folderMode) {
            labels.add(I18n.resourceString(activity, R.string.text_reset_layout))
            actions.add(
                Runnable {
                    activity.prefs.edit().remove(MainActivity.PREF_ORDER).apply()
                    activity.reload(a.key)
                }
            )
        }
        showMenu(tile, a.label ?: "", labels, actions, labels.indexOf(uninstLabel))
    }

    fun showMenu(anchor: View?, title: String, labels: List<String>, actions: List<Runnable>, danger: Int) {
        closeMenu()
        activity.stopSway(null)
        val layer = FrameLayout(activity)
        layer.isClickable = true
        layer.setBackgroundColor(0x80000000.toInt())
        layer.setOnClickListener { closeMenu() }

        val card = LinearLayout(activity)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(activity.dp(24), activity.dp(20), activity.dp(24), activity.dp(20))
        val glass = MainActivity.LiquidGlass(activity.dp(22).toFloat(), 0x26FFFFFF, activity.glassSource, activity.screenW, activity.screenH, activity.unit).darker(0x66)
        glass.lens = activity.dp(10).toFloat()
        card.background = glass
        card.outlineProvider = activity.roundedOutline(floatArrayOf(activity.dp(22).toFloat()))
        card.clipToOutline = true
        card.isClickable = true

        val t = activity.text(
            ControlPanelOverlay.scaledTextUnits(activity, 18f),
            Ui.font(activity, "semibold"),
            1f
        )
        t.text = title
        card.addView(t)
        val div = View(activity)
        div.setBackgroundColor(0x24FFFFFF)
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(1))
        dlp.topMargin = activity.dp(12)
        dlp.bottomMargin = activity.dp(8)
        card.addView(div, dlp)

        val norm = GradientDrawable()
        norm.cornerRadius = activity.dp(11).toFloat()
        norm.setColor(0x14FFFFFF)
        val focus = GradientDrawable()
        focus.cornerRadius = activity.dp(11).toFloat()
        focus.setColor(Color.WHITE)
        val dFocus = GradientDrawable()
        dFocus.cornerRadius = activity.dp(11).toFloat()
        dFocus.setColor(0xFFFF453A.toInt())

        for (i in labels.indices) {
            val item = activity.text(
                ControlPanelOverlay.scaledTextUnits(activity, 15f),
                Ui.font(activity, "medium"),
                1f
            )
            item.text = labels[i]
            val d = i == danger
            if (d) item.setTextColor(0xFFFF6961.toInt())
            item.setPadding(activity.dp(16), activity.dp(10), activity.dp(16), activity.dp(10))
            item.isFocusable = true
            item.isClickable = true
            item.background = norm
            item.setOnFocusChangeListener { v, has ->
                item.background = if (has) (if (d) dFocus else focus) else norm
                HighContrastFocus.applyViewForeground(v, activity.dp(11).toFloat(), has)
                item.setTextColor(if (has) (if (d) Color.WHITE else 0xFF111114.toInt()) else if (d) 0xFFFF6961.toInt() else Color.WHITE)
                v.animate().scaleX(if (has) 1.04f else 1f).scaleY(if (has) 1.04f else 1f)
                    .setDuration(140).setInterpolator(MainActivity.LIFT).start()
            }
            val act = actions[i]
            item.setOnClickListener {
                closeMenu()
                anchor?.post { act.run() } ?: act.run()
            }
            val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            ilp.topMargin = activity.dp(6)
            card.addView(item, ilp)
        }

        layer.addView(card, FrameLayout.LayoutParams(activity.dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        activity.root.addView(layer, activity.match())
        menuLayer = layer
        layer.alpha = 0f
        card.scaleX = 0.92f
        card.scaleY = 0.92f
        layer.animate().alpha(1f).setDuration(180).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(MainActivity.LIFT).start()
        if (card.childCount > 2) card.getChildAt(2).requestFocus()
    }

    fun closeMenu() {
        val ml = menuLayer ?: return
        menuLayer = null
        activity.root.removeView(ml)
        restoreFocusSafe(null)
    }

    companion object {
        internal fun computeControlCenterMaxHeight(
            screenH: Int,
            topMargin: Int,
            fallbackMaxMargin: Int,
            fallbackMinH: Int,
            dockGap: Int,
            dockClearTop: Int?
        ): Int {
            val fallbackMaxH = (screenH - fallbackMaxMargin).coerceAtLeast(fallbackMinH)
            if (dockClearTop == null) return fallbackMaxH
            val availableAboveDock = (dockClearTop - topMargin - dockGap).coerceAtLeast(0)
            return availableAboveDock.coerceAtMost(fallbackMaxH)
        }
    }
}
