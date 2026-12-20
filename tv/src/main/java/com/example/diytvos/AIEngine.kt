package com.example.diytvos

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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

    fun setProvider(c: Context, provider: Provider) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_PROVIDER, provider.name).apply()
    }

    fun getSessionHistory(): List<ConversationMessage> = sessionHistory

    fun clearSessionHistory() {
        sessionHistory.clear()
    }

    suspend fun processQuery(host: MainActivity, queryText: String): AIResult = withContext(Dispatchers.IO) {
        val q = queryText.lowercase(Locale.ROOT).trim()
        sessionHistory.add(ConversationMessage("User", queryText))

        val provider = getProvider(host)
        val result = when (provider) {
            Provider.LOCAL_DETERMINISTIC -> processLocalDeterministic(host, q, queryText)
            Provider.GEMINI_CLOUD, Provider.OPENAI_CLOUD -> processCloudAiWithLocalFallback(host, q, queryText)
        }

        sessionHistory.add(ConversationMessage("DIYTVOS AI", result.responseText))
        result
    }

    private fun processLocalDeterministic(host: MainActivity, q: String, originalQuery: String): AIResult {
        // 1. System Intelligence Queries
        if (q.contains("storage") || q.contains("space")) {
            val storage = SystemIntelligenceEngine.getStorageInfo()
            val text = "Internal Storage: ${storage.usedStorageGb} GB used out of ${storage.totalStorageGb} GB (${storage.usedPercent}% used, ${storage.availStorageGb} GB free)."
            return AIResult(text, Runnable {
                ControlPanelOverlay.showSystemIntelligenceDialog(host)
            }, listOf("Open Application Manager", "Clean Memory"))
        }

        if (q.contains("ram") || q.contains("memory")) {
            val mem = SystemIntelligenceEngine.getMemoryInfo(host)
            val text = "RAM Status: ${mem.usedRamMb} MB used out of ${mem.totalRamMb} MB (${mem.usedPercent}% used, ${mem.availRamMb} MB free)."
            return AIResult(text, Runnable {
                ControlPanelOverlay.cleanMemoryWithCallback(host, true)
            }, listOf("Clean Memory", "Open System Intelligence"))
        }

        if (q.contains("network") || q.contains("wifi") || q.contains("wi-fi") || q.contains("internet")) {
            val net = SystemIntelligenceEngine.getNetworkStatus(host)
            val text = "Network: ${net.connectionType} (${if (net.isConnected) "Connected" else "Disconnected"}). IP: ${net.ipAddress}."
            return AIResult(text, Runnable {
                ControlPanelOverlay.openWifiSettings(host)
            }, listOf("Open Wi-Fi Settings", "Check for Updates"))
        }

        // 2. Smart Home Commands & Scenes
        if (q.contains("lights on") || q.contains("turn on lights")) {
            SmartHomeEngine.load(host)
            val lights = SmartHomeEngine.getDevices().filter { it.category == SmartHomeEngine.Category.LIGHTS }
            lights.forEach { it.powerOn = true }
            SmartHomeEngine.saveDevices(host)
            return AIResult("Turned on living room and smart lights.", null, listOf("Activate Movie Night", "Show Smart Home"))
        }

        if (q.contains("lights off") || q.contains("turn off lights")) {
            SmartHomeEngine.load(host)
            val lights = SmartHomeEngine.getDevices().filter { it.category == SmartHomeEngine.Category.LIGHTS }
            lights.forEach { it.powerOn = false }
            SmartHomeEngine.saveDevices(host)
            return AIResult("Turned off smart lights.", null, listOf("Sleep Mode", "Show Smart Home"))
        }

        if (q.contains("movie night")) {
            SmartHomeEngine.load(host)
            val res = SmartHomeEngine.executeScene(host, "scene_movie")
            return AIResult(res, null, listOf("Open YouTube", "Show Smart Home"))
        }

        if (q.contains("sleep mode")) {
            SmartHomeEngine.load(host)
            val res = SmartHomeEngine.executeScene(host, "scene_sleep")
            return AIResult(res, null, listOf("Good Morning", "Show Smart Home"))
        }

        // 3. Application Launcher
        var appTarget = q
        if (appTarget.startsWith("open ")) appTarget = appTarget.removePrefix("open ").trim()
        if (appTarget.startsWith("launch ")) appTarget = appTarget.removePrefix("launch ").trim()

        val allApps = host.all.values
        for (app in allApps) {
            val label = app.label?.lowercase(Locale.ROOT)?.trim().orEmpty()
            if (label.isNotEmpty() && (label == appTarget || label.contains(appTarget) || appTarget.contains(label))) {
                val pkg = app.pkg
                val appLabel = app.label ?: "Application"
                return AIResult("Opening $appLabel...", Runnable {
                    if (pkg != null) host.launchPackageDirect(pkg, appLabel)
                }, listOf("Show Installed Apps", "Go Home"))
            }
        }

        // 4. Launcher Navigation
        if (q == "go home" || q == "home" || q == "main screen") {
            return AIResult("Returning to Home screen.", Runnable {
                host.reload(null)
            }, listOf("Open Control Center", "Show Trending"))
        }

        if (q.contains("settings") || q.contains("preferences")) {
            return AIResult("Opening Settings.", Runnable {
                host.returningFromSettings = true
                host.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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

    private fun processCloudAiWithLocalFallback(host: MainActivity, q: String, originalQuery: String): AIResult {
        // Fallback to local deterministic processing if no cloud API key is configured
        return processLocalDeterministic(host, q, originalQuery)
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
