package com.example.diytvos

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import com.techgenius.tvoslauncher.present.Presenter
import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

object SystemIntelligenceEngine {

    data class DeviceOverview(
        val manufacturer: String,
        val model: String,
        val deviceName: String,
        val androidVersion: String,
        val apiLevel: Int,
        val cpuArch: String,
        val screenRes: String,
        val uptimeHours: String
    )

    data class MemoryInfo(
        val totalRamMb: Long,
        val availRamMb: Long,
        val usedRamMb: Long,
        val usedPercent: Int,
        val isLowMemory: Boolean
    )

    data class StorageInfo(
        val totalStorageGb: Double,
        val availStorageGb: Double,
        val usedStorageGb: Double,
        val usedPercent: Int,
        val isLowStorage: Boolean
    )

    data class NetworkStatus(
        val connectionType: String,
        val isConnected: Boolean,
        val ipAddress: String,
        val hasInternetAccess: Boolean
    )

    data class Recommendation(
        val title: String,
        val description: String,
        val actionText: String?,
        val action: Runnable?
    )

    fun getDeviceOverview(c: Context): DeviceOverview {
        val dm = c.resources.displayMetrics
        val uptimeSec = SystemClock.elapsedRealtime() / 1000L
        val hours = uptimeSec / 3600L
        val mins = (uptimeSec % 3600L) / 60L

        val cpuAbis = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Build.SUPPORTED_ABIS.joinToString(", ")
        } else {
            @Suppress("DEPRECATION")
            Build.CPU_ABI
        }

