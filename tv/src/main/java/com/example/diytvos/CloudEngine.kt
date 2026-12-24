package com.example.diytvos

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CloudEngine {

    private const val TAG = "DIYTVOS_CloudEngine"
    private const val PREFS_NAME = "diytvos_cloud_prefs"
    private const val KEY_SIGNED_IN = "signed_in"
    private const val KEY_USER_NAME = "user_name"
    private const val KEY_USER_EMAIL = "user_email"
    private const val KEY_AUTO_SYNC = "auto_sync_enabled"
    private const val KEY_LAST_BACKUP = "last_backup_time"
    internal const val PREFS_PROFILES = "profiles"
    internal const val LEGACY_PREFS_PROFILES = "diytvos_profiles"

    /**
     * Selects the backup JSON key to restore profiles from.
     * Prefers canonical [PREFS_PROFILES] when non-empty; falls back to legacy
     * [LEGACY_PREFS_PROFILES] only when canonical is absent/empty and legacy is non-empty.
     */
    internal fun selectProfileRestoreKey(
        hasCanonical: Boolean,
        canonicalNonEmpty: Boolean,
        hasLegacy: Boolean,
        legacyNonEmpty: Boolean
    ): String? = when {
        hasCanonical && canonicalNonEmpty -> PREFS_PROFILES
        hasLegacy && legacyNonEmpty -> LEGACY_PREFS_PROFILES
        else -> null
    }

    const val SCHEMA_VERSION = 1

    data class BackupManifest(
        val id: String,
        val timestamp: Long,
        val dateString: String,
        val versionName: String,
        val deviceModel: String,
        val schemaVersion: Int = 1,
        val categories: List<String> = listOf("layout", "dock", "themes", "widgets", "smart_home", "plugins")
    ) {
        fun toJson(): JSONObject {
            val capsArr = JSONArray()
            categories.forEach { capsArr.put(it) }
            return JSONObject().apply {
                put("id", id)
                put("timestamp", timestamp)
                put("dateString", dateString)
                put("versionName", versionName)
                put("deviceModel", deviceModel)
                put("schemaVersion", schemaVersion)
                put("categories", capsArr)
            }
        }

        companion object {
            fun fromJson(j: JSONObject): BackupManifest {
                val capsList = mutableListOf<String>()
                val arr = j.optJSONArray("categories")
                if (arr != null) {
                    for (i in 0 until arr.length()) capsList.add(arr.getString(i))
                }
                return BackupManifest(
                    id = j.optString("id", "backup_${System.currentTimeMillis()}"),
                    timestamp = j.optLong("timestamp", System.currentTimeMillis()),
                    dateString = j.optString("dateString", "Unknown Date"),
                    versionName = j.optString("versionName", "1.0.0"),
                    deviceModel = j.optString("deviceModel", "Android TV"),
                    schemaVersion = j.optInt("schemaVersion", 1),
                    categories = capsList
                )
            }
        }
    }

    data class UserAccount(
        val signedIn: Boolean,
        val name: String,
        val email: String,
        val autoSync: Boolean
    )

    data class DeviceInfo(
        val deviceId: String,
        val model: String,
        val lastSync: String
    )

    fun getUserAccount(c: Context): UserAccount {
        val sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return UserAccount(
            signedIn = sp.getBoolean(KEY_SIGNED_IN, false),
            name = sp.getString(KEY_USER_NAME, "DIYTVOS User") ?: "DIYTVOS User",
            email = sp.getString(KEY_USER_EMAIL, "user@diytvos.local") ?: "user@diytvos.local",
            autoSync = sp.getBoolean(KEY_AUTO_SYNC, true)
        )
    }

    fun setUserAccount(c: Context, signedIn: Boolean, name: String, email: String) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SIGNED_IN, signedIn)
            .putString(KEY_USER_NAME, name)
            .putString(KEY_USER_EMAIL, email)
            .apply()
    }

    fun setAutoSync(c: Context, enabled: Boolean) {
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_SYNC, enabled)
            .apply()
    }

    private fun getBackupDir(c: Context): File {
        val dir = File(c.filesDir, "backups")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun createBackup(c: Context, backupLabel: String = "Manual Backup"): File? {
        return try {
            val ts = System.currentTimeMillis()
            val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))
            val instVer = UpdateCenterEngine.getInstalledVersion(c)

            val manifest = BackupManifest(
                id = "backup_${ts}",
                timestamp = ts,
                dateString = "$backupLabel ($dateStr)",
                versionName = instVer.versionName,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                schemaVersion = SCHEMA_VERSION
            )

            val backupObj = JSONObject()
            backupObj.put("manifest", manifest.toJson())

            // Snapshots of core preference files
            val prefsData = JSONObject()
            prefsData.put("diytvos_prefs", readSharedPrefs(c, "diytvos_prefs"))
            prefsData.put("home_dashboard_prefs", readSharedPrefs(c, "home_dashboard_prefs"))
            prefsData.put(PREFS_PROFILES, readSharedPrefs(c, PREFS_PROFILES))
            prefsData.put("diytvos_smart_home", readSharedPrefs(c, "diytvos_smart_home"))
            prefsData.put("diytvos_plugin_prefs", readSharedPrefs(c, "diytvos_plugin_prefs"))

            backupObj.put("preferences", prefsData)

            val backupDir = getBackupDir(c)
            val file = File(backupDir, "${manifest.id}.json")
            file.writeText(backupObj.toString())

            c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_BACKUP, ts)
                .apply()

            file
        } catch (e: Exception) {
            Log.w(TAG, "Create backup error: $e")
            null
        }
    }

    fun listBackups(c: Context): List<Pair<BackupManifest, File>> {
        val list = mutableListOf<Pair<BackupManifest, File>>()
        val dir = getBackupDir(c)
        val files = dir.listFiles() ?: return emptyList()

        for (f in files) {
            if (f.name.endsWith(".json")) {
                try {
                    val txt = f.readText()
                    val obj = JSONObject(txt)
                    val manifest = BackupManifest.fromJson(obj.getJSONObject("manifest"))
                    list.add(Pair(manifest, f))
                } catch (_: Exception) {}
            }
        }
        list.sortByDescending { it.first.timestamp }
        return list
    }

    fun restoreBackup(c: Context, backupFile: File): Boolean {
        return try {
            if (!backupFile.exists()) return false

            // Safety recovery backup before restore
            createBackup(c, "Pre-Restore Recovery")

            val txt = backupFile.readText()
            val obj = JSONObject(txt)
            val prefsData = obj.optJSONObject("preferences") ?: return false

            if (prefsData.has("diytvos_prefs")) writeSharedPrefs(c, "diytvos_prefs", prefsData.getJSONObject("diytvos_prefs"))
            if (prefsData.has("home_dashboard_prefs")) writeSharedPrefs(c, "home_dashboard_prefs", prefsData.getJSONObject("home_dashboard_prefs"))
            val canonicalProfiles = prefsData.optJSONObject(PREFS_PROFILES)
            val legacyProfiles = prefsData.optJSONObject(LEGACY_PREFS_PROFILES)
            val profileKey = selectProfileRestoreKey(
                hasCanonical = canonicalProfiles != null,
                canonicalNonEmpty = (canonicalProfiles?.length() ?: 0) > 0,
                hasLegacy = legacyProfiles != null,
                legacyNonEmpty = (legacyProfiles?.length() ?: 0) > 0
            )
            if (profileKey == PREFS_PROFILES && canonicalProfiles != null) {
                writeSharedPrefs(c, PREFS_PROFILES, canonicalProfiles)
            } else if (profileKey == LEGACY_PREFS_PROFILES && legacyProfiles != null) {
                writeSharedPrefs(c, PREFS_PROFILES, legacyProfiles)
            }
            if (prefsData.has("diytvos_smart_home")) writeSharedPrefs(c, "diytvos_smart_home", prefsData.getJSONObject("diytvos_smart_home"))
            if (prefsData.has("diytvos_plugin_prefs")) writeSharedPrefs(c, "diytvos_plugin_prefs", prefsData.getJSONObject("diytvos_plugin_prefs"))

            true
        } catch (e: Exception) {
            Log.w(TAG, "Restore backup error: $e")
            false
        }
    }

    private fun readSharedPrefs(c: Context, prefName: String): JSONObject {
        val obj = JSONObject()
        val sp = c.getSharedPreferences(prefName, Context.MODE_PRIVATE)
        val all = sp.all
        for ((k, v) in all) {
            if (v != null) obj.put(k, v)
        }
        return obj
    }

    private fun writeSharedPrefs(c: Context, prefName: String, data: JSONObject) {
        val sp = c.getSharedPreferences(prefName, Context.MODE_PRIVATE)
        val ed = sp.edit()
        val keys = data.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = data.get(k)
            when (v) {
                is Boolean -> ed.putBoolean(k, v)
                is Int -> ed.putInt(k, v)
                is Long -> ed.putLong(k, v)
                is Float -> ed.putFloat(k, v)
                is String -> ed.putString(k, v)
            }
        }
        ed.apply()
    }

    fun getSampleRegisteredDevices(): List<DeviceInfo> {
        return listOf(
            DeviceInfo("dev_tcl_living", "TCL Android TV (UnionTV)", "Today, 10:15 AM"),
            DeviceInfo("dev_mibox_bed", "Xiaomi Mi Box S", "Yesterday, 8:40 PM")
        )
    }
}
