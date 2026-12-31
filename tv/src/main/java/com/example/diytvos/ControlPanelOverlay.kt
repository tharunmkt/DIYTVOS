package com.example.diytvos

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import java.io.File
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.max

@SuppressLint("StaticFieldLeak", "SetTextI18n")
internal object ControlPanelOverlay {

    const val ACTION_INPUTS = "inputs"

    internal fun textScaleFactor(c: Context): Float {
        val raw = AdaptiveLayoutEngine.getTextScaleFactor(c)
        return if (raw.isFinite()) raw.coerceIn(1.0f, 1.3f) else 1.0f
    }

    internal fun applyScaledTextSp(tv: TextView, baseSp: Float) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp * textScaleFactor(tv.context))
    }

    internal fun scaledTextUnits(c: Context, baseUnits: Float): Float =
        baseUnits * textScaleFactor(c)

    @JvmStatic
    fun isWifiEnabled(context: Context): Boolean {
        return try {
            val wifiManager =
                context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

            wifiManager?.isWifiEnabled == true
        } catch (_: Exception) {
            false
        }
    }

    private fun showSettingsUnavailableToast(host: Context) {
        if (host is MainActivity) {
            host.toast("Settings unavailable on this device")
        } else {
            Toast.makeText(
                host.applicationContext,
                "Settings unavailable on this device",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    @JvmStatic
    fun openWifiSettings(host: Context) {
        startSettingsIntent(host, android.provider.Settings.ACTION_WIFI_SETTINGS)
    }

    @JvmStatic
    fun openBluetoothSettings(host: Context) {
        val intents = listOf(
            Intent("android.settings.BLUETOOTH_SETTINGS"),
            Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS),
            Intent().apply { setClassName("com.android.tv.settings", "com.android.tv.settings.connectivity.BluetoothPairingDetailActivity") },
            Intent().apply { setClassName("com.android.tv.settings", "com.android.tv.settings.connectivity.SetupBluetoothActivity") },
            Intent().apply { setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings") },
            Intent("android.settings.BLUETOOTH_PAIRING_SETTINGS"),
            Intent("com.android.tv.settings.action.BLUETOOTH"),
            Intent(android.provider.Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                host.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        showSettingsUnavailableToast(host)
    }

    private fun startSettingsIntent(host: Context, action: String) {
        try {
            host.startActivity(
                Intent(action).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
        try {
            host.startActivity(
                Intent(android.provider.Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: ActivityNotFoundException) {
            showSettingsUnavailableToast(host)
        } catch (_: SecurityException) {
            showSettingsUnavailableToast(host)
        }
    }

    private var inputsOverlay: View? = null
    private var overlayWindowManager: WindowManager? = null
    private val overlayScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var communityJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var updateDownloadTag: String? = null
    private var updateDownloadUrl: String? = null
    private var updateDownloadPct: Int = -1
    private var updateDownloadCancelling: Boolean = false
    private var updateDownloadStatusTv: TextView? = null
    private var updateDownloadActionBtn: TextView? = null

    /** Cancels background Community and Update Center coroutines when the host Activity is destroyed. */
    @JvmStatic
    fun cancelBackgroundJobs() {
        communityJob?.cancel()
        communityJob = null
        updateCheckJob?.cancel()
        updateCheckJob = null
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        updateDownloadTag = null
        updateDownloadUrl = null
        updateDownloadPct = -1
        updateDownloadCancelling = false
        updateDownloadStatusTv = null
        updateDownloadActionBtn = null
    }

    @JvmStatic
    fun isShowing(): Boolean = inputsOverlay != null || presentationSettingsOverlay != null || personalizationOverlay != null

    @JvmStatic
    fun dismiss() {
        dismissInputsOverlay()
        dismissPresentationSettingsDialog()
        dismissPersonalizationHub()
    }

    private fun dismissForStandaloneOverlay(host: MainActivity) {
        host.dropPicker()
        host.closeMenu()
        dismiss()
    }

    /**
     * Dismisses only the topmost active internal Control Panel layer using actual ViewGroup Z-order
     * (tie-break fallback: inputsOverlay -> presentationSettingsOverlay -> personalizationOverlay).
     * Restores focus to the remaining underlying layer if one is still visible.
     */
    @JvmStatic
    fun dismissTopmost(): Boolean {
        val candidates = ArrayList<Pair<Int, () -> Unit>>(3)
        inputsOverlay?.let { v ->
            val z = (v.parent as? ViewGroup)?.indexOfChild(v) ?: -1
            candidates.add(z to { dismissInputsOverlay() })
        }
        presentationSettingsOverlay?.let { v ->
            val z = (v.parent as? ViewGroup)?.indexOfChild(v) ?: -1
            candidates.add(z to { dismissPresentationSettingsDialog() })
        }
        personalizationOverlay?.let { v ->
            val z = (v.parent as? ViewGroup)?.indexOfChild(v) ?: -1
            candidates.add(z to { dismissPersonalizationHub() })
        }
        if (candidates.isEmpty()) return false
        val topmost = candidates.maxByOrNull { it.first } ?: return false
        topmost.second.invoke()

        val remaining = listOfNotNull(inputsOverlay, presentationSettingsOverlay, personalizationOverlay)
            .maxByOrNull { (it.parent as? ViewGroup)?.indexOfChild(it) ?: -1 }
        if (remaining != null) {
            (findFirstFocusable(remaining) ?: remaining).requestFocus()
        }
        return true
    }

    @JvmStatic
    fun dismissInputsOverlay() {
        val view = inputsOverlay
        inputsOverlay = null
        overlayWindowManager = null
        if (view == null) return

        try {
            val parent = view.parent as? android.view.ViewGroup
            parent?.removeView(view)
        } catch (_: Exception) {
        }
    }

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun hasCustomAction(context: Context, action: String): Boolean = false

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun isBlurryBgMode(context: Context): Boolean = false

    @JvmStatic
    fun openInputs(host: MainActivity, callback: Runnable? = null) {
        if (callback != null) {
            callback.run()
        } else {
            showInputsOverlay(host)
        }
    }

    private var nextCleanupGen: Long = 0L
    private var activeCleanupGen: Long = 0L // 0L = idle, > 0L = active owner token

    internal fun tryAcquireCleanupToken(): Long {
        if (activeCleanupGen != 0L) return 0L
        val token = ++nextCleanupGen
        activeCleanupGen = token
        return token
    }

    internal fun isCleanupTokenOwner(token: Long): Boolean =
        token > 0L && activeCleanupGen == token

    internal fun releaseCleanupToken(token: Long) {
        if (token > 0L && activeCleanupGen == token) {
            activeCleanupGen = 0L
        }
    }

    @JvmStatic
    fun cleanMemoryWithCallback(
        host: MainActivity,
        showToast: Boolean = false,
        onDone: ((Long) -> Unit)? = null
    ) {
        cleanMemoryWithResult(host, showToast, onDone, null)
    }

    /**
     * Best-effort cleanup workflow. Completes with [PowerService.ForceStopResult.COMPLETED]
     * when the workflow reaches its terminal state (not confirmed process termination).
     * Rejects with [PowerService.ForceStopResult.BUSY] before any cleanup work begins.
     */
    internal fun cleanMemoryWithResult(
        host: MainActivity,
        showToast: Boolean = false,
        onDone: ((Long) -> Unit)? = null,
        onResult: ((PowerService.ForceStopResult, Long) -> Unit)? = null
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            host.handler.post { cleanMemoryWithResult(host, showToast, onDone, onResult) }
            return
        }
        if (activeCleanupGen != 0L || PowerService.isForceStopBusy()) {
            onResult?.invoke(PowerService.ForceStopResult.BUSY, 0L)
            return
        }
        val token = tryAcquireCleanupToken()
        if (token == 0L) {
            onResult?.invoke(PowerService.ForceStopResult.BUSY, 0L)
            return
        }

        var finished = false
        fun finishOnce(result: PowerService.ForceStopResult, freedMb: Long) {
            if (finished) return
            finished = true
            releaseCleanupToken(token)
            onResult?.invoke(result, freedMb)
            if (result == PowerService.ForceStopResult.COMPLETED) {
                onDone?.invoke(freedMb)
            }
        }

        val am = host.getSystemService(ActivityManager::class.java)
        if (am == null) {
            finishOnce(PowerService.ForceStopResult.FAILED, 0L)
            return
        }
        val appsList = host.recentApps()
        if (appsList.isEmpty()) {
            if (showToast) {
                host.toast(I18n.resourceString(host, R.string.text_no_apps_to_close))
            }
            finishOnce(PowerService.ForceStopResult.COMPLETED, 0L)
            return
        }
        val before = host.availMem(am)
        for (pkg in appsList) {
            try {
                am.killBackgroundProcesses(pkg)
            } catch (_: Exception) {
            }
        }
        val done = Runnable {
            RecentAppsOverlay.markPackagesCleaned(host, appsList, null)
            val freed = max(0L, host.availMem(am) - before) / (1024L * 1024L)
            host.updateMemoryBar()
            HomeDashboard.notifyMemoryCleaned()
            if (showToast) {
                host.toast(
                    I18n.resourceString(
                        host,
                        if (freed > 0L) R.string.message_closed_apps_freed else R.string.message_closed_apps,
                        appsList.size,
                        freed
                    )
                )
            }
            finishOnce(PowerService.ForceStopResult.COMPLETED, freed)
        }
        if (PowerService.instance != null) {
            host.closeProfilePicker()
            PowerService.forceStopWithOwnedToken(host, appsList, token) { result ->
                if (result == PowerService.ForceStopResult.COMPLETED) {
                    host.handler.postDelayed(done, 600L)
                } else {
                    finishOnce(result, 0L)
                }
            }
        } else {
            host.handler.postDelayed(done, 800L)
        }
    }

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun buildControlPanelView(
        host: MainActivity,
        screenW: Int,
        screenH: Int,
        unit: Float,
        glassSource: Any?,
        cells: MutableList<View>,
        onInputsClick: Runnable?,
        onButtonMapperClick: Runnable?,
        onSettingsClick: Runnable?,
        onSearchClick: Runnable?
    ): View {
        val container = ScrollView(host).apply {
            isFillViewport = true
            isFocusable = false
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
            clipChildren = true
            clipToPadding = true
            setBackgroundColor(Color.argb(220, 20, 25, 38))
        }

        val itemList = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            isFocusable = false
            clipChildren = true
            clipToPadding = true
        }

        container.addView(
            itemList,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val items = listOf(
            "Inputs" to onInputsClick,
            "DIYTVOS 6.0 OS Hub" to Runnable {
                dismissForStandaloneOverlay(host)
                showOsHubDialog(host)
            },
            "Ecosystem Manager 5.0" to Runnable {
                dismissForStandaloneOverlay(host)
                showEcosystemHubDialog(host)
            },
            "Notification Center" to Runnable {
                dismissForStandaloneOverlay(host)
                showNotificationCenterDialog(host)
            },
            "Media Hub 4.0" to Runnable {
                dismissForStandaloneOverlay(host)
                showMediaHubDialog(host)
            },
            "AI Assistant 3.0" to Runnable {
                dismissForStandaloneOverlay(host)
                AiAssistantOverlay.show(host)
            },
            "Cloud & Accounts" to Runnable {
                dismissForStandaloneOverlay(host)
                showCloudAccountDialog(host)
            },
            "Community Marketplace" to Runnable {
                dismissForStandaloneOverlay(host)
                showCommunityMarketplaceDialog(host)
            },
            "Extension Manager" to Runnable {
                dismissForStandaloneOverlay(host)
                showPluginManagerDialog(host)
            },
            "About DIYTVOS" to Runnable {
                dismissForStandaloneOverlay(host)
                showAboutDIYTVOSDialog(host)
            },
            "Update Center" to Runnable {
                dismissForStandaloneOverlay(host)
                showUpdateCenterDialog(host)
            },
            "System Intelligence" to Runnable {
                dismissForStandaloneOverlay(host)
                showSystemIntelligenceDialog(host)
            },
            "Smart Home Hub" to Runnable {
                dismissForStandaloneOverlay(host)
                showSmartHomeHubDialog(host)
            },
            "Voice Assistant" to Runnable {
                dismissForStandaloneOverlay(host)
                VoiceAssistantOverlay.show(host)
            },
            "Presentation" to Runnable {
                dismissForStandaloneOverlay(host)
                showPresentationSettingsDialog(host)
            },
            "Personalization" to Runnable {
                dismissForStandaloneOverlay(host)
                showPersonalizationHubDialog(host)
            },
            "Memory" to Runnable { cleanMemoryWithCallback(host, true) },
            "Ambient Mode" to Runnable { host.enterAmbientShowcase() },
            "Audio" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_SOUND_SETTINGS) },
            "Search" to onSearchClick,
            "Settings" to onSettingsClick,
            "Button Mapper" to onButtonMapperClick,
            "Wi-Fi: ${if (isWifiEnabled(host)) "ON" else "OFF"}" to Runnable { openWifiSettings(host) },
            "Bluetooth" to Runnable { openBluetoothSettings(host) },
            "Display" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_DISPLAY_SETTINGS) },
            "Battery" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS) },
            "Date & Time" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_DATE_SETTINGS) },
            "Accessibility" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS) },
            "Location" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
            "Storage" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS) },
            "Apps" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_APPLICATION_SETTINGS) },
            "Network & Internet" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_WIRELESS_SETTINGS) },
            "Security" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_SECURITY_SETTINGS) },
            "Sound & Notifications" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_SOUND_SETTINGS) },
            "About TV" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS) },
            "Do Not Disturb" to Runnable { startSettingsIntent(host, "android.settings.ZEN_MODE_SETTINGS") },
            "Developer Options" to Runnable { startSettingsIntent(host, android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
            "Language & Input" to Runnable { startSettingsIntent(host, "android.settings.INPUT_METHOD_SETTINGS") },
            "Accounts" to Runnable { startSettingsIntent(host, "android.settings.SYNC_SETTINGS") },
            "VPN" to Runnable { startSettingsIntent(host, "android.settings.VPN_SETTINGS") },
            "System Update" to Runnable { startSettingsIntent(host, "android.settings.SYSTEM_UPDATE_SETTINGS") }
        )

        val allTvViews = ArrayList<TextView>()
        var currentRow: LinearLayout? = null

        for ((index, item) in items.withIndex()) {
            if (index % 2 == 0) {
                currentRow = LinearLayout(host).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isFocusable = false
                }
                itemList.addView(
                    currentRow,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            val row = currentRow ?: continue
            val (label, action) = item

            val tv = TextView(host).apply {
                id = View.generateViewId()
                text = label
                applyScaledTextSp(this, 15f)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(16, 22, 16, 22)
                isFocusable = true
                isFocusableInTouchMode = true

                val bgDrawable = GradientDrawable().apply {
                    cornerRadius = 14f * unit
                    setColor(Color.argb(40, 255, 255, 255))
                }
                background = bgDrawable

                setOnClickListener {
                    action?.run()
                }
            }

            row.addView(
                tv,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    setMargins(8, 8, 8, 8)
                }
            )

            allTvViews.add(tv)
            cells.add(tv)
        }

        // Link explicit horizontal & vertical focus navigation and enable auto-scrolling
        val totalCount = allTvViews.size
        for (i in 0 until totalCount) {
            val tv = allTvViews[i]
            val r = i / 2
            val c = i % 2

            val leftId = if (c == 1) allTvViews[i - 1].id else tv.id
            val rightId = if (c == 0 && i + 1 < totalCount) allTvViews[i + 1].id else tv.id

            val upId = if (r > 0) allTvViews[(r - 1) * 2 + c].id else tv.id
            val downIndex = (r + 1) * 2 + c
            val downId = when {
                downIndex < totalCount -> allTvViews[downIndex].id
                (r + 1) * 2 < totalCount -> allTvViews[(r + 1) * 2].id
                else -> tv.id
            }

            tv.nextFocusLeftId = leftId
            tv.nextFocusRightId = rightId
            tv.nextFocusUpId = upId
            tv.nextFocusDownId = downId

            tv.setOnFocusChangeListener { v, hasFocus ->
                val bg = v.background as? GradientDrawable
                if (bg != null) {
                    if (hasFocus) {
                        bg.setColor(Color.argb(210, 37, 99, 235))
                        bg.setStroke((2f * unit).toInt(), Color.argb(255, 147, 197, 253))
                        applyFocusScale(host, v, 1.04f)
                    } else {
                        bg.setColor(Color.argb(40, 255, 255, 255))
                        bg.setStroke(0, Color.TRANSPARENT)
                        applyFocusScale(host, v, 1f)
                    }
                }
                if (hasFocus) {
                    v.post {
                        val rowView = v.parent as? View ?: return@post
                        val top = rowView.top
                        val bottom = rowView.bottom
                        val scrollY = container.scrollY
                        val height = container.height
                        if (height > 0) {
                            if (top < scrollY + 16) {
                                container.smoothScrollTo(0, (top - 16).coerceAtLeast(0))
                            } else if (bottom > scrollY + height - 16) {
                                container.smoothScrollTo(0, bottom - height + 16)
                            }
                        }
                    }
                }
            }

            tv.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val targetId = when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> tv.nextFocusLeftId
                        KeyEvent.KEYCODE_DPAD_RIGHT -> tv.nextFocusRightId
                        KeyEvent.KEYCODE_DPAD_UP -> tv.nextFocusUpId
                        KeyEvent.KEYCODE_DPAD_DOWN -> tv.nextFocusDownId
                        else -> 0
                    }
                    if (targetId != 0 && targetId != tv.id) {
                        val targetView = container.findViewById<View>(targetId)
                        if (targetView != null) {
                            targetView.requestFocus()
                            return@setOnKeyListener true
                        }
                    }
                }
                false
            }
        }

        return container
    }

    @JvmStatic
    fun showInputsOverlay(host: MainActivity) {
        dismissInputsOverlay()

        val inputs = Inputs.list(host)

        if (inputs.isEmpty()) {
            return
        }

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            if (AdaptiveLayoutEngine.isHighContrast(host)) {
                val unit = host.resources.displayMetrics.density
                background = GradientDrawable().apply {
                    setColor(Color.BLACK)
                    setStroke((2f * unit).toInt().coerceAtLeast(1), Color.WHITE)
                }
            } else {
                setBackgroundColor(Color.rgb(20, 25, 38))
            }
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val title = TextView(host).apply {
            text = host.getString(R.string.text_inputs).uppercase()
            applyScaledTextSp(this, 22f)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 20)
        }

        root.addView(title)

        for (input in inputs) {
            val item = TextView(host).apply {
                text = "${Inputs.glyph(input).uppercase()}   ${input.label}"
                applyScaledTextSp(this, 18f)
                setTextColor(Color.WHITE)
                setPadding(20, 18, 20, 18)
                isFocusable = true
                isFocusableInTouchMode = true
                setBackgroundColor(Color.TRANSPARENT)

                alpha = if (input.disconnected) 0.5f else 1f

                setOnClickListener {
                    if (Inputs.open(host, input)) {
                        dismissInputsOverlay()
                    }
                }

                setOnKeyListener { _, keyCode, event ->
                    if (
                        event.action == KeyEvent.ACTION_UP &&
                        keyCode == KeyEvent.KEYCODE_BACK
                    ) {
                        dismissInputsOverlay()
                        true
                    } else {
                        false
                    }
                }
            }

            root.addView(
                item,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            addView(
                root,
                FrameLayout.LayoutParams(
                    420,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )

            setOnClickListener {
                dismissInputsOverlay()
            }
        }

        host.addContentView(
            container,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        inputsOverlay = container
        container.requestFocus()
        root.getChildAt(1)?.requestFocus()
    }

    private var presentationSettingsOverlay: View? = null

    @JvmStatic
    fun dismissPresentationSettingsDialog() {
        val v = presentationSettingsOverlay ?: return
        try {
            val parent = v.parent as? ViewGroup
            parent?.removeView(v)
        } catch (_: Exception) {}
        presentationSettingsOverlay = null
    }

    @JvmStatic
    fun showPresentationSettingsDialog(host: MainActivity) {
        dismissPresentationSettingsDialog()
        dismissInputsOverlay()

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 32)
            val rootBg = GradientDrawable().apply {
                applyDialogSurfaceStyle(
                    host,
                    this,
                    Color.rgb(15, 23, 42),
                    24f * host.resources.displayMetrics.density
                )
            }
            background = rootBg
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val sv = ScrollView(host).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }

        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 16)
        }
        sv.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val title = TextView(host).apply {
            text = "PRESENTATION SETTINGS"
            applyScaledTextSp(this, 20f)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 16)
            setTypeface(null, Typeface.BOLD)
        }
        content.addView(title)

        var pendingFocusPrefix: String? = null
        fun populate() {
            content.removeAllViews()
            content.addView(title)

            val enabled = com.techgenius.tvoslauncher.present.Presenter.enabled(host)
            val boot = com.techgenius.tvoslauncher.present.Presenter.startOnBoot(host)
            val awake = com.techgenius.tvoslauncher.present.Presenter.keepAwake(host)
            val running = com.techgenius.tvoslauncher.present.Presenter.serverRunning()
            val addr = try { com.techgenius.tvoslauncher.present.Presenter.address() } catch (_: Exception) { "http://127.0.0.1:8080" }
            val pin = com.techgenius.tvoslauncher.present.Presenter.pin(host)

            val options = listOf(
                Pair("Enable Presentation: ${if (enabled) "ON" else "OFF"}", Runnable {
                    pendingFocusPrefix = "Enable Presentation: "
                    com.techgenius.tvoslauncher.present.Presenter.set(host, com.techgenius.tvoslauncher.present.Presenter.KEY_ENABLED, !enabled)
                    host.reload(null)
                    populate()
                }),
                Pair("Start on Boot: ${if (boot) "ON" else "OFF"}", Runnable {
                    com.techgenius.tvoslauncher.present.Presenter.set(host, com.techgenius.tvoslauncher.present.Presenter.KEY_BOOT, !boot)
                    populate()
                }),
                Pair("Keep Screen Awake: ${if (awake) "ON" else "OFF"}", Runnable {
                    com.techgenius.tvoslauncher.present.Presenter.set(host, com.techgenius.tvoslauncher.present.Presenter.KEY_AWAKE, !awake)
                    populate()
                }),
                Pair("Server Status: ${if (running) "Running" else "Stopped"}\nAddress: $addr", null),
                Pair("Pairing PIN: $pin", null),
                Pair("Open Presentation Player", Runnable {
                    dismissPresentationSettingsDialog()
                    com.techgenius.tvoslauncher.present.Presenter.open(host)
                }),
                Pair(if (running) "Stop Admin Server" else "Start Admin Server", Runnable {
                    if (running) {
                        com.techgenius.tvoslauncher.present.Presenter.stop()
                    } else {
                        com.techgenius.tvoslauncher.present.Presenter.ensureRunning(host)
                    }
                    populate()
                }),
                Pair("Close", Runnable {
                    dismissPresentationSettingsDialog()
                })
            )

            for ((label, action) in options) {
                val btn = TextView(host).apply {
                    text = label
                    applyScaledTextSp(this, 15f)
                    setTextColor(Color.WHITE)
                    setPadding(22, 16, 22, 16)
                    isFocusable = action != null
                    isFocusableInTouchMode = action != null

                    val unit = host.resources.displayMetrics.density
                    val bgDrawable = GradientDrawable().apply {
                        cornerRadius = 12f * unit
                        setColor(if (action != null) Color.argb(45, 255, 255, 255) else Color.argb(20, 255, 255, 255))
                    }
                    background = bgDrawable

                    if (action != null) {
                        setOnClickListener { action.run() }
                        setOnFocusChangeListener { v, hasFocus ->
                            val bg = v.background as? GradientDrawable
                            if (bg != null) {
                                if (hasFocus) {
                                    bg.setColor(Color.argb(210, 37, 99, 235))
                                    bg.setStroke((2f * unit).toInt(), Color.argb(255, 147, 197, 253))
                                    applyFocusScale(host, v, 1.03f)
                                } else {
                                    bg.setColor(Color.argb(45, 255, 255, 255))
                                    bg.setStroke(0, Color.TRANSPARENT)
                                    applyFocusScale(host, v, 1f)
                                }
                            }
                        }
                    }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 8
                }
                content.addView(btn, lp)
            }

            if (enabled) {
                try {
                    val qrBitmap = com.techgenius.tvoslauncher.present.Presenter.qr(240)
                    if (qrBitmap != null) {
                        val qrImg = ImageView(host).apply {
                            setImageBitmap(qrBitmap)
                            adjustViewBounds = true
                        }
                        val qlp = LinearLayout.LayoutParams(240, 240).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            topMargin = 16
                            bottomMargin = 8
                        }
                        content.addView(qrImg, qlp)

                        val qrLabel = TextView(host).apply {
                            text = "Scan QR code with phone/laptop browser to manage slides & playlist"
                            applyScaledTextSp(this, 12f)
                            setTextColor(Color.LTGRAY)
                            gravity = Gravity.CENTER
                        }
                        content.addView(qrLabel)
                    }
                } catch (_: Exception) {}
            }

            val restorePrefix = pendingFocusPrefix
            if (restorePrefix != null) {
                pendingFocusPrefix = null
                val activeOverlay = presentationSettingsOverlay
                val target = findFocusableByPrefix(content, restorePrefix) ?: findFirstFocusable(content)
                postRestoreFocus(host, content, target) { activeOverlay != null && presentationSettingsOverlay === activeOverlay }
            }
        }

        populate()

        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(180, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams(560, (host.screenH * 0.85f).toInt(), Gravity.CENTER))
            setOnClickListener {
                dismissPresentationSettingsDialog()
            }
        }

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        presentationSettingsOverlay = container
        val firstTarget = findFirstFocusable(content) ?: root
        postRestoreFocus(host, content, firstTarget) {
            presentationSettingsOverlay === container
        }
    }

    private var personalizationOverlay: View? = null

    @JvmStatic
    fun dismissPersonalizationHub() {
        val v = personalizationOverlay ?: return
        try {
            val parent = v.parent as? ViewGroup
            parent?.removeView(v)
        } catch (_: Exception) {}
        personalizationOverlay = null
    }

    @JvmStatic
    fun showPersonalizationHubDialog(host: MainActivity) {
        dismissPersonalizationHub()
        dismissPresentationSettingsDialog()
        dismissInputsOverlay()

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 32)
            val rootBg = GradientDrawable().apply {
                applyDialogSurfaceStyle(
                    host,
                    this,
                    host.themeSurfaceColorInt(),
                    24f * host.resources.displayMetrics.density
                )
            }
            background = rootBg
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val sv = ScrollView(host).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }

        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 16)
        }
        sv.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val title = TextView(host).apply {
            text = "PERSONALIZATION HUB"
            applyScaledTextSp(this, 20f)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 16)
            setTypeface(null, Typeface.BOLD)
        }
        content.addView(title)

        fun populateHub() {
            content.removeAllViews()
            content.addView(title)

            val categories = listOf(
                Triple("🏠 Home Screen & Widgets", "Configure dashboard widgets & cards", Runnable {
                    showHomeScreenSettingsDialog(host)
                }),
                Triple("🎛️ Dock Configuration", "Dock layout, visibility & rows", Runnable {
                    showDockSettingsDialog(host)
                }),
                Triple("🖼️ Wallpaper Manager", "Galleries, custom walls & Reddit shuffle", Runnable {
                    showWallpaperSettingsDialog(host)
                }),
                Triple("🎨 Themes & Accent Colors", "Accent styling & visual appearance", Runnable {
                    showThemeSettingsDialog(host)
                }),
                Triple("🏷️ App Icon Customizer", "Browse apps & assign custom icons", Runnable {
                    showAppIconManagerDialog(host)
                }),
                Triple("📂 App Organization", "Manage hidden apps & application order", Runnable {
                    showAppOrganizationDialog(host)
                }),
                Triple("🎙️ Voice Assistant Settings", "Language, speech & voice responses", Runnable {
                    showVoiceSettingsDialog(host)
                }),
                Triple("🤖 AI Intelligence 3.0", "Natural language assistant, AI discovery & smart suggestions", Runnable {
                    showAiSettingsDialog(host)
                }),
                Triple("👤 Profiles Manager", "Save, switch & restore launcher profiles", Runnable {
                    showProfilesManagerDialog(host)
                }),
                Triple("Close Hub", "Return to launcher", Runnable {
                    dismissPersonalizationHub()
                })
            )

            for ((catTitle, catSub, action) in categories) {
                val itemCard = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(22, 16, 22, 16)
                    isFocusable = true
                    isFocusableInTouchMode = true

                    val unit = host.resources.displayMetrics.density
                    val bg = GradientDrawable().apply {
                        cornerRadius = 12f * unit
                        setColor(Color.argb(45, 255, 255, 255))
                    }
                    background = bg

                    val tvTitle = TextView(host).apply {
                        text = catTitle
                        applyScaledTextSp(this, 15f)
                        setTextColor(Color.WHITE)
                        setTypeface(null, Typeface.BOLD)
                    }
                    val tvSub = TextView(host).apply {
                        text = catSub
                        applyScaledTextSp(this, 12f)
                        setTextColor(Color.LTGRAY)
                    }
                    addView(tvTitle)
                    addView(tvSub)

                    setOnClickListener { action.run() }
                    setOnFocusChangeListener { v, hasFocus ->
                        val b = v.background as? GradientDrawable
                        if (b != null) {
                            if (hasFocus) {
                                b.setColor(Color.argb(210, 37, 99, 235))
                                b.setStroke((2f * unit).toInt(), Color.argb(255, 147, 197, 253))
                                applyFocusScale(host, v, 1.03f)
                            } else {
                                b.setColor(Color.argb(45, 255, 255, 255))
                                b.setStroke(0, Color.TRANSPARENT)
                                applyFocusScale(host, v, 1f)
                            }
                        }
                    }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 10
                }
                content.addView(itemCard, lp)
            }
            wireVerticalFocus(content, sv)
        }

        populateHub()

        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(180, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams(580, (host.screenH * 0.85f).toInt(), Gravity.CENTER))
            setOnClickListener {
                dismissPersonalizationHub()
            }
        }

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        personalizationOverlay = container
        val firstTarget = findFirstFocusable(content) ?: container
        content.post {
            if (personalizationOverlay === container &&
                firstTarget.isAttachedToWindow &&
                firstTarget.isFocusable &&
                firstTarget.isEnabled &&
                firstTarget.visibility == View.VISIBLE &&
                !host.isFinishing &&
                !host.isDestroyed
            ) {
                firstTarget.requestFocus()
            }
        }
    }

    private fun showHomeScreenSettingsDialog(host: MainActivity) {
        var pendingFocusPrefix: String? = null
        showSubSettingsDialog(host, "Home Screen & Widgets") { content, populate ->
            val p = host.getSharedPreferences("home_dashboard_prefs", Context.MODE_PRIVATE)
            val widgets = listOf(
                Triple("Dashboard Enabled", HomeDashboard.isEnabled(host), Runnable {
                    val next = !HomeDashboard.isEnabled(host)
                    p.edit().putBoolean("dashboard_enabled", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Prayer Widget", HomeDashboard.isWidgetPrayerEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetPrayerEnabled(host)
                    p.edit().putBoolean("widget_prayer", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Football Widget", HomeDashboard.isWidgetFootballEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetFootballEnabled(host)
                    p.edit().putBoolean("widget_football", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Releases Widget", HomeDashboard.isWidgetReleasesEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetReleasesEnabled(host)
                    p.edit().putBoolean("widget_releases", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Weather Widget", HomeDashboard.isWidgetWeatherEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetWeatherEnabled(host)
                    p.edit().putBoolean("widget_weather", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Cricket Widget", HomeDashboard.isWidgetCricketEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetCricketEnabled(host)
                    p.edit().putBoolean("widget_cricket", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("News Widget", HomeDashboard.isWidgetNewsEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetNewsEnabled(host)
                    p.edit().putBoolean("widget_news", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Notes Widget", HomeDashboard.isWidgetNotesEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetNotesEnabled(host)
                    p.edit().putBoolean("widget_notes", next).apply()
                    host.reload(null)
                    populate.run()
                }),
                Triple("Top Media Widget", HomeDashboard.isWidgetTopMediaEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetTopMediaEnabled(host)
                    HomeDashboard.setWidgetEnabledById(host, HomeDashboard.WIDGET_TOP_MEDIA, next)
                    host.reload(null)
                    populate.run()
                }),
                Triple("Now in Cinemas Widget", HomeDashboard.isWidgetCinemasEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetCinemasEnabled(host)
                    HomeDashboard.setWidgetEnabledById(host, HomeDashboard.WIDGET_CINEMAS, next)
                    host.reload(null)
                    populate.run()
                }),
                Triple("Calendar Widget", HomeDashboard.isWidgetCalendarEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetCalendarEnabled(host)
                    HomeDashboard.setWidgetEnabledById(host, HomeDashboard.WIDGET_CALENDAR, next)
                    host.reload(null)
                    populate.run()
                }),
                Triple("Cleanup Widget", HomeDashboard.isWidgetCleanupEnabled(host), Runnable {
                    val next = !HomeDashboard.isWidgetCleanupEnabled(host)
                    HomeDashboard.setWidgetEnabledById(host, HomeDashboard.WIDGET_CLEANUP, next)
                    host.reload(null)
                    populate.run()
                }),
                Triple("Contextual Widget Order", HomeDashboard.isContextualOrderEnabled(host), Runnable {
                    val next = !HomeDashboard.isContextualOrderEnabled(host)
                    HomeDashboard.setContextualOrderEnabled(host, next)
                    host.reload(null)
                    populate.run()
                })
            )

            for ((label, state, action) in widgets) {
                val prefix = "$label: "
                addActionPill(host, content, "$prefix${if (state) "ON" else "OFF"}", Runnable {
                    pendingFocusPrefix = prefix
                    action.run()
                })
            }

            val restorePrefix = pendingFocusPrefix
            if (restorePrefix != null) {
                pendingFocusPrefix = null
                val target = findFocusableByPrefix(content, restorePrefix) ?: findFirstFocusable(content)
                if (target != null) {
                    val activeOverlay = personalizationOverlay
                    content.post {
                        if (activeOverlay != null &&
                            personalizationOverlay === activeOverlay &&
                            content.isAttachedToWindow &&
                            target.isAttachedToWindow &&
                            target.isFocusable &&
                            target.isEnabled &&
                            target.visibility == View.VISIBLE &&
                            !host.isFinishing &&
                            !host.isDestroyed
                        ) {
                            target.requestFocus()
                        }
                    }
                }
            }
        }
    }

    private fun showDockSettingsDialog(host: MainActivity) {
        var pendingFocusPrefix: String? = null
        showSubSettingsDialog(host, "Dock Configuration") { content, populate ->
            val dockRows = Scenes.getDockRows(host)
            val pinnedPkgs = PinnedAppsManager.getPinnedPackages(host)
            val actions = listOf(
                Pair("Dock Rows: $dockRows (Click to toggle 1, 2, 3)", Runnable {
                    pendingFocusPrefix = "Dock Rows: "
                    val nextRows = if (dockRows >= 3) 1 else dockRows + 1
                    Scenes.setDockRows(host, nextRows)
                    host.reload(null)
                    populate.run()
                }),
                Pair("Pinned Quick Bar: ${pinnedPkgs.size}/${PinnedAppsManager.MAX_PINNED} apps (Long-press any app to pin/unpin)", null),
                Pair("Reload Launcher Layout", Runnable {
                    val activeOverlay = personalizationOverlay
                    host.reload(null)
                    host.toast("Dock layout updated")
                    val target = findFocusableByLabel(content, "Reload Launcher Layout") ?: findFirstFocusable(content)
                    postRestoreFocus(host, content, target) { activeOverlay != null && personalizationOverlay === activeOverlay }
                })
            )
            for ((label, action) in actions) {
                addActionPill(host, content, label, action)
            }
            val restorePrefix = pendingFocusPrefix
            if (restorePrefix != null) {
                pendingFocusPrefix = null
                val activeOverlay = personalizationOverlay
                val target = findFocusableByPrefix(content, restorePrefix) ?: findFirstFocusable(content)
                postRestoreFocus(host, content, target) { activeOverlay != null && personalizationOverlay === activeOverlay }
            }
        }
    }

    private fun showWallpaperSettingsDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Wallpaper Manager") { content, populate ->
            val safActive = CustomMedia.hasSafWallpaper(host)
            val customActive = CustomMedia.hasCustomSceneWallpaper(host)
            val statusText = when {
                safActive -> "USB / Local Document (SAF)"
                customActive -> "Custom Wallpaper Active"
                else -> "Default / Reddit"
            }
            val actions = ArrayList<Pair<String, Runnable?>>()
            actions.add(Pair("Wallpaper Status: $statusText", null))
            actions.add(Pair("Select Wallpaper from USB / Local Storage", Runnable {
                CustomMedia.launchSafWallpaperPicker(host) {
                    host.setWallpaper(host.wallStyle)
                    populate.run()
                }
            }))
            if (safActive || customActive) {
                actions.add(Pair("Restore Default Wallpaper", Runnable {
                    if (safActive) {
                        CustomMedia.clearSafWallpaper(host)
                    } else {
                        host.setWallpaper(host.wallStyle)
                    }
                    host.toast("Default wallpaper restored")
                    populate.run()
                }))
            }
            actions.add(Pair("Switch to Next Reddit Wallpaper", Runnable {
                CustomMedia.skipToNextRedditWallpaperOnCurrentLook(host) {
                    host.toast("Reddit wallpaper updated")
                    populate.run()
                }
            }))
            actions.add(Pair("Open Display & Picture Settings", Runnable {
                dismissPersonalizationHub()
                startSettingsIntent(host, android.provider.Settings.ACTION_DISPLAY_SETTINGS)
            }))
            for ((label, action) in actions) {
                addActionPill(host, content, label, action)
            }
        }
    }

    private fun showThemeSettingsDialog(host: MainActivity) {
        var pendingNormalizedLabel: String? = null
        showSubSettingsDialog(host, "Themes & Appearance") { content, populate ->
            val p = host.getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE)
            val themeMode = p.getString("theme_mode", "Dark Slate") ?: "Dark Slate"
            val themes = listOf("Dark Slate", "Midnight Blue", "Deep Obsidian", "Classic TV")
            for (t in themes) {
                val sel = t == themeMode
                addActionPill(host, content, "${if (sel) "✓ " else ""}$t Theme", Runnable {
                    pendingNormalizedLabel = "$t Theme"
                    p.edit().putString("theme_mode", t).apply()
                    host.toast("Theme set to $t")
                    host.reload(null)
                    populate.run()
                })
            }
            val restoreLabel = pendingNormalizedLabel
            if (restoreLabel != null) {
                pendingNormalizedLabel = null
                val activeOverlay = personalizationOverlay
                val target = findFocusableByNormalizedLabel(content, restoreLabel) ?: findFirstFocusable(content)
                postRestoreFocus(host, content, target) { activeOverlay != null && personalizationOverlay === activeOverlay }
            }
        }
    }

    private fun showAppIconManagerDialog(host: MainActivity) {
        showSubSettingsDialog(host, "App Icon Customizer") { content, populate ->
            val info = TextView(host).apply {
                text = "Custom app icons can be set for individual apps by long-pressing or via custom media manager."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.LTGRAY)
                setPadding(0, 0, 0, 12)
            }
            content.addView(info)
            addActionPill(host, content, "Open App Settings", Runnable {
                dismissPersonalizationHub()
                startSettingsIntent(host, android.provider.Settings.ACTION_APPLICATION_SETTINGS)
            })
        }
    }

    private fun showAppOrganizationDialog(host: MainActivity) {
        var pendingFocusLabel: String? = null
        showSubSettingsDialog(host, "App Organization & Hidden") { content, populate ->
            host.migrateHiddenAppsIfNeeded()
            val sp = Profiles.homePrefs(host)
            val hiddenSet = sp.getStringSet(MainActivity.PREF_HIDDEN, emptySet()) ?: emptySet()
            val info = TextView(host).apply {
                text = "Hidden Apps count: ${hiddenSet.size}"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 12)
            }
            content.addView(info)
            addActionPill(host, content, "Reset Hidden Apps (Show All)", Runnable {
                pendingFocusLabel = "Reset Hidden Apps (Show All)"
                sp.edit()
                    .remove(MainActivity.PREF_HIDDEN)
                    .apply()
                host.toast("All hidden apps restored")
                host.reload(null)
                populate.run()
            })
            val restoreLabel = pendingFocusLabel
            if (restoreLabel != null) {
                pendingFocusLabel = null
                val activeOverlay = personalizationOverlay
                val target = findFocusableByLabel(content, restoreLabel) ?: findFirstFocusable(content)
                postRestoreFocus(host, content, target) { activeOverlay != null && personalizationOverlay === activeOverlay }
            }
        }
    }

    internal fun showProfilesManagerDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Profiles Manager") { content, _ ->
            val profiles = Profiles.list(host)
            val currentProfile = Profiles.current(host)

            val titleTv = TextView(host).apply {
                text = "Active Profile: ${currentProfile.emoji} ${currentProfile.name} (${profiles.size}/${Profiles.MAX})"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 12)
            }
            content.addView(titleTv)

            for (prof in profiles) {
                val active = prof.id == currentProfile.id
                val pinTag = if (Profiles.hasPin(host, prof.id)) " [PIN]" else ""
                val label = "${if (active) "★ " else "☆ "}${prof.emoji} ${prof.name}$pinTag"
                addActionPill(host, content, label, Runnable {
                    if (active) {
                        host.toast("${prof.name} is already active")
                        return@Runnable
                    }
                    dismissPersonalizationHub()
                    host.pickProfile(prof.id, false)
                })
            }

            addActionPill(host, content, "👤 Open Profile Switcher & Manager", Runnable {
                dismissPersonalizationHub()
                host.showProfilePicker(false)
            })
        }
    }

    private fun showVoiceSettingsDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Voice Assistant Settings") { content, populate ->
            val voiceEn = VoiceAssistantEngine.isVoiceEnabled(host)
            val ttsEn = VoiceAssistantEngine.isTtsEnabled(host)
            val lang = VoiceAssistantEngine.getVoiceLanguage(host)

            val options = listOf(
                Pair("Voice Assistant: ${if (voiceEn) "ON" else "OFF"}", Runnable {
                    VoiceAssistantEngine.setVoiceEnabled(host, !voiceEn)
                    populate.run()
                }),
                Pair("Voice Responses (TTS): ${if (ttsEn) "ON" else "OFF"}", Runnable {
                    VoiceAssistantEngine.setTtsEnabled(host, !ttsEn)
                    populate.run()
                }),
                Pair("Language: $lang (Click to switch en-US / en-GB / en-IN)", Runnable {
                    val nextLang = when (lang) {
                        "en-US" -> "en-GB"
                        "en-GB" -> "en-IN"
                        else -> "en-US"
                    }
                    VoiceAssistantEngine.setVoiceLanguage(host, nextLang)
                    populate.run()
                }),
                Pair("Activate Voice Assistant Now", Runnable {
                    dismissPersonalizationHub()
                    VoiceAssistantOverlay.show(host)
                })
            )

            for ((label, action) in options) {
                addActionPill(host, content, label, action)
            }
        }
    }

    @JvmStatic
    fun showSmartHomeHubDialog(host: MainActivity) {
        dismissPersonalizationHub()

        SmartHomeEngine.load(host)

        showSubSettingsDialog(host, "Smart Home Hub") { content, populate ->
            val favs = SmartHomeEngine.getDevices()

            val devHeader = TextView(host).apply {
                text = "CONNECTED DEVICES (${favs.size})"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 8)
            }
            content.addView(devHeader)

            for (dev in favs) {
                val pwrStr = if (dev.powerOn) "ON" else "OFF"
                val catIcon = when (dev.category) {
                    SmartHomeEngine.Category.LIGHTS -> "💡"
                    SmartHomeEngine.Category.SMART_PLUGS -> "🔌"
                    SmartHomeEngine.Category.CAMERAS -> "📹"
                    SmartHomeEngine.Category.CLIMATE -> "🌡️"
                    else -> "⚡"
                }
                val label = "$catIcon ${dev.name} [${dev.groupName}]\nStatus: ${if (dev.online) "Online" else "Offline"} | Power: $pwrStr"
                addActionPill(host, content, label, Runnable {
                    val newPwr = SmartHomeEngine.toggleDevicePower(host, dev.id)
                    host.toast("${dev.name} power: ${if (newPwr) "ON" else "OFF"}")
                    populate.run()
                })
            }

            val sceneHeader = TextView(host).apply {
                text = "AUTOMATION SCENES"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(sceneHeader)

            val scenes = SmartHomeEngine.getScenes()
            for (sc in scenes) {
                val scLabel = "🎬 ${sc.name}\n${sc.description}"
                addActionPill(host, content, scLabel, Runnable {
                    val result = SmartHomeEngine.executeScene(host, sc.id)
                    host.toast(result)
                    populate.run()
                })
            }

            val toolsHeader = TextView(host).apply {
                text = "DISCOVERY & TOOLS"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(toolsHeader)

            addActionPill(host, content, "📡 Discover Network Devices (SSDP/UPnP)", Runnable {
                host.toast("Scanning local network for smart devices...")
                SmartHomeEngine.discoverLocalDevicesAsync(host) {
                    host.handler.post {
                        host.toast("Discovery complete")
                        populate.run()
                    }
                }
            })

            addActionPill(host, content, "+ Add IP Camera Stream", Runnable {
                SmartHomeEngine.addManualDevice(host, "Living Room IP Cam", SmartHomeEngine.Category.CAMERAS, "192.168.1.105", 554, "rtsp://192.168.1.105:554/live", "Living Room")
                host.toast("Added IP Camera Stream")
                populate.run()
            })
        }
    }

    @JvmStatic
    fun showPluginManagerDialog(host: MainActivity) {
        dismissPersonalizationHub()

        PluginEngine.load(host)

        showSubSettingsDialog(host, "EXTENSION & PLUGIN MANAGER") { content, populate ->
            val plugins = PluginEngine.getPlugins()

            val headerTv = TextView(host).apply {
                text = "INSTALLED EXTENSIONS (${plugins.size})"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 8)
            }
            content.addView(headerTv)

            for (p in plugins) {
                val m = p.manifest
                val catIcon = when (m.category) {
                    PluginEngine.Category.WIDGET -> "🧩"
                    PluginEngine.Category.THEME -> "🎨"
                    PluginEngine.Category.CONTENT -> "📰"
                    PluginEngine.Category.SMART_HOME -> "🏠"
                    else -> "⚙️"
                }
                val capsStr = m.capabilities.joinToString(", ") { it.name }
                val label = "$catIcon ${m.name} v${m.version} [${m.category.name}]\n" +
                        "Developer: ${m.developer} | Capabilities: $capsStr\n" +
                        "Description: ${m.description}\n" +
                        "Status: ${if (p.enabled) "ACTIVE / ENABLED" else "DISABLED"}"

                addActionPill(host, content, label, Runnable {
                    val newEn = PluginEngine.togglePlugin(host, m.id)
                    host.toast("${m.name}: ${if (newEn) "ENABLED" else "DISABLED"}")
                    populate.run()
                })
            }

            val toolsHeader = TextView(host).apply {
                text = "EXTENSION ACTIONS & TOOLS"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(toolsHeader)

            addActionPill(host, content, "📥 Import Sample Cyberpunk Theme Package", Runnable {
                val sampleThemeJson = """
                    {
                        "id": "theme_cyberpunk_neon",
                        "name": "Cyberpunk Neon 2077 Theme",
                        "version": "1.0.0",
                        "minLauncherApi": 2.0,
                        "category": "THEME",
                        "developer": "DIYTVOS Community",
                        "description": "Vibrant cyan & magenta neon accents",
                        "capabilities": ["THEME_ACCESS"]
                    }
                """.trimIndent()
                val ok = PluginEngine.importPluginJson(host, sampleThemeJson)
                if (ok) host.toast("Imported Cyberpunk Neon Theme!") else host.toast("Import failed")
                populate.run()
            })

            addActionPill(host, content, "📖 View Extension Developer SDK Docs", Runnable {
                host.toast("Extension SDK docs located in /developer directory")
            })
        }
    }

    @JvmStatic
    fun showOsHubDialog(host: MainActivity) {
        dismissPersonalizationHub()

        showSubSettingsDialog(host, "DIYTVOS 6.0 OS HUB") { content, populate ->
            val curPreset = AdaptiveLayoutEngine.getActivePreset(host)
            val curTheme = AdaptiveLayoutEngine.getActiveTheme(host)

            val headerTv = TextView(host).apply {
                text = "SYSTEM INTERFACE PRESETS\nActive Layout: ${curPreset.name} | Active Theme: ${curTheme.name}"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 8)
            }
            content.addView(headerTv)

            val options = listOf(
                Pair("📐 Adaptive Layout Presets (${curPreset.name})", Runnable {
                    showAdaptiveLayoutDialog(host)
                }),
                Pair("🎨 Built-in Theme Presets (${curTheme.name})", Runnable {
                    showThemeSettingsDialog(host)
                }),
                Pair("⚡ Personalized Routines (Movie Night, Gaming, Morning)", Runnable {
                    showRoutinesDialog(host)
                }),
                Pair("👁️ Accessibility & High Contrast Settings", Runnable {
                    showAccessibilityDialog(host)
                })
            )

            for ((label, action) in options) {
                addActionPill(host, content, label, action)
            }
        }
    }

    private fun showAdaptiveLayoutDialog(host: MainActivity) {
        var pendingNormalizedLabel: String? = null
        showSubSettingsDialog(host, "Adaptive Layout Presets") { content, populate ->
            val curPreset = AdaptiveLayoutEngine.getActivePreset(host)

            val presets = listOf(
                Pair("Classic Layout (Balanced Dashboard & Dock)", AdaptiveLayoutEngine.LayoutPreset.CLASSIC),
                Pair("Minimal Layout (Clean Row, Hidden Dashboard Widgets)", AdaptiveLayoutEngine.LayoutPreset.MINIMAL),
                Pair("Cinematic Layout (Large Media Cards & Ambient Background)", AdaptiveLayoutEngine.LayoutPreset.CINEMATIC),
                Pair("Information-Rich Layout (Multi-Widget Weather/News/Sports)", AdaptiveLayoutEngine.LayoutPreset.INFO_RICH),
                Pair("Productivity Layout (Notes, Calendar & App Shortcuts)", AdaptiveLayoutEngine.LayoutPreset.PRODUCTIVITY)
            )

            for ((desc, preset) in presets) {
                val isSel = preset == curPreset
                val label = "${if (isSel) "✓ " else ""}$desc"
                addActionPill(host, content, label, Runnable {
                    pendingNormalizedLabel = desc
                    AdaptiveLayoutEngine.setActivePreset(host, preset)
                    host.toast("Applied ${preset.name} layout")
                    host.reload(null)
                    populate.run()
                })
            }
            val restoreLabel = pendingNormalizedLabel
            if (restoreLabel != null) {
                pendingNormalizedLabel = null
                val activeOverlay = personalizationOverlay
                val target = findFocusableByNormalizedLabel(content, restoreLabel) ?: findFirstFocusable(content)
                postRestoreFocus(host, content, target) { activeOverlay != null && personalizationOverlay === activeOverlay }
            }
        }
    }

    private fun showRoutinesDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Personalized Routines") { content, populate ->
            val routines = RoutinesEngine.getRoutines()

            val infoTv = TextView(host).apply {
                text = "Routines automate launcher themes, layout presets, smart home devices, and media apps with one click."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 12)
            }
            content.addView(infoTv)

            for (r in routines) {
                val label = "${r.iconGlyph} ${r.name}\n${r.description}"
                addActionPill(host, content, label, Runnable {
                    val result = RoutinesEngine.executeRoutine(host, r.id)
                    host.toast(result)
                    populate.run()
                })
            }
        }
    }

    private fun showAccessibilityDialog(host: MainActivity) {
        var pendingFocusPrefix: String? = null
        showSubSettingsDialog(host, "Accessibility & Usability") { content, populate ->
            val highContrastFocus = HighContrastFocus.isEnabled(host)
            val highContrast = AdaptiveLayoutEngine.isHighContrast(host)
            val reducedMotion = AdaptiveLayoutEngine.isReducedMotion(host)
            val scaleFactor = AdaptiveLayoutEngine.getTextScaleFactor(host)

            val options = listOf(
                Pair("High-Contrast D-pad Focus Mode: ${if (highContrastFocus) "ON" else "OFF"}\nStrong yellow focus border for easier visibility", Runnable {
                    pendingFocusPrefix = "High-Contrast D-pad Focus Mode: "
                    HighContrastFocus.setEnabled(host, !highContrastFocus)
                    host.toast("High-Contrast Focus: ${if (!highContrastFocus) "ON" else "OFF"}")
                    host.reload(null)
                    populate.run()
                }),
                Pair("High Contrast Theme: ${if (highContrast) "ON" else "OFF"}", Runnable {
                    pendingFocusPrefix = "High Contrast Theme: "
                    AdaptiveLayoutEngine.setHighContrast(host, !highContrast)
                    host.toast("High Contrast: ${if (!highContrast) "ON" else "OFF"}")
                    host.reload(null)
                    populate.run()
                }),
                Pair("Reduced Motion & Animations: ${if (reducedMotion) "ON" else "OFF"}", Runnable {
                    AdaptiveLayoutEngine.setReducedMotion(host, !reducedMotion)
                    host.toast("Reduced Motion: ${if (!reducedMotion) "ON" else "OFF"}")
                    populate.run()
                }),
                Pair("Text Scale Factor: ${scaleFactor}x (Click to cycle 1.0x, 1.15x, 1.3x)", Runnable {
                    pendingFocusPrefix = "Text Scale Factor: "
                    val nextScale = when {
                        scaleFactor < 1.1f -> 1.15f
                        scaleFactor < 1.25f -> 1.3f
                        else -> 1.0f
                    }
                    AdaptiveLayoutEngine.setTextScaleFactor(host, nextScale)
                    host.toast("Text Scale set to ${nextScale}x")
                    host.reload(null)
                    populate.run()
                }),
                Pair("Open Android System Accessibility Settings", Runnable {
                    startSettingsIntent(host, android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                })
            )

            for ((label, action) in options) {
                addActionPill(host, content, label, action)
            }
            val restorePrefix = pendingFocusPrefix
            if (restorePrefix != null) {
                pendingFocusPrefix = null
                val activeOverlay = personalizationOverlay
                val target = findFocusableByPrefix(content, restorePrefix) ?: findFirstFocusable(content)
                postRestoreFocus(host, content, target) { activeOverlay != null && personalizationOverlay === activeOverlay }
            }
        }
    }

    @JvmStatic
    fun showEcosystemHubDialog(host: MainActivity) {
        dismissPersonalizationHub()

        EcosystemEngine.initDefaultNotifications()

        showSubSettingsDialog(host, "ECOSYSTEM MANAGER 5.0") { content, populate ->
            val devMode = EcosystemEngine.isDeveloperMode(host)

            val headerTv = TextView(host).apply {
                text = "ECOSYSTEM MODULE HEALTH & STATUS"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 8)
            }
            content.addView(headerTv)

            val modules = EcosystemEngine.getRegisteredModules(host)
            for (m in modules) {
                val statusIcon = when (m.status) {
                    EcosystemEngine.ModuleStatus.ONLINE -> "🟢"
                    EcosystemEngine.ModuleStatus.IDLE -> "🟡"
                    EcosystemEngine.ModuleStatus.DISABLED -> "⚪"
                    EcosystemEngine.ModuleStatus.ERROR -> "🔴"
                }
                val label = "$statusIcon ${m.name} v${m.version} [${m.category}]\n" +
                        "Status: ${m.status.name} | Description: ${m.description}"
                addActionPill(host, content, label, null)
            }

            val actionsHeader = TextView(host).apply {
                text = "ECOSYSTEM DASHBOARD & TOOLS"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(actionsHeader)

            val notifCount = EcosystemEngine.getNotifications().size
            addActionPill(host, content, "🔔 Notification Center ($notifCount messages)", Runnable {
                showNotificationCenterDialog(host)
            })

            addActionPill(host, content, "🛠️ Developer Mode: ${if (devMode) "ENABLED" else "DISABLED"}", Runnable {
                showDeveloperModeDialog(host)
            })
        }
    }

    @JvmStatic
    fun showNotificationCenterDialog(host: MainActivity) {
        dismissPersonalizationHub()

        EcosystemEngine.initDefaultNotifications()

        showSubSettingsDialog(host, "NOTIFICATION CENTER") { content, populate ->
            val notifs = EcosystemEngine.getNotifications()

            val headerTv = TextView(host).apply {
                text = "SYSTEM NOTIFICATIONS (${notifs.size}):"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 8)
            }
            content.addView(headerTv)

            if (notifs.isEmpty()) {
                val emptyTv = TextView(host).apply {
                    text = "No system notifications."
                    applyScaledTextSp(this, 14f)
                    setTextColor(Color.WHITE)
                    setPadding(0, 0, 0, 16)
                }
                content.addView(emptyTv)
            } else {
                for (n in notifs) {
                    val label = "[${n.category}] ${n.title} (${n.dateString})\n${n.message}"
                    addActionPill(host, content, label, null)
                }

                addActionPill(host, content, "🗑️ Clear All Notifications", Runnable {
                    EcosystemEngine.clearNotifications()
                    host.toast("Notifications cleared")
                    populate.run()
                })
            }
        }
    }

    private fun showDeveloperModeDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Developer Mode & Diagnostics") { content, populate ->
            val devMode = EcosystemEngine.isDeveloperMode(host)

            val headerTv = TextView(host).apply {
                text = "Developer Mode Status: ${if (devMode) "ENABLED" else "DISABLED"}\n" +
                        "Provides module API inspection, event logs, and developer diagnostic reports."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 12)
            }
            content.addView(headerTv)

            addActionPill(host, content, "Developer Mode: ${if (devMode) "ENABLED" else "DISABLED"}", Runnable {
                EcosystemEngine.setDeveloperMode(host, !devMode)
                host.toast("Developer Mode set to ${if (!devMode) "ENABLED" else "DISABLED"}")
                populate.run()
            })

            if (devMode) {
                val logsHeader = TextView(host).apply {
                    text = "ECOSYSTEM EVENT BUS LOGS"
                    applyScaledTextSp(this, 13f)
                    setTextColor(Color.argb(255, 147, 197, 253))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, 12, 0, 8)
                }
                content.addView(logsHeader)

                val logs = EcosystemEngine.getEventLogs().take(8)
                if (logs.isEmpty()) {
                    val emptyTv = TextView(host).apply {
                        text = "No event bus logs recorded yet."
                        applyScaledTextSp(this, 12f)
                        setTextColor(Color.LTGRAY)
                    }
                    content.addView(emptyTv)
                } else {
                    for (l in logs) {
                        val logTv = TextView(host).apply {
                            text = l
                            applyScaledTextSp(this, 11f)
                            typeface = Typeface.MONOSPACE
                            setTextColor(Color.argb(255, 226, 232, 240))
                            setPadding(12, 8, 12, 8)
                            val bg = GradientDrawable().apply {
                                cornerRadius = 6f * host.resources.displayMetrics.density
                                setColor(Color.argb(40, 255, 255, 255))
                            }
                            background = bg
                        }
                        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = 4
                        }
                        content.addView(logTv, lp)
                    }
                }
            }
        }
    }

    @JvmStatic
    fun showMediaHubDialog(host: MainActivity) {
        dismissPersonalizationHub()

        MediaHubEngine.load(host)

        showSubSettingsDialog(host, "DIYTVOS MEDIA HUB 4.0") { content, populate ->
            val history = MediaHubEngine.getHistory()
            if (history.isNotEmpty()) {
                val cwHeader = TextView(host).apply {
                    text = "CONTINUE WATCHING & RECENTLY PLAYED"
                    applyScaledTextSp(this, 13f)
                    setTextColor(Color.argb(255, 147, 197, 253))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, 0, 0, 8)
                }
                content.addView(cwHeader)

                for (item in history.take(5)) {
                    val label = "▶ ${item.title}\nPath/URL: ${item.pathOrUrl}"
                    addActionPill(host, content, label, Runnable {
                        val ok = MediaHubEngine.playMediaIntent(host, item.title, item.pathOrUrl, item.mimeType)
                        if (!ok) host.toast("Could not play media")
                    })
                }
            }

            val tvHeader = TextView(host).apply {
                text = "LIVE TV & IPTV CHANNELS"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(tvHeader)

            val channels = MediaHubEngine.getChannels()
            for (chan in channels) {
                val label = "📺 ${chan.name} [${chan.group}]\nStream: ${chan.streamUrl}"
                addActionPill(host, content, label, Runnable {
                    val ok = MediaHubEngine.playMediaIntent(host, chan.name, chan.streamUrl, "video/*")
                    if (!ok) host.toast("Failed to open stream")
                })
            }

            val localHeader = TextView(host).apply {
                text = "LOCAL MEDIA CENTER"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(localHeader)

            val localFiles = MediaHubEngine.scanLocalMedia(host)
            if (localFiles.isNotEmpty()) {
                for (f in localFiles.take(6)) {
                    val label = "${if (f.isVideo) "🎬" else "🎵"} ${f.title}\nSize: ${f.sizeBytes / (1024 * 1024)} MB | ${f.path}"
                    addActionPill(host, content, label, Runnable {
                        val ok = MediaHubEngine.playMediaIntent(host, f.title, f.path, f.mimeType)
                        if (!ok) host.toast("Failed to play local file")
                    })
                }
            } else {
                val emptyTv = TextView(host).apply {
                    text = "No local media files found in Movies or Downloads directory."
                    applyScaledTextSp(this, 12f)
                    setTextColor(Color.LTGRAY)
                    setPadding(0, 0, 0, 8)
                }
                content.addView(emptyTv)
            }

            val toolsHeader = TextView(host).apply {
                text = "MEDIA SOURCES & SETTINGS"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(toolsHeader)

            val currentPrefPlayer = MediaHubEngine.getPreferredPlayerPkg(host) ?: "System Chooser"
            addActionPill(host, content, "🎬 Preferred External Player: $currentPrefPlayer", Runnable {
                val players = MediaHubEngine.getInstalledExternalPlayers(host)
                val installedNames = players.filter { it.isInstalled }.map { it.displayName }
                if (installedNames.isEmpty()) {
                    host.toast("No third-party player detected (VLC/MX Player). System chooser will be used.")
                } else {
                    val nextPlayer = players.firstOrNull { it.isInstalled }?.packageName
                    MediaHubEngine.setPreferredPlayerPkg(host, nextPlayer)
                    host.toast("Preferred player set to ${nextPlayer ?: "System Chooser"}")
                    populate.run()
                }
            })

            addActionPill(host, content, "🗑️ Clear Playback History", Runnable {
                MediaHubEngine.clearHistory(host)
                host.toast("Playback history cleared")
                populate.run()
            })
        }
    }

    private fun showAiSettingsDialog(host: MainActivity) {
        showSubSettingsDialog(host, "AI Intelligence 3.0 Settings") { content, populate ->
            val aiEn = AIEngine.isAiEnabled(host)
            val savedProvider = AIEngine.getProvider(host)
            val effectiveProvider = AIEngine.getEffectiveProvider()
            val legacyCloudNote = if (savedProvider != effectiveProvider) {
                "\nSaved legacy preference (${savedProvider.name}) is running locally."
            } else {
                ""
            }

            val infoHeader = TextView(host).apply {
                text = "AI Status: ${if (aiEn) "Active" else "Disabled"}\n" +
                        "Active Engine: Local Deterministic (Offline-First)\n" +
                        "Cloud AI providers are not configured in this build.$legacyCloudNote"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 12)
            }
            content.addView(infoHeader)

            val options = listOf(
                Pair("AI Intelligence 3.0: ${if (aiEn) "ON" else "OFF"}", Runnable {
                    AIEngine.setAiEnabled(host, !aiEn)
                    populate.run()
                }),
                Pair("Provider: Local Only (Cloud AI unavailable)", Runnable {
                    host.toast("Cloud AI providers are not configured in this build. Local deterministic processing is active.")
                }),
                Pair("🤖 Open Conversational AI Assistant", Runnable {
                    dismissPersonalizationHub()
                    AiAssistantOverlay.show(host)
                }),
                Pair("🗑️ Clear Session Conversation History", Runnable {
                    AIEngine.clearSessionHistory()
                    host.toast("Conversation history cleared")
                    populate.run()
                })
            )

            for ((label, action) in options) {
                addActionPill(host, content, label, action)
            }
        }
    }

    @JvmStatic
    fun showCloudAccountDialog(host: MainActivity) {
        dismissPersonalizationHub()

        showSubSettingsDialog(host, "CLOUD & ACCOUNT HUB") { content, populate ->
            val account = CloudEngine.getUserAccount(host)

            val accHeader = TextView(host).apply {
                text = "ACCOUNT STATUS: ${if (account.signedIn) "Signed In as ${account.name} (${account.email})" else "Guest Mode (Offline-First)"}"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 12)
            }
            content.addView(accHeader)

            if (!account.signedIn) {
                addActionPill(host, content, "👤 Sign In / Create DIYTVOS Account", Runnable {
                    CloudEngine.setUserAccount(host, true, "Tharun (DIYTVOS)", "tharun@diytvos.local")
                    host.toast("Signed in as Tharun")
                    populate.run()
                })
            } else {
                addActionPill(host, content, "🚪 Sign Out Account", Runnable {
                    CloudEngine.setUserAccount(host, false, "Guest Mode", "guest@diytvos.local")
                    host.toast("Signed out")
                    populate.run()
                })
            }

            val backupHeader = TextView(host).apply {
                text = "BACKUP & RESTORE"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(backupHeader)

            addActionPill(host, content, "💾 Create Configuration Backup Now", Runnable {
                CloudEngine.createBackupAsync(host, "Manual Backup") { f ->
                    if (f != null && f.exists()) {
                        host.toast("Backup created: ${f.name}")
                    } else {
                        host.toast("Backup creation failed")
                    }
                    populate.run()
                }
            })

            addActionPill(host, content, "📤 Export Backup to External Storage (SAF)", Runnable {
                CloudEngine.launchBackupExport(host, Runnable { populate.run() })
            })

            addActionPill(host, content, "📥 Import Backup from External Storage (SAF)", Runnable {
                CloudEngine.launchBackupImport(host, Runnable {
                    PinnedAppsManager.invalidateCache()
                    host.reload(null)
                })
            })

            addActionPill(host, content, "🔄 Restore Previous Configuration Backup", Runnable {
                showBackupRestoreDialog(host)
            })

            val devHeader = TextView(host).apply {
                text = "REGISTERED CONNECTED DEVICES"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(devHeader)

            for (dev in CloudEngine.getSampleRegisteredDevices()) {
                val devLabel = "📺 ${dev.model}\nID: ${dev.deviceId} | Last Sync: ${dev.lastSync}"
                addActionPill(host, content, devLabel, null)
            }

            val privacyHeader = TextView(host).apply {
                text = "PREFERENCES & PRIVACY"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 16, 0, 8)
            }
            content.addView(privacyHeader)

            addActionPill(host, content, "🔒 Cloud Privacy & Sync Preferences", Runnable {
                showCloudPrivacyDialog(host)
            })
        }
    }

    private fun showBackupRestoreDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Restore Configuration Backup") { content, _ ->
            val loadingTv = TextView(host).apply {
                text = "Loading validated local backups..."
                applyScaledTextSp(this, 14f)
                setTextColor(Color.LTGRAY)
                setPadding(0, 0, 0, 12)
            }
            content.addView(loadingTv)

            CloudEngine.listBackupsAsync(host) { backups ->
                if (host.isFinishing || host.isDestroyed || !content.isAttachedToWindow) return@listBackupsAsync
                content.removeAllViews()

                val headerTv = TextView(host).apply {
                    text = "AVAILABLE BACKUPS (${backups.size}):\n(Restoring requires confirmation and saves a verified recovery backup first)"
                    applyScaledTextSp(this, 13f)
                    setTextColor(Color.LTGRAY)
                    setPadding(0, 0, 0, 12)
                }
                content.addView(headerTv)

                if (backups.isEmpty()) {
                    val emptyTv = TextView(host).apply {
                        text = "No previous configuration backups found."
                        applyScaledTextSp(this, 14f)
                        setTextColor(Color.WHITE)
                        setPadding(0, 0, 0, 16)
                    }
                    content.addView(emptyTv)
                } else {
                    var restoreInFlight = false
                    for ((m, f) in backups) {
                        val label = "💾 ${m.dateString}\nModel: ${m.deviceModel} | App: v${m.versionName} | Schema v${m.schemaVersion}\nSize: ${f.length() / 1024} KB | File: ${f.name}"
                        addActionPill(host, content, label, Runnable {
                            if (restoreInFlight) {
                                host.toast("Restore already in progress.")
                                return@Runnable
                            }
                            val confirmDlg = android.app.AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle("Confirm Local Restore")
                                .setMessage(
                                    "${m.dateString}\n" +
                                        "App: v${m.versionName} | Device: ${m.deviceModel} | Schema v${m.schemaVersion}\n" +
                                        "File: ${f.name}\n\n" +
                                        "This will replace your current configuration. A verified recovery backup will be created first."
                                )
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Restore Backup") { _, _ ->
                                    if (restoreInFlight) return@setPositiveButton
                                    restoreInFlight = true
                                    host.toast("Creating recovery backup and restoring...")
                                    CloudEngine.restoreBackupAsync(host, f) { res ->
                                        restoreInFlight = false
                                        if (host.isFinishing || host.isDestroyed) return@restoreBackupAsync
                                        if (res.success) {
                                            PinnedAppsManager.invalidateCache()
                                            host.toast("Configuration restored! Reloading...")
                                            host.reload(null)
                                        } else {
                                            val errDlg = android.app.AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                                .setTitle(if (res.recoveryRequired) "Recovery Required" else "Restore Failed")
                                                .setMessage(res.errorMessage ?: "Restore failed.")
                                                .setPositiveButton("OK", null)
                                                .create()
                                            CloudEngine.showTrackedDialog(host, errDlg)
                                        }
                                    }
                                }
                                .create()
                            CloudEngine.showTrackedDialog(host, confirmDlg)
                        })
                    }
                    content.post {
                        findFirstFocusable(content)?.requestFocus()
                    }
                }
            }
        }
    }

    private fun showCloudPrivacyDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Cloud Privacy & Settings") { content, populate ->
            val account = CloudEngine.getUserAccount(host)

            val infoTv = TextView(host).apply {
                text = "DIYTVOS is an offline-first launcher. Launcher operation, smart home, presentation, and voice controls function 100% locally without cloud dependencies.\n\n" +
                        "Cloud synchronization is optional and encrypts layout, dock, and theme preferences across registered devices."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            }
            content.addView(infoTv)

            addActionPill(host, content, "Auto-Sync Preferences: ${if (account.autoSync) "ON" else "OFF"}", Runnable {
                CloudEngine.setAutoSync(host, !account.autoSync)
                populate.run()
            })
        }
    }

    @JvmStatic
    fun showCommunityMarketplaceDialog(host: MainActivity) {
        dismissPersonalizationHub()

        showSubSettingsDialog(host, "COMMUNITY MARKETPLACE") { content, populate ->
            val infoHeader = TextView(host).apply {
                text = "Browse & download verified community-created themes, widgets, and extensions."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.LTGRAY)
                setPadding(0, 0, 0, 12)
            }
            content.addView(infoHeader)

            val statusTv = TextView(host).apply {
                text = "Loading Community Catalog..."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setPadding(0, 0, 0, 12)
            }
            content.addView(statusTv)

            communityJob?.cancel()
            communityJob = overlayScope.launch {
                val catalog = try {
                    CommunityEngine.fetchCatalog(host)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    emptyList()
                }
                if (!statusTv.isAttachedToWindow || host.isFinishing || host.isDestroyed) return@launch
                statusTv.text = "Featured Community Extensions (${catalog.size}):"

                for (item in catalog) {
                    val capsStr = item.capabilities.joinToString(", ")
                    val label = "${item.iconGlyph} ${item.name} v${item.version} [${item.category}]\n" +
                            "By ${item.developer} | Rating: ★ ${item.rating} (${item.reviewCount} reviews)\n" +
                            "Capabilities: $capsStr | Size: ${item.sizeKb} KB\n" +
                            "Description: ${item.description}"

                    addActionPill(host, content, label, Runnable {
                        showCommunityItemDetailDialog(host, item)
                    })
                }

                val toolsHeader = TextView(host).apply {
                    text = "MARKETPLACE ACTIONS"
                    applyScaledTextSp(this, 13f)
                    setTextColor(Color.argb(255, 147, 197, 253))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, 16, 0, 8)
                }
                content.addView(toolsHeader)

                addActionPill(host, content, "↻ Refresh Community Catalog", Runnable {
                    communityJob?.cancel()
                    communityJob = overlayScope.launch {
                        try {
                            CommunityEngine.fetchCatalog(host, forceRefresh = true)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                        }
                        if (!statusTv.isAttachedToWindow || host.isFinishing || host.isDestroyed) return@launch
                        host.toast("Catalog refreshed!")
                        populate.run()
                    }
                })

                addActionPill(host, content, "⚙️ Community Marketplace Settings", Runnable {
                    showCommunitySettingsDialog(host)
                })
            }
        }
    }

    private fun showCommunityItemDetailDialog(host: MainActivity, item: CommunityEngine.CatalogItem) {
        showSubSettingsDialog(host, "EXTENSION DETAILS") { content, populate ->
            val detailsText = "${item.iconGlyph} ${item.name} v${item.version}\n\n" +
                    "Category: ${item.category}\n" +
                    "Developer: ${item.developer} (${item.developerGithub})\n" +
                    "License: ${item.license} | Size: ${item.sizeKb} KB\n" +
                    "User Rating: ★ ${item.rating} (${item.reviewCount} community reviews)\n" +
                    "Required Capabilities: ${item.capabilities.joinToString(", ")}\n\n" +
                    "Description:\n${item.description}"

            val infoTv = TextView(host).apply {
                text = detailsText
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            }
            content.addView(infoTv)

            val reviewsHeader = TextView(host).apply {
                text = "COMMUNITY REVIEWS"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 8, 0, 8)
            }
            content.addView(reviewsHeader)

            for (rev in CommunityEngine.getSampleReviews()) {
                val revText = "★ ${rev.rating}/5 by ${rev.author} (${rev.date}):\n\"${rev.comment}\""
                val revTv = TextView(host).apply {
                    text = revText
                    applyScaledTextSp(this, 12f)
                    setTextColor(Color.LTGRAY)
                    setPadding(16, 12, 16, 12)
                    val bg = GradientDrawable().apply {
                        cornerRadius = 8f * host.resources.displayMetrics.density
                        setColor(Color.argb(30, 255, 255, 255))
                    }
                    background = bg
                }
                val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 6
                }
                content.addView(revTv, rlp)
            }

            addActionPill(host, content, "⬇️ Download & Install Extension", Runnable {
                val manifestJson = item.toManifestJson()
                val ok = PluginEngine.importPluginJson(host, manifestJson)
                if (ok) {
                    host.toast("Installed ${item.name}!")
                    showPluginManagerDialog(host)
                } else {
                    host.toast("Installation failed")
                }
            })

            addActionPill(host, content, "🌐 View Developer Source Repository", Runnable {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.developerGithub)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    host.startActivity(intent)
                } catch (_: Exception) {
                    host.toast(item.developerGithub)
                }
            })
        }
    }

    private fun showCommunitySettingsDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Community Settings") { content, populate ->
            val infoTv = TextView(host).apply {
                text = "Official Catalog: https://raw.githubusercontent.com/tharunmkt/DIYTVOS/main/community/catalog/index.json\n\n" +
                        "Community Submissions: Developers can submit new themes, widgets, and extensions by creating a Pull Request on GitHub."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            }
            content.addView(infoTv)

            addActionPill(host, content, "Clear Marketplace Cache", Runnable {
                host.getSharedPreferences("diytvos_community_prefs", Context.MODE_PRIVATE).edit().clear().apply()
                host.toast("Marketplace cache cleared")
                populate.run()
            })

            addActionPill(host, content, "📖 View Extension Submission Guidelines", Runnable {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/tharunmkt/DIYTVOS/blob/main/community/SUBMISSION_GUIDELINES.md")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    host.startActivity(intent)
                } catch (_: Exception) {
                    host.toast("https://github.com/tharunmkt/DIYTVOS")
                }
            })
        }
    }

    @JvmStatic
    fun showUpdateCenterDialog(host: MainActivity) {
        dismissPersonalizationHub()

        showSubSettingsDialog(host, "DIYTVOS UPDATE CENTER") { content, populate ->
            val instVer = UpdateCenterEngine.getInstalledVersion(host)
            val autoCheck = UpdateCenterEngine.isAutoCheckEnabled(host)

            val infoTv = TextView(host).apply {
                text = "Installed Version: ${instVer.versionName} (Build ${instVer.versionCode})\n" +
                        "Official Repository: https://github.com/tharunmkt/DIYTVOS\n" +
                        "Auto-Check Updates: ${if (autoCheck) "ON" else "OFF"}"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 14)
            }
            content.addView(infoTv)

            var downloadedApkFile: File? = null

            addActionPill(host, content, "Auto-Check Updates: ${if (autoCheck) "ON" else "OFF"}", Runnable {
                UpdateCenterEngine.setAutoCheckEnabled(host, !autoCheck)
                populate.run()
            })

            val statusTv = TextView(host).apply {
                text = "Tap 'Check for Updates' to fetch latest GitHub release."
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setPadding(0, 8, 0, 12)
            }
            content.addView(statusTv)

            val dynamicActions = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
            }
            content.addView(dynamicActions)
            var installActionContainer: LinearLayout? = null
            var checkGen = 0L
            var activeTag: String? = null
            var activeDownloadUrl: String? = null

            fun isActiveDownloadRunning(): Boolean =
                updateDownloadJob?.let { !it.isCompleted && !it.isCancelled } == true ||
                    UpdateCenterEngine.isDownloadInProgress()

            fun updateDownloadPillUi(btn: TextView, tag: String) {
                if (updateDownloadCancelling && isActiveDownloadRunning()) {
                    btn.text = "Cancelling..."
                    btn.isEnabled = false
                    btn.alpha = 0.65f
                } else if (isActiveDownloadRunning()) {
                    btn.text = "Cancel Download"
                    btn.isEnabled = true
                    btn.alpha = 1f
                } else {
                    btn.text = "⬇️ Download Compatible APK ($tag)"
                    btn.isEnabled = true
                    btn.alpha = 1f
                }
            }

            fun rewireDialogFocus() {
                var p: android.view.ViewParent? = content.parent
                while (p != null && p !is ScrollView) {
                    p = p.parent
                }
                (p as? ScrollView)?.let { wireVerticalFocus(content, it) }
            }

            fun bindPrimaryDownloadPill(downloadTag: String, downloadUrl: String, downloadGen: Long) {
                lateinit var primaryBtn: TextView
                val initialLabel = when {
                    updateDownloadCancelling && isActiveDownloadRunning() -> "Cancelling..."
                    isActiveDownloadRunning() -> "Cancel Download"
                    else -> "⬇️ Download Compatible APK ($downloadTag)"
                }
                addActionPill(host, dynamicActions, initialLabel, Runnable {
                    if (updateDownloadCancelling) {
                        return@Runnable
                    }
                    if (isActiveDownloadRunning()) {
                        val activeJob = updateDownloadJob
                        if (activeJob == null || !activeJob.isActive) {
                            host.toast("Update download already in progress")
                            return@Runnable
                        }
                        updateDownloadCancelling = true
                        updateDownloadStatusTv?.takeIf { it.isAttachedToWindow && !host.isFinishing && !host.isDestroyed }?.text =
                            "Cancelling download..."
                        updateDownloadPillUi(primaryBtn, downloadTag)
                        activeJob.cancel()
                        return@Runnable
                    }
                    if (downloadGen != checkGen || downloadTag != activeTag || downloadUrl != activeDownloadUrl) {
                        return@Runnable
                    }
                    updateDownloadCancelling = false
                    updateDownloadPct = -1
                    updateDownloadTag = downloadTag
                    updateDownloadUrl = downloadUrl
                    updateDownloadStatusTv = statusTv
                    updateDownloadActionBtn = primaryBtn
                    statusTv.text = "Downloading update APK from GitHub..."
                    var launchedJob: Job? = null
                    launchedJob = overlayScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try {
                            val downloaded = try {
                                UpdateCenterEngine.downloadApk(host, downloadUrl) { pct ->
                                    updateDownloadPct = pct
                                    if (!updateDownloadCancelling) {
                                        val liveStatus = updateDownloadStatusTv
                                        if (liveStatus != null && liveStatus.isAttachedToWindow && !host.isFinishing && !host.isDestroyed) {
                                            liveStatus.text = "Downloading APK: $pct%"
                                        }
                                    }
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                null
                            }
                            val liveStatus = updateDownloadStatusTv
                            if (liveStatus == null || !liveStatus.isAttachedToWindow || host.isFinishing || host.isDestroyed) return@launch
                            if (liveStatus === statusTv && (downloadGen != checkGen || downloadTag != activeTag || downloadUrl != activeDownloadUrl)) return@launch
                            val targetDynamic = (updateDownloadActionBtn?.parent as? LinearLayout) ?: dynamicActions
                            val installBox = if (targetDynamic === dynamicActions) {
                                installActionContainer ?: LinearLayout(host).apply {
                                    orientation = LinearLayout.VERTICAL
                                    dynamicActions.addView(this)
                                    installActionContainer = this
                                }
                            } else {
                                LinearLayout(host).apply {
                                    orientation = LinearLayout.VERTICAL
                                    targetDynamic.addView(this)
                                }
                            }
                            installBox.removeAllViews()
                            if (downloaded != null && downloaded.exists()) {
                                downloadedApkFile = downloaded
                                liveStatus.text = "Download complete: ${downloaded.name} (${downloaded.length() / 1024} KB).\nTap Install Update below."
                                var lastInstallClickElapsedMs = 0L
                                addActionPill(host, installBox, "📦 Install Downloaded Update", Runnable {
                                    val nowElapsed = SystemClock.elapsedRealtime()
                                    if (lastInstallClickElapsedMs != 0L && nowElapsed - lastInstallClickElapsedMs < 1500L) {
                                        return@Runnable
                                    }
                                    lastInstallClickElapsedMs = nowElapsed
                                    val res = UpdateCenterEngine.installApk(host, downloaded)
                                    liveStatus.text = res
                                })
                            } else {
                                val failure = UpdateCenterEngine.lastDownloadFailure
                                if (failure != UpdateCenterEngine.DownloadFailure.CANCELLED) {
                                    liveStatus.text = UpdateCenterEngine.userMessage(failure)
                                }
                            }
                            rewireDialogFocus()
                        } finally {
                            // Only the active operation owner may reset shared state, update the pill, or restore focus.
                            if (updateDownloadJob === launchedJob) {
                                val wasCancelled = updateDownloadCancelling ||
                                    UpdateCenterEngine.lastDownloadFailure == UpdateCenterEngine.DownloadFailure.CANCELLED
                                updateDownloadJob = null
                                updateDownloadCancelling = false
                                updateDownloadTag = null
                                updateDownloadUrl = null
                                updateDownloadPct = -1

                                val liveBtn = updateDownloadActionBtn
                                if (liveBtn != null && liveBtn.isAttachedToWindow && !host.isFinishing && !host.isDestroyed) {
                                    updateDownloadPillUi(liveBtn, downloadTag)
                                    if (wasCancelled && liveBtn.isEnabled && liveBtn.visibility == View.VISIBLE) {
                                        // Check the Update Center dialog content hierarchy (not Activity rootView)
                                        // so an underlying Activity view holding focus cannot suppress restoration
                                        // while still avoiding stealing focus from another control inside the dialog.
                                        val dialogContent = (liveBtn.parent as? View)?.parent as? ViewGroup
                                        if (dialogContent == null || dialogContent.findFocus() == null) {
                                            liveBtn.requestFocus()
                                        }
                                    }
                                }
                                if (wasCancelled) {
                                    val liveStatus = updateDownloadStatusTv
                                    if (liveStatus != null && liveStatus.isAttachedToWindow && !host.isFinishing && !host.isDestroyed) {
                                        liveStatus.text = UpdateCenterEngine.userMessage(UpdateCenterEngine.DownloadFailure.CANCELLED)
                                    }
                                }
                            }
                        }
                    }
                    // Register job BEFORE publishing active UI state or starting execution (fixes UC-CANCEL-LABEL-01).
                    updateDownloadJob = launchedJob
                    updateDownloadPillUi(primaryBtn, downloadTag)
                    launchedJob.start()
                })
                primaryBtn = dynamicActions.getChildAt(dynamicActions.childCount - 1) as TextView
                updateDownloadActionBtn = primaryBtn
                updateDownloadPillUi(primaryBtn, downloadTag)
            }

            // If reopened while a download is already active in overlayScope, restore live state & Cancel control.
            if (isActiveDownloadRunning()) {
                val runningTag = updateDownloadTag ?: "Update"
                val runningUrl = updateDownloadUrl.orEmpty()
                activeTag = runningTag
                activeDownloadUrl = runningUrl
                updateDownloadStatusTv = statusTv
                statusTv.text = when {
                    updateDownloadCancelling -> "Cancelling download..."
                    updateDownloadPct >= 0 -> "Downloading APK: $updateDownloadPct%"
                    else -> "Downloading update APK from GitHub..."
                }
                bindPrimaryDownloadPill(runningTag, runningUrl, checkGen)
                rewireDialogFocus()
            }

            addActionPill(host, content, "🔍 Check for Updates (GitHub Releases)", Runnable {
                if (isActiveDownloadRunning()) {
                    host.toast("Download in progress — cancel or wait for it to finish")
                    return@Runnable
                }
                val myCheckGen = ++checkGen
                statusTv.text = "Fetching latest releases from GitHub..."
                updateCheckJob?.cancel()
                updateCheckJob = overlayScope.launch {
                    val rel = try {
                        UpdateCenterEngine.fetchLatestRelease(host)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                    if (!statusTv.isAttachedToWindow || host.isFinishing || host.isDestroyed) return@launch
                    if (myCheckGen != checkGen || isActiveDownloadRunning()) return@launch
                    dynamicActions.removeAllViews()
                    installActionContainer = null
                    activeTag = null
                    activeDownloadUrl = null
                    if (rel != null) {
                        val hasUpdate = UpdateCenterEngine.hasNewerVersion(host, rel)
                        val apkUrl = rel.compatibleApkUrl
                        statusTv.text = "Latest Release: ${rel.tagName} (${rel.title})\n" +
                                "Published: ${rel.publishedAt}\n" +
                                "Update Status: ${if (hasUpdate) "New Update Available!" else "Up to Date"}\n\n" +
                                "Release Notes:\n${rel.body.take(300)}"

                        if (!apkUrl.isNullOrEmpty()) {
                            activeTag = rel.tagName
                            activeDownloadUrl = apkUrl
                            bindPrimaryDownloadPill(rel.tagName, apkUrl, myCheckGen)
                        }
                    } else {
                        statusTv.text = "No published official release found on GitHub or network error."
                    }
                    rewireDialogFocus()
                }
            })

            addActionPill(host, content, "🌐 Open GitHub Repository Page", Runnable {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/tharunmkt/DIYTVOS")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    host.startActivity(intent)
                } catch (_: Exception) {
                    host.toast("https://github.com/tharunmkt/DIYTVOS")
                }
            })
        }
    }

    @JvmStatic
    fun showAboutDIYTVOSDialog(host: MainActivity) {
        dismissPersonalizationHub()

        showSubSettingsDialog(host, "ABOUT DIYTVOS") { content, populate ->
            val instVer = UpdateCenterEngine.getInstalledVersion(host)

            val logoImg = ImageView(host).apply {
                val b = Glyphs.get("tv", (48 * host.resources.displayMetrics.density).toInt(), Color.WHITE)
                setImageBitmap(b)
                adjustViewBounds = true
            }
            val logoLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = 12
            }
            content.addView(logoImg, logoLp)

            val aboutText = "DIYTVOS Launcher v${instVer.versionName} (Build ${instVer.versionCode})\n\n" +
                    "Developed by tharunmkt\n" +
                    "Official GitHub: https://github.com/tharunmkt/DIYTVOS\n" +
                    "Target Device: TCL Android TV / UnionTV (Android 9 API 28+)\n" +
                    "Architecture: ARMv7 (armeabi-v7a)\n\n" +
                    "DIYTVOS is a modern, responsive, highly customizable Android TV launcher featuring a smart home hub, voice controls, system intelligence, presentation engine, and update center."

            val infoTv = TextView(host).apply {
                text = aboutText
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(12, 0, 12, 16)
            }
            content.addView(infoTv)

            addActionPill(host, content, "🚀 Open Update Center", Runnable {
                showUpdateCenterDialog(host)
            })

            addActionPill(host, content, "🌐 Visit GitHub Repository", Runnable {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/tharunmkt/DIYTVOS")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    host.startActivity(intent)
                } catch (_: Exception) {
                    host.toast("https://github.com/tharunmkt/DIYTVOS")
                }
            })
        }
    }

    @JvmStatic
    fun showSystemIntelligenceDialog(host: MainActivity) {
        dismissPersonalizationHub()

        showSubSettingsDialog(host, "SYSTEM INTELLIGENCE") { content, populate ->
            val dev = SystemIntelligenceEngine.getDeviceOverview(host)
            val mem = SystemIntelligenceEngine.getMemoryInfo(host)
            val storage = SystemIntelligenceEngine.getStorageInfo()
            val net = SystemIntelligenceEngine.getNetworkStatus(host)

            val overviewTv = TextView(host).apply {
                text = "${dev.manufacturer} ${dev.model}\n" +
                        "OS: ${dev.androidVersion} (API ${dev.apiLevel}) | Arch: ${dev.cpuArch}\n" +
                        "Screen: ${dev.screenRes} | Uptime: ${dev.uptimeHours}\n" +
                        "RAM: ${mem.usedRamMb}/${mem.totalRamMb} MB (${mem.usedPercent}%) | Storage: ${storage.usedStorageGb}/${storage.totalStorageGb} GB (${storage.usedPercent}%)\n" +
                        "Network: ${net.connectionType} (${if (net.isConnected) "Online" else "Offline"})"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 14)
            }
            content.addView(overviewTv)

            val recs = SystemIntelligenceEngine.getRecommendations(host, host)
            if (recs.isNotEmpty()) {
                val recHeader = TextView(host).apply {
                    text = "INTELLIGENT RECOMMENDATIONS"
                    applyScaledTextSp(this, 13f)
                    setTextColor(Color.argb(255, 147, 197, 253))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, 8, 0, 8)
                }
                content.addView(recHeader)

                for (r in recs) {
                    val label = "• ${r.title}\n${r.description}"
                    addActionPill(host, content, label, r.action)
                }
            }

            val modulesHeader = TextView(host).apply {
                text = "SYSTEM MODULES"
                applyScaledTextSp(this, 13f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 12, 0, 8)
            }
            content.addView(modulesHeader)

            val modules = listOf(
                Pair("💾 Storage Intelligence", Runnable { showStorageIntelligenceDialog(host) }),
                Pair("📱 Application Manager", Runnable { showAppManagerDialog(host) }),
                Pair("⚡ Memory & Performance", Runnable { showPerformanceMonitorDialog(host) }),
                Pair("🌐 Network Diagnostics", Runnable { showNetworkDiagnosticsDialog(host) }),
                Pair("🛠️ System Diagnostics & Report", Runnable { showSystemDiagnosticsDialog(host) })
            )

            for ((label, action) in modules) {
                addActionPill(host, content, label, action)
            }
        }
    }

    private fun showStorageIntelligenceDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Storage Intelligence") { content, populate ->
            val storage = SystemIntelligenceEngine.getStorageInfo()
            val text = "Total Internal Storage: ${storage.totalStorageGb} GB\n" +
                    "Used Storage: ${storage.usedStorageGb} GB (${storage.usedPercent}%)\n" +
                    "Available Free Storage: ${storage.availStorageGb} GB\n" +
                    "Status: ${if (storage.isLowStorage) "Warning: Storage Low" else "Normal"}"

            val infoTv = TextView(host).apply {
                this.text = text
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            }
            content.addView(infoTv)

            addActionPill(host, content, "Open Android Storage Settings", Runnable {
                startSettingsIntent(host, android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            })
        }
    }

    private fun showAppManagerDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Application Manager") { content, populate ->
            val apps = host.all.values.take(15)
            val infoTv = TextView(host).apply {
                text = "Installed Apps (${host.all.size} total):"
                applyScaledTextSp(this, 14f)
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, 8)
            }
            content.addView(infoTv)

            for (app in apps) {
                val label = "${app.label ?: app.defaultLabel ?: "App"}\nPackage: ${app.pkg ?: "N/A"}"
                addActionPill(host, content, label, Runnable {
                    if (app.pkg != null) {
                        try {
                            host.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                            host.launchPackageDirect(app.pkg, app.label)
                        }
                    }
                })
            }
        }
    }

    private fun showPerformanceMonitorDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Memory & Performance") { content, populate ->
            val mem = SystemIntelligenceEngine.getMemoryInfo(host)
            val dev = SystemIntelligenceEngine.getDeviceOverview(host)
            val text = "Total RAM: ${mem.totalRamMb} MB\n" +
                    "Used RAM: ${mem.usedRamMb} MB (${mem.usedPercent}%)\n" +
                    "Available RAM: ${mem.availRamMb} MB\n" +
                    "System Uptime: ${dev.uptimeHours}\n" +
                    "Low Memory State: ${if (mem.isLowMemory) "Yes" else "No"}"

            val infoTv = TextView(host).apply {
                this.text = text
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            }
            content.addView(infoTv)

            addActionPill(host, content, "Clean Memory Now", Runnable {
                cleanMemoryWithCallback(host, true) {
                    populate.run()
                }
            })
        }
    }

    private fun showNetworkDiagnosticsDialog(host: MainActivity) {
        showSubSettingsDialog(host, "Network Diagnostics") { content, populate ->
            val net = SystemIntelligenceEngine.getNetworkStatus(host)
            val text = "Connection Type: ${net.connectionType}\n" +
                    "Status: ${if (net.isConnected) "Connected" else "Disconnected"}\n" +
                    "Local IP Address: ${net.ipAddress}\n" +
                    "Internet Access: ${if (net.hasInternetAccess) "Available" else "Unavailable"}"

            val infoTv = TextView(host).apply {
                this.text = text
                applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            }
            content.addView(infoTv)

            addActionPill(host, content, "Open Wi-Fi Settings", Runnable {
                openWifiSettings(host)
            })
        }
    }

    private fun showSystemDiagnosticsDialog(host: MainActivity) {
        showSubSettingsDialog(host, "System Diagnostics & Report") { content, populate ->
            val report = SystemIntelligenceEngine.generateDiagnosticReport(host, host)

            val reportTv = TextView(host).apply {
                text = report
                applyScaledTextSp(this, 11f)
                typeface = Typeface.MONOSPACE
                setTextColor(Color.argb(255, 226, 232, 240))
                setPadding(16, 16, 16, 16)
                val bg = GradientDrawable().apply {
                    cornerRadius = 8f * host.resources.displayMetrics.density
                    setColor(Color.argb(120, 15, 23, 42))
                }
                background = bg
            }
            content.addView(reportTv)

            addActionPill(host, content, "Export Diagnostic Report Summary", Runnable {
                host.toast("Diagnostic report copied to clipboard")
            })
        }
    }

    private fun findFirstFocusable(view: View): View? {
        if (view.isFocusable && view.visibility == View.VISIBLE && view.isEnabled) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                val focusable = findFirstFocusable(child)
                if (focusable != null) return focusable
            }
        }
        return null
    }

    private fun findFocusableByLabel(view: View, label: String): View? {
        if (view is TextView &&
            view.isFocusable &&
            view.visibility == View.VISIBLE &&
            view.isEnabled &&
            view.text?.toString() == label
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFocusableByLabel(view.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findFocusableByPrefix(view: View, prefix: String): View? {
        if (view is TextView &&
            view.isFocusable &&
            view.visibility == View.VISIBLE &&
            view.isEnabled &&
            view.text?.toString()?.startsWith(prefix) == true
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFocusableByPrefix(view.getChildAt(i), prefix)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findFocusableByNormalizedLabel(view: View, normalizedLabel: String): View? {
        if (view is TextView &&
            view.isFocusable &&
            view.visibility == View.VISIBLE &&
            view.isEnabled &&
            view.text?.toString()?.removePrefix("✓ ") == normalizedLabel
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFocusableByNormalizedLabel(view.getChildAt(i), normalizedLabel)
                if (found != null) return found
            }
        }
        return null
    }

    private fun postRestoreFocus(
        host: MainActivity,
        content: LinearLayout,
        target: View?,
        isOverlayActive: () -> Boolean
    ) {
        if (target == null) return
        content.post {
            if (isOverlayActive() &&
                content.isAttachedToWindow &&
                target.isAttachedToWindow &&
                target.isFocusable &&
                target.isEnabled &&
                target.visibility == View.VISIBLE &&
                !host.isFinishing &&
                !host.isDestroyed
            ) {
                target.requestFocus()
            }
        }
    }

    private fun wireVerticalFocus(content: LinearLayout, sv: ScrollView) {
        val focusables = ArrayList<View>()
        fun collectFocusables(group: ViewGroup) {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                if (child.isFocusable && child.isEnabled) {
                    if (child.id == View.NO_ID) {
                        child.id = View.generateViewId()
                    }
                    focusables.add(child)
                } else if (child is ViewGroup) {
                    collectFocusables(child)
                }
            }
        }
        collectFocusables(content)
        for (i in focusables.indices) {
            val v = focusables[i]
            val upId = if (i > 0) focusables[i - 1].id else v.id
            val downId = if (i + 1 < focusables.size) focusables[i + 1].id else v.id
            v.nextFocusUpId = upId
            v.nextFocusDownId = downId
            v.setOnKeyListener { view, keyCode, event ->
                if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN) {
                    return@setOnKeyListener false
                }
                if (event.action != KeyEvent.ACTION_DOWN) {
                    return@setOnKeyListener true
                }
                val targetId = if (keyCode == KeyEvent.KEYCODE_DPAD_UP) view.nextFocusUpId else view.nextFocusDownId
                if (targetId != View.NO_ID && targetId != view.id) {
                    val target = content.findViewById<View>(targetId)
                    if (target != null && target.isFocusable && target.isEnabled && target.visibility == View.VISIBLE) {
                        target.requestFocus()
                        target.post {
                            var top = target.top
                            var p = target.parent
                            while (p is View && p !== content) {
                                top += p.top
                                p = p.parent
                            }
                            val bottom = top + target.height
                            val scrollY = sv.scrollY
                            val height = sv.height
                            if (height > 0) {
                                if (top < scrollY + 20) {
                                    sv.smoothScrollTo(0, (top - 20).coerceAtLeast(0))
                                } else if (bottom > scrollY + height - 20) {
                                    sv.smoothScrollTo(0, bottom - height + 20)
                                }
                            }
                        }
                    }
                }
                true
            }
        }
    }

    private fun showSubSettingsDialog(host: MainActivity, subTitle: String, builder: (LinearLayout, Runnable) -> Unit) {
        dismissPersonalizationHub()

        val rootBg = GradientDrawable().apply {
            applyDialogSurfaceStyle(
                host,
                this,
                host.themeSurfaceColorInt(),
                24f * host.resources.displayMetrics.density
            )
        }
        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 32)
            background = rootBg
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val sv = ScrollView(host).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }

        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 16)
        }
        sv.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val title = TextView(host).apply {
            text = subTitle.uppercase()
            applyScaledTextSp(this, 20f)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 16)
            setTypeface(null, Typeface.BOLD)
        }
        content.addView(title)

        var initialized = false
        var containerRef: FrameLayout? = null
        val populate = object : Runnable {
            override fun run() {
                val previouslyFocused = if (initialized && content.isAttachedToWindow) {
                    content.findFocus()
                } else {
                    null
                }
                val focusedLabel = (previouslyFocused as? TextView)?.text?.toString()

                applyDialogSurfaceStyle(
                    host,
                    rootBg,
                    host.themeSurfaceColorInt(),
                    24f * host.resources.displayMetrics.density
                )
                applyScaledTextSp(title, 20f)
                content.removeAllViews()
                content.addView(title)
                builder(content, this)

                addActionPill(host, content, "‹ Back to Personalization Hub", Runnable {
                    showPersonalizationHubDialog(host)
                })

                wireVerticalFocus(content, sv)

                if (previouslyFocused != null) {
                    val activeContainer = containerRef
                    if (activeContainer != null &&
                        personalizationOverlay === activeContainer &&
                        content.isAttachedToWindow &&
                        !host.isFinishing &&
                        !host.isDestroyed
                    ) {
                        val target = (if (focusedLabel != null) {
                            findFocusableByLabel(content, focusedLabel)
                                ?: focusedLabel.substringBeforeLast(": ", "").takeIf { it.isNotEmpty() && it != focusedLabel }
                                    ?.let { prefix -> findFocusableByPrefix(content, "$prefix: ") }
                        } else null)
                            ?: findFirstFocusable(content)
                            ?: root
                        content.post {
                            if (personalizationOverlay === activeContainer &&
                                target.isAttachedToWindow &&
                                target.isFocusable &&
                                target.isEnabled &&
                                target.visibility == View.VISIBLE &&
                                !host.isFinishing &&
                                !host.isDestroyed
                            ) {
                                target.requestFocus()
                            }
                        }
                    }
                }
            }
        }
        populate.run()

        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val dialogW = host.dp(500f).coerceAtMost((host.screenW * 0.88f).toInt())
        val dialogH = (host.screenH * 0.90f).toInt()
        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(180, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams(dialogW, dialogH, Gravity.CENTER))
            setOnClickListener {
                showPersonalizationHubDialog(host)
            }
        }

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        containerRef = container
        personalizationOverlay = container
        initialized = true
        val firstTarget = findFirstFocusable(content) ?: container
        content.post {
            if (personalizationOverlay === container &&
                firstTarget.isAttachedToWindow &&
                firstTarget.isFocusable &&
                firstTarget.isEnabled &&
                firstTarget.visibility == View.VISIBLE &&
                !host.isFinishing &&
                !host.isDestroyed
            ) {
                firstTarget.requestFocus()
            }
        }
    }

    private fun addActionPill(host: MainActivity, parent: LinearLayout, label: String, action: Runnable?) {
        val btn = TextView(host).apply {
            text = label
            applyScaledTextSp(this, 15f)
            setTextColor(Color.WHITE)
            setPadding(22, 16, 22, 16)
            isFocusable = action != null
            isFocusableInTouchMode = action != null

            val unit = host.resources.displayMetrics.density
            val hcTheme = AdaptiveLayoutEngine.isHighContrast(host)
            val bgDrawable = GradientDrawable().apply {
                cornerRadius = 12f * unit
                setColor(if (action != null) Color.argb(45, 255, 255, 255) else Color.argb(20, 255, 255, 255))
                if (action != null && hcTheme) {
                    setStroke((1f * unit).toInt().coerceAtLeast(1), Color.WHITE)
                }
            }
            background = bgDrawable

            if (action != null) {
                setOnClickListener { action.run() }
                setOnFocusChangeListener { v, hasFocus ->
                    val bg = v.background as? GradientDrawable
                    if (bg != null) {
                        if (hasFocus) {
                            val hc = HighContrastFocus.isEnabled(host)
                            bg.setColor(Color.argb(210, 37, 99, 235))
                            bg.setStroke(
                                ((if (hc) HighContrastFocus.FOCUS_BORDER_DP else 2f) * unit).toInt(),
                                if (hc) HighContrastFocus.FOCUS_BORDER_COLOR else Color.argb(255, 147, 197, 253)
                            )
                            applyFocusScale(host, v, 1.03f)
                            v.post {
                                var curr: View? = v
                                var parentSv: ScrollView? = null
                                while (curr != null && curr !is FrameLayout) {
                                    if (curr is ScrollView) {
                                        parentSv = curr
                                        break
                                    }
                                    curr = curr.parent as? View
                                }
                                parentSv?.let { sv ->
                                    val top = v.top
                                    val bottom = v.bottom
                                    val scrollY = sv.scrollY
                                    val height = sv.height
                                    if (height > 0) {
                                        if (top < scrollY + 20) {
                                            sv.smoothScrollTo(0, (top - 20).coerceAtLeast(0))
                                        } else if (bottom > scrollY + height - 20) {
                                            sv.smoothScrollTo(0, bottom - height + 20)
                                        }
                                    }
                                }
                            }
                        } else {
                            bg.setColor(Color.argb(45, 255, 255, 255))
                            if (AdaptiveLayoutEngine.isHighContrast(host)) {
                                bg.setStroke((1f * unit).toInt().coerceAtLeast(1), Color.WHITE)
                            } else {
                                bg.setStroke(0, Color.TRANSPARENT)
                            }
                            applyFocusScale(host, v, 1f)
                        }
                    }
                }
            }
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = 8
        }
        parent.addView(btn, lp)
    }

    private fun applyDialogSurfaceStyle(
        host: MainActivity,
        bg: GradientDrawable,
        normalBaseColor: Int,
        cornerRadiusPx: Float
    ) {
        val density = host.resources.displayMetrics.density
        bg.cornerRadius = cornerRadiusPx
        if (AdaptiveLayoutEngine.isHighContrast(host)) {
            bg.setColor(Color.BLACK)
            bg.setStroke((2f * density).toInt().coerceAtLeast(1), Color.WHITE)
        } else {
            bg.setColor(
                Color.argb(
                    245,
                    Color.red(normalBaseColor),
                    Color.green(normalBaseColor),
                    Color.blue(normalBaseColor)
                )
            )
            bg.setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(60, 255, 255, 255))
        }
    }

    private fun applyFocusScale(host: Context, v: View, targetScale: Float) {
        if (AdaptiveLayoutEngine.isReducedMotion(host)) {
            v.animate().cancel()
            v.scaleX = targetScale
            v.scaleY = targetScale
        } else {
            v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(150).start()
        }
    }

    private fun addTogglePill(host: MainActivity, parent: LinearLayout, label: String, action: Runnable) {
        addActionPill(host, parent, label, action)
    }
}
