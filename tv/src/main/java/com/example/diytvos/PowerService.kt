package com.example.diytvos

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Proxy
import java.nio.charset.StandardCharsets
import java.util.ArrayList
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.regex.Pattern

/**
 * AccessibilityService for:
 *  - Global remote key interception & remapping (Button Mapper: 1x, 2x, 3x tap over any app + Send Key Code)
 *  - Control Panel overlay & Recent Apps overlay over any app
 *  - Fast boot launch & stock launcher interception on boot (when Launch on System Boot is enabled)
 *  - Volume key hold repeat fix (including Android 9 projectors like Magcubic HY320, without ADB getevent)
 *  - Turning the screen off (Android 9+ GLOBAL_ACTION_LOCK_SCREEN)
 *  - Pressing Force stop -> OK when cleaning background apps
 */
@SuppressLint("StaticFieldLeak", "DiscouragedPrivateApi")
class PowerService : AccessibilityService() {

    private var audioManager: AudioManager? = null
    @Volatile private var volDir: Int = 0
    @Volatile private var volDownTime: Long = 0L
    @Volatile private var lastKeyActiveTime: Long = 0L
    @Volatile private var lastDownTime: Long = 0L
    @Volatile private var lastDownDir: Int = 0
    @Volatile private var lastPulseDuration: Long = 999L
    @Volatile private var lastStepTime: Long = 0L
    @Volatile private var mode3LastReleaseMs: Long = 0L
    @Volatile private var cachedInputBinder: IBinder? = null
    @Volatile private var volWatchActive: Boolean = false
    @Volatile private var volLongPressRegistered: Boolean = false
    private var volLongPressProxy: Any? = null
    private var volWatchThread: Thread? = null
    @Volatile private var audioDumpWatchActive: Boolean = false
    private var audioDumpWatchThread: Thread? = null
    private val volDumpWakeLock = Object()
    private var volumeChangedReceiver: BroadcastReceiver? = null
    @Volatile private var volumeReceiverRegistered: Boolean = false
    @Volatile private var pendingBroadcastVolDir: Int = 0
    @Volatile private var pendingBroadcastVolMs: Long = 0L
    @Volatile private var serviceConnectedElapsedMs: Long = 0L
    @Volatile private var lastDpadEventUptimeMs: Long = 0L
    @Volatile private var foregroundIsGame: Boolean = false
    @Volatile private var keyFilterCurrentlyEnabled: Boolean = true

    private fun setKeyFilteringEnabled(enable: Boolean) {
        if (keyFilterCurrentlyEnabled == enable) return
        try {
            val info = serviceInfo
            if (info != null) {
                if (enable) {
                    info.flags = info.flags or
                            AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or
                            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                } else {
                    info.flags = info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
                }
                serviceInfo = info
                keyFilterCurrentlyEnabled = enable
            }
        } catch (_: Throwable) {
        }
    }

