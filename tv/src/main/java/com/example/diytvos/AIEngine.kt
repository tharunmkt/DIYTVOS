package com.example.diytvos

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Looper
import android.provider.Settings
import com.techgenius.tvoslauncher.present.Presenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

object AIEngine {

    private const val PREFS_NAME = "diytvos_ai_prefs"
    const val KEY_AI_ENABLED = "ai_enabled"
    const val KEY_PROVIDER = "ai_provider"
    const val KEY_API_KEY = "ai_api_key"
    const val KEY_SUGGESTIONS_ENABLED = "ai_suggestions_enabled"

    enum class Provider {
        LOCAL_DETERMINISTIC, GEMINI_CLOUD, OPENAI_CLOUD
    }

    data class ConversationMessage(
        val sender: String, // "User" or "DIYTVOS AI"
        val text: String,
        val timestamp: String = java.text.SimpleDateFormat("HH:mm", Locale.US).format(java.util.Date())
    )

    data class AIResult(
        val responseText: String,
        val intentAction: Runnable? = null,
        val suggestions: List<String> = emptyList()
    )

    internal data class AppCandidate(
        val pkg: String?,
        val label: String
    )

    private val historyLock = Any()
    private const val MAX_SESSION_MESSAGES = 20
    private val sessionHistory = mutableListOf<ConversationMessage>()

