package com.example.diytvos

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object CommunityEngine {

    private const val TAG = "DIYTVOS_Community"
    private const val PREFS_NAME = "diytvos_community_prefs"
    private const val KEY_CACHED_CATALOG = "cached_catalog_json"
    private const val KEY_LAST_REFRESH = "last_catalog_refresh"

    const val CATALOG_URL = "https://raw.githubusercontent.com/tharunmkt/DIYTVOS/main/community/catalog/index.json"

    data class CatalogItem(
        val id: String,
        val name: String,
        val version: String,
        val minLauncherApi: Double = 2.0,
        val category: String,
        val developer: String,
        val developerGithub: String,
        val description: String,
        val downloadUrl: String,
        val sizeKb: Int,
        val iconGlyph: String,
        val rating: Double = 5.0,
        val reviewCount: Int = 12,
        val capabilities: List<String> = emptyList(),
        val license: String = "MIT"
    ) {
        fun toManifestJson(): String {
            val capsArr = JSONArray()
            capabilities.forEach { capsArr.put(it) }
            return JSONObject().apply {
                put("id", id)
                put("name", name)
                put("version", version)
                put("minLauncherApi", minLauncherApi)
                put("category", category)
                put("developer", developer)
                put("description", description)
                put("capabilities", capsArr)
            }.toString()
        }
    }

    data class DeveloperProfile(
        val name: String,
        val githubUrl: String,
        val bio: String,
        val publishedExtensionCount: Int
    )

    data class ReviewItem(
        val author: String,
        val rating: Int,
        val comment: String,
        val date: String
    )

    private val catalogItems = mutableListOf<CatalogItem>()

    suspend fun fetchCatalog(c: Context, forceRefresh: Boolean = false): List<CatalogItem> = withContext(Dispatchers.IO) {
        if (!forceRefresh && catalogItems.isNotEmpty()) return@withContext catalogItems

        val sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        try {
            val url = URL(CATALOG_URL)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "DIYTVOS-Community-Marketplace")
            conn.connectTimeout = 8000
            conn.readTimeout = 8000

            if (conn.responseCode in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                sp.edit()
                    .putString(KEY_CACHED_CATALOG, text)
                    .putLong(KEY_LAST_REFRESH, System.currentTimeMillis())
                    .apply()

                val items = parseCatalogJson(text)
                if (items.isNotEmpty()) {
                    catalogItems.clear()
                    catalogItems.addAll(items)
                    return@withContext catalogItems
                }
            } else {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Fetch catalog network exception: $e")
        }

        // Fallback to cached catalog or default catalog
        val cached = sp.getString(KEY_CACHED_CATALOG, null)
        if (!cached.isNullOrEmpty()) {
            val items = parseCatalogJson(cached)
            if (items.isNotEmpty()) {
                catalogItems.clear()
                catalogItems.addAll(items)
                return@withContext catalogItems
            }
        }

        // Default built-in catalog fallback
        catalogItems.clear()
        catalogItems.addAll(getDefaultCatalog())
        return@withContext catalogItems
    }

    private fun parseCatalogJson(jsonStr: String): List<CatalogItem> {
        val list = mutableListOf<CatalogItem>()
        try {
            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("extensions") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val capsList = mutableListOf<String>()
                val capsArr = obj.optJSONArray("capabilities")
                if (capsArr != null) {
                    for (j in 0 until capsArr.length()) {
                        capsList.add(capsArr.getString(j))
                    }
                }

                list.add(
                    CatalogItem(
                        id = obj.optString("id", "ext_$i"),
                        name = obj.optString("name", "Community Extension"),
                        version = obj.optString("version", "1.0.0"),
                        minLauncherApi = obj.optDouble("minLauncherApi", 2.0),
                        category = obj.optString("category", "WIDGET"),
                        developer = obj.optString("developer", "Community Member"),
                        developerGithub = obj.optString("developerGithub", "https://github.com/tharunmkt/DIYTVOS"),
                        description = obj.optString("description", "A community extension for DIYTVOS."),
                        downloadUrl = obj.optString("downloadUrl", ""),
                        sizeKb = obj.optInt("sizeKb", 15),
                        iconGlyph = obj.optString("iconGlyph", "🧩"),
                        rating = obj.optDouble("rating", 4.8),
                        reviewCount = obj.optInt("reviewCount", 8),
                        capabilities = capsList,
                        license = obj.optString("license", "MIT")
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Parse catalog error: $e")
        }
        return list
    }

    fun getDefaultCatalog(): List<CatalogItem> {
        return listOf(
            CatalogItem(
                id = "ext_cyberpunk_neon",
                name = "Cyberpunk Neon Theme",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = "THEME",
                developer = "tharunmkt",
                developerGithub = "https://github.com/tharunmkt",
                description = "Vibrant cyan & magenta neon accents for DIYTVOS launcher.",
                downloadUrl = "https://raw.githubusercontent.com/tharunmkt/DIYTVOS/main/community/catalog/themes/cyberpunk.json",
                sizeKb = 12,
                iconGlyph = "🎨",
                rating = 4.9,
                reviewCount = 24,
                capabilities = listOf("THEME_ACCESS")
            ),
            CatalogItem(
                id = "ext_world_clock",
                name = "World Clock Dashboard Widget",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = "WIDGET",
                developer = "DIYTVOS Community",
                developerGithub = "https://github.com/tharunmkt/DIYTVOS",
                description = "Displays live multi-timezone clocks on the home dashboard.",
                downloadUrl = "https://raw.githubusercontent.com/tharunmkt/DIYTVOS/main/community/catalog/widgets/world_clock.json",
                sizeKb = 18,
                iconGlyph = "🧩",
                rating = 4.7,
                reviewCount = 15,
                capabilities = listOf("DASHBOARD_WIDGET")
            ),
            CatalogItem(
                id = "ext_tech_news_feed",
                name = "Tech & Innovation News Feed",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = "CONTENT",
                developer = "DIYTVOS Core",
                developerGithub = "https://github.com/tharunmkt/DIYTVOS",
                description = "Curated technology news and update stories.",
                downloadUrl = "https://raw.githubusercontent.com/tharunmkt/DIYTVOS/main/community/catalog/content-providers/tech_news.json",
                sizeKb = 14,
                iconGlyph = "📰",
                rating = 4.8,
                reviewCount = 19,
                capabilities = listOf("CONTENT_PROVIDER", "NETWORK_ACCESS")
            ),
            CatalogItem(
                id = "ext_weather_glass",
                name = "Weather Glass Widget",
                version = "1.0.0",
                minLauncherApi = 2.0,
                category = "WIDGET",
                developer = "GlassWorks",
                developerGithub = "https://github.com/tharunmkt/DIYTVOS",
                description = "Translucent weather card with 5-day forecast.",
                downloadUrl = "https://raw.githubusercontent.com/tharunmkt/DIYTVOS/main/community/catalog/widgets/weather_glass.json",
                sizeKb = 22,
                iconGlyph = "🌤️",
                rating = 5.0,
                reviewCount = 31,
                capabilities = listOf("DASHBOARD_WIDGET", "NETWORK_ACCESS")
            )
        )
    }

    fun getSampleReviews(): List<ReviewItem> {
        return listOf(
            ReviewItem("AndroidTV_User", 5, "Works perfectly on my TCL TV! Smooth animations and clean design.", "2026-02-28"),
            ReviewItem("SmartHomeDev", 5, "Extremely lightweight and fast. Love the capability permissions.", "2026-02-25"),
            ReviewItem("MediaFanatic", 4, "Great theme! Looking forward to more community contributions.", "2026-02-20")
        )
    }
}