        return DeviceOverview(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() },
            model = Build.MODEL,
            deviceName = Build.DEVICE,
            androidVersion = "Android ${Build.VERSION.RELEASE}",
            apiLevel = Build.VERSION.SDK_INT,
            cpuArch = cpuAbis,
            screenRes = "${dm.widthPixels} x ${dm.heightPixels} (${dm.densityDpi} dpi)",
            uptimeHours = "${hours}h ${mins}m"
        )
    }

    fun getMemoryInfo(c: Context): MemoryInfo {
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)

        val totalMb = mi.totalMem / (1024L * 1024L)
        val availMb = mi.availMem / (1024L * 1024L)
        val usedMb = (totalMb - availMb).coerceAtLeast(0L)
        val usedPct = if (totalMb > 0) ((usedMb * 100L) / totalMb).toInt() else 0

        return MemoryInfo(
            totalRamMb = totalMb,
            availRamMb = availMb,
            usedRamMb = usedMb,
            usedPercent = usedPct,
            isLowMemory = mi.lowMemory || usedPct > 85
        )
    }

    private const val INSPECTION_CACHE_TTL_MS = 10_000L

    private data class TimedCache<T>(val value: T, val timestampMs: Long)

    @Volatile
    private var storageCache: TimedCache<StorageInfo>? = null

    @Volatile
    private var networkCache: TimedCache<NetworkStatus>? = null

    fun invalidateCache() {
        storageCache = null
        networkCache = null
    }

    fun getStorageInfo(): StorageInfo {
        val now = SystemClock.elapsedRealtime()
        val cached = storageCache
        if (cached != null && now - cached.timestampMs in 0L until INSPECTION_CACHE_TTL_MS) {
            return cached.value
        }

        val info = try {
            val path = Environment.getDataDirectory()
            val stat = StatFs(path.path)

            val blockSize = stat.blockSizeLong
            val totalBlocks = stat.blockCountLong
            val availBlocks = stat.availableBlocksLong

            val totalBytes = totalBlocks * blockSize
            val availBytes = availBlocks * blockSize
            val usedBytes = (totalBytes - availBytes).coerceAtLeast(0L)

            val gbDiv = 1024.0 * 1024.0 * 1024.0
            val totalGb = String.format(Locale.US, "%.1f", totalBytes / gbDiv).toDoubleOrNull() ?: 0.0
            val availGb = String.format(Locale.US, "%.1f", availBytes / gbDiv).toDoubleOrNull() ?: 0.0
            val usedGb = String.format(Locale.US, "%.1f", usedBytes / gbDiv).toDoubleOrNull() ?: 0.0

            val usedPct = if (totalBytes > 0) ((usedBytes * 100L) / totalBytes).toInt() else 0

            StorageInfo(
                totalStorageGb = totalGb,
                availStorageGb = availGb,
                usedStorageGb = usedGb,
                usedPercent = usedPct,
                isLowStorage = usedPct > 88 || availGb < 1.0
            )
        } catch (_: Exception) {
            StorageInfo(
                totalStorageGb = 0.0,
                availStorageGb = 0.0,
                usedStorageGb = 0.0,
                usedPercent = 0,
                isLowStorage = false
            )
        }

        storageCache = TimedCache(info, now)
        return info
    }

    fun getNetworkStatus(c: Context): NetworkStatus {
        val now = SystemClock.elapsedRealtime()
        val cached = networkCache
        if (cached != null && now - cached.timestampMs in 0L until INSPECTION_CACHE_TTL_MS) {
            return cached.value
        }

        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var connType = "Disconnected"
        var isConn = false
        var hasValidatedInternet = false

        if (cm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeNet = cm.activeNetwork
                val caps = if (activeNet != null) cm.getNetworkCapabilities(activeNet) else null
                if (caps != null) {
                    isConn = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    hasValidatedInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    connType = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                        else -> "Connected"
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val activeInfo = cm.activeNetworkInfo
                if (activeInfo != null && activeInfo.isConnected) {
                    isConn = true
                    hasValidatedInternet = true
                    @Suppress("DEPRECATION")
                    connType = when (activeInfo.type) {
                        ConnectivityManager.TYPE_WIFI -> "Wi-Fi"
                        ConnectivityManager.TYPE_ETHERNET -> "Ethernet"
                        else -> "Connected"
                    }
                }
            }
        }

        var ip = "127.0.0.1"
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = Collections.list(ni.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr.hostAddress?.contains(':') == false) {
                        ip = addr.hostAddress ?: "127.0.0.1"
                        break
                    }
                }
            }
        } catch (_: Exception) {}

        val status = NetworkStatus(
            connectionType = connType,
            isConnected = isConn,
            ipAddress = ip,
            hasInternetAccess = hasValidatedInternet
        )
        networkCache = TimedCache(status, now)
        return status
    }

    fun getRecommendations(c: Context, host: MainActivity): List<Recommendation> {
        val list = mutableListOf<Recommendation>()

        val storage = getStorageInfo()
        if (storage.isLowStorage) {
            list.add(
                Recommendation(
                    title = "Storage Space Running Low (${storage.usedPercent}% used)",
                    description = "Only ${storage.availStorageGb} GB remaining. Review installed applications to free up space.",
                    actionText = "Open Storage Settings",
                    action = Runnable {
                        try {
                            host.startActivity(
                                Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: ActivityNotFoundException) {
                            openGeneralSettingsFallback(host)
                        } catch (_: SecurityException) {
                            openGeneralSettingsFallback(host)
                        }
                    }
                )
            )
        }

        val mem = getMemoryInfo(c)
        if (mem.isLowMemory) {
            list.add(
                Recommendation(
                    title = "High Memory Usage (${mem.usedPercent}% RAM used)",
                    description = "${mem.availRamMb} MB available. Clean background processes to keep your TV running smoothly.",
                    actionText = "Clean Memory",
                    action = Runnable {
                        ControlPanelOverlay.cleanMemoryWithCallback(host, true)
                    }
                )
            )
        }

        val net = getNetworkStatus(c)
        if (!net.isConnected) {
            list.add(
                Recommendation(
                    title = "Network Disconnected",
                    description = "Your TV is not connected to Wi-Fi or Ethernet. Check network settings to restore online content.",
                    actionText = "Open Network Settings",
                    action = Runnable {
                        ControlPanelOverlay.openWifiSettings(host)
                    }
                )
            )
        }

        if (list.isEmpty()) {
            list.add(
                Recommendation(
                    title = "System Health Optimal",
                    description = "Storage, RAM, and network connections are operating within normal parameters.",
                    actionText = null,
                    action = null
                )
            )
        }

        return list
    }

    fun generateDiagnosticReport(c: Context, host: MainActivity): String {
        val dev = getDeviceOverview(c)
        val mem = getMemoryInfo(c)
        val storage = getStorageInfo()
        val net = getNetworkStatus(c)
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        val presentStatus = if (Presenter.enabled(c)) {
            if (Presenter.serverRunning()) "Running (${Presenter.address()})" else "Enabled (Server Stopped)"
        } else {
            "Disabled"
        }

        val smartHomeStatus = "${SmartHomeEngine.getDevices().size} devices registered"
        val voiceStatus = if (VoiceAssistantEngine.isVoiceEnabled(c)) "Enabled" else "Disabled"

        return """
            ==================================================
            DIYTVOS SYSTEM DIAGNOSTIC REPORT
            Generated: $dateStr
            ==================================================
            [DEVICE OVERVIEW]
            Manufacturer: ${dev.manufacturer}
            Model: ${dev.model} (${dev.deviceName})
            OS: ${dev.androidVersion} (API ${dev.apiLevel})
            CPU Arch: ${dev.cpuArch}
            Screen Resolution: ${dev.screenRes}
            System Uptime: ${dev.uptimeHours}

            [MEMORY & STORAGE]
            RAM Usage: ${mem.usedRamMb} MB / ${mem.totalRamMb} MB (${mem.usedPercent}%)
            Free RAM: ${mem.availRamMb} MB
            Storage Usage: ${storage.usedStorageGb} GB / ${storage.totalStorageGb} GB (${storage.usedPercent}%)
            Free Storage: ${storage.availStorageGb} GB

            [NETWORK DIAGNOSTICS]
            Connection Type: ${net.connectionType}
            Network Online: ${net.isConnected}
            IP Address: ${net.ipAddress}

            [LAUNCHER SUBSYSTEMS]
            DIYTVOS Version: ${BuildConfig.VERSION_NAME}
            Presentation Feature: $presentStatus
            Smart Home Engine: $smartHomeStatus
            Voice Assistant Engine: $voiceStatus
            Installed Apps Count: ${host.all.size}
            ==================================================
        """.trimIndent()
    }

    private fun openGeneralSettingsFallback(host: MainActivity) {
        try {
            host.startActivity(
                Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: ActivityNotFoundException) {
            host.toast("Settings unavailable on this device")
        } catch (_: SecurityException) {
            host.toast("Settings unavailable on this device")
        }
    }
}
