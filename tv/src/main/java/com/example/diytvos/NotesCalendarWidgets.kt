package com.example.diytvos

import android.Manifest
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ExecutorService
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared Notes (checklist + free-text memo) and Calendar (Android/Google Calendar + iCal .ics URL
 * + local household events) widgets for the Liquid Glass Home Dashboard.
 */
internal object NotesCalendarWidgets {

    const val REQ_CALENDAR_PERM = 7305

    private const val PREF = "home_dashboard_prefs"
    private const val KEY_NOTES_TITLE = "notes_title"
    private const val KEY_NOTES_ITEMS = "notes_items_json"
    private const val KEY_NOTES_TEXT = "notes_free_text"

    private const val KEY_CAL_LOCAL_EVENTS = "cal_local_events_json"
    private const val KEY_CAL_ICAL_URL = "cal_ical_url"
    private const val KEY_CAL_ICAL_CACHE = "cal_ical_cache_raw"
    private const val KEY_CAL_ICAL_CACHE_TS = "cal_ical_cache_ts"

    private val IO: ExecutorService = Ui.newIdlePool(1, 15L, "notes-cal-io")
    private val MAIN = Handler(Looper.getMainLooper())

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun dp(c: Context, v: Float): Int =
        maxOf(1, (v * Ui.unit(c)).roundToInt())

    // =========================================================================
    // SHARED NOTES DATA MODEL
    // =========================================================================

    internal class NoteItem(
        text: String?,
        var done: Boolean,
    ) {
        var text: String = text ?: ""
    }

    fun getNotesTitle(c: Context): String {
        val s = (prefs(c).getString(KEY_NOTES_TITLE, "") ?: "").trim()
        return s.ifEmpty { I18n.resourceString(c, R.string.text_dash_notes) }
    }

    fun setNotesTitle(c: Context, title: String?) {
        prefs(c).edit { putString(KEY_NOTES_TITLE, (title ?: "").trim()) }
    }

    fun getNotesFreeText(c: Context): String =
        prefs(c).getString(KEY_NOTES_TEXT, "") ?: ""

    fun setNotesFreeText(c: Context, text: String?) {
        prefs(c).edit { putString(KEY_NOTES_TEXT, text ?: "") }
    }

