package com.example.diytvos

import android.content.Context
import android.graphics.Color
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

object PluginEngine {

    private const val TAG = "DIYTVOS_PluginEngine"
    private const val PREFS_NAME = "diytvos_plugin_prefs"
    private const val KEY_PLUGINS_JSON = "plugins_json"
    const val CURRENT_API_VERSION = 2.0

    enum class Category {
        WIDGET, DASHBOARD, CONTENT, THEME, SMART_HOME, UTILITY
    }

    enum class Capability {
        DASHBOARD_WIDGET, CONTENT_PROVIDER, THEME_ACCESS, SMART_HOME_ACCESS, NETWORK_ACCESS
    }

    data class PluginManifest(
        val id: String,
        val name: String,
        val version: String,
        val minLauncherApi: Double = 2.0,
        val category: Category,
        val developer: String,
        val description: String,
        val capabilities: List<Capability> = emptyList()
    ) {
        fun toJson(): JSONObject {
            val capsArr = JSONArray()
            capabilities.forEach { capsArr.put(it.name) }
            return JSONObject().apply {
                put("id", id)
                put("name", name)
                put("version", version)
                put("minLauncherApi", minLauncherApi)
                put("category", category.name)
                put("developer", developer)
                put("description", description)
                put("capabilities", capsArr)
            }
        }

        companion object {
            fun fromJson(j: JSONObject): PluginManifest {
                val catStr = j.optString("category", Category.WIDGET.name)
                val cat = try { Category.valueOf(catStr) } catch (_: Exception) { Category.UTILITY }
                val capsList = mutableListOf<Capability>()
                val capsArr = j.optJSONArray("capabilities")
                if (capsArr != null) {
                    for (i in 0 until capsArr.length()) {
                        try {
                            capsList.add(Capability.valueOf(capsArr.getString(i)))
                        } catch (_: Exception) {}
                    }
                }
                return PluginManifest(
                    id = j.optString("id", "plugin_${System.currentTimeMillis()}"),
                    name = j.optString("name", "Unnamed Extension"),
                    version = j.optString("version", "1.0.0"),
                    minLauncherApi = j.optDouble("minLauncherApi", 2.0),
                    category = cat,
                    developer = j.optString("developer", "DIYTVOS Developer"),
                    description = j.optString("description", "DIYTVOS 2.0 Extension"),
                    capabilities = capsList
                )
            }
        }
    }

    data class PluginItem(
        val manifest: PluginManifest,
        var enabled: Boolean = true,
        var isBuiltIn: Boolean = false
    )

    // Interfaces for Extensions
    interface WidgetExtension {
        val id: String
        val title: String
        val iconGlyph: String
        fun getSummaryText(c: Context): String
    }

    interface ThemeExtension {
        val id: String
        val name: String
        val backgroundColor: Int
        val accentColor: Int
        val surfaceColor: Int
        val cardRadiusDp: Float
    }

    interface ContentExtension {
        val id: String
        val name: String
        fun getFeedItems(c: Context): List<String>
    }

    private val pluginsList = mutableListOf<PluginItem>()

    fun load(c: Context) {
        pluginsList.clear()
        registerBuiltInPlugins()

        val sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_PLUGINS_JSON, null)
        if (!raw.isNullOrEmpty()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val m = PluginManifest.fromJson(obj.getJSONObject("manifest"))
                    val en = obj.optBoolean("enabled", true)
                    val existing = pluginsList.find { it.manifest.id == m.id }
                    if (existing != null) {
                        existing.enabled = en
                    } else {
                        pluginsList.add(PluginItem(m, en, false))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Load plugins error: $e")
            }
        }
    }

    fun save(c: Context) {
        val arr = JSONArray()
        for (item in pluginsList) {
            val obj = JSONObject().apply {
                put("manifest", item.manifest.toJson())
                put("enabled", item.enabled)
            }
            arr.put(obj)
        }
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_PLUGINS_JSON, arr.toString()).apply()
    }

    fun registerBuiltInPlugins() {
        if (pluginsList.any { it.manifest.id == "sample_clock_widget" }) return

        val sampleClock = PluginItem(
            manifest = PluginManifest(
                id = "sample_clock_widget",
                name = "Sample World Clock Widget",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = Category.WIDGET,
                developer = "DIYTVOS Core",
                description = "Displays live world clock and timezones on the dashboard.",
                capabilities = listOf(Capability.DASHBOARD_WIDGET)
            ),
            enabled = true,
            isBuiltIn = true
        )

        val sampleTheme = PluginItem(
            manifest = PluginManifest(
                id = "sample_cyberpunk_theme",
                name = "Sample Cyberpunk Neon Theme",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = Category.THEME,
                developer = "DIYTVOS Core",
                description = "Vibrant neon accent styling and dark glass surfaces.",
                capabilities = listOf(Capability.THEME_ACCESS)
            ),
            enabled = true,
            isBuiltIn = true
        )

        val sampleContent = PluginItem(
            manifest = PluginManifest(
                id = "sample_tech_news",
                name = "Sample Tech News Feed",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = Category.CONTENT,
                developer = "DIYTVOS Core",
                description = "Curated technology news and update stories.",
                capabilities = listOf(Capability.CONTENT_PROVIDER, Capability.NETWORK_ACCESS)
            ),
            enabled = true,
            isBuiltIn = true
        )

        pluginsList.add(sampleClock)
        pluginsList.add(sampleTheme)
        pluginsList.add(sampleContent)
    }

    fun getPlugins(): List<PluginItem> = pluginsList

    fun togglePlugin(c: Context, pluginId: String): Boolean {
        val item = pluginsList.find { it.manifest.id == pluginId } ?: return false
        item.enabled = !item.enabled
        save(c)
        return item.enabled
    }

    fun importPluginJson(c: Context, jsonStr: String): Boolean {
        return try {
            val obj = JSONObject(jsonStr)
            val manifest = PluginManifest.fromJson(obj)
            if (manifest.minLauncherApi > CURRENT_API_VERSION) {
                Log.w(TAG, "Incompatible API version: ${manifest.minLauncherApi}")
                return false
            }
            val existing = pluginsList.find { it.manifest.id == manifest.id }
            if (existing != null) {
                pluginsList.remove(existing)
            }
            pluginsList.add(PluginItem(manifest, enabled = true, isBuiltIn = false))
            save(c)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Import plugin error: $e")
            false
        }
    }
}
