package com.example.diytvos

import android.content.Context
import android.util.Log
import com.techgenius.tvoslauncher.present.Presenter
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object EcosystemEngine {

    private const val TAG = "DIYTVOS_Ecosystem"
    private const val PREFS_NAME = "diytvos_ecosystem_prefs"
    private const val KEY_DEV_MODE = "developer_mode_enabled"

    enum class ModuleStatus {
        ONLINE, IDLE, DISABLED, ERROR
    }

    data class ModuleInfo(
        val id: String,
        val name: String,
        val version: String,
        val category: String,
        var status: ModuleStatus,
        val description: String
    )

    data class NotificationItem(
        val id: String,
        val title: String,
        val message: String,
        val category: String,
        val timestamp: Long = System.currentTimeMillis(),
        var isRead: Boolean = false
    ) {
        val dateString: String
            get() = SimpleDateFormat("HH:mm", Locale.US).format(Date(timestamp))
    }

    private val notificationsList = mutableListOf<NotificationItem>()
    private val eventLogsList = mutableListOf<String>()

    fun isDeveloperMode(c: Context): Boolean {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_DEV_MODE, false)
    }

    fun setDeveloperMode(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_DEV_MODE, enabled).apply()
        logEvent("SYSTEM", "Developer Mode set to ${if (enabled) "ENABLED" else "DISABLED"}")
    }

    fun logEvent(tag: String, message: String) {
        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val logLine = "[$timeStr] [$tag] $message"
        eventLogsList.add(0, logLine)
        if (eventLogsList.size > 50) eventLogsList.removeAt(eventLogsList.size - 1)
        Log.d("DIYTVOS_EventBus", logLine)
    }

    fun addNotification(title: String, message: String, category: String = "SYSTEM") {
        val item = NotificationItem(
            id = "notif_${System.currentTimeMillis()}",
            title = title,
            message = message,
            category = category
        )
        notificationsList.add(0, item)
        if (notificationsList.size > 30) notificationsList.removeAt(notificationsList.size - 1)
        logEvent("NOTIFICATION", "$title: $message")
    }

    fun getNotifications(): List<NotificationItem> = notificationsList

    fun markAllNotificationsRead() {
        notificationsList.forEach { it.isRead = true }
    }

    fun clearNotifications() {
        notificationsList.clear()
    }

    fun getEventLogs(): List<String> = eventLogsList

    fun getRegisteredModules(c: Context): List<ModuleInfo> {
        val list = mutableListOf<ModuleInfo>()

        list.add(ModuleInfo("mod_launcher", "Launcher Core & Home Dashboard", "5.0", "CORE", ModuleStatus.ONLINE, "Primary Android TV 10-foot home interface"))
        list.add(ModuleInfo("mod_media_hub", "Media Hub 4.0 & IPTV", "4.0", "ENTERTAINMENT", ModuleStatus.ONLINE, "Live TV IPTV, Local Media Center & External Players"))

        val aiStatus = if (AIEngine.isAiEnabled(c)) ModuleStatus.ONLINE else ModuleStatus.DISABLED
        list.add(ModuleInfo("mod_ai_intelligence", "AI Intelligence 3.0", "3.0", "AI_ENGINE", aiStatus, "Natural language NLU & conversational assistant"))

        val smartHomeStatus = if (SmartHomeEngine.getDevices().isNotEmpty()) ModuleStatus.ONLINE else ModuleStatus.IDLE
        list.add(ModuleInfo("mod_smart_home", "Smart Home Engine", "2.5", "IOT", smartHomeStatus, "SSDP local discovery, smart lights, plugs & cameras"))

        val voiceStatus = if (VoiceAssistantEngine.isVoiceEnabled(c)) ModuleStatus.ONLINE else ModuleStatus.DISABLED
        list.add(ModuleInfo("mod_voice_assistant", "Native Voice Assistant", "2.0", "VOICE", voiceStatus, "On-demand SpeechRecognizer & TV voice overlay"))

        list.add(ModuleInfo("mod_system_intelligence", "System Intelligence Engine", "2.0", "DIAGNOSTICS", ModuleStatus.ONLINE, "Hardware, RAM, storage, and network monitor"))
        list.add(ModuleInfo("mod_update_center", "GitHub Update Center", "1.5", "UPDATER", ModuleStatus.ONLINE, "Official GitHub Releases API updater"))
        list.add(ModuleInfo("mod_plugin_engine", "Extension & Plugin Platform", "2.0", "EXTENSIBILITY", ModuleStatus.ONLINE, "Extension API v2.0 & JSON package runner"))
        list.add(ModuleInfo("mod_community", "Community Ecosystem", "1.0", "MARKETPLACE", ModuleStatus.ONLINE, "In-app marketplace for verified extensions"))

        val presentStatus = if (Presenter.enabled(c)) ModuleStatus.ONLINE else ModuleStatus.DISABLED
        list.add(ModuleInfo("mod_presentation", "Presentation Engine", "1.0", "SIGNS", presentStatus, "Embedded HTTP web server on port 8080"))

        val cloudStatus = if (CloudEngine.getUserAccount(c).signedIn) ModuleStatus.ONLINE else ModuleStatus.IDLE
        list.add(ModuleInfo("mod_cloud_accounts", "Cloud & Accounts", "1.0", "SYNC", cloudStatus, "Offline-first configuration backup & restore"))

        return list
    }

    fun initDefaultNotifications() {
        if (notificationsList.isEmpty()) {
            addNotification("Welcome to DIYTVOS 5.0", "Advanced Ecosystem Expansion initialized successfully.", "SYSTEM")
            addNotification("Update Center Active", "Connected to official GitHub Releases repository.", "UPDATE")
            addNotification("Smart Home Ready", "Local SSDP device discovery engine initialized.", "SMART_HOME")
        }
    }
}
