package com.example.diytvos

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

object VoiceAssistantEngine {

    const val PREFS_NAME = "diytvos_voice_prefs"
    const val KEY_ENABLED = "voice_enabled"
    const val KEY_TTS_ENABLED = "tts_enabled"
    const val KEY_LANG = "voice_lang"

    private val ttsLock = Any()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var ttsInitializing = false
    @Volatile
    private var ttsGeneration = 0L
    @Volatile
    private var appliedTtsLang: String? = null
    @Volatile
    private var pendingSpeech: String? = null

    fun isVoiceEnabled(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)
    }

    fun setVoiceEnabled(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isTtsEnabled(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_TTS_ENABLED, true)
    }

    fun setTtsEnabled(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_TTS_ENABLED, enabled).apply()
    }

    fun getVoiceLanguage(c: Context): String {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LANG, "en-US") ?: "en-US"
    }

    fun setVoiceLanguage(c: Context, lang: String) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_LANG, lang).apply()
    }

    private fun resolveLocale(langTag: String): Locale {
        val trimmed = langTag.trim()
        if (trimmed.isEmpty()) return Locale.US
        return try {
            val loc = Locale.forLanguageTag(trimmed)
            if (loc.language.isNullOrEmpty() || loc.language == "und") Locale.US else loc
        } catch (_: Exception) {
            Locale.US
        }
    }

    private fun applyPreferredLanguage(engine: TextToSpeech, langTag: String): String? {
        val target = resolveLocale(langTag)
        return try {
            val result = engine.setLanguage(target)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                val fallbackResult = engine.setLanguage(Locale.US)
                if (fallbackResult != TextToSpeech.LANG_MISSING_DATA && fallbackResult != TextToSpeech.LANG_NOT_SUPPORTED) {
                    "en-US"
                } else {
                    null
                }
            } else {
                target.toLanguageTag()
            }
        } catch (_: Exception) {
            try {
                val fallbackResult = engine.setLanguage(Locale.US)
                if (fallbackResult != TextToSpeech.LANG_MISSING_DATA && fallbackResult != TextToSpeech.LANG_NOT_SUPPORTED) {
                    "en-US"
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    fun initTts(c: Context) {
        val appCtx = c.applicationContext ?: c
        val myGen: Long
        synchronized(ttsLock) {
            if (tts != null || ttsInitializing) return
            ttsInitializing = true
            appliedTtsLang = null
            myGen = ++ttsGeneration
        }
        try {
            val engine = TextToSpeech(appCtx) { status ->
                val queued: String?
                val readyEngine: TextToSpeech?
                val failedEngine: TextToSpeech?
                synchronized(ttsLock) {
                    if (myGen != ttsGeneration) {
                        // Late callback after shutdown or re-init; ignore completely
                        return@TextToSpeech
                    }
                    ttsInitializing = false
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        readyEngine = tts
                        queued = pendingSpeech
                        pendingSpeech = null
                        failedEngine = null
                    } else {
                        ttsReady = false
                        appliedTtsLang = null
                        pendingSpeech = null
                        failedEngine = tts
                        tts = null
                        readyEngine = null
                        queued = null
                    }
                }
                if (failedEngine != null) {
                    try { failedEngine.stop() } catch (_: Exception) {}
                    try { failedEngine.shutdown() } catch (_: Exception) {}
                } else if (readyEngine != null) {
                    val applied = applyPreferredLanguage(readyEngine, getVoiceLanguage(appCtx))
                    var stillActive = false
                    synchronized(ttsLock) {
                        if (myGen == ttsGeneration && tts === readyEngine) {
                            appliedTtsLang = applied
                            stillActive = true
                        }
                    }
                    if (stillActive && applied != null && !queued.isNullOrEmpty()) {
                        try {
                            readyEngine.speak(queued, TextToSpeech.QUEUE_FLUSH, null, "diy_voice_id")
                        } catch (_: Exception) {}
                    }
                }
            }
            val discardAfterCreate: Boolean
            synchronized(ttsLock) {
                if (myGen != ttsGeneration) {
                    discardAfterCreate = true
                } else {
                    tts = engine
                    discardAfterCreate = false
                }
            }
            if (discardAfterCreate) {
                try { engine.stop() } catch (_: Exception) {}
                try { engine.shutdown() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
            synchronized(ttsLock) {
                if (myGen == ttsGeneration) {
                    ttsInitializing = false
                    ttsReady = false
                    appliedTtsLang = null
                    pendingSpeech = null
                    tts = null
                }
            }
        }
    }

    fun shutdownTts() {
        val engine: TextToSpeech?
        synchronized(ttsLock) {
            ttsGeneration++
            pendingSpeech = null
            ttsReady = false
            ttsInitializing = false
            appliedTtsLang = null
            engine = tts
            tts = null
        }
        if (engine != null) {
            try { engine.stop() } catch (_: Exception) {}
            try { engine.shutdown() } catch (_: Exception) {}
        }
    }

    fun speak(c: Context, text: String) {
        if (!isTtsEnabled(c)) return
        val desiredLang = getVoiceLanguage(c)
        val engine: TextToSpeech?
        val engineGen: Long
        val needsLangUpdate: Boolean
        synchronized(ttsLock) {
            if (ttsReady && tts != null) {
                engine = tts
                engineGen = ttsGeneration
                needsLangUpdate = desiredLang != appliedTtsLang
            } else {
                // Single-slot overwrite keeps pending speech strictly bounded
                pendingSpeech = text
                engine = null
                engineGen = 0L
                needsLangUpdate = false
            }
        }
        if (engine != null) {
            if (needsLangUpdate) {
                val applied = applyPreferredLanguage(engine, desiredLang)
                synchronized(ttsLock) {
                    if (engineGen == ttsGeneration && tts === engine) {
                        appliedTtsLang = applied
                    }
                }
            }
            val canSpeak = synchronized(ttsLock) {
                engineGen == ttsGeneration && tts === engine && ttsReady && appliedTtsLang != null
            }
            if (canSpeak) {
                try {
                    engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "diy_voice_id")
                } catch (_: Exception) {}
            }
        } else {
            initTts(c)
        }
    }

    internal sealed class VoiceCommand {
        object GoHome : VoiceCommand()
        object OpenSettings : VoiceCommand()
        object OpenControlCenter : VoiceCommand()
        object ShowTrending : VoiceCommand()
        object OpenAmbient : VoiceCommand()
        object OpenPresentation : VoiceCommand()
        object OpenPersonalization : VoiceCommand()
        object OpenMediaHub : VoiceCommand()
        object OpenNotificationCenter : VoiceCommand()
        object OpenDeveloperMode : VoiceCommand()
        object OpenEcosystemHub : VoiceCommand()
        object OpenOsHub : VoiceCommand()
        object OpenAccessibility : VoiceCommand()
        data class ExecuteRoutine(val routineId: String) : VoiceCommand()
        object ChangeWallpaper : VoiceCommand()
        object OpenWifi : VoiceCommand()
        object OpenBluetooth : VoiceCommand()
        object OpenSmartHome : VoiceCommand()
        data class ToggleLights(val turnOn: Boolean) : VoiceCommand()
        data class ActivateScene(val sceneId: String, val sceneName: String) : VoiceCommand()
        data class OpenApp(val appEntry: MainActivity.AppEntry) : VoiceCommand()
        data class SearchContent(val query: String) : VoiceCommand()
        data class Unknown(val rawText: String) : VoiceCommand()
    }

    internal fun parseCommand(host: MainActivity, rawText: String): VoiceCommand {
        val text = rawText.lowercase(Locale.ROOT).trim()
        if (text.isEmpty()) return VoiceCommand.Unknown(rawText)

        // 1. Navigation Commands
        if (text == "go home" || text == "home" || text == "main screen" || text == "back to home") {
            return VoiceCommand.GoHome
        }
        if (text.contains("open settings") || text == "settings") {
            return VoiceCommand.OpenSettings
        }
        if (text.contains("control center") || text.contains("control panel")) {
            return VoiceCommand.OpenControlCenter
        }
        if (text.contains("show trending") || text == "trending" || text == "popular") {
            return VoiceCommand.ShowTrending
        }
        if (text.contains("ambient mode") || text.contains("screensaver")) {
            return VoiceCommand.OpenAmbient
        }
        if (text.contains("presentation") || text.contains("open presentation")) {
            return VoiceCommand.OpenPresentation
        }
        if (text.contains("personalization") || text.contains("customize")) {
            return VoiceCommand.OpenPersonalization
        }
        if (text.contains("os hub") || text.contains("adaptive layout")) {
            return VoiceCommand.OpenOsHub
        }
        if (text.contains("accessibility") || text.contains("high contrast")) {
            return VoiceCommand.OpenAccessibility
        }
        if (text.contains("start my day")) {
            return VoiceCommand.ExecuteRoutine("routine_morning")
        }
        if (text.contains("focus mode")) {
            return VoiceCommand.ExecuteRoutine("routine_focus")
        }
        if (text.contains("night mode")) {
            return VoiceCommand.ExecuteRoutine("routine_night")
        }
        if (text.contains("notification") || text.contains("notifications")) {
            return VoiceCommand.OpenNotificationCenter
        }
        if (text.contains("developer mode") || text.contains("developer settings")) {
            return VoiceCommand.OpenDeveloperMode
        }
        if (text.contains("ecosystem") || text.contains("module health")) {
            return VoiceCommand.OpenEcosystemHub
        }
        if (text.contains("media hub") || text.contains("live tv") || text.contains("iptv") || text.contains("local movies")) {
            return VoiceCommand.OpenMediaHub
        }
        if (text.contains("change wallpaper") || text.contains("next wallpaper") || text.contains("switch wallpaper")) {
            return VoiceCommand.ChangeWallpaper
        }

        // 2. Device Settings & Smart Home
        if (text.contains("wifi") || text.contains("wi-fi")) {
            return VoiceCommand.OpenWifi
        }
        if (text.contains("bluetooth")) {
            return VoiceCommand.OpenBluetooth
        }
        if (text.contains("smart home") || text.contains("connected devices") || text.contains("home hub")) {
            return VoiceCommand.OpenSmartHome
        }
        if (text.contains("turn on lights") || text.contains("lights on")) {
            return VoiceCommand.ToggleLights(true)
        }
        if (text.contains("turn off lights") || text.contains("lights off")) {
            return VoiceCommand.ToggleLights(false)
        }
        if (text.contains("movie night")) {
            return VoiceCommand.ActivateScene("scene_movie", "Movie Night")
        }
        if (text.contains("sleep mode")) {
            return VoiceCommand.ActivateScene("scene_sleep", "Sleep Mode")
        }
        if (text.contains("good morning")) {
            return VoiceCommand.ActivateScene("scene_morning", "Good Morning")
        }
        if (text.contains("gaming mode")) {
            return VoiceCommand.ActivateScene("scene_gaming", "Gaming Mode")
        }

        // 3. Application Commands ("open [app name]", "launch [app name]", "[app name]")
        var appTargetName = text
        if (appTargetName.startsWith("open ")) appTargetName = appTargetName.removePrefix("open ").trim()
        if (appTargetName.startsWith("launch ")) appTargetName = appTargetName.removePrefix("launch ").trim()

        val allApps = host.all.values
        for (app in allApps) {
            val label = app.label?.lowercase(Locale.ROOT)?.trim().orEmpty()
            if (label.isNotEmpty() && (label == appTargetName || label.contains(appTargetName) || appTargetName.contains(label))) {
                return VoiceCommand.OpenApp(app)
            }
        }

        // 4. Content Search ("search for [query]", "find [query]")
        if (text.startsWith("search for ")) {
            val q = text.removePrefix("search for ").trim()
            if (q.isNotEmpty()) return VoiceCommand.SearchContent(q)
        }
        if (text.startsWith("find ")) {
            val q = text.removePrefix("find ").trim()
            if (q.isNotEmpty()) return VoiceCommand.SearchContent(q)
        }
        if (text.startsWith("search ")) {
            val q = text.removePrefix("search ").trim()
            if (q.isNotEmpty()) return VoiceCommand.SearchContent(q)
        }

        return VoiceCommand.Unknown(rawText)
    }

    internal fun executeCommand(host: MainActivity, cmd: VoiceCommand): String {
        return when (cmd) {
            is VoiceCommand.GoHome -> {
                host.reload(null)
                speak(host, "Going to Home screen")
                "Going to Home screen"
            }
            is VoiceCommand.OpenSettings -> {
                val prevReturning = host.returningFromSettings
                try {
                    host.returningFromSettings = true
                    host.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    speak(host, "Opening Settings")
                    "Opening Settings"
                } catch (_: ActivityNotFoundException) {
                    host.returningFromSettings = prevReturning
                    host.toast("Settings unavailable on this device")
                    speak(host, "Settings unavailable on this device")
                    "Settings unavailable on this device"
                } catch (_: SecurityException) {
                    host.returningFromSettings = prevReturning
                    host.toast("Settings unavailable on this device")
                    speak(host, "Settings unavailable on this device")
                    "Settings unavailable on this device"
                }
            }
            is VoiceCommand.OpenControlCenter -> {
                host.showControlCenter()
                speak(host, "Opening Control Center")
                "Opening Control Center"
            }
            is VoiceCommand.ShowTrending -> {
                host.showComposeHome("APPS")
                speak(host, "Showing Trending and Apps")
                "Showing Trending and Apps"
            }
            is VoiceCommand.OpenAmbient -> {
                host.enterAmbientShowcase()
                speak(host, "Entering Ambient Mode")
                "Entering Ambient Mode"
            }
            is VoiceCommand.OpenPresentation -> {
                com.techgenius.tvoslauncher.present.Presenter.open(host)
                speak(host, "Opening Presentation Player")
                "Opening Presentation Player"
            }
            is VoiceCommand.OpenPersonalization -> {
                ControlPanelOverlay.showPersonalizationHubDialog(host)
                speak(host, "Opening Personalization Hub")
                "Opening Personalization Hub"
            }
            is VoiceCommand.OpenMediaHub -> {
                ControlPanelOverlay.showMediaHubDialog(host)
                speak(host, "Opening Media Hub 4.0")
                "Opening Media Hub 4.0"
            }
            is VoiceCommand.OpenOsHub -> {
                ControlPanelOverlay.showOsHubDialog(host)
                speak(host, "Opening OS Hub")
                "Opening OS Hub"
            }
            is VoiceCommand.OpenAccessibility -> {
                ControlPanelOverlay.showOsHubDialog(host)
                speak(host, "Opening Accessibility Settings")
                "Opening Accessibility Settings"
            }
            is VoiceCommand.ExecuteRoutine -> {
                val res = RoutinesEngine.executeRoutine(host, cmd.routineId)
                speak(host, res)
                res
            }
            is VoiceCommand.OpenNotificationCenter -> {
                ControlPanelOverlay.showNotificationCenterDialog(host)
                speak(host, "Opening Notification Center")
                "Opening Notification Center"
            }
            is VoiceCommand.OpenDeveloperMode -> {
                ControlPanelOverlay.showEcosystemHubDialog(host)
                speak(host, "Opening Developer Mode")
                "Opening Developer Mode"
            }
            is VoiceCommand.OpenEcosystemHub -> {
                ControlPanelOverlay.showEcosystemHubDialog(host)
                speak(host, "Opening Ecosystem Manager 5.0")
                "Opening Ecosystem Manager 5.0"
            }
            is VoiceCommand.ChangeWallpaper -> {
                CustomMedia.skipToNextRedditWallpaperOnCurrentLook(host) {
                    host.toast("Wallpaper updated")
                }
                speak(host, "Switching wallpaper")
                "Switching wallpaper"
            }
            is VoiceCommand.OpenWifi -> {
                ControlPanelOverlay.openWifiSettings(host)
                speak(host, "Opening Wi-Fi settings")
                "Opening Wi-Fi settings"
            }
            is VoiceCommand.OpenBluetooth -> {
                ControlPanelOverlay.openBluetoothSettings(host)
                speak(host, "Opening Bluetooth settings")
                "Opening Bluetooth settings"
            }
            is VoiceCommand.OpenSmartHome -> {
                ControlPanelOverlay.showPersonalizationHubDialog(host)
                speak(host, "Opening Smart Home")
                "Opening Smart Home"
            }
            is VoiceCommand.ToggleLights -> {
                SmartHomeEngine.load(host)
                val lights = SmartHomeEngine.getDevices().filter { it.category == SmartHomeEngine.Category.LIGHTS }
                for (l in lights) {
                    l.powerOn = cmd.turnOn
                }
                SmartHomeEngine.saveDevices(host)
                val statusStr = if (cmd.turnOn) "Turned on lights" else "Turned off lights"
                speak(host, statusStr)
                statusStr
            }
            is VoiceCommand.ActivateScene -> {
                SmartHomeEngine.load(host)
                val result = SmartHomeEngine.executeScene(host, cmd.sceneId)
                speak(host, result)
                result
            }
            is VoiceCommand.OpenApp -> {
                val app = cmd.appEntry
                val name = app.label ?: app.defaultLabel ?: "application"
                if (app.pkg != null) {
                    host.launchPackageDirect(app.pkg, app.label)
                    speak(host, "Opening $name")
                    "Opening $name"
                } else {
                    speak(host, "Cannot open $name")
                    "Cannot open $name"
                }
            }
            is VoiceCommand.SearchContent -> {
                val q = cmd.query
                host.showSearch(q)
                speak(host, "Searching for $q")
                "Searching for \"$q\""
            }
            is VoiceCommand.Unknown -> {
                val response = "Could not understand \"${cmd.rawText}\". Try saying \"Open YouTube\" or \"Go Home\"."
                speak(host, "Could not understand that command")
                response
            }
        }
    }
}