    fun isAiEnabled(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AI_ENABLED, true)
    }

    fun setAiEnabled(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_AI_ENABLED, enabled).apply()
    }

    fun getProvider(c: Context): Provider {
        val name = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_PROVIDER, Provider.LOCAL_DETERMINISTIC.name)
        return try { Provider.valueOf(name ?: Provider.LOCAL_DETERMINISTIC.name) } catch (_: Exception) { Provider.LOCAL_DETERMINISTIC }
    }

    /** Returns the effective execution provider supported in this build. */
    fun getEffectiveProvider(): Provider = Provider.LOCAL_DETERMINISTIC

    fun setProvider(c: Context, provider: Provider) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_PROVIDER, provider.name).apply()
    }

    private fun appendMessage(msg: ConversationMessage) {
        synchronized(historyLock) {
            sessionHistory.add(msg)
            while (sessionHistory.size > MAX_SESSION_MESSAGES) {
                sessionHistory.removeAt(0)
            }
        }
    }

    fun getSessionHistory(): List<ConversationMessage> =
        synchronized(historyLock) {
            sessionHistory.toList()
        }

    fun clearSessionHistory() {
        synchronized(historyLock) {
            sessionHistory.clear()
        }
    }

    private fun captureAppCandidates(host: MainActivity): List<AppCandidate> {
        val out = ArrayList<AppCandidate>(host.all.size)
        for (app in host.all.values) {
            val label = app.label?.trim().orEmpty()
            if (label.isNotEmpty()) {
                out.add(AppCandidate(app.pkg, label))
            }
        }
        return out
    }

    suspend fun processQuery(host: MainActivity, queryText: String): AIResult {
        val appCandidates = if (Looper.myLooper() == Looper.getMainLooper()) {
            captureAppCandidates(host)
        } else {
            withContext(Dispatchers.Main.immediate) {
                captureAppCandidates(host)
            }
        }
        val appCtx = host.applicationContext ?: host
        return withContext(Dispatchers.IO) {
            val q = queryText.lowercase(Locale.ROOT).trim()
            appendMessage(ConversationMessage("User", queryText))

            val provider = getProvider(appCtx)
            val result = when (provider) {
                Provider.LOCAL_DETERMINISTIC -> processLocalDeterministic(appCtx, host, q, queryText, appCandidates)
                Provider.GEMINI_CLOUD, Provider.OPENAI_CLOUD -> processCloudAiWithLocalFallback(appCtx, host, q, queryText, appCandidates)
            }

            appendMessage(ConversationMessage("DIYTVOS AI", result.responseText))
            result
        }
    }

    internal fun extractAppTarget(normalizedQuery: String): String {
        var target = normalizedQuery.trim()
        if (target == "open" || target == "launch") return ""
        if (target.startsWith("open ")) target = target.removePrefix("open ").trim()
        if (target.startsWith("launch ")) target = target.removePrefix("launch ").trim()
        return target
    }

    internal fun matchAppCandidate(normalizedQuery: String, candidates: List<AppCandidate>): AppCandidate? {
        val appTarget = extractAppTarget(normalizedQuery)
        if (appTarget.isEmpty()) return null
        for (app in candidates) {
            val label = app.label.lowercase(Locale.ROOT)
            if (label == appTarget || label.contains(appTarget) || appTarget.contains(label)) {
                return app
            }
        }
        return null
    }

    private fun processLocalDeterministic(
        appCtx: Context,
        host: MainActivity,
        q: String,
        originalQuery: String,
        appCandidates: List<AppCandidate>
    ): AIResult {
        if (q.isEmpty()) {
            return AIResult(
                "Please say a command, like \"Open YouTube\" or \"Check storage\".",
                null,
                listOf("Open YouTube", "Check Storage", "Movie Night")
            )
        }

        // 1. System Intelligence Queries
        if (q.contains("storage") || q.contains("space")) {
            val storage = SystemIntelligenceEngine.getStorageInfo()
            val text = "Internal Storage: ${storage.usedStorageGb} GB used out of ${storage.totalStorageGb} GB (${storage.usedPercent}% used, ${storage.availStorageGb} GB free)."
            return AIResult(text, Runnable {
                ControlPanelOverlay.showSystemIntelligenceDialog(host)
            }, listOf("Open Application Manager", "Clean Memory"))
        }

        if (q.contains("ram") || q.contains("memory")) {
            val mem = SystemIntelligenceEngine.getMemoryInfo(appCtx)
            val text = "RAM Status: ${mem.usedRamMb} MB used out of ${mem.totalRamMb} MB (${mem.usedPercent}% used, ${mem.availRamMb} MB free)."
            return AIResult(text, Runnable {
                ControlPanelOverlay.cleanMemoryWithCallback(host, true)
            }, listOf("Clean Memory", "Open System Intelligence"))
        }

        if (q.contains("network") || q.contains("wifi") || q.contains("wi-fi") || q.contains("internet")) {
            val net = SystemIntelligenceEngine.getNetworkStatus(appCtx)
            val text = "Network: ${net.connectionType} (${if (net.isConnected) "Connected" else "Disconnected"}). IP: ${net.ipAddress}."
            return AIResult(text, Runnable {
                ControlPanelOverlay.openWifiSettings(host)
            }, listOf("Open Wi-Fi Settings", "Check for Updates"))
        }

        // 2. Smart Home Commands & Scenes (executed on Main thread via intentAction)
        if (q.contains("lights on") || q.contains("turn on lights")) {
            return AIResult("Turning on living room and smart lights...", Runnable {
                SmartHomeEngine.load(host)
                val lights = SmartHomeEngine.getDevices().filter { it.category == SmartHomeEngine.Category.LIGHTS }
                lights.forEach { it.powerOn = true }
                SmartHomeEngine.saveDevices(host)
            }, listOf("Activate Movie Night", "Show Smart Home"))
        }

        if (q.contains("lights off") || q.contains("turn off lights")) {
            return AIResult("Turning off smart lights...", Runnable {
                SmartHomeEngine.load(host)
                val lights = SmartHomeEngine.getDevices().filter { it.category == SmartHomeEngine.Category.LIGHTS }
                lights.forEach { it.powerOn = false }
                SmartHomeEngine.saveDevices(host)
            }, listOf("Sleep Mode", "Show Smart Home"))
        }

        if (q.contains("movie night")) {
            return AIResult("Activating Movie Night scene...", Runnable {
                SmartHomeEngine.load(host)
                SmartHomeEngine.executeScene(host, "scene_movie")
            }, listOf("Open YouTube", "Show Smart Home"))
        }

        if (q.contains("sleep mode")) {
            return AIResult("Activating Sleep Mode scene...", Runnable {
                SmartHomeEngine.load(host)
                SmartHomeEngine.executeScene(host, "scene_sleep")
            }, listOf("Good Morning", "Show Smart Home"))
        }

        // 3. Application Launcher (matches against Main-thread immutable snapshot)
        val matchedApp = matchAppCandidate(q, appCandidates)
        if (matchedApp != null) {
            val pkg = matchedApp.pkg
            val appLabel = matchedApp.label
            return AIResult("Opening $appLabel...", Runnable {
                if (pkg != null) host.launchPackageDirect(pkg, appLabel)
            }, listOf("Show Installed Apps", "Go Home"))
        }

        // 4. Launcher Navigation
        if (q == "go home" || q == "home" || q == "main screen") {
            return AIResult("Returning to Home screen.", Runnable {
                host.reload(null)
            }, listOf("Open Control Center", "Show Trending"))
        }

        if (q.contains("settings") || q.contains("preferences")) {
            return AIResult("Opening Settings.", Runnable {
                val prevReturning = host.returningFromSettings
                try {
                    host.returningFromSettings = true
                    host.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    host.returningFromSettings = prevReturning
                    host.toast("Settings unavailable on this device")
                } catch (_: SecurityException) {
                    host.returningFromSettings = prevReturning
                    host.toast("Settings unavailable on this device")
                }
            }, listOf("System Intelligence", "Personalization Hub"))
        }

        if (q.contains("control center") || q.contains("control panel")) {
            return AIResult("Opening Control Center.", Runnable {
                host.showControlCenter()
            }, listOf("Personalization Hub", "Smart Home"))
        }

        if (q.contains("trending") || q.contains("popular")) {
            return AIResult("Showing Trending movies and series.", Runnable {
                host.showComposeHome("APPS")
            }, listOf("Search Movies", "Show Watchlist"))
        }

        if (q.contains("presentation")) {
            return AIResult("Opening Presentation Player.", Runnable {
                Presenter.open(host)
            }, listOf("Presentation Settings", "Go Home"))
        }

        if (q.contains("wallpaper") || q.contains("theme")) {
            return AIResult("Opening Personalization Hub.", Runnable {
                ControlPanelOverlay.showPersonalizationHubDialog(host)
            }, listOf("Switch Theme", "Change Wallpaper"))
        }

        // 5. Entertainment Content Search
        if (q.startsWith("search ") || q.startsWith("find ") || q.contains("movie") || q.contains("show") || q.contains("series")) {
            var searchTerms = q.removePrefix("search for ").removePrefix("find ").removePrefix("search ").trim()
            if (searchTerms.isEmpty()) searchTerms = q
            return AIResult("Searching for \"$searchTerms\"...", Runnable {
                host.showSearch(searchTerms)
            }, listOf("Find Action Movies", "Find Sci-Fi Movies", "Show Watchlist"))
        }

        return AIResult("I heard \"$originalQuery\". Try saying \"Open YouTube\", \"How much storage is left?\", or \"Activate Movie Night\".", null, listOf("Open YouTube", "Check Storage", "Movie Night"))
    }

    private fun processCloudAiWithLocalFallback(
        appCtx: Context,
        host: MainActivity,
        q: String,
        originalQuery: String,
        appCandidates: List<AppCandidate>
    ): AIResult {
        // Cloud AI providers are not configured in this build; execute locally.
        return processLocalDeterministic(appCtx, host, q, originalQuery, appCandidates)
    }

    fun getSuggestedPrompts(): List<String> {
        return listOf(
            "Open YouTube",
            "How much storage is left?",
            "Activate Movie Night",
            "Turn off lights",
            "Find action movies",
            "Open System Intelligence",
            "Check RAM usage",
            "Switch theme"
        )
    }
}