    fun getNoteItems(c: Context): MutableList<NoteItem> {
        val out: MutableList<NoteItem> = ArrayList()
        val raw = prefs(c).getString(KEY_NOTES_ITEMS, "") ?: ""
        if (raw.isEmpty()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optString("t", "").trim()
                if (t.isNotEmpty()) out.add(NoteItem(t, o.optBoolean("d", false)))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun saveNoteItems(c: Context, items: List<NoteItem>?) {
        val arr = JSONArray()
        if (!items.isNullOrEmpty()) {
            for (it in items) {
                val trimmed = it.text.trim()
                if (trimmed.isEmpty()) continue
                try {
                    val o = JSONObject().apply {
                        put("t", trimmed)
                        put("d", it.done)
                    }
                    arr.put(o)
                } catch (_: Throwable) {
                }
            }
        }
        prefs(c).edit { putString(KEY_NOTES_ITEMS, arr.toString()) }
    }

    // =========================================================================
    // SHARED NOTES WIDGET CARD & MODAL
    // =========================================================================

    fun createNotesWidgetCard(host: MainActivity): View {
        val card = HomeDashboard.createBaseGlassCard(host)

        val col = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
        }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6f), dp(host, 6f)))
        val headerTitle = TextView(host)
        HomeDashboard.styleUnifiedWidgetHeader(host, dot, headerTitle, getNotesTitle(host))
        head.addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val countTv = TextView(host).apply {
            setTextColor(0xA8FDE047.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
        }
        head.addView(countTv)

        col.addView(
            head,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val items = getNoteItems(host)
        val freeText = getNotesFreeText(host).trim()

        var remaining = 0
        val previewLines: MutableList<String> = ArrayList()
        for (it in items) {
            if (!it.done) {
                remaining++
                if (previewLines.size < 3) previewLines.add("\u25CB  ${it.text}")
            }
        }
        if (previewLines.size < 3) {
            for (it in items) {
                if (it.done && (previewLines.size < 3)) {
                    previewLines.add("\u2713  ${it.text}")
                }
            }
        }
        if (previewLines.size < 3 && (freeText.isNotEmpty())) {
            for (ln in freeText.split(Regex("\\r?\\n"))) {
                val tr = ln.trim()
                if (tr.isNotEmpty() && previewLines.size < 3) {
                    previewLines.add(tr)
                }
            }
        }

        countTv.text = when {
            remaining > 0 -> I18n.resourceString(host, R.string.notes_remaining_count, remaining)
            items.isNotEmpty() -> I18n.resourceString(host, R.string.notes_all_done)
            else -> "\uD83D\uDCDD"
        }

        if (previewLines.isEmpty()) {
            val emptyTv = TextView(host).apply {
                text = I18n.resourceString(host, R.string.notes_empty_card)
                setTextColor(0x9EFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }
            val elp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(host, 6f)
            }
            col.addView(emptyTv, elp)
        } else {
            for (i in previewLines.indices) {
                val line = previewLines[i]
                val isDone = line.startsWith("\u2713")
                val rowTv = TextView(host).apply {
                    text = line
                    setTextColor(if (isDone) 0x7AFFFFFF.toInt() else 0xF2FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    if (isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                }
                val rlp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = if (i == 0) dp(host, 5f) else dp(host, 2f)
                }
                col.addView(rowTv, rlp)
            }
        }

        card.addView(
            col,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        card.setOnClickListener { showNotesModal(host) }
        return card
    }

    fun showNotesModal(host: MainActivity) {
        val d = HomeDashboard.createNativeGlassDialog(host)
        val panel = HomeDashboard.createModalContainer(host, dp(host, 610f))

        // Header: Title + Edit Title + Clear Done
        val hdr = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val titleTv = TextView(host).apply {
            text = "\uD83D\uDCDD  ${getNotesTitle(host)}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Ui.font(host, "semibold")
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        hdr.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val renameBtn = HomeDashboard.createActionPill(
            host,
            I18n.resourceString(host, R.string.text_rename_f9a6a6)
        )
        val rblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(host, 8f)
        }
        hdr.addView(renameBtn, rblp)

        val clearDoneBtn = HomeDashboard.createActionPill(
            host,
            I18n.resourceString(host, R.string.notes_clear_done)
        )
        hdr.addView(clearDoneBtn)

        panel.addView(
            hdr,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Add checklist item row: [EditText] [+ Add]
        val addRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val arlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(host, 12f)
            bottomMargin = dp(host, 8f)
        }

        var updateLiftRef: (() -> Unit)? = null

        val etBg = GradientDrawable().apply {
            cornerRadius = dp(host, 12f).toFloat()
            setColor(0x1CFFFFFF)
            setStroke(dp(host, 1f), 0x33FFFFFF)
        }

        val addEt = EditText(host).apply {
            hint = I18n.resourceString(host, R.string.notes_add_item_hint)
            setTextColor(Color.WHITE)
            setHintTextColor(0x78FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(host, 14f), dp(host, 9f), dp(host, 14f), dp(host, 9f))
            background = etBg
            setOnFocusChangeListener { _, has ->
                etBg.setStroke(dp(host, if (has) 1.8f else 1f), if (has) 0xFFFFFFFF.toInt() else 0x33FFFFFF)
                etBg.setColor(if (has) 0x2BFFFFFF else 0x1CFFFFFF)
                updateLiftRef?.invoke()
            }
        }
        val etlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(host, 10f)
        }
        addRow.addView(addEt, etlp)

        val addBtn = HomeDashboard.createActionPill(
            host,
            "+ ${I18n.resourceString(host, R.string.text_add)}"
        )
        addRow.addView(addBtn)
        panel.addView(addRow, arlp)

        // Scrollable checklist + free-text memo
        val listBox = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
        }

        val items = getNoteItems(host)
        val itemsContainer = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        listBox.addView(
            itemsContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Free-text memo box
        val memoLbl = TextView(host).apply {
            text = I18n.resourceString(host, R.string.notes_memo_header)
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Ui.font(host, "semibold")
            letterSpacing = 0.06f
        }
        val mllp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(host, 10f)
            bottomMargin = dp(host, 6f)
        }
        listBox.addView(memoLbl, mllp)

        val memoBg = GradientDrawable().apply {
            cornerRadius = dp(host, 12f).toFloat()
            setColor(0x16FFFFFF)
            setStroke(dp(host, 1f), 0x28FFFFFF)
        }

        val memoEt = EditText(host).apply {
            setText(getNotesFreeText(host))
            hint = I18n.resourceString(host, R.string.notes_memo_hint)
            setTextColor(0xF2FFFFFF.toInt())
            setHintTextColor(0x66FFFFFF)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            minLines = 2
            maxLines = 3
            gravity = Gravity.TOP or Gravity.START
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(host, 12f), dp(host, 9f), dp(host, 12f), dp(host, 9f))
            background = memoBg
            setOnFocusChangeListener { _, has ->
                memoBg.setStroke(dp(host, if (has) 1.8f else 1f), if (has) 0xFFFFFFFF.toInt() else 0x28FFFFFF)
                memoBg.setColor(if (has) 0x24FFFFFF else 0x16FFFFFF)
                updateLiftRef?.invoke()
            }
        }
        listBox.addView(
            memoEt,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val sv = HomeDashboard.addModalScrollList(host, panel, listBox, 188, 0)

        updateLiftRef = {
            if (panel.height > 0) {
                var targetY = 0f
                if (memoEt.isFocused) {
                    val desiredTop = dp(host, 14f)
                    targetY = -maxOf(0, panel.top - desiredTop).toFloat()
                    sv.post { sv.fullScroll(View.FOCUS_DOWN) }
                }
                panel.animate().translationY(targetY).setDuration(180).start()
            }
        }

        var renderItems: (() -> Unit)? = null
        renderItems = {
            itemsContainer.removeAllViews()
            if (items.isEmpty()) {
                val hint = TextView(host).apply {
                    text = I18n.resourceString(host, R.string.notes_no_items)
                    setTextColor(0x78FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(dp(host, 6f), dp(host, 8f), dp(host, 6f), dp(host, 8f))
                }
                itemsContainer.addView(hint)
            } else {
                for (i in items.indices) {
                    val it = items[i]
                    val row = LinearLayout(host).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        clipChildren = false
                        clipToPadding = false
                    }
                    val rlp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(host, 6f)
                    }

                    val tbg = GradientDrawable().apply {
                        cornerRadius = dp(host, 11f).toFloat()
                        setColor(if (it.done) 0x10FFFFFF else 0x1CFFFFFF)
                    }

                    val checkTv = TextView(host).apply {
                        text = if (it.done) "\u2713" else "\u25CB"
                        setTextColor(if (it.done) 0xFF4ADE80.toInt() else 0xFFFACC15.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        typeface = Typeface.DEFAULT_BOLD
                    }

                    val textTv = TextView(host).apply {
                        text = it.text
                        setTextColor(if (it.done) 0x78FFFFFF.toInt() else 0xFFF4F4F6.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        if (it.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    }

                    val toggleBtn = LinearLayout(host).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        isFocusable = true
                        isClickable = true
                        setPadding(dp(host, 12f), dp(host, 8f), dp(host, 12f), dp(host, 8f))
                        background = tbg
                        addView(checkTv, LinearLayout.LayoutParams(dp(host, 22f), ViewGroup.LayoutParams.WRAP_CONTENT))
                        addView(textTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        setOnFocusChangeListener { _, has ->
                            tbg.setColor(if (has) 0xF2FFFFFF.toInt() else (if (it.done) 0x10FFFFFF else 0x1CFFFFFF))
                            textTv.setTextColor(
                                if (has) 0xFF111114.toInt() else (if (it.done) 0x78FFFFFF.toInt() else 0xFFF4F4F6.toInt())
                            )
                        }
                        setOnClickListener {
                            val noteItem = items[i]
                            noteItem.done = !noteItem.done
                            saveNoteItems(host, items)
                            renderItems?.invoke()
                        }
                    }

                    val tblp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(host, 8f)
                    }
                    row.addView(toggleBtn, tblp)

                    val delBtn = HomeDashboard.createActionPill(host, "\u2715").apply {
                        setPadding(dp(host, 11f), dp(host, 7f), dp(host, 11f), dp(host, 7f))
                        setOnClickListener {
                            if (i in items.indices) {
                                items.removeAt(i)
                                saveNoteItems(host, items)
                                renderItems?.invoke()
                            }
                        }
                    }
                    row.addView(delBtn)

                    itemsContainer.addView(row, rlp)
                }
            }
        }
        renderItems?.invoke()

        val doAdd = {
            val txt = addEt.text?.toString()?.trim() ?: ""
            if (txt.isNotEmpty()) {
                items.add(0, NoteItem(txt, false))
                saveNoteItems(host, items)
                addEt.setText("")
                renderItems?.invoke()
            }
        }
        addBtn.setOnClickListener { doAdd() }
        addEt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                doAdd()
                true
            } else {
                false
            }
        }

        clearDoneBtn.setOnClickListener {
            var removed = false
            for (i in items.size - 1 downTo 0) {
                if (items[i].done) {
                    items.removeAt(i)
                    removed = true
                }
            }
            if (removed) {
                saveNoteItems(host, items)
                renderItems?.invoke()
            }
        }

        renameBtn.setOnClickListener {
            val et = EditText(host).apply {
                setText(getNotesTitle(host))
                isSingleLine = true
            }
            val ad = AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(I18n.resourceString(host, R.string.notes_widget_title_dialog))
                .setView(et)
                .setPositiveButton(I18n.resourceString(host, R.string.text_save)) { _, _ ->
                    setNotesTitle(host, et.text.toString())
                    titleTv.text = "\uD83D\uDCDD  ${getNotesTitle(host)}"
                }
                .setNegativeButton(I18n.resourceString(host, R.string.text_cancel), null)
                .show()
            Ui.setupDialogEditText(et, ad)
        }

        // Bottom Save & Close button
        val footer = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
        }
        val flp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(host, 10f)
        }

        val saveBtn = HomeDashboard.createActionPill(
            host,
            I18n.resourceString(host, R.string.notes_save_and_close)
        ).apply {
            setOnClickListener {
                setNotesFreeText(host, memoEt.text?.toString() ?: "")
                saveNoteItems(host, items)
                d.dismiss()
            }
        }
        footer.addView(saveBtn)
        panel.addView(footer, flp)

        HomeDashboard.presentNativeGlassDialog(host, d, panel)
        // Register after presentNativeGlassDialog so pressing Back also persists edits & refreshes card.
        d.setOnDismissListener {
            HomeDashboard.clearActiveDialogRef(d)
            setNotesFreeText(host, memoEt.text?.toString() ?: "")
            saveNoteItems(host, items)
            HomeDashboard.refreshHostDashboardAndFocus(host, HomeDashboard.WIDGET_NOTES)
        }
        addEt.requestFocus()
    }

    // =========================================================================
    // CALENDAR DATA MODEL (Android CalendarContract + iCal .ics + Local Events)
    // =========================================================================

    internal class CalEvent {
        var id: String = ""
        var title: String = ""
        var location: String = ""
        var source: String = "local" // "device", "ical", "local"
        var startMs: Long = 0L
        var allDay: Boolean = false
    }

    fun hasCalendarPermission(c: Context?): Boolean =
        c != null && c.checkSelfPermission(Manifest.permission.READ_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED

    fun getIcalUrl(c: Context): String =
        (prefs(c).getString(KEY_CAL_ICAL_URL, "") ?: "").trim()

    fun setIcalUrl(c: Context, url: String?) {
        var clean = (url ?: "").trim()
        if (clean.startsWith("webcal://")) {
            clean = "https://${clean.substring("webcal://".length)}"
        }
        prefs(c).edit {
            putString(KEY_CAL_ICAL_URL, clean)
            remove(KEY_CAL_ICAL_CACHE_TS)
        }
    }

    fun getLocalEvents(c: Context): MutableList<CalEvent> {
        val out: MutableList<CalEvent> = ArrayList()
        val raw = prefs(c).getString(KEY_CAL_LOCAL_EVENTS, "") ?: ""
        if (raw.isEmpty()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ev = CalEvent().apply {
                    id = o.optString("id", i.toString())
                    title = o.optString("title", "").trim()
                    startMs = o.optLong("startMs", 0L)
                    allDay = o.optBoolean("allDay", false)
                    source = "local"
                }
                if (ev.title.isNotEmpty() && ev.startMs > 0L) out.add(ev)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun addLocalEvent(c: Context, title: String, startMs: Long, allDay: Boolean) {
        val list = getLocalEvents(c)
        val ev = CalEvent().apply {
            id = "loc_${System.currentTimeMillis()}"
            this.title = title.trim()
            this.startMs = startMs
            this.allDay = allDay
            source = "local"
        }
        list.add(ev)
        saveLocalEvents(c, list)
    }

    fun deleteLocalEvent(c: Context, id: String) {
        val list = getLocalEvents(c)
        for (i in list.size - 1 downTo 0) {
            if (id == list[i].id) list.removeAt(i)
        }
        saveLocalEvents(c, list)
    }

    private fun saveLocalEvents(c: Context, list: List<CalEvent>) {
        val arr = JSONArray()
        for (ev in list) {
            try {
                val o = JSONObject().apply {
                    put("id", ev.id)
                    put("title", ev.title)
                    put("startMs", ev.startMs)
                    put("allDay", ev.allDay)
                }
                arr.put(o)
            } catch (_: Throwable) {
            }
        }
        prefs(c).edit { putString(KEY_CAL_LOCAL_EVENTS, arr.toString()) }
    }

    private fun startOfTodayMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    /** Loads merged upcoming events (today .. +14 days) from Android Calendar, iCal URL, and local events. */
    fun loadUpcomingEventsSync(c: Context, forceRefreshIcal: Boolean): List<CalEvent> {
        val startWin = startOfTodayMs()
        val endWin = startWin + 14L * 86_400_000L
        val merged: MutableList<CalEvent> = ArrayList()

        // 1) Local household events
        for (ev in getLocalEvents(c)) {
            if (ev.startMs in startWin..endWin) {
                merged.add(ev)
            }
        }

        // 2) Android System / Google Calendar sync via CalendarContract.Instances
        if (hasCalendarPermission(c)) {
            var cur: Cursor? = null
            try {
                val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
                ContentUris.appendId(builder, startWin)
                ContentUris.appendId(builder, endWin)
                val proj = arrayOf(
                    CalendarContract.Instances.EVENT_ID,
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.ALL_DAY,
                    CalendarContract.Instances.EVENT_LOCATION
                )
                cur = c.contentResolver.query(
                    builder.build(),
                    proj,
                    null,
                    null,
                    "${CalendarContract.Instances.BEGIN} ASC"
                )
                if (cur != null) {
                    var count = 0
                    while (cur.moveToNext() && count < 40) {
                        val title = if (cur.isNull(1)) "" else (cur.getString(1) ?: "")
                        if (title.trim().isEmpty()) continue
                        var begin = cur.getLong(2)
                        val allDay = cur.getInt(3) != 0
                        // All-day events in CalendarContract are stored in UTC midnight; adjust to local date start
                        if (allDay) {
                            begin = utcMidnightToLocalMidnight(begin)
                        }
                        if (begin !in startWin..endWin) continue
                        val ev = CalEvent().apply {
                            id = "dev_${cur.getLong(0)}_$begin"
                            this.title = title.trim()
                            startMs = begin
                            this.allDay = allDay
                            location = if (cur.isNull(4)) "" else (cur.getString(4)?.trim() ?: "")
                            source = "device"
                        }
                        merged.add(ev)
                        count++
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    cur?.close()
                } catch (_: Throwable) {
                }
            }
        }

        // 3) Optional iCal (.ics) URL sync (Google Calendar Secret iCal, Apple iCloud, Nextcloud, Home Assistant)
        val icalUrl = getIcalUrl(c)
        if (icalUrl.isNotEmpty()) {
            val icsBody = fetchOrCachedIcal(c, icalUrl, forceRefreshIcal)
            if (icsBody.isNotEmpty()) {
                merged.addAll(parseIcalEvents(icsBody, startWin, endWin))
            }
        }

        merged.sortWith { a, b -> a.startMs.compareTo(b.startMs) }
        return merged
    }

    private fun utcMidnightToLocalMidnight(utcMs: Long): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = utcMs
        }
        val loc = Calendar.getInstance().apply {
            set(
                utc.get(Calendar.YEAR),
                utc.get(Calendar.MONTH),
                utc.get(Calendar.DAY_OF_MONTH),
                0,
                0,
                0
            )
            set(Calendar.MILLISECOND, 0)
        }
        return loc.timeInMillis
    }

    private fun fetchOrCachedIcal(c: Context, urlStr: String, force: Boolean): String {
        val sp = prefs(c)
        val age = System.currentTimeMillis() - sp.getLong(KEY_CAL_ICAL_CACHE_TS, 0L)
        val cached = sp.getString(KEY_CAL_ICAL_CACHE, "") ?: ""
        if (!force && cached.isNotEmpty() && age < 30L * 60_000L) {
            return cached
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 7000
                setRequestProperty("User-Agent", "tvOSLauncher/2.2")
            }
            if (conn.responseCode == 200) {
                val sb = StringBuilder()
                BufferedReader(
                    InputStreamReader(conn.inputStream, StandardCharsets.UTF_8),
                    8192
                ).use { br ->
                    var line: String? = br.readLine()
                    while (line != null && sb.length < 512_000) {
                        sb.append(line).append('\n')
                        line = br.readLine()
                    }
                }
                val res = sb.toString()
                sp.edit {
                    putString(KEY_CAL_ICAL_CACHE, res)
                    putLong(KEY_CAL_ICAL_CACHE_TS, System.currentTimeMillis())
                }
                return res
            }
        } catch (_: Throwable) {
        } finally {
            conn?.disconnect()
        }
        return cached
    }

    private fun parseIcalEvents(ics: String, startWin: Long, endWin: Long): List<CalEvent> {
        val out: MutableList<CalEvent> = ArrayList()
        // Unfold RFC 5545 folded lines (\r\n + space/tab)
        val unfolded = ics.replace(Regex("\\r?\\n[ \\t]"), "")
        val lines = unfolded.split(Regex("\\r?\\n"))
        var inEvent = false
        var summary = ""
        var dtStart = ""
        var location = ""
        for (raw in lines) {
            val line = raw.trim()
            if ("BEGIN:VEVENT".equals(line, ignoreCase = true)) {
                inEvent = true
                summary = ""
                dtStart = ""
                location = ""
            } else if ("END:VEVENT".equals(line, ignoreCase = true)) {
                if (inEvent && summary.isNotEmpty() && dtStart.isNotEmpty()) {
                    val parsed = parseIcalDate(dtStart)
                    if (parsed != null && parsed[0] in startWin..endWin) {
                        val ev = CalEvent().apply {
                            id = "ics_${parsed[0]}_${summary.hashCode()}"
                            title = unescapeIcal(summary)
                            this.location = unescapeIcal(location)
                            startMs = parsed[0]
                            allDay = parsed[1] == 1L
                            source = "ical"
                        }
                        out.add(ev)
                    }
                }
                inEvent = false
            } else if (inEvent) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).uppercase(Locale.ROOT)
                val value = line.substring(colon + 1).trim()
                when {
                    key == "SUMMARY" || key.startsWith("SUMMARY;") -> summary = value
                    key == "DTSTART" || key.startsWith("DTSTART;") -> dtStart = value
                    key == "LOCATION" || key.startsWith("LOCATION;") -> location = value
                }
            }
        }
        return out
    }

    private fun unescapeIcal(s: String?): String {
        if (s == null) return ""
        return s.replace("\\n", " ")
            .replace("\\,", ",")
            .replace("\\;", ";")
            .replace("\\\\", "\\")
            .trim()
    }

    /** Returns longArrayOf(epochMs, isAllDay (1 or 0)) or null. */
    private fun parseIcalDate(valStr: String?): LongArray? {
        if (valStr == null || valStr.length < 8) return null
        return try {
            if (valStr.length == 8 && !valStr.contains("T")) {
                val df = SimpleDateFormat("yyyyMMdd", Locale.US)
                val d: Date? = df.parse(valStr)
                if (d != null) longArrayOf(d.time, 1L) else null
            } else {
                val utc = valStr.endsWith("Z")
                val clean = if (utc) valStr.substring(0, valStr.length - 1) else valStr
                if (clean.length >= 15) {
                    val df = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply {
                        if (utc) timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val d: Date? = df.parse(clean.substring(0, 15))
                    if (d != null) longArrayOf(d.time, 0L) else null
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun formatEventShortWhen(c: Context, ev: CalEvent): String {
        val today = startOfTodayMs()
        val tomorrow = today + 86_400_000L
        val dayAfter = tomorrow + 86_400_000L
        val loc = I18n.locale(c)
        val tf = SimpleDateFormat(if (Scenes.isClock24h(c)) "HH:mm" else "h:mm a", loc)
        val df = SimpleDateFormat("EEE d", loc)

        if (ev.startMs in today until tomorrow) {
            return if (ev.allDay) I18n.resourceString(c, R.string.cal_today) else tf.format(Date(ev.startMs))
        }
        if (ev.startMs in tomorrow until dayAfter) {
            val base = I18n.resourceString(c, R.string.cal_tomorrow_short)
            return if (ev.allDay) base else "$base ${tf.format(Date(ev.startMs))}"
        }
        val base = df.format(Date(ev.startMs))
        return if (ev.allDay) base else "$base ${tf.format(Date(ev.startMs))}"
    }

    // =========================================================================
    // CALENDAR WIDGET CARD & MODAL
    // =========================================================================

    fun createCalendarWidgetCard(host: MainActivity): View {
        val card = HomeDashboard.createBaseGlassCard(host)

        val rootRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Left Apple-Calendar style day badge
        val badgeBg = GradientDrawable().apply {
            cornerRadius = dp(host, 10f).toFloat()
            setColor(0x20FFFFFF)
            setStroke(dp(host, 0.8f), 0x33FFFFFF)
        }
        val dayBadge = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = badgeBg
            outlineProvider = host.roundedOutline(floatArrayOf(dp(host, 10f).toFloat()))
            clipToOutline = true
        }

        val now = Date()
        val loc = I18n.locale(host)
        val dowTv = TextView(host).apply {
            text = SimpleDateFormat("EEE", loc).format(now).uppercase(loc)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            typeface = Ui.font(host, "semibold")
            gravity = Gravity.CENTER
            setBackgroundColor(0xD9EF4444.toInt())
            setPadding(0, dp(host, 2f), 0, dp(host, 2f))
        }
        dayBadge.addView(
            dowTv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val domTv = TextView(host).apply {
            text = SimpleDateFormat("d", loc).format(now)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Ui.font(host, "semibold")
            gravity = Gravity.CENTER
        }
        dayBadge.addView(
            domTv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        rootRow.addView(dayBadge, LinearLayout.LayoutParams(dp(host, 48f), dp(host, 56f)))

        // Right column: Header + upcoming events
        val col = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
        }
        val colp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(host, 10f)
        }

        val head = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(host)
        head.addView(dot, LinearLayout.LayoutParams(dp(host, 6f), dp(host, 6f)))
        val headerTitle = TextView(host)
        HomeDashboard.styleUnifiedWidgetHeader(
            host,
            dot,
            headerTitle,
            I18n.resourceString(host, R.string.text_dash_calendar)
        )
        head.addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val badgeTv = TextView(host).apply {
            setTextColor(0xA893C5FD.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            isSingleLine = true
        }
        head.addView(badgeTv)
        col.addView(
            head,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val linesBox = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
        }
        val lblp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(host, 4f)
        }
        col.addView(linesBox, lblp)

        rootRow.addView(col, colp)
        card.addView(
            rootRow,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val bindEmpty = {
            linesBox.removeAllViews()
            val tv = TextView(host).apply {
                text = I18n.resourceString(host, R.string.cal_empty_card)
                setTextColor(0x9EFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            linesBox.addView(tv)
        }
        bindEmpty()

        val appCtx = host.applicationContext
        IO.execute {
            val events = loadUpcomingEventsSync(appCtx, false)
            MAIN.post {
                if (!card.isAttachedToWindow && host.isFinishing) return@post
                linesBox.removeAllViews()
                if (events.isEmpty()) {
                    badgeTv.text = ""
                    bindEmpty()
                    return@post
                }
                val tmrw = startOfTodayMs() + 86_400_000L
                var todayCount = 0
                for (ev in events) {
                    if (ev.startMs < tmrw) todayCount++
                }
                badgeTv.text = if (todayCount > 0) {
                    I18n.resourceString(host, R.string.cal_badge_today, todayCount)
                } else {
                    I18n.resourceString(host, R.string.cal_badge_upcoming, events.size)
                }
                val max = minOf(3, events.size)
                for (i in 0 until max) {
                    val ev = events[i]
                    val rowTv = TextView(host).apply {
                        text = "${formatEventShortWhen(host, ev)}  ·  ${ev.title}"
                        setTextColor(if (i == 0) Color.WHITE else 0xCCFFFFFF.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    val rlp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (i > 0) topMargin = dp(host, 2f)
                    }
                    linesBox.addView(rowTv, rlp)
                }
            }
        }

        card.setOnClickListener { showCalendarModal(host) }
        return card
    }

    fun showCalendarModal(host: MainActivity) {
        val d = HomeDashboard.createNativeGlassDialog(host)
        val panel = HomeDashboard.createModalContainer(host, dp(host, 640f))

        val hdr = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val loc = I18n.locale(host)
        val todayStr = SimpleDateFormat("EEEE, d MMM", loc).format(Date())
        val titleTv = TextView(host).apply {
            text = "\uD83D\uDCC5  ${I18n.resourceString(host, R.string.text_dash_calendar)}  ·  $todayStr"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Ui.font(host, "semibold")
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        hdr.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = HomeDashboard.createActionPill(
            host,
            I18n.resourceString(host, R.string.text_close)
        ).apply {
            setOnClickListener { d.dismiss() }
        }
        hdr.addView(closeBtn)
        panel.addView(
            hdr,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Action pills row: [+ Add Event] [Google / Device Calendar] [iCal URL]
        val actionsRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val arlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(host, 12f)
            bottomMargin = dp(host, 12f)
        }

        val addEvBtn = HomeDashboard.createActionPill(
            host,
            "+ ${I18n.resourceString(host, R.string.cal_add_event)}"
        )
        val p1 = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(host, 8f)
        }
        actionsRow.addView(addEvBtn, p1)

        val permGranted = hasCalendarPermission(host)
        val syncBtn = HomeDashboard.createActionPill(
            host,
            if (permGranted) {
                I18n.resourceString(host, R.string.cal_google_synced)
            } else {
                I18n.resourceString(host, R.string.cal_sync_google)
            }
        )
        val p2 = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(host, 8f)
        }
        actionsRow.addView(syncBtn, p2)

        val icalUrl = getIcalUrl(host)
        val icalBtn = HomeDashboard.createActionPill(
            host,
            if (icalUrl.isEmpty()) {
                I18n.resourceString(host, R.string.cal_ical_url_btn)
            } else {
                I18n.resourceString(host, R.string.cal_ical_synced)
            }
        )
        actionsRow.addView(icalBtn)

        panel.addView(actionsRow, arlp)

        val listBox = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
        }
        HomeDashboard.addModalScrollList(host, panel, listBox, 270, 0)

        var reload: (() -> Unit)? = null
        reload = {
            listBox.removeAllViews()
            val loading = TextView(host).apply {
                text = I18n.resourceString(host, R.string.cal_loading)
                setTextColor(0x99FFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(host, 6f), dp(host, 12f), dp(host, 6f), dp(host, 12f))
            }
            listBox.addView(loading)

            val appCtx = host.applicationContext
            IO.execute {
                val events = loadUpcomingEventsSync(appCtx, true)
                MAIN.post {
                    listBox.removeAllViews()
                    if (events.isEmpty()) {
                        val none = TextView(host).apply {
                            text = I18n.resourceString(host, R.string.cal_no_upcoming_14d)
                            setTextColor(0xA8FFFFFF.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(dp(host, 8f), dp(host, 16f), dp(host, 8f), dp(host, 16f))
                        }
                        listBox.addView(none)
                        return@post
                    }
                    val activeLocale = I18n.locale(host)
                    val dayFmt = SimpleDateFormat("EEEE, d MMM", activeLocale)
                    val timeFmt = SimpleDateFormat(
                        if (Scenes.isClock24h(host)) "HH:mm" else "h:mm a",
                        activeLocale
                    )
                    val today = startOfTodayMs()
                    val tmrw = today + 86_400_000L
                    val dayAfter = tmrw + 86_400_000L
                    var lastDayHeader: String? = null

                    for (ev in events) {
                        val dayHeader = when {
                            ev.startMs in today until tmrw ->
                                I18n.resourceString(host, R.string.cal_header_today)
                            ev.startMs in tmrw until dayAfter ->
                                I18n.resourceString(host, R.string.cal_header_tomorrow)
                            else ->
                                dayFmt.format(Date(ev.startMs)).uppercase(activeLocale)
                        }
                        if (dayHeader != lastDayHeader) {
                            lastDayHeader = dayHeader
                            val dh = TextView(host).apply {
                                text = dayHeader
                                setTextColor(0xFF93C5FD.toInt())
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Ui.font(host, "semibold")
                                letterSpacing = 0.06f
                            }
                            val dhlp = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply {
                                topMargin = if (listBox.childCount > 0) dp(host, 10f) else dp(host, 2f)
                                bottomMargin = dp(host, 4f)
                            }
                            listBox.addView(dh, dhlp)
                        }

                        val rbg = GradientDrawable().apply {
                            cornerRadius = dp(host, 11f).toFloat()
                            setColor(0x18FFFFFF)
                        }
                        val row = LinearLayout(host).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            clipChildren = false
                            clipToPadding = false
                            setPadding(dp(host, 12f), dp(host, 8f), dp(host, 12f), dp(host, 8f))
                            background = rbg
                        }

                        val tTv = TextView(host).apply {
                            text = if (ev.allDay) {
                                I18n.resourceString(host, R.string.cal_all_day)
                            } else {
                                timeFmt.format(Date(ev.startMs))
                            }
                            setTextColor(0xFFBFDBFE.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            typeface = Ui.font(host, "semibold")
                        }
                        row.addView(tTv, LinearLayout.LayoutParams(dp(host, 68f), ViewGroup.LayoutParams.WRAP_CONTENT))

                        val mid = LinearLayout(host).apply {
                            orientation = LinearLayout.VERTICAL
                        }
                        val eTitle = TextView(host).apply {
                            text = ev.title
                            setTextColor(Color.WHITE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                        }
                        mid.addView(eTitle)

                        val srcLabel = when (ev.source) {
                            "device" -> I18n.resourceString(host, R.string.cal_source_device)
                            "ical" -> "iCal"
                            else -> I18n.resourceString(host, R.string.cal_source_local)
                        }
                        val subLine = if (ev.location.isNotEmpty()) "${ev.location} · $srcLabel" else srcLabel
                        val eSub = TextView(host).apply {
                            text = subLine
                            setTextColor(0x88FFFFFF.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                        }
                        mid.addView(eSub)
                        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                        if ("local" == ev.source) {
                            val del = HomeDashboard.createActionPill(host, "\u2715").apply {
                                setPadding(dp(host, 10f), dp(host, 5f), dp(host, 10f), dp(host, 5f))
                                setOnClickListener {
                                    deleteLocalEvent(host, ev.id)
                                    reload?.invoke()
                                    HomeDashboard.refreshHostDashboardAndFocus(host, HomeDashboard.WIDGET_CALENDAR)
                                }
                            }
                            row.addView(del)
                        }

                        val rlp = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            bottomMargin = dp(host, 5f)
                        }
                        listBox.addView(row, rlp)
                    }
                }
            }
        }
        reload.invoke()

        addEvBtn.setOnClickListener {
            promptAddEventDialog(host) {
                reload?.invoke()
                HomeDashboard.refreshHostDashboardAndFocus(host, HomeDashboard.WIDGET_CALENDAR)
            }
        }

        syncBtn.setOnClickListener {
            if (!hasCalendarPermission(host)) {
                d.dismiss()
                host.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CALENDAR_PERM)
            } else {
                reload?.invoke()
                host.toast(I18n.resourceString(host, R.string.cal_synced_toast))
            }
        }

        icalBtn.setOnClickListener {
            promptIcalUrlDialog(host) {
                d.dismiss()
                showCalendarModal(host)
                HomeDashboard.refreshHostDashboardAndFocus(host, HomeDashboard.WIDGET_CALENDAR)
            }
        }

        HomeDashboard.presentNativeGlassDialog(host, d, panel)
        addEvBtn.requestFocus()
    }

    fun promptAddEventDialog(c: Context, onAdded: Runnable?) {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(c, 16f)
            setPadding(pad, dp(c, 10f), pad, dp(c, 4f))
        }

        val titleEt = EditText(c).apply {
            hint = I18n.resourceString(c, R.string.cal_event_title_hint)
            isSingleLine = true
        }
        box.addView(titleEt)

        val df = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dateEt = EditText(c).apply {
            hint = "YYYY-MM-DD"
            setText(df.format(Date()))
            isSingleLine = true
        }
        box.addView(dateEt)

        val timeEt = EditText(c).apply {
            hint = I18n.resourceString(c, R.string.cal_event_time_hint)
            isSingleLine = true
        }
        box.addView(timeEt)

        val ad = AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(I18n.resourceString(c, R.string.cal_add_event_dialog_title))
            .setView(box)
            .setPositiveButton(I18n.resourceString(c, R.string.text_add)) { _, _ ->
                val title = titleEt.text?.toString()?.trim() ?: ""
                val dateStr = dateEt.text?.toString()?.trim() ?: ""
                val timeStr = timeEt.text?.toString()?.trim() ?: ""
                if (title.isEmpty()) return@setPositiveButton
                try {
                    val base = df.parse(dateStr.ifEmpty { df.format(Date()) })
                    val cal = Calendar.getInstance().apply {
                        if (base != null) time = base
                    }
                    val allDay = timeStr.isEmpty()
                    if (!allDay) {
                        val parts = timeStr.split(":")
                        val hh = if (parts.isNotEmpty()) parts[0].trim().toInt() else 9
                        val mm = if (parts.size > 1) parts[1].trim().toInt() else 0
                        cal.set(Calendar.HOUR_OF_DAY, hh.coerceIn(0, 23))
                        cal.set(Calendar.MINUTE, mm.coerceIn(0, 59))
                    } else {
                        cal.set(Calendar.HOUR_OF_DAY, 0)
                        cal.set(Calendar.MINUTE, 0)
                    }
                    cal.set(Calendar.SECOND, 0)
                    cal.set(Calendar.MILLISECOND, 0)
                    addLocalEvent(c, title, cal.timeInMillis, allDay)
                    onAdded?.run()
                } catch (_: Throwable) {
                }
            }
            .setNegativeButton(I18n.resourceString(c, R.string.text_cancel), null)
            .show()
        Ui.setupDialogEditText(titleEt, ad)
    }

    fun promptIcalUrlDialog(c: Context, onSaved: Runnable?) {
        val et = EditText(c).apply {
            hint = "https://calendar.google.com/calendar/ical/.../basic.ics"
            setText(getIcalUrl(c))
            isSingleLine = true
        }
        val ad = AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(I18n.resourceString(c, R.string.cal_ical_dialog_title))
            .setMessage(I18n.resourceString(c, R.string.cal_ical_dialog_msg))
            .setView(et)
            .setPositiveButton(I18n.resourceString(c, R.string.text_save)) { _, _ ->
                setIcalUrl(c, et.text?.toString() ?: "")
                onSaved?.run()
            }
            .setNegativeButton(I18n.resourceString(c, R.string.text_cancel), null)
            .show()
        Ui.setupDialogEditText(et, ad)
    }
}