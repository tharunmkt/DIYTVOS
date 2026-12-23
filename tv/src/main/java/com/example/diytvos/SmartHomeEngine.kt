package com.example.diytvos

import android.content.Context
import android.graphics.Color
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Locale

object SmartHomeEngine {

    private const val TAG = "DIYTVOS_SmartHome"
    private const val PREFS_NAME = "diytvos_smart_home"
    private const val KEY_DEVICES_JSON = "devices_json"
    private const val KEY_GROUPS_JSON = "groups_json"
    private const val KEY_SCENES_JSON = "scenes_json"

    enum class Category {
        LIGHTS, SMART_PLUGS, CAMERAS, SENSORS, CLIMATE, ENTERTAINMENT, OTHER
    }

    data class Device(
        val id: String,
        var name: String,
        val category: Category,
        val ipAddress: String,
        val port: Int = 80,
        var online: Boolean = true,
        var powerOn: Boolean = false,
        var brightness: Int = 100, // 0..100
        var colorHex: String = "#FFFFFF",
        var streamUrl: String = "",
        var isFavorite: Boolean = false,
        var groupName: String = "Living Room"
    ) {
        fun toJson(): JSONObject {
            return JSONObject().apply {
                put("id", id)
                put("name", name)
                put("category", category.name)
                put("ipAddress", ipAddress)
                put("port", port)
                put("online", online)
                put("powerOn", powerOn)
                put("brightness", brightness)
                put("colorHex", colorHex)
                put("streamUrl", streamUrl)
                put("isFavorite", isFavorite)
                put("groupName", groupName)
            }
        }

        companion object {
            fun fromJson(j: JSONObject): Device {
                val catStr = j.optString("category", Category.LIGHTS.name)
                val cat = try { Category.valueOf(catStr) } catch (_: Exception) { Category.OTHER }
                return Device(
                    id = j.optString("id", "dev_${System.currentTimeMillis()}"),
                    name = j.optString("name", "Smart Device"),
                    category = cat,
                    ipAddress = j.optString("ipAddress", "192.168.1.100"),
                    port = j.optInt("port", 80),
                    online = j.optBoolean("online", true),
                    powerOn = j.optBoolean("powerOn", false),
                    brightness = j.optInt("brightness", 100),
                    colorHex = j.optString("colorHex", "#FFFFFF"),
                    streamUrl = j.optString("streamUrl", ""),
                    isFavorite = j.optBoolean("isFavorite", false),
                    groupName = j.optString("groupName", "Living Room")
                )
            }
        }
    }

    data class DeviceGroup(
        val id: String,
        var name: String,
        val deviceIds: MutableList<String> = mutableListOf()
    )

    data class AutomationScene(
        val id: String,
        var name: String,
        var description: String,
        var targetAppPkg: String? = null,
        var lightsPowerOn: Boolean = false,
        var dimBrightness: Int = 30,
        var themeMode: String? = null
    )

    private val devicesList = mutableListOf<Device>()
    private val groupsList = mutableListOf<DeviceGroup>()
    private val scenesList = mutableListOf<AutomationScene>()

    fun load(c: Context) {
        devicesList.clear()
        groupsList.clear()
        scenesList.clear()

        val sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Load devices
        val devRaw = sp.getString(KEY_DEVICES_JSON, null)
        if (!devRaw.isNullOrEmpty()) {
            try {
                val arr = JSONArray(devRaw)
                for (i in 0 until arr.length()) {
                    devicesList.add(Device.fromJson(arr.getJSONObject(i)))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Load devices error: $e")
            }
        }

        // Add default sample local devices if empty
        if (devicesList.isEmpty()) {
            devicesList.add(Device("dev_light_lr", "Living Room Main Light", Category.LIGHTS, "192.168.1.101", 80, true, true, 80, "#FFD700", "", true, "Living Room"))
            devicesList.add(Device("dev_plug_tv", "TV Media Center Plug", Category.SMART_PLUGS, "192.168.1.102", 80, true, true, 100, "", "", true, "Living Room"))
            devicesList.add(Device("dev_cam_front", "Front Door Security Camera", Category.CAMERAS, "192.168.1.105", 554, true, true, 100, "", "rtsp://192.168.1.105:554/live", true, "Entrance"))
            devicesList.add(Device("dev_light_br", "Bedroom Ambient Strip", Category.LIGHTS, "192.168.1.108", 80, true, false, 40, "#3B82F6", "", false, "Bedroom"))
            saveDevices(c)
        }

        // Add default scenes
        scenesList.add(AutomationScene("scene_movie", "Movie Night", "Dims lights, sets dark slate theme, opens entertainment app", "com.google.android.youtube.tv", true, 20, "Dark Slate"))
        scenesList.add(AutomationScene("scene_sleep", "Sleep Mode", "Turns off lights & media plugs, sets Minimalist profile", null, false, 0, "Deep Obsidian"))
        scenesList.add(AutomationScene("scene_morning", "Good Morning", "Brightens lights, refreshes weather and news widgets", null, true, 90, "Classic TV"))
        scenesList.add(AutomationScene("scene_gaming", "Gaming Mode", "Vibrant lighting, sets Midnight Blue theme", null, true, 100, "Midnight Blue"))
    }

    fun saveDevices(c: Context) {
        val arr = JSONArray()
        for (d in devicesList) {
            arr.put(d.toJson())
        }
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_DEVICES_JSON, arr.toString()).apply()
    }