    private fun stepVolume(dir: Int) {
        if (dir == 0) return
        if (audioManager == null) {
            audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }
        val am = audioManager ?: return
        lastStepTime = SystemClock.uptimeMillis()
        val adjust = if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try {
            var before = -1
            if (Build.VERSION.SDK_INT <= 28) {
                try {
                    before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                } catch (_: Throwable) {
                }
            }
            am.adjustSuggestedStreamVolume(
                adjust,
                AudioManager.USE_DEFAULT_STREAM_TYPE,
                AudioManager.FLAG_SHOW_UI
            )
            if (Build.VERSION.SDK_INT <= 28) {
                val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (before >= 0 && after == before) {
                    am.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        adjust,
                        AudioManager.FLAG_SHOW_UI
                    )
                }
            }
        } catch (_: Throwable) {
            try {
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    adjust,
                    AudioManager.FLAG_SHOW_UI
                )
            } catch (_: Throwable) {
            }
        }
    }

    private val volRepeatRunnable = object : Runnable {
        override fun run() {
            val d = volDir
            if (d == 0) return
            val mode = ButtonMapper.getVolumeHoldFixMode(this@PowerService)
            if (mode == ButtonMapper.VOLUME_FIX_MODE_3) {
                if (SystemClock.uptimeMillis() - mode3LastReleaseMs < 240L) {
                    volDir = 0
                    return
                }
                val ib = cachedInputBinder
                if (ib != null && checkHardwareKeyDownState(ib) == 0) {
                    volDir = 0
                    mode3LastReleaseMs = SystemClock.uptimeMillis()
                    return
                }
            }
            val activeRef = maxOf(volDownTime, lastKeyActiveTime)
            if (SystemClock.uptimeMillis() - activeRef > 4500L) {
                volDir = 0
                return
            }
            if (volDir != d) return
            stepVolume(d)
            if (volDir == d) {
                handler.postDelayed(this, VOL_REPEAT_INTERVAL_MS)
            }
        }
    }

    private fun onVolumeKeyState(dir: Int, down: Boolean, isRepeat: Boolean) {
        if (!ButtonMapper.isVolumeHoldFixEnabled(this)) {
            volDir = 0
            handler.removeCallbacks(volRepeatRunnable)
            return
        }
        val mode = ButtonMapper.getVolumeHoldFixMode(this)
        if (mode == ButtonMapper.VOLUME_FIX_MODE_3) {
            if (isRepeat) return
            if (!down) {
                volDir = 0
                mode3LastReleaseMs = SystemClock.uptimeMillis()
                handler.removeCallbacks(volRepeatRunnable)
                return
            }
            val now = SystemClock.uptimeMillis()
            if (now - mode3LastReleaseMs < 180L) return
            if (volDir == dir) return
            handler.removeCallbacks(volRepeatRunnable)
            volDir = dir
            volDownTime = now
            lastKeyActiveTime = now
            handler.postDelayed(volRepeatRunnable, 270L)
            return
        }
        if (mode == ButtonMapper.VOLUME_FIX_MODE_1) {
            if (isRepeat) return
            if (!down) {
                handler.removeCallbacks(volRepeatRunnable)
                if (dir == 0 || volDir == dir) {
                    volDir = 0
                }
                return
            }
            if (volDir == dir) return
            handler.removeCallbacks(volRepeatRunnable)
            volDir = dir
            val now = SystemClock.uptimeMillis()
            volDownTime = now
            lastKeyActiveTime = now
            handler.postDelayed(volRepeatRunnable, 320L)
            return
        }

        val now = SystemClock.uptimeMillis()
        if (down) {
            lastKeyActiveTime = now
            if (volDir != dir) {
                volDownTime = now
            }
            if (isRepeat) {
                if (now - lastStepTime >= 70L) {
                    stepVolume(dir)
                }
                volDir = dir
                handler.removeCallbacks(volRepeatRunnable)
                handler.postDelayed(volRepeatRunnable, VOL_REPEAT_INTERVAL_MS)
                return
            }
            if (lastDownDir == dir && lastPulseDuration < 110L && (now - lastDownTime) < 240L) {
                lastDownTime = now
                if (now - lastStepTime >= 70L) {
                    stepVolume(dir)
                }
                volDir = dir
                handler.removeCallbacks(volRepeatRunnable)
                handler.postDelayed(volRepeatRunnable, VOL_REPEAT_INTERVAL_MS)
                return
            }
            lastDownDir = dir
            lastDownTime = now
            if (volDir != dir) {
                volDir = dir
                volDownTime = now
                handler.removeCallbacks(volRepeatRunnable)
                handler.postDelayed(volRepeatRunnable, VOL_REPEAT_INITIAL_MS)
            }
        } else {
            if (volDownTime > 0L) {
                lastPulseDuration = maxOf(0L, now - volDownTime)
            }
            if (dir == 0 || volDir == dir) {
                volDir = 0
                handler.removeCallbacks(volRepeatRunnable)
            }
        }
    }

    override fun onServiceConnected() {
        instance = this
        serviceConnectedElapsedMs = SystemClock.elapsedRealtime()

        if (SystemClock.elapsedRealtime() < 150_000L) {
            try {
                if (BootReceiver.isLaunchOnBootEnabled(this)) {
                    BootReceiver.triggerFastBootSequenceIfNeeded(this)
                }
            } catch (_: Throwable) {
            }
        }

        try {
            val info = serviceInfo
            if (info != null) {
                info.flags = info.flags or
                        AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or
                        AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                        AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                serviceInfo = info
            }
        } catch (_: Throwable) {
        }

        handler.post {
            try {
                audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                syncVolumeHoldFix()
                syncCaffeine(this)
                LocalAdb.ensureKeepAliveWatchdog(this)
                MediaWatchService.ensureSessionTracking(this)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        unregisterVolumeLongPressListener()
        stopVolumeWatcher()
        stopAudioDumpVolumeWatcher()
        if (instance === this) {
            instance = null
            finishForceStop(activeGen, ForceStopResult.DISCONNECTED, null)
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        unregisterVolumeLongPressListener()
        unregisterVolumeChangedReceiver()
        stopVolumeWatcher()
        stopAudioDumpVolumeWatcher()
        if (instance === this) {
            instance = null
            finishForceStop(activeGen, ForceStopResult.DISCONNECTED, null)
        }
        val appCtx = applicationContext
        if (LocalAdb.shouldAutoRepairAccessibility(appCtx)) {
            LocalAdb.scheduleKeepAliveRepair(appCtx, 1000L)
        }
        super.onDestroy()
    }

    @Synchronized
    private fun registerVolumeChangedReceiver() {
        if (volumeReceiverRegistered) return
        try {
            if (volumeChangedReceiver == null) {
                volumeChangedReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent == null || "android.media.VOLUME_CHANGED_ACTION" != intent.action) {
                            return
                        }
                        if (!ButtonMapper.isVolumeHoldFixEnabled(this@PowerService)) return
                        val now = SystemClock.uptimeMillis()
                        if (now - lastStepTime < 160L) return
                        val stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                        if (stream != AudioManager.STREAM_MUSIC &&
                            stream != AudioManager.STREAM_SYSTEM &&
                            stream != AudioManager.STREAM_RING &&
                            stream != AudioManager.STREAM_ALARM &&
                            stream != AudioManager.STREAM_VOICE_CALL &&
                            stream != -1) {
                            return
                        }
                        val cur = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                        val prev = intent.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1)
                        var dir = 0
                        if (cur >= 0 && prev >= 0 && cur != prev) {
                            dir = if (cur > prev) 1 else -1
                        }
                        if (dir != 0) {
                            pendingBroadcastVolDir = dir
                            pendingBroadcastVolMs = now
                            synchronized(volDumpWakeLock) {
                                (volDumpWakeLock as Object).notifyAll()
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(volumeChangedReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(volumeChangedReceiver, filter)
            }
            volumeReceiverRegistered = true
        } catch (_: Throwable) {
            volumeReceiverRegistered = false
        }
    }

    @Synchronized
    private fun unregisterVolumeChangedReceiver() {
        if (!volumeReceiverRegistered) return
        volumeReceiverRegistered = false
        pendingBroadcastVolDir = 0
        pendingBroadcastVolMs = 0L
        try {
            volumeChangedReceiver?.let { unregisterReceiver(it) }
        } catch (_: Throwable) {
        }
    }

    private fun ensureHiddenApiPolicyForBinderDump() {
        if (LocalAdb.hasWriteSecureSettings(this)) {
            try {
                val cr = contentResolver
                Settings.Global.putInt(cr, "hidden_api_policy", 1)
                Settings.Global.putInt(cr, "hidden_api_policy_p_apps", 1)
                Settings.Global.putInt(cr, "hidden_api_policy_pre_p_apps", 1)
            } catch (_: Throwable) {
            }
        }
    }

    fun syncVolumeHoldFix() {
        volDir = 0
        handler.removeCallbacks(volRepeatRunnable)
        if (ButtonMapper.isVolumeHoldFixEnabled(this)) {
            val mode = ButtonMapper.getVolumeHoldFixMode(this)
            val persistentAdbMode = LocalAdb.getAdbMode(this) == LocalAdb.ADB_MODE_PERSISTENT
            ensureHiddenApiPolicyForBinderDump()
            registerVolumeChangedReceiver()
            val avoidLongPressApi = Build.VERSION.SDK_INT <= 28 &&
                    (LocalAdb.hasDumpPermission(this) || persistentAdbMode)
            if (avoidLongPressApi) {
                unregisterVolumeLongPressListener()
            } else {
                registerVolumeLongPressListener()
            }
            if (persistentAdbMode && (!LocalAdb.hasDumpPermission(this) || !LocalAdb.hasVolumeLongPressPermission(this))) {
                LocalAdb.grantVolumeLongPressPermissionIfNeeded(this) {
                    if (instance == this && ButtonMapper.isVolumeHoldFixEnabled(this)) {
                        ensureHiddenApiPolicyForBinderDump()
                        val avoidLp = Build.VERSION.SDK_INT <= 28 &&
                                (LocalAdb.hasDumpPermission(this) || LocalAdb.getAdbMode(this) == LocalAdb.ADB_MODE_PERSISTENT)
                        if (avoidLp) {
                            unregisterVolumeLongPressListener()
                        } else {
                            registerVolumeLongPressListener()
                        }
                        startAudioDumpVolumeWatcher()
                        if (ButtonMapper.getVolumeHoldFixMode(this) == ButtonMapper.VOLUME_FIX_MODE_2 &&
                            LocalAdb.hasDumpPermission(this)) {
                            stopVolumeWatcher()
                        }
                    }
                }
            }
            if (mode == ButtonMapper.VOLUME_FIX_MODE_2) {
                startAudioDumpVolumeWatcher()
                if (persistentAdbMode && !LocalAdb.hasDumpPermission(this)) {
                    startVolumeWatcher()
                } else {
                    stopVolumeWatcher()
                }
            } else {
                if (persistentAdbMode) {
                    startVolumeWatcher()
                } else {
                    stopVolumeWatcher()
                }
                startAudioDumpVolumeWatcher()
            }
        } else {
            unregisterVolumeLongPressListener()
            unregisterVolumeChangedReceiver()
            stopVolumeWatcher()
            stopAudioDumpVolumeWatcher()
        }
    }

    @Synchronized
    private fun registerVolumeLongPressListener(): Boolean {
        if (volLongPressRegistered) return true
        if (!LocalAdb.hasVolumeLongPressPermission(this)) return false
        try {
            if (LocalAdb.hasWriteSecureSettings(this)) {
                try {
                    val cr = contentResolver
                    Settings.Global.putInt(cr, "hidden_api_policy", 1)
                    Settings.Global.putInt(cr, "hidden_api_policy_p_apps", 1)
                    Settings.Global.putInt(cr, "hidden_api_policy_pre_p_apps", 1)
                } catch (_: Throwable) {
                }
            }
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return false
            val listenerClass = Class.forName("android.media.session.MediaSessionManager\$OnVolumeKeyLongPressListener")
            val setMethod = MediaSessionManager::class.java.getMethod("setOnVolumeKeyLongPressListener", listenerClass, Handler::class.java)
            if (volLongPressProxy == null) {
                volLongPressProxy = Proxy.newProxyInstance(
                    listenerClass.classLoader,
                    arrayOf(listenerClass)
                ) { proxy, method, args ->
                    val mName = method.name
                    if ("onVolumeKeyLongPress" == mName && args != null && args.size == 1 && args[0] is KeyEvent) {
                        onSystemVolumeKeyLongPress(args[0] as KeyEvent)
                        return@newProxyInstance null
                    }
                    if ("equals" == mName && args != null && args.size == 1) {
                        return@newProxyInstance proxy === args[0]
                    }
                    if ("hashCode" == mName) {
                        return@newProxyInstance System.identityHashCode(proxy)
                    }
                    if ("toString" == mName) {
                        return@newProxyInstance "PowerServiceVolumeKeyLongPressListener"
                    }
                    null
                }
            }
            setMethod.invoke(msm, volLongPressProxy, handler)
            volLongPressRegistered = true
            return true
        } catch (_: Throwable) {
            volLongPressRegistered = false
            return false
        }
    }

    @Synchronized
    private fun unregisterVolumeLongPressListener() {
        volDir = 0
        handler.removeCallbacks(volRepeatRunnable)
        if (!volLongPressRegistered) return
        volLongPressRegistered = false
        try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            if (msm != null) {
                val listenerClass = Class.forName("android.media.session.MediaSessionManager\$OnVolumeKeyLongPressListener")
                val setMethod = MediaSessionManager::class.java.getMethod("setOnVolumeKeyLongPressListener", listenerClass, Handler::class.java)
                setMethod.invoke(msm, null, null)
            }
        } catch (_: Throwable) {
        }
    }

    private fun onSystemVolumeKeyLongPress(event: KeyEvent?) {
        if (event == null || !ButtonMapper.isVolumeHoldFixEnabled(this)) {
            volDir = 0
            handler.removeCallbacks(volRepeatRunnable)
            return
        }
        val code = event.keyCode
        if (ButtonMapper.isKeyCustomMapped(this, code)) {
            return
        }
        val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else if (code == KeyEvent.KEYCODE_VOLUME_DOWN) -1 else 0
        if (dir == 0) return
        val action = event.action
        val mode = ButtonMapper.getVolumeHoldFixMode(this)
        if (action == KeyEvent.ACTION_DOWN) {
            if (mode == ButtonMapper.VOLUME_FIX_MODE_3 && SystemClock.uptimeMillis() - mode3LastReleaseMs < 180L) {
                return
            }
            volDownTime = SystemClock.uptimeMillis()
            if (volDir != dir) {
                volDir = dir
                stepVolume(dir)
                handler.removeCallbacks(volRepeatRunnable)
                handler.postDelayed(volRepeatRunnable, VOL_REPEAT_INTERVAL_MS)
            }
        } else if (action == KeyEvent.ACTION_UP) {
            volDir = 0
            if (mode == ButtonMapper.VOLUME_FIX_MODE_3) {
                mode3LastReleaseMs = SystemClock.uptimeMillis()
            }
            handler.removeCallbacks(volRepeatRunnable)
        }
    }

    @Synchronized
    private fun startVolumeWatcher() {
        if (volWatchActive && volWatchThread != null && volWatchThread!!.isAlive) {
            return
        }
        volWatchActive = true
        val appCtx = applicationContext
        volWatchThread = Thread({
            LocalAdb.watchVolumeKeys(
                appCtx,
                { dir, down, isRepeat ->
                    if (!down && ButtonMapper.getVolumeHoldFixMode(appCtx) == ButtonMapper.VOLUME_FIX_MODE_3) {
                        volDir = 0
                        mode3LastReleaseMs = SystemClock.uptimeMillis()
                        handler.removeCallbacks(volRepeatRunnable)
                    }
                    handler.post { onVolumeKeyState(dir, down, isRepeat) }
                },
                {
                    instance == this && volWatchActive &&
                            LocalAdb.getAdbMode(appCtx) == LocalAdb.ADB_MODE_PERSISTENT &&
                            ButtonMapper.isVolumeHoldFixEnabled(appCtx) &&
                            (ButtonMapper.getVolumeHoldFixMode(appCtx) == ButtonMapper.VOLUME_FIX_MODE_1 ||
                                    ButtonMapper.getVolumeHoldFixMode(appCtx) == ButtonMapper.VOLUME_FIX_MODE_3 ||
                                    !LocalAdb.hasDumpPermission(appCtx))
                }
            )
        }, "vol-hold-watch").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    private fun stopVolumeWatcher() {
        volWatchActive = false
        volDir = 0
        handler.removeCallbacks(volRepeatRunnable)
        volWatchThread?.let {
            it.interrupt()
            volWatchThread = null
        }
    }

    @Synchronized
    private fun startAudioDumpVolumeWatcher() {
        if (audioDumpWatchActive && audioDumpWatchThread != null && audioDumpWatchThread!!.isAlive) {
            return
        }
        audioDumpWatchActive = true
        val appCtx = applicationContext
        val myPkg = appCtx.packageName
        audioDumpWatchThread = Thread({
            var audioBinder: IBinder? = null
            var inputBinder: IBinder? = null
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            var prevLastWmLine: String? = null
            var baselineInitialized = false
            var wmKeyIsDown = false
            var zeroKeyDownTicks = 0
            var lastFastPulseMs = 0L
            var lastFastPulseDir = 0

            while (instance == this && audioDumpWatchActive && ButtonMapper.isVolumeHoldFixEnabled(appCtx)) {
                try {
                    val nowLoopMs = SystemClock.uptimeMillis()
                    val hasPendingBroadcast = pendingBroadcastVolDir != 0 && (nowLoopMs - pendingBroadcastVolMs) < 350L
                    if (foregroundIsGame || (!wmKeyIsDown && !hasPendingBroadcast && (nowLoopMs - lastDpadEventUptimeMs) < 250L)) {
                        Thread.sleep(if (foregroundIsGame) 250L else 80L)
                        continue
                    }
                    val mode = ButtonMapper.getVolumeHoldFixMode(appCtx)
                    if ((mode == ButtonMapper.VOLUME_FIX_MODE_1 || mode == ButtonMapper.VOLUME_FIX_MODE_3) &&
                        LocalAdb.volWatchConnected) {
                        if (wmKeyIsDown) {
                            wmKeyIsDown = false
                            volDir = 0
                            handler.removeCallbacks(volRepeatRunnable)
                            handler.post { onVolumeKeyState(0, false, false) }
                        }
                        prevLastWmLine = null
                        baselineInitialized = false
                        Thread.sleep(1000L)
                        continue
                    }
                    if (!LocalAdb.hasDumpPermission(appCtx) || (pm != null && !pm.isInteractive)) {
                        if (wmKeyIsDown) {
                            wmKeyIsDown = false
                            volDir = 0
                            handler.removeCallbacks(volRepeatRunnable)
                            handler.post { onVolumeKeyState(0, false, false) }
                        }
                        prevLastWmLine = null
                        baselineInitialized = false
                        Thread.sleep(1200L)
                        continue
                    }
                    if (audioBinder == null || inputBinder == null) {
                        try {
                            val sm = Class.forName("android.os.ServiceManager")
                            val getService = sm.getMethod("getService", String::class.java)
                            if (audioBinder == null) {
                                audioBinder = getService.invoke(null, Context.AUDIO_SERVICE) as? IBinder
                            }
                            if (inputBinder == null) {
                                inputBinder = getService.invoke(null, Context.INPUT_SERVICE) as? IBinder
                                cachedInputBinder = inputBinder
                            }
                        } catch (_: Throwable) {
                        }
                        if (audioBinder == null && inputBinder == null) {
                            Thread.sleep(2000L)
                            continue
                        }
                    }

                    if (!wmKeyIsDown && pendingBroadcastVolDir != 0) {
                        val bDir = pendingBroadcastVolDir
                        val bAge = SystemClock.uptimeMillis() - pendingBroadcastVolMs
                        pendingBroadcastVolDir = 0
                        if (bAge < 350L && !(mode == ButtonMapper.VOLUME_FIX_MODE_3 && SystemClock.uptimeMillis() - mode3LastReleaseMs < 260L)) {
                            val kd = checkHardwareKeyDownState(inputBinder)
                            if (kd == 1) {
                                wmKeyIsDown = true
                                zeroKeyDownTicks = 0
                                lastKeyActiveTime = SystemClock.uptimeMillis()
                                handler.post { onVolumeKeyState(bDir, true, false) }
                            }
                        }
                    }

                    if (mode == ButtonMapper.VOLUME_FIX_MODE_3 && (wmKeyIsDown || volDir != 0)) {
                        val kd = checkHardwareKeyDownState(inputBinder)
                        if (kd == 0) {
                            wmKeyIsDown = false
                            zeroKeyDownTicks = 0
                            volDir = 0
                            mode3LastReleaseMs = SystemClock.uptimeMillis()
                            handler.removeCallbacks(volRepeatRunnable)
                            handler.post { onVolumeKeyState(0, false, false) }
                            Thread.sleep(25L)
                            continue
                        } else if (kd == 1) {
                            lastKeyActiveTime = SystemClock.uptimeMillis()
                            Thread.sleep(10L)
                            continue
                        }
                    }

                    if (mode == ButtonMapper.VOLUME_FIX_MODE_1 &&
                        volLongPressRegistered &&
                        Build.VERSION.SDK_INT >= 29 &&
                        !wmKeyIsDown &&
                        !hasPendingBroadcast &&
                        volDir == 0) {
                        synchronized(volDumpWakeLock) {
                            (volDumpWakeLock as Object).wait(1000L)
                        }
                        continue
                    }

                    var secondLastWmLine: String? = null
                    var lastWmLine: String? = null
                    if (audioBinder != null) {
                        val pipe = ParcelFileDescriptor.createPipe()
                        val readPfd = pipe[0]
                        val writePfd = pipe[1]
                        val binderRef = audioBinder

                        DUMP_WRITER_EXEC.execute {
                            try {
                                binderRef.dump(writePfd.fileDescriptor, emptyArray())
                            } catch (_: Throwable) {
                            } finally {
                                try { writePfd.close() } catch (_: Throwable) {}
                            }
                        }

                        try {
                            BufferedReader(
                                InputStreamReader(
                                    ParcelFileDescriptor.AutoCloseInputStream(readPfd),
                                    StandardCharsets.UTF_8
                                ), 8192
                            ).use { br ->
                                var line: String?
                                var inVolumeEvents = false
                                while (br.readLine().also { line = it } != null) {
                                    val l = line ?: continue
                                    if (!inVolumeEvents) {
                                        if (l.contains("volume changes")) {
                                            inVolumeEvents = true
                                        }
                                        continue
                                    }
                                    if (isExternalVolumeEventLine(l, myPkg)) {
                                        secondLastWmLine = lastWmLine
                                        lastWmLine = l
                                    } else if (l.startsWith("Events log:") || l.startsWith("Audio event log:")) {
                                        break
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }

                    if (!baselineInitialized) {
                        prevLastWmLine = lastWmLine
                        baselineInitialized = true
                    } else if (lastWmLine == null) {
                        if (!wmKeyIsDown) {
                            prevLastWmLine = null
                        }
                    } else if (lastWmLine != prevLastWmLine) {
                        val dir = parseVolumeEventDirection(lastWmLine)
                        if (mode == ButtonMapper.VOLUME_FIX_MODE_3) {
                            if (SystemClock.uptimeMillis() - mode3LastReleaseMs < 260L) {
                                prevLastWmLine = lastWmLine
                            } else if (dir != 0) {
                                val kd = checkHardwareKeyDownState(inputBinder)
                                if (kd == 1) {
                                    wmKeyIsDown = true
                                    zeroKeyDownTicks = 0
                                    lastKeyActiveTime = SystemClock.uptimeMillis()
                                    prevLastWmLine = lastWmLine
                                    handler.post { onVolumeKeyState(dir, true, false) }
                                } else {
                                    prevLastWmLine = lastWmLine
                                    if (wmKeyIsDown || volDir != 0) {
                                        wmKeyIsDown = false
                                        volDir = 0
                                        mode3LastReleaseMs = SystemClock.uptimeMillis()
                                        handler.removeCallbacks(volRepeatRunnable)
                                        handler.post { onVolumeKeyState(0, false, false) }
                                    }
                                }
                            } else {
                                prevLastWmLine = lastWmLine
                                if (wmKeyIsDown || volDir != 0) {
                                    wmKeyIsDown = false
                                    volDir = 0
                                    mode3LastReleaseMs = SystemClock.uptimeMillis()
                                    handler.removeCallbacks(volRepeatRunnable)
                                    handler.post { onVolumeKeyState(0, false, false) }
                                }
                            }
                        } else if (mode == ButtonMapper.VOLUME_FIX_MODE_1) {
                            val singleNewEvent = (prevLastWmLine == null && secondLastWmLine == null) ||
                                    (prevLastWmLine != null && secondLastWmLine != null && secondLastWmLine == prevLastWmLine)
                            if (dir != 0) {
                                val kd = checkHardwareKeyDownState(inputBinder)
                                if (kd == 1 || (kd == -1 && !wmKeyIsDown && singleNewEvent)) {
                                    wmKeyIsDown = true
                                    zeroKeyDownTicks = 0
                                    lastKeyActiveTime = SystemClock.uptimeMillis()
                                    prevLastWmLine = lastWmLine
                                    handler.post { onVolumeKeyState(dir, true, false) }
                                } else {
                                    prevLastWmLine = lastWmLine
                                    if (wmKeyIsDown) {
                                        wmKeyIsDown = false
                                        zeroKeyDownTicks = 0
                                        handler.post { onVolumeKeyState(0, false, false) }
                                    }
                                }
                            } else {
                                prevLastWmLine = lastWmLine
                                if (wmKeyIsDown) {
                                    wmKeyIsDown = false
                                    zeroKeyDownTicks = 0
                                    handler.post { onVolumeKeyState(0, false, false) }
                                }
                            }
                        } else {
                            val kd = checkHardwareKeyDownState(inputBinder)
                            if (dir == 0 || kd == 0) {
                                prevLastWmLine = lastWmLine
                                if (wmKeyIsDown) {
                                    wmKeyIsDown = false
                                    zeroKeyDownTicks = 0
                                    handler.post { onVolumeKeyState(0, false, false) }
                                } else if (dir != 0) {
                                    val nowMs = SystemClock.uptimeMillis()
                                    if (lastFastPulseDir == dir && (nowMs - lastFastPulseMs) < 220L) {
                                        handler.post { stepVolume(dir) }
                                    }
                                    lastFastPulseDir = dir
                                    lastFastPulseMs = nowMs
                                }
                            } else if (kd == 1) {
                                zeroKeyDownTicks = 0
                                lastKeyActiveTime = SystemClock.uptimeMillis()
                                prevLastWmLine = lastWmLine
                                if (!wmKeyIsDown) {
                                    wmKeyIsDown = true
                                    handler.post { onVolumeKeyState(dir, true, false) }
                                }
                            } else {
                                if (!wmKeyIsDown) {
                                    val singleNewEvent = (prevLastWmLine == null && secondLastWmLine == null) ||
                                            (prevLastWmLine != null && secondLastWmLine != null && secondLastWmLine == prevLastWmLine)
                                    if (singleNewEvent && dir != 0) {
                                        wmKeyIsDown = true
                                        zeroKeyDownTicks = 0
                                        lastKeyActiveTime = SystemClock.uptimeMillis()
                                        prevLastWmLine = lastWmLine
                                        handler.post { onVolumeKeyState(dir, true, false) }
                                    } else {
                                        val nowMs = SystemClock.uptimeMillis()
                                        if (dir != 0 && lastFastPulseDir == dir && (nowMs - lastFastPulseMs) < 250L) {
                                            handler.post { stepVolume(dir) }
                                        }
                                        lastFastPulseDir = dir
                                        lastFastPulseMs = nowMs
                                        prevLastWmLine = lastWmLine
                                    }
                                } else {
                                    wmKeyIsDown = false
                                    zeroKeyDownTicks = 0
                                    prevLastWmLine = lastWmLine
                                    handler.post { onVolumeKeyState(0, false, false) }
                                }
                            }
                        }
                    }

                    if (wmKeyIsDown) {
                        val kd = checkHardwareKeyDownState(inputBinder)
                        if (kd == 0) {
                            zeroKeyDownTicks++
                            if (mode == ButtonMapper.VOLUME_FIX_MODE_3) {
                                wmKeyIsDown = false
                                zeroKeyDownTicks = 0
                                volDir = 0
                                mode3LastReleaseMs = SystemClock.uptimeMillis()
                                handler.removeCallbacks(volRepeatRunnable)
                                handler.post { onVolumeKeyState(0, false, false) }
                            } else if (mode == ButtonMapper.VOLUME_FIX_MODE_1 || zeroKeyDownTicks >= 2) {
                                wmKeyIsDown = false
                                zeroKeyDownTicks = 0
                                handler.post { onVolumeKeyState(0, false, false) }
                            }
                        } else if (kd == 1) {
                            zeroKeyDownTicks = 0
                            lastKeyActiveTime = SystemClock.uptimeMillis()
                        }
                    }

                    val sleepMs = if (mode == ButtonMapper.VOLUME_FIX_MODE_3) {
                        if (wmKeyIsDown) 12L else 80L
                    } else {
                        if (wmKeyIsDown) 45L else 160L
                    }
                    synchronized(volDumpWakeLock) {
                        (volDumpWakeLock as Object).wait(sleepMs)
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                    try {
                        Thread.sleep(500L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            if (wmKeyIsDown) {
                handler.post { onVolumeKeyState(0, false, false) }
            }
        }, "vol-audio-dump-watch").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    private fun stopAudioDumpVolumeWatcher() {
        audioDumpWatchActive = false
        volDir = 0
        handler.removeCallbacks(volRepeatRunnable)
        synchronized(volDumpWakeLock) {
            (volDumpWakeLock as Object).notifyAll()
        }
        audioDumpWatchThread?.let {
            it.interrupt()
            audioDumpWatchThread = null
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_DPAD_UP ||
            code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            lastDpadEventUptimeMs = SystemClock.uptimeMillis()
            return false
        }
        if (code in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE) {
            return false
        }
        if (event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0 &&
            (code == KeyEvent.KEYCODE_BACK ||
                    code == KeyEvent.KEYCODE_HOME ||
                    code == KeyEvent.KEYCODE_ESCAPE ||
                    code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                    code == KeyEvent.KEYCODE_MEDIA_STOP ||
                    code == KeyEvent.KEYCODE_MEDIA_PAUSE ||
                    code == KeyEvent.KEYCODE_DPAD_CENTER)) {
            MediaWatchService.pollActiveSessionsImmediate(this)
        }

        val vMode = ButtonMapper.getVolumeHoldFixMode(this)
        if (!LocalAdb.volWatchConnected &&
            (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            ButtonMapper.isVolumeHoldFixEnabled(this) &&
            !ButtonMapper.isKeyCustomMapped(this, code)) {
            val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
            val action = event.action
            if (action == KeyEvent.ACTION_DOWN) {
                onVolumeKeyState(dir, true, event.repeatCount > 0)
            } else if (action == KeyEvent.ACTION_UP) {
                if (vMode == ButtonMapper.VOLUME_FIX_MODE_3) {
                    volDir = 0
                    mode3LastReleaseMs = SystemClock.uptimeMillis()
                    handler.removeCallbacks(volRepeatRunnable)
                }
                onVolumeKeyState(dir, false, false)
            }
            return false
        }
        if (ButtonMapper.handleKeyEvent(this, event)) {
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e != null && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.packageName != null) {
            val fgPkg = e.packageName.toString()
            val clsName = e.className?.toString() ?: ""
            if (!isTransientOverlayOrIme(fgPkg)) {
                val isOwnOverlay = fgPkg == packageName &&
                        (ControlPanelOverlay.isShowing() || RecentAppsOverlay.isShowing() || clsName.startsWith("android.widget."))
                if (!isOwnOverlay) {
                    lastForegroundAppPackage = fgPkg
                    if (fgPkg != packageName) {
                        lastExternalForegroundPackage = fgPkg
                        RecentAppsOverlay.recordAppUsed(this, fgPkg)
                    }
                }
                val isGame = isGameOrEmulatorPackage(this, fgPkg)
                foregroundIsGame = isGame
                setKeyFilteringEnabled(!isGame)
            }
            MediaWatchService.pollActiveSessionsAsync(this)

            if (isCaffeineEnabled(this) &&
                ("com.google.android.backdrop" == fgPkg || clsName.contains("Somnambulator") || clsName.contains("DreamService"))) {
                ensureCaffeineWakeLock(applicationContext, true)
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }

            if (ButtonMapper.isHomeFixEnabled(this)) {
                if (Perms.isAnySystemLauncherPackage(this, fgPkg)) {
                    val cls = e.className
                    if ("com.google.android.apps.tv.launcherx" == fgPkg && (cls == null || !cls.toString().contains("HomeActivity"))) {
                    } else {
                        BootReceiver.launchHomeImmediately(this)
                        return
                    }
                }
            }

            if (SystemClock.elapsedRealtime() < 180_000L &&
                (SystemClock.elapsedRealtime() - serviceConnectedElapsedMs) < 60_000L &&
                BootReceiver.isLaunchOnBootEnabled(this)) {
                if (Perms.isAnySystemLauncherPackage(this, fgPkg)) {
                    val cls = e.className
                    if ("com.google.android.apps.tv.launcherx" == fgPkg && (cls == null || !cls.toString().contains("HomeActivity"))) {
                    } else {
                        BootReceiver.launchHomeImmediately(this)
                        return
                    }
                }
            }
        }
        if (current == null) return
        val root = rootInActiveWindow ?: return
        try {
            if (!clickedStop) {
                val stop = findButton(
                    root,
                    "force stop", "force_stop", "forcestop",
                    "zorla durdur", "durdurmaya zorla",
                    "arrêter", "forzar detención", "beenden erzwingen", "强行停止",
                    "אילוץ עצירה", "עצירה בכפייה", "עצירה מאולצת"
                )
                if (stop != null) {
                    val gen = activeGen
                    if (gen == 0L) return
                    if (!stop.isEnabled) {
                        advance(gen)
                        return
                    }
                    stop.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    clickedStop = true
                    scheduleTimeout(gen, 1500)
                    return
                }
            }
            if (clickedStop && !clickedOk) {
                val ok = findButton(
                    root,
                    "android:id/button1", "ok", "tamam", "force stop", "zorla durdur", "אישור"
                )
                if (ok != null && ok.isEnabled) {
                    val gen = activeGen
                    if (gen == 0L) return
                    ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    clickedOk = true
                    scheduleTimeout(gen, 250)
                }
            }
        } finally {
            root.recycle()
        }
    }

    override fun onInterrupt() {
    }

    class PairingScreenScan {
        var pairCode: String = ""
        var pairHost: String = ""
        var pairPort: Int = 0
        var connectHost: String = ""
        var connectPort: Int = 0
        var isPairingDialog: Boolean = false
    }

    enum class ForceStopResult {
        COMPLETED,
        BUSY,
        DISCONNECTED,
        FAILED
    }

    companion object {
        @JvmStatic @Volatile var instance: PowerService? = null

        @JvmStatic private val queue: MutableList<String> = ArrayList()
        @JvmStatic private var nextGen: Long = 0L
        @JvmStatic private var activeGen: Long = 0L // 0L = idle, > 0L = active
        @JvmStatic private var activeCallback: ((ForceStopResult) -> Unit)? = null
        @JvmStatic private var activeTimeout: Runnable? = null
        @JvmStatic private var current: String? = null
        @JvmStatic private var clickedStop: Boolean = false
        @JvmStatic private var clickedOk: Boolean = false
        @JvmStatic val handler: Handler = Handler(Looper.getMainLooper())

        @JvmStatic
        internal fun isForceStopBusy(): Boolean = activeGen != 0L

        @JvmStatic @Volatile var lastForegroundAppPackage: String = ""
        @JvmStatic @Volatile var lastExternalForegroundPackage: String = ""

        private const val VOL_REPEAT_INITIAL_MS: Long = 280L
        private const val VOL_REPEAT_INTERVAL_MS: Long = 85L

        private val DUMP_WRITER_EXEC: ExecutorService = Ui.newIdlePool(1, 15L, "vol-dump-writer")

        private val P_SIX_DIGITS: Pattern = Pattern.compile("^\\d{6}\$")
        private val P_IPV4_PORT: Pattern = Pattern.compile("\\b((?:\\d{1,3}\\.){3}\\d{1,3}):(\\d{4,5})\\b")

        @JvmStatic
        fun isTransientOverlayOrIme(pkg: String?): Boolean {
            if (pkg.isNullOrEmpty()) return true
            if ("com.android.systemui" == pkg || "android" == pkg) return true
            val lower = pkg.lowercase(Locale.US)
            return lower.contains("inputmethod") ||
                    lower.contains("keyboard") ||
                    lower.contains("gboard") ||
                    lower.contains("leanback.ime") ||
                    lower.endsWith(".ime") ||
                    "com.google.android.katniss" == pkg
        }

        @JvmStatic
        fun getTopApplicationWindowPackage(c: Context): String {
            val svc = instance ?: return ""
            try {
                if (Build.VERSION.SDK_INT >= 21) {
                    val windows = svc.windows
                    if (!windows.isNullOrEmpty()) {
                        var bestPkg = ""
                        var bestLayer = Int.MIN_VALUE
                        for (w in windows) {
                            if (w == null || w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                            var root: AccessibilityNodeInfo? = null
                            try {
                                root = w.root
                                if (root == null || root.packageName == null) continue
                                val pkg = root.packageName.toString()
                                if (isTransientOverlayOrIme(pkg)) continue
                                val layer = w.layer
                                if (bestPkg.isEmpty() || layer >= bestLayer) {
                                    bestLayer = layer
                                    bestPkg = pkg
                                }
                            } catch (_: Throwable) {
                            } finally {
                                try { root?.recycle() } catch (_: Throwable) {}
                            }
                        }
                        if (bestPkg.isNotEmpty()) return bestPkg
                    }
                }
            } catch (_: Throwable) {
            }
            var activeRoot: AccessibilityNodeInfo? = null
            try {
                activeRoot = svc.rootInActiveWindow
                if (activeRoot != null && activeRoot.packageName != null) {
                    val pkg = activeRoot.packageName.toString()
                    if (!isTransientOverlayOrIme(pkg)) {
                        return pkg
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { activeRoot?.recycle() } catch (_: Throwable) {}
            }
            return ""
        }

        @JvmStatic
        fun getActiveContextOr(fallback: Context): Context = instance ?: fallback

        private fun isGameOrEmulatorPackage(c: Context?, pkg: String?): Boolean {
            if (c == null || pkg.isNullOrEmpty()) return false
            if (pkg == c.packageName) return false
            val lower = pkg.lowercase(Locale.US)
            if (lower.contains("ppsspp") ||
                lower.contains("retroarch") ||
                lower.contains("dolphinemu") ||
                lower.contains("aethersx2") ||
                lower.contains("duckstation") ||
                lower.contains("epsxe") ||
                lower.contains("citra") ||
                lower.contains("lime3ds") ||
                lower.contains("lemuroid") ||
                lower.contains("mupen64") ||
                lower.contains("drastic") ||
                lower.contains("redream") ||
                lower.contains("flycast") ||
                lower.contains("vita3k") ||
                lower.contains("yuzu") ||
                lower.contains("sudachi") ||
                lower.contains("skyline") ||
                lower.contains("winlator") ||
                lower.contains("steamlink") ||
                lower.contains("limelight") ||
                lower.contains("moonlight") ||
                lower.contains("geforcenow")) {
                return true
            }
            try {
                val ai = c.packageManager.getApplicationInfo(pkg, 0)
                if ((ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0) {
                    return true
                }
                if (Build.VERSION.SDK_INT >= 26 && ai.category == ApplicationInfo.CATEGORY_GAME) {
                    return true
                }
            } catch (_: Throwable) {
            }
            return false
        }

        private var caffeineWakeLock: PowerManager.WakeLock? = null
        private val caffeineHeartbeat = object : Runnable {
            override fun run() {
                val ctx = instance ?: MainActivity.activeInstance
                if (ctx != null && isCaffeineEnabled(ctx)) {
                    ensureCaffeineWakeLock(ctx, true)
                    handler.postDelayed(this, 45_000L)
                }
            }
        }

        @JvmStatic
        fun isCaffeineEnabled(c: Context?): Boolean {
            if (c == null) return false
            return c.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("caffeine_mode", false)
        }

        @JvmStatic
        fun setCaffeineEnabled(c: Context?, enabled: Boolean) {
            if (c == null) return
            c.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("caffeine_mode", enabled).apply()
            syncCaffeine(c)
        }

        @JvmStatic
        fun syncCaffeine(c: Context?) {
            if (c == null) return
            val en = isCaffeineEnabled(c)
            ensureCaffeineWakeLock(c.applicationContext, en)
            handler.removeCallbacks(caffeineHeartbeat)
            if (en) {
                handler.postDelayed(caffeineHeartbeat, 45_000L)
            }
            val activity = MainActivity.activeInstance
            if (activity != null) {
                activity.runOnUiThread {
                    if (isCaffeineEnabled(activity) || !activity.getSharedPreferences("screensaver", Context.MODE_PRIVATE).getBoolean("allow", true)) {
                        activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }

        @Suppress("DEPRECATION")
        @Synchronized
        private fun ensureCaffeineWakeLock(appCtx: Context, acquire: Boolean) {
            try {
                if (acquire) {
                    if (caffeineWakeLock == null) {
                        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                        if (pm != null) {
                            caffeineWakeLock = pm.newWakeLock(
                                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                                "tvoslauncher:CaffeineWakeLock"
                            )
                            caffeineWakeLock?.setReferenceCounted(false)
                        }
                    }
                    if (caffeineWakeLock?.isHeld == false) {
                        caffeineWakeLock?.acquire()
                    }
                } else {
                    if (caffeineWakeLock?.isHeld == true) {
                        caffeineWakeLock?.release()
                    }
                }
            } catch (_: Throwable) {
            }
        }

        private fun checkHardwareKeyDownState(inputBinder: IBinder?): Int {
            if (inputBinder == null) return -1
            var pipe: Array<ParcelFileDescriptor>? = null
            return try {
                pipe = ParcelFileDescriptor.createPipe()
                val readPfd = pipe[0]
                val writePfd = pipe[1]
                DUMP_WRITER_EXEC.execute {
                    try {
                        inputBinder.dump(writePfd.fileDescriptor, emptyArray())
                    } catch (_: Throwable) {
                    } finally {
                        try { writePfd.close() } catch (_: Throwable) {}
                    }
                }

                var sawAnyKeyDownsLine = false
                var anyDown = false
                BufferedReader(
                    InputStreamReader(
                        ParcelFileDescriptor.AutoCloseInputStream(readPfd),
                        StandardCharsets.UTF_8
                    ), 4096
                ).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        val l = line ?: continue
                        if (l.contains("KeyDowns:")) {
                            sawAnyKeyDownsLine = true
                            if (!l.contains("KeyDowns: 0 ")) {
                                anyDown = true
                                break
                            }
                        } else if (l.startsWith("Input Dispatcher State:")) {
                            break
                        }
                    }
                }
                if (!sawAnyKeyDownsLine) -1 else if (anyDown) 1 else 0
            } catch (_: Throwable) {
                if (pipe != null) {
                    try { pipe[0].close() } catch (_: Throwable) {}
                    try { pipe[1].close() } catch (_: Throwable) {}
                }
                -1
            }
        }

        private fun isExternalVolumeEventLine(line: String?, myPkg: String?): Boolean {
            if (line.isNullOrEmpty()) return false
            if (!myPkg.isNullOrEmpty() && line.contains(myPkg)) return false
            val isAdjustCall = line.contains("adjustSuggestedStreamVolume") ||
                    line.contains("adjustStreamVolume") ||
                    line.contains("adjustVolume")
            if (!isAdjustCall) return false
            return line.contains("from android") ||
                    line.contains("from com.android.systemui") ||
                    line.contains("from com.xiaomi.") ||
                    line.contains("from com.mitv.") ||
                    line.contains("from com.miui.") ||
                    line.contains("WindowManager") ||
                    line.contains("MediaSession") ||
                    line.contains("from system")
        }

        private fun parseVolumeEventDirection(line: String?): Int {
            if (line == null) return 0
            if (line.contains("dir:ADJUST_RAISE") ||
                line.contains("dir:1 ") ||
                line.contains("dir:1)") ||
                line.contains("dir: 1 ") ||
                line.contains("direction:1")) {
                return 1
            }
            if (line.contains("dir:ADJUST_LOWER") ||
                line.contains("dir:-1 ") ||
                line.contains("dir:-1)") ||
                line.contains("dir: -1 ") ||
                line.contains("direction:-1")) {
                return -1
            }
            return 0
        }

        @JvmStatic
        fun sleep(): Boolean {
            val s = instance
            return s != null && Build.VERSION.SDK_INT >= 28 && s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }

        @JvmStatic
        fun showPowerDialog(): Boolean {
            val s = instance
            return s != null && Build.VERSION.SDK_INT >= 21 && s.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        }

        @JvmStatic
        fun sendGlobalAction(action: Int): Boolean {
            val s = instance
            return s != null && s.performGlobalAction(action)
        }

        private fun cancelActiveTimeout() {
            val task = activeTimeout
            activeTimeout = null
            if (task != null) handler.removeCallbacks(task)
        }

        private fun scheduleTimeout(gen: Long, delayMs: Long) {
            if (gen == 0L || gen != activeGen) return
            cancelActiveTimeout()
            val task = Runnable { advance(gen) }
            activeTimeout = task
            handler.postDelayed(task, delayMs)
        }

        private fun finishForceStop(
            expectedGen: Long,
            result: ForceStopResult,
            returnHomeCtx: Context?
        ) {
            if (expectedGen == 0L || expectedGen != activeGen) return
            cancelActiveTimeout()
            val cb = activeCallback
            activeCallback = null
            current = null
            queue.clear()
            clickedStop = false
            clickedOk = false
            activeGen = 0L

            if (result == ForceStopResult.COMPLETED && returnHomeCtx != null) {
                try {
                    returnHomeCtx.startActivity(
                        Intent(returnHomeCtx, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                } catch (_: Exception) {
                }
            }
            cb?.invoke(result)
        }

        /**
         * Owner-aware internal force-stop workflow. Must be called on the main Looper with a
         * token previously acquired via [ControlPanelOverlay.tryAcquireCleanupToken].
         * Never releases the caller's token; only reports one terminal [ForceStopResult].
         */
        @JvmStatic
        internal fun forceStopWithOwnedToken(
            c: Context,
            pkgs: List<String>,
            token: Long,
            onResult: ((ForceStopResult) -> Unit)?
        ) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                handler.post { forceStopWithOwnedToken(c, pkgs, token, onResult) }
                return
            }
            if (!ControlPanelOverlay.isCleanupTokenOwner(token) || activeGen != 0L) {
                onResult?.invoke(ForceStopResult.FAILED)
                return
            }
            if (instance == null) {
                onResult?.invoke(ForceStopResult.DISCONNECTED)
                return
            }
            if (pkgs.isEmpty()) {
                onResult?.invoke(ForceStopResult.COMPLETED)
                return
            }
            val gen = ++nextGen
            activeGen = gen
            activeCallback = onResult
            queue.clear()
            queue.addAll(pkgs)
            current = null
            next(c, gen)
        }

        /**
         * Legacy direct force-stop entry point. Acquires and releases its own shared cleanup
         * reservation token; invokes [done] only on [ForceStopResult.COMPLETED].
         */
        @JvmStatic
        fun forceStop(c: Context, pkgs: List<String>, done: Runnable?) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                handler.post { forceStop(c, pkgs, done) }
                return
            }
            if (isForceStopBusy()) return
            val token = ControlPanelOverlay.tryAcquireCleanupToken()
            if (token == 0L) return
            if (instance == null) {
                ControlPanelOverlay.releaseCleanupToken(token)
                return
            }
            forceStopWithOwnedToken(c, pkgs, token) { result ->
                ControlPanelOverlay.releaseCleanupToken(token)
                if (result == ForceStopResult.COMPLETED) {
                    done?.run()
                }
            }
        }

        private fun next(c: Context?, gen: Long) {
            if (gen == 0L || gen != activeGen) return
            cancelActiveTimeout()
            if (instance == null) {
                finishForceStop(gen, ForceStopResult.DISCONNECTED, null)
                return
            }
            if (queue.isEmpty()) {
                finishForceStop(gen, ForceStopResult.COMPLETED, c)
                return
            }
            current = queue.removeAt(0)
            clickedStop = false
            clickedOk = false
            try {
                c?.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$current"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
                scheduleTimeout(gen, 2500)
            } catch (_: Exception) {
                next(c, gen)
            }
        }

        private fun advance(gen: Long) {
            if (gen == 0L || gen != activeGen) return
            val svc = instance
            if (svc == null) {
                finishForceStop(gen, ForceStopResult.DISCONNECTED, null)
            } else {
                next(svc, gen)
            }
        }

        private fun findButton(n: AccessibilityNodeInfo?, vararg needles: String): AccessibilityNodeInfo? {
            if (n == null) return null
            val id = n.viewIdResourceName?.lowercase() ?: ""
            val txt = n.text?.toString()?.lowercase() ?: ""
            val desc = n.contentDescription?.toString()?.lowercase() ?: ""
            for (s in needles) {
                if (id.contains(s) || txt == s || desc == s) {
                    var p: AccessibilityNodeInfo? = n
                    while (p != null) {
                        if (p.isClickable) return p
                        p = p.parent
                    }
                }
            }
            for (i in 0 until n.childCount) {
                val r = findButton(n.getChild(i), *needles)
                if (r != null) return r
            }
            return null
        }

        @JvmStatic
        fun scanWirelessPairingScreen(): PairingScreenScan? {
            val s = instance ?: return null
            if (Build.VERSION.SDK_INT >= 33) {
                try { s.clearCache() } catch (_: Throwable) {}
            }
            val out = PairingScreenScan()
            val selfPkg = s.packageName
            val roots = mutableListOf<AccessibilityNodeInfo>()
            try {
                val active = s.rootInActiveWindow
                if (active != null) roots.add(active)
            } catch (_: Throwable) {}
            try {
                if (Build.VERSION.SDK_INT >= 21) {
                    val wins = s.windows
                    if (wins != null) {
                        for (w in wins) {
                            if (w == null) continue
                            try {
                                val r = w.root
                                if (r != null) roots.add(r)
                            } catch (_: Throwable) {}
                        }
                    }
                }
            } catch (_: Throwable) {}

            val fallbackCode = arrayOf("")
            val fallbackHost = arrayOf("")
            val fallbackPort = intArrayOf(0)
            val sawSettingsPkg = booleanArrayOf(false)

            for (r in roots) {
                try {
                    try { r.refresh() } catch (_: Throwable) {}
                    val pkgCs = r.packageName
                    val pkg = pkgCs?.toString() ?: ""
                    if (selfPkg == pkg) continue
                    if (pkg.contains("settings") || pkg.contains("systemui")) {
                        sawSettingsPkg[0] = true
                    }
                    walkPairingNodes(r, out, fallbackCode, fallbackHost, fallbackPort)
                } catch (_: Throwable) {
                } finally {
                    try { r.recycle() } catch (_: Throwable) {}
                }
            }

            if (out.pairCode.isEmpty() && fallbackCode[0].isNotEmpty() &&
                (out.isPairingDialog || (sawSettingsPkg[0] && (out.pairPort > 0 || fallbackPort[0] > 0)))) {
                out.pairCode = fallbackCode[0]
                out.isPairingDialog = true
            }
            if (out.pairPort <= 0 && fallbackPort[0] > 0) {
                if (out.isPairingDialog || out.pairCode.isNotEmpty()) {
                    out.pairHost = fallbackHost[0]
                    out.pairPort = fallbackPort[0]
                } else if (sawSettingsPkg[0]) {
                    out.connectHost = fallbackHost[0]
                    out.connectPort = fallbackPort[0]
                }
            }
            return out
        }

        private fun walkPairingNodes(
            n: AccessibilityNodeInfo?,
            out: PairingScreenScan,
            fallbackCode: Array<String>,
            fallbackHost: Array<String>,
            fallbackPort: IntArray
        ) {
            if (n == null) return
            if (Build.VERSION.SDK_INT < 33) {
                try { n.refresh() } catch (_: Throwable) {}
            }
            val resId = n.viewIdResourceName?.lowercase() ?: ""
            val txt = n.text?.toString()?.trim() ?: ""
            val desc = n.contentDescription?.toString()?.trim() ?: ""
            val valStr = if (txt.isNotEmpty()) txt else desc

            if (resId.endsWith(":id/pairing_code_title") || resId.contains("pairing_code")) {
                out.isPairingDialog = true
            }
            if (valStr.isNotEmpty()) {
                val digitsOnly = valStr.replace(" ", "").replace("-", "")
                if (resId.endsWith(":id/pairing_code") && P_SIX_DIGITS.matcher(digitsOnly).matches()) {
                    out.pairCode = digitsOnly
                    out.isPairingDialog = true
                } else if (fallbackCode[0].isEmpty() && P_SIX_DIGITS.matcher(digitsOnly).matches()) {
                    fallbackCode[0] = digitsOnly
                }

                val m = P_IPV4_PORT.matcher(valStr)
                if (m.find()) {
                    val h = m.group(1) ?: ""
                    var p = 0
                    try { p = (m.group(2) ?: "0").toInt() } catch (_: Throwable) {}
                    if (p in 1024..65535) {
                        if (resId.endsWith(":id/ip_address_port") || resId.endsWith(":id/ip_addr") || resId.endsWith(":id/adb_ip_addr")) {
                            out.pairHost = h
                            out.pairPort = p
                            out.isPairingDialog = true
                        } else if (fallbackPort[0] <= 0) {
                            fallbackHost[0] = h
                            fallbackPort[0] = p
                        }
                    }
                }
            }

            val count = n.childCount
            for (i in 0 until count) {
                var ch: AccessibilityNodeInfo? = null
                try {
                    ch = n.getChild(i)
                    if (ch != null) walkPairingNodes(ch, out, fallbackCode, fallbackHost, fallbackPort)
                } catch (_: Throwable) {
                } finally {
                    try { ch?.recycle() } catch (_: Throwable) {}
                }
            }
        }
    }
}