    fun getDevices(): List<Device> = devicesList

    fun getFavoriteDevices(): List<Device> = devicesList.filter { it.isFavorite }

    fun getScenes(): List<AutomationScene> = scenesList

    fun addManualDevice(c: Context, name: String, category: Category, ip: String, port: Int = 80, streamUrl: String = "", group: String = "Living Room"): Device {
        val dev = Device(
            id = "dev_${System.currentTimeMillis()}",
            name = name,
            category = category,
            ipAddress = ip,
            port = port,
            online = true,
            powerOn = true,
            streamUrl = streamUrl,
            isFavorite = true,
            groupName = group
        )
        devicesList.add(dev)
        saveDevices(c)
        return dev
    }

    fun toggleDevicePower(c: Context, deviceId: String): Boolean {
        val dev = devicesList.find { it.id == deviceId } ?: return false
        dev.powerOn = !dev.powerOn
        saveDevices(c)
        return dev.powerOn
    }

    fun executeScene(host: MainActivity, sceneId: String): String {
        val sc = scenesList.find { it.id == sceneId } ?: return "Scene not found"
        for (d in devicesList) {
            if (d.category == Category.LIGHTS) {
                d.powerOn = sc.lightsPowerOn
                if (sc.lightsPowerOn) d.brightness = sc.dimBrightness
            }
        }
        saveDevices(host)

        if (!sc.targetAppPkg.isNullOrEmpty()) {
            try {
                host.launchPackageDirect(sc.targetAppPkg, sc.name)
            } catch (_: Exception) {}
        }

        if (!sc.themeMode.isNullOrEmpty()) {
            host.getSharedPreferences("diytvos_prefs", Context.MODE_PRIVATE).edit().putString("theme_mode", sc.themeMode).apply()
            host.reload(null)
        }

        return "Activated ${sc.name} scene"
    }

    private val discoveryLock = Any()

    @Volatile
    private var isDiscovering: Boolean = false

    @Volatile
    private var discoveryGeneration: Long = 0L

    @Volatile
    private var activeSocket: DatagramSocket? = null

    /** Cancels any in-flight SSDP discovery scan and closes its socket immediately. */
    fun cancelDiscovery() {
        val sock: DatagramSocket?
        synchronized(discoveryLock) {
            discoveryGeneration++
            isDiscovering = false
            sock = activeSocket
            activeSocket = null
        }
        if (sock != null) {
            try { sock.close() } catch (_: Exception) {}
        }
    }

    /** Non-blocking SSDP / UPnP local network discovery thread with duplicate-scan guard, generation-based cancellation, and guaranteed socket cleanup. */
    fun discoverLocalDevicesAsync(c: Context, onDiscovered: Runnable?) {
        val myGen: Long
        synchronized(discoveryLock) {
            if (isDiscovering) {
                return
            }
            isDiscovering = true
            myGen = ++discoveryGeneration
        }
        val appContext = c.applicationContext
        Thread({
            var socket: DatagramSocket? = null
            var cancelled = false
            try {
                val ssdpQuery = "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: ssdp:all\r\n\r\n"
                val created = DatagramSocket()
                created.soTimeout = 2500
                synchronized(discoveryLock) {
                    if (myGen != discoveryGeneration) {
                        cancelled = true
                        socket = created
                    } else {
                        activeSocket = created
                        socket = created
                    }
                }
                if (cancelled) {
                    return@Thread
                }

                val sendData = ssdpQuery.toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                val packet = DatagramPacket(sendData, sendData.size, group, 1900)
                created.send(packet)

                val buf = ByteArray(2048)
                val rxPacket = DatagramPacket(buf, buf.size)
                val startTime = System.currentTimeMillis()
                var discoveredAny = false

                while (isDiscovering && myGen == discoveryGeneration && System.currentTimeMillis() - startTime < 2500) {
                    try {
                        created.receive(rxPacket)
                        val resp = String(rxPacket.data, 0, rxPacket.length)
                        val ip = rxPacket.address.hostAddress
                        if (resp.contains("LOCATION:", ignoreCase = true) && ip != null) {
                            synchronized(devicesList) {
                                if (!devicesList.any { it.ipAddress == ip }) {
                                    val cat = if (resp.contains("light", ignoreCase = true)) Category.LIGHTS else Category.SMART_PLUGS
                                    devicesList.add(
                                        Device(
                                            id = "ssdp_${ip.replace('.', '_')}",
                                            name = "Smart Device ($ip)",
                                            category = cat,
                                            ipAddress = ip,
                                            port = rxPacket.port,
                                            online = true,
                                            powerOn = true
                                        )
                                    )
                                    discoveredAny = true
                                }
                            }
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
                if (myGen != discoveryGeneration) {
                    cancelled = true
                } else if (discoveredAny) {
                    synchronized(devicesList) {
                        saveDevices(appContext)
                    }
                }
            } catch (e: Exception) {
                if (myGen == discoveryGeneration) {
                    Log.w(TAG, "Discovery SSDP exception: $e")
                } else {
                    cancelled = true
                }
            } finally {
                try { socket?.close() } catch (_: Exception) {}
                synchronized(discoveryLock) {
                    if (activeSocket === socket) activeSocket = null
                    if (myGen == discoveryGeneration) {
                        isDiscovering = false
                    }
                }
            }
            if (!cancelled && myGen == discoveryGeneration) {
                onDiscovered?.run()
            }
        }, "smarthome-ssdp-discovery").start()
    }
}
