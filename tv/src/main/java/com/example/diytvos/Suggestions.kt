package com.example.diytvos

import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.TextUtils
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.Random
import org.json.JSONArray
import org.json.JSONObject

/**
 * Top-shelf suggestions: what's popular in India on the user's streaming services, from TMDB
 * (themoviedb.org). Results and artwork are cached on disk; everything here runs off the UI thread.
 */
@Suppress("unused", "UNUSED_PARAMETER")
object Suggestions {

    const val PREFS = "suggestions"
    const val K_ENABLED = "enabled"
    const val K_TOKEN = "tmdb_token"
    const val K_TYPES = "types"
    const val K_PROVIDERS = "providers"
    const val K_LANGS = "languages"
    const val K_ADVANCE = "advance_sec"
    const val K_VERSION = "version"
    const val K_SOURCE = "source"
    const val K_SHELF = "shelf"

    /** What the top shelf shows: recommendations, news, both (alternating) or nothing. */
    const val SHELF_RECS = "recs"
    const val SHELF_NEWS = "news"
    const val SHELF_BOTH = "both"
    const val SHELF_NONE = "none"

    /**
     * Recommendation sources: JustWatch needs no key (unofficial API); TMDB needs a token; Stremio
     * is Cinemeta's public top lists, opened in the Stremio or Nuvio app.
     */
    const val SRC_JUSTWATCH = "justwatch"
    const val SRC_TMDB = "tmdb"
    const val SRC_STREMIO = "stremio"

    const val MAX_AGE_MS: Long = 2L * 60 * 60 * 1000 // recommendations rotate every 2 hours

    /** POOL titles are fetched per service; PER_SOURCE of them are picked at random each refresh. */
    const val PER_SOURCE = 3
    const val POOL = 20
    const val MAX_ITEMS = 10

    /** A streaming service available in India: TMDB provider id, display name, Android TV package. */
    class Provider(
        val id: Int,
        val name: String,
        val pkg: String,
        val jwShort: String,
        val jwTech: String,
    )

    val PROVIDERS: List<Provider> = listOf(
        Provider(8, "Netflix", "com.netflix.ninja", "nfx", "netflix"),
        Provider(119, "Prime Video", "com.amazon.amazonvideo.livingroom", "prv", "amazonprimevideo"),
        Provider(2336, "JioHotstar", "in.startv.hotstar", "jhs", "jiohotstar"),
        Provider(350, "Apple TV", "com.apple.atve.androidtv.appletv", "atp", "appletvplus"),
        Provider(232, "ZEE5", "com.graymatrix.did", "zee", "zee5"),
        Provider(237, "SonyLIV", "com.sonyliv", "snl", "sonyliv"),
    )

    /**
     * Apps that open Cinemeta titles by IMDb id. Not streaming services, so they never appear in
     * PROVIDERS; Stremio comes first because it is the one on the Play Store.
     */
    const val STREMIO_ID = -1
    const val NUVIO_ID = -2

    val STREMIO = Provider(STREMIO_ID, "Stremio", "com.stremio.one", "", "")
    val NUVIO = Provider(NUVIO_ID, "Nuvio", "com.nuvio.tv", "", "")

    /** Original-language filters offered in settings (TMDB ISO 639-1 codes). */
    val LANG_CODES = arrayOf("hi", "en", "ta", "te", "ml", "kn", "bn", "mr")
    val LANG_NAMES = arrayOf("Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada", "Bengali", "Marathi")

    class Item {
        var id: Int = 0
        var providerId: Int = 0
        var type: String = ""
        var title: String = ""
        var overview: String = ""
        var backdrop: String = ""
        var logo: String? = null
        var year: String = ""
        var genres: String = ""
        var country: String = ""

        /** Exact title page on the service (JustWatch), opened directly in the app when it supports it. */
        var link: String = ""

        /** Continue Watching entries: the app that played it, its store key, and progress. */
        var pkg: String = ""
        var key: String = ""
        var progress: Float = -1f
        var remainingMin: Int = -1
        var rating: Float = 0f

        /** News: when the story was published. */
        var published: String = ""

        var contentId: String? = null
        @get:JvmName("getIsSeries")
        var isSeries: Boolean = false
        var season: Int = -1
        var episode: Int = -1
        var duration: Long = 0L
        var position: Long = 0L
        var upNext: Boolean = false
        var fraction: Float = 0f
        var baseId: String? = null
        var poster: String? = null
        var launch: Intent? = null

        fun isSeries(): Boolean = isSeries
        fun fraction(): Float = fraction
        fun baseId(): String? = baseId

        @Throws(Exception::class)
        fun toJson(): JSONObject {
            return JSONObject()
                .put("id", id)
                .put("providerId", providerId)
                .put("type", type)
                .put("title", title)
                .put("overview", overview)
                .put("backdrop", backdrop)
                .put("logo", logo ?: "")
                .put("year", year)
                .put("genres", genres)
                .put("rating", rating.toDouble())
                .put("link", link)
                .put("pub", published)
                .put("country", country)
                .put("key", key)
                .put("poster", poster ?: "")
                .put("contentId", contentId ?: "")
                .put("progress", progress.toDouble())
                .put("pkg", pkg)
        }

        fun provider(): Provider? {
            for (p in PROVIDERS) {
                if (p.id == providerId) return p
            }
            return null
        }

        /** The app that opens this title: its service, or for Stremio titles whichever player is installed. */
        fun provider(c: Context): Provider? {
            return if (providerId == STREMIO_ID) stremioApp(c) else provider()
        }

        companion object {
            fun fromJson(o: JSONObject): Item {
                return Item().apply {
                    id = o.optInt("id")
                    providerId = o.optInt("providerId")
                    type = o.optString("type")
                    title = o.optString("title")
                    overview = o.optString("overview")
                    backdrop = o.optString("backdrop")
                    val rawLogo = o.optString("logo")
                    logo = rawLogo.ifEmpty { null }
                    year = o.optString("year")
                    genres = o.optString("genres")
                    rating = o.optDouble("rating", 0.0).toFloat()
                    link = o.optString("link")
                    published = o.optString("pub")
                    country = o.optString("country", "")
                    key = o.optString("key", "")
                    poster = o.optString("poster", "").ifEmpty { null }
                    contentId = o.optString("contentId", "").ifEmpty { null }
                    progress = o.optDouble("progress", -1.0).toFloat()
                    pkg = o.optString("pkg", "")
                }
            }
        }
    }

    // ------------------------------------------------------------------ settings

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** What this profile's top shelf shows (each profile chooses; older global setting as fallback; off by default). */
    fun shelf(c: Context): String {
        val own = Profiles.homePrefs(c).getString(K_SHELF, null)
        if (own != null) return own
        val p = prefs(c)
        if (!p.contains(K_SHELF)) return SHELF_NONE
        return p.getString(K_SHELF, SHELF_NONE) ?: SHELF_NONE
    }

    fun setShelf(c: Context, value: String) {
        Profiles.homePrefs(c).edit().putString(K_SHELF, value).apply()
        changed(c)
    }

    /** Recommendations and/or news for this profile, as two switches. */
    fun setShelf(c: Context, recs: Boolean, news: Boolean) {
        val mode = when {
            recs && news -> SHELF_BOTH
            recs -> SHELF_RECS
            news -> SHELF_NEWS
            else -> SHELF_NONE
        }
        setShelf(c, mode)
    }

    fun showRecs(c: Context): Boolean {
        val s = shelf(c)
        return s == SHELF_RECS || s == SHELF_BOTH
    }

    fun showNews(c: Context): Boolean {
        val s = shelf(c)
        return s == SHELF_NEWS || s == SHELF_BOTH
    }

    fun enabled(c: Context): Boolean = shelf(c) != SHELF_NONE

    fun source(c: Context): String = prefs(c).getString(K_SOURCE, SRC_JUSTWATCH) ?: SRC_JUSTWATCH

    /** The default app for Stremio titles: the first of [stremioApps], or Stremio when none is installed. */
    fun stremioApp(c: Context): Provider {
        val all = stremioApps(c)
        return if (all.isEmpty()) STREMIO else all[0]
    }

    /**
     * Every installed app that opens Cinemeta titles by IMDb id: Stremio, the official Nuvio app,
     * then linked Nuvio forks (each under its own name, e.g. "Nuvio Legacy").
     */
    fun stremioApps(c: Context): List<Provider> {
        val out: MutableList<Provider> = ArrayList()
        if (installed(c, STREMIO.pkg)) out.add(STREMIO)
        for (pkg in NuvioCloud.installedApps(c)) {
            out.add(nuvioProvider(c, pkg))
        }
        return out
    }

    /** The app for a Stremio-title offer's package (Stremio or one of the Nuvio apps). */
    fun stremioAppFor(c: Context, pkg: String): Provider {
        for (p in stremioApps(c)) {
            if (p.pkg == pkg) return p
        }
        return stremioApp(c)
    }

    private fun nuvioProvider(c: Context, pkg: String): Provider {
        if (pkg == NUVIO.pkg) return NUVIO
        var label = NUVIO.name
        try {
            val pm: PackageManager = c.packageManager
            label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().trim()
        } catch (_: Exception) {
        }
        return Provider(NUVIO_ID, label.ifEmpty { NUVIO.name }, pkg, "", "")
    }

    fun sourceName(s: String): String = when (s) {
        SRC_TMDB -> "TMDB"
        SRC_STREMIO -> "Stremio"
        else -> "JustWatch"
    }

    /** Whether the chosen source is usable right now (JustWatch and Stremio always; TMDB once a token is set). */
    fun ready(c: Context): Boolean = showNews(c) || source(c) != SRC_TMDB || hasToken(c)

    fun hasToken(c: Context): Boolean = (prefs(c).getString(K_TOKEN, "") ?: "").trim().isNotEmpty()

    /** "both", "movie" or "tv". */
    fun types(c: Context): String = prefs(c).getString(K_TYPES, "both") ?: "both"

    fun providers(c: Context): MutableSet<String> {
        val def: MutableSet<String> = HashSet()
        for (p in PROVIDERS) def.add(p.id.toString())
        return HashSet(prefs(c).getStringSet(K_PROVIDERS, def) ?: emptySet())
    }

    fun languages(c: Context): MutableSet<String> =
        HashSet(prefs(c).getStringSet(K_LANGS, emptySet()) ?: emptySet())

    fun advanceSeconds(c: Context): Int = prefs(c).getInt(K_ADVANCE, 8)

    /** Bumped on every settings change so the home screen knows to refetch. */
    fun changed(c: Context) {
        val p = prefs(c)
        p.edit().putInt(K_VERSION, p.getInt(K_VERSION, 0) + 1).apply()
        cacheFile(c).delete()
    }

    fun version(c: Context): Int = prefs(c).getInt(K_VERSION, 0)

    fun installed(c: Context, pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        return try {
            c.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun start(c: Context, intent: Intent?): Boolean {
        if (intent == null) return false
        return try {
            if (c !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun open(c: Context, item: Any?) {
        if (item !is Item) return
        open(c, item)
    }

    fun open(c: Context, item: Item) {
        if (item.launch != null) {
            start(c, item.launch)
            return
        }
        val p = item.provider(c)
        if (p != null) {
            if (!installed(c, p.pkg)) {
                start(c, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${p.pkg}")))
                return
            }
            if (item.providerId == STREMIO_ID) {
                openStremio(c, item, p)
                return
            }
            val q = item.title
            val tries = mutableListOf<Intent>()
            if (item.link.isNotEmpty()) {
                tries.add(view(item.link, p.pkg))
            }
            val searchIntent = Intent(Intent.ACTION_SEARCH)
                .setPackage(p.pkg)
                .putExtra(SearchManager.QUERY, q)
            tries.add(searchIntent)
            val enc = try {
                URLEncoder.encode(q, "UTF-8")
            } catch (_: Exception) {
                q
            }
            when (p.id) {
                8 -> tries.add(view("https://www.netflix.com/search?q=$enc", p.pkg))
                119 -> tries.add(view("https://www.primevideo.com/search/?phrase=$enc", p.pkg))
                2336 -> tries.add(view("https://www.hotstar.com/in/search?q=$enc", p.pkg))
                350 -> tries.add(view("https://tv.apple.com/search?term=$enc", p.pkg))
                232 -> tries.add(view("https://www.zee5.com/search?q=$enc", p.pkg))
                237 -> tries.add(view("https://www.sonyliv.com/search?searchTerm=$enc", p.pkg))
            }
            val pm = c.packageManager
            for (intent in tries) {
                if (intent.resolveActivity(pm) != null && start(c, intent)) return
            }
            val launch = pm.getLeanbackLaunchIntentForPackage(p.pkg)
                ?: pm.getLaunchIntentForPackage(p.pkg)
            if (launch != null) start(c, launch)
            return
        }

        val pkg = item.pkg.ifEmpty { "" }
        if (pkg.isNotEmpty()) {
            val launchIntent = c.packageManager.getLeanbackLaunchIntentForPackage(pkg)
                ?: c.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                start(c, launchIntent)
                return
            }
        }
        if (item.link.isNotEmpty()) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.link))
                start(c, intent)
            } catch (_: Exception) {
            }
        }
    }

    fun openStremio(c: Context, it: Item, p: Provider) {
        val type = if (it.type == "tv") "series" else "movie"
        val urls = if (p.id == NUVIO_ID) {
            NuvioCloud.titleLinks(type == "series", it.link)
        } else {
            val videoId = if (type == "movie") "/${it.link}" else ""
            listOf("stremio:///detail/$type/${it.link}$videoId")
        }
        openLinks(c, p.pkg, urls)
    }

    fun openLinks(c: Context, pkg: String, urls: List<String>): Boolean {
        val pm = c.packageManager
        for (url in urls) {
            val i = view(url, pkg)
            if (i.resolveActivity(pm) != null && start(c, i)) return true
        }
        val launch = pm.getLeanbackLaunchIntentForPackage(pkg)
            ?: pm.getLaunchIntentForPackage(pkg)
        return launch != null && start(c, launch)
    }

    fun view(url: String, pkg: String): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg)
    }

    // ------------------------------------------------------------------ data

    /** One cache per content mix, so profiles with different choices don't overwrite each other. */
    fun cacheFile(c: Context): File = File(c.filesDir, "suggestions_${shelf(c)}.json")

    /** Cached list, or null when missing/stale. */
    fun cached(c: Context, allowStale: Boolean): List<Item>? {
        val f = cacheFile(c)
        if (!f.exists()) return null
        val maxAge = if (showNews(c)) minOf(News.refreshMinutes(c) * 60_000L, MAX_AGE_MS) else MAX_AGE_MS
        if (!allowStale && System.currentTimeMillis() - f.lastModified() > maxAge) return null
        return try {
            val raw = FileInputStream(f).use { String(readAll(it), StandardCharsets.UTF_8) }
            val a = JSONArray(raw)
            val out: MutableList<Item> = ArrayList()
            for (i in 0 until a.length()) {
                out.add(Item.fromJson(a.getJSONObject(i)))
            }
            if (out.isEmpty()) null else out
        } catch (_: Exception) {
            null
        }
    }

    /** Fetches fresh suggestions from the chosen source (blocking; call off the UI thread). */
    @Throws(Exception::class)
    fun fetch(c: Context): List<Item> {
        var recs: List<Item> = ArrayList()
        var news: List<Item> = ArrayList()
        var err: Exception? = null
        if (showRecs(c) && (source(c) != SRC_TMDB || hasToken(c))) {
            try {
                recs = fetchRecs(c)
            } catch (e: Exception) {
                err = e
            }
        }
        if (showNews(c)) {
            news = News.fetch(c, if (showRecs(c)) 6 else MAX_ITEMS + 2)
        }
        // Both: alternate a recommendation and a story.
        val out: MutableList<Item> = ArrayList()
        val limit = maxOf(recs.size, news.size)
        for (i in 0 until limit) {
            if (i < recs.size) out.add(recs[i])
            if (i < news.size) out.add(news[i])
        }
        Log.i("TvHome", "top shelf: ${recs.size} recommendations,${news.size} news")
        if (out.isEmpty() && err != null) throw err
        val a = JSONArray()
        for (it in out) a.put(it.toJson())
        FileOutputStream(cacheFile(c)).use { os ->
            os.write(a.toString().toByteArray(StandardCharsets.UTF_8))
        }
        return out
    }

    /** Recommendations from the chosen source, interleaved across services. */
    @Throws(Exception::class)
    fun fetchRecs(c: Context): List<Item> {
        val from = source(c)
        val sources: List<MutableList<Item>> = when (from) {
            SRC_TMDB -> fetchTmdb(c)
            SRC_STREMIO -> fetchStremio(c)
            else -> fetchJustWatch(c)
        }
        // Rotate: a random pick from each service's popular pool, so the carousel changes through the day.
        val rnd = Random()
        for (src in sources) src.shuffle(rnd)
        val mutableSources = ArrayList(sources)
        mutableSources.shuffle(rnd)
        val out: MutableList<Item> = ArrayList()
        val seen: MutableSet<String> = HashSet()
        var round = 0
        while (round < PER_SOURCE && out.size < MAX_ITEMS) {
            for (src in mutableSources) {
                if (round < src.size && out.size < MAX_ITEMS) {
                    val it = src[round]
                    if (seen.add(it.title.lowercase(Locale.ROOT))) out.add(it)
                }
            }
            round++
        }
        return out
    }

    private const val JW_QUERY =
        "query P(\$country: Country!, \$language: Language!, \$first: Int!, \$filter: TitleFilter) {" +
                " popularTitles(country: \$country, filter: \$filter, first: \$first, sortBy: POPULAR, sortRandomSeed: 0) {" +
                " edges { node { id objectType content(country: \$country, language: \$language) {" +
                " title originalReleaseYear shortDescription genres { shortName } backdrops { backdropUrl } scoring { imdbScore } }" +
                " offers(country: \$country, platform: WEB) { standardWebURL package { technicalName } } } } } }"

    /** What's popular in India per service, from JustWatch's public GraphQL endpoint (no key). */
    @Throws(Exception::class)
    fun fetchJustWatch(c: Context): List<MutableList<Item>> {
        val t = types(c)
        val kinds = if (t == "both") listOf("tv", "movie") else listOf(t)
        val provs = providers(c)
        val sources: MutableList<MutableList<Item>> = ArrayList()
        for (p in PROVIDERS) {
            if (!provs.contains(p.id.toString())) continue
            for (kind in kinds) {
                val filter = JSONObject()
                    .put("packages", JSONArray().put(p.jwShort))
                    .put("objectTypes", JSONArray().put(if (kind == "tv") "SHOW" else "MOVIE"))
                    .put("monetizationTypes", JSONArray().put("FLATRATE").put("FREE").put("ADS"))
                val vars = JSONObject()
                    .put("country", "IN")
                    .put("language", "en")
                    .put("first", POOL)
                    .put("filter", filter)
                val body = JSONObject().put("query", JW_QUERY).put("variables", vars)
                val res = post("https://apis.justwatch.com/graphql", body.toString())
                val edges = res.getJSONObject("data").getJSONObject("popularTitles").getJSONArray("edges")
                val list: MutableList<Item> = ArrayList()
                var i = 0
                while (i < edges.length() && list.size < POOL) {
                    val n = edges.getJSONObject(i).getJSONObject("node")
                    val ct = n.getJSONObject("content")
                    val bds = ct.optJSONArray("backdrops")
                    if (bds == null || bds.length() == 0) {
                        i++
                        continue
                    }
                    val y = ct.optInt("originalReleaseYear", 0)
                    val sc = ct.optJSONObject("scoring")
                    val it = Item().apply {
                        id = Math.abs(n.optString("id").hashCode())
                        type = kind
                        providerId = p.id
                        title = ct.optString("title")
                        overview = ct.optString("shortDescription")
                        backdrop = "https://images.justwatch.com" +
                                bds.getJSONObject(0).getString("backdropUrl")
                                    .replace("{profile}", "s1440")
                                    .replace("{format}", "jpg")
                        logo = ""
                        year = if (y > 0) y.toString() else ""
                        rating = sc?.optDouble("imdbScore", 0.0)?.toFloat() ?: 0f
                        genres = jwGenres(ct.optJSONArray("genres"))
                    }
                    val offers = n.optJSONArray("offers")
                    if (offers != null) {
                        for (k in 0 until offers.length()) {
                            val o = offers.getJSONObject(k)
                            if (p.jwTech == o.getJSONObject("package").optString("technicalName")) {
                                it.link = o.optString("standardWebURL")
                                break
                            }
                        }
                    }
                    list.add(it)
                    i++
                }
                sources.add(list)
            }
        }
        return sources
    }

    /**
     * Fetches popular & recently released movies and TV series for one or more countries
     * (used by the Home Dashboard Latest Releases widget).
     */
    fun fetchReleasesForCountries(c: Context, countries: List<String>?): List<Item> {
        val effCountries = if (countries.isNullOrEmpty()) listOf("US") else countries
        val uiLang = I18n.getLang(c)
        var jwLang: String? = if ("az" == uiLang) "tr" else uiLang
        if (jwLang != null && jwLang.contains("-")) {
            jwLang = jwLang.substring(0, jwLang.indexOf('-'))
        }
        val lang = if (jwLang == null || jwLang.length != 2) "en" else jwLang

        val perCountryLists: MutableList<List<Item>> = ArrayList()
        for (rawCountry in effCountries) {
            if (rawCountry.trim().isEmpty()) continue
            val cc = rawCountry.trim().uppercase(Locale.US)
            // JustWatch GraphQL uses TR storefront for AZ if AZ is not a standalone storefront
            val queryCountries = if ("AZ" == cc) arrayOf("AZ", "TR") else arrayOf(cc)
            val countryItems: MutableList<Item> = ArrayList()
            for (qCountry in queryCountries) {
                if (countryItems.isNotEmpty()) break
                for (kind in arrayOf("movie", "tv")) {
                    try {
                        val filter = JSONObject()
                            .put("objectTypes", JSONArray().put(if (kind == "tv") "SHOW" else "MOVIE"))
                            .put("monetizationTypes", JSONArray().put("FLATRATE").put("FREE").put("ADS"))
                        val vars = JSONObject()
                            .put("country", qCountry)
                            .put("language", lang)
                            .put("first", 12)
                            .put("filter", filter)
                        val body = JSONObject().put("query", JW_QUERY).put("variables", vars)
                        val res = post("https://apis.justwatch.com/graphql", body.toString())
                        val edges = res.getJSONObject("data").getJSONObject("popularTitles").getJSONArray("edges")
                        var i = 0
                        while (i < edges.length() && countryItems.size < 20) {
                            val n = edges.getJSONObject(i).getJSONObject("node")
                            val ct = n.getJSONObject("content")
                            val bds = ct.optJSONArray("backdrops")
                            if (bds == null || bds.length() == 0) {
                                i++
                                continue
                            }
                            val y = ct.optInt("originalReleaseYear", 0)
                            val sc = ct.optJSONObject("scoring")
                            val offers = n.optJSONArray("offers")
                            val it = Item().apply {
                                id = Math.abs(n.optString("id").hashCode())
                                type = kind
                                country = cc
                                title = ct.optString("title")
                                overview = ct.optString("shortDescription")
                                backdrop = "https://images.justwatch.com" +
                                        bds.getJSONObject(0).getString("backdropUrl")
                                            .replace("{profile}", "s1440")
                                            .replace("{format}", "jpg")
                                logo = ""
                                year = if (y > 0) y.toString() else ""
                                rating = sc?.optDouble("imdbScore", 0.0)?.toFloat() ?: 0f
                                genres = jwGenres(ct.optJSONArray("genres"))
                                link = if (offers != null && offers.length() > 0) {
                                    offers.getJSONObject(0).optString("standardWebURL", "")
                                } else {
                                    ""
                                }
                            }
                            countryItems.add(it)
                            i++
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            if (countryItems.isNotEmpty()) {
                perCountryLists.add(countryItems)
            }
        }

        var out: MutableList<Item> = ArrayList()
        val seen: MutableSet<String> = HashSet()
        var round = 0
        while (round < 20 && out.size < 20) {
            for (list in perCountryLists) {
                if (round < list.size && out.size < 20) {
                    val it = list[round]
                    if (it.title.isNotEmpty() && seen.add(it.title.lowercase(Locale.ROOT))) {
                        out.add(it)
                    }
                }
            }
            round++
        }
        if (out.isEmpty()) {
            try {
                out = ArrayList(fetchRecs(c))
            } catch (_: Throwable) {
            }
        }
        return out
    }

    fun jwGenres(g: JSONArray?): String {
        val names: MutableMap<String, String> = LinkedHashMap()
        val table = arrayOf(
            arrayOf("act", "Action"),
            arrayOf("ani", "Animation"),
            arrayOf("cmy", "Comedy"),
            arrayOf("crm", "Crime"),
            arrayOf("doc", "Documentary"),
            arrayOf("drm", "Drama"),
            arrayOf("fml", "Family"),
            arrayOf("fnt", "Fantasy"),
            arrayOf("hst", "History"),
            arrayOf("hrr", "Horror"),
            arrayOf("msc", "Music"),
            arrayOf("trl", "Thriller"),
            arrayOf("rma", "Romance"),
            arrayOf("scf", "Sci-Fi"),
            arrayOf("spt", "Sport"),
            arrayOf("war", "War"),
            arrayOf("wsn", "Western"),
            arrayOf("rly", "Reality")
        )
        for (r in table) names[r[0]] = r[1]
        val out: MutableList<String> = ArrayList()
        if (g != null) {
            var i = 0
            while (i < g.length() && out.size < 2) {
                val n = names[g.optJSONObject(i).optString("shortName")]
                if (n != null) out.add(n)
                i++
            }
        }
        return TextUtils.join(" \u00b7 ", out)
    }

    @Throws(Exception::class)
    fun post(url: String, json: String): JSONObject {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 12000
        con.doOutput = true
        con.requestMethod = "POST"
        con.setRequestProperty("Content-Type", "application/json")
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV)")
        try {
            con.outputStream.use { os ->
                os.write(json.toByteArray(StandardCharsets.UTF_8))
            }
            val code = con.responseCode
            if (code != 200) throw IllegalStateException("HTTP $code")
            val body = con.inputStream.use { input ->
                String(readAll(input), StandardCharsets.UTF_8)
            }
            return JSONObject(body)
        } finally {
            con.disconnect()
        }
    }

    /**
     * Stremio's Cinemeta "Popular" lists (public, no key): one per kind. Backdrops and logos are
     * absolute metahub.space URLs; the IMDb id goes in link for the deep link.
     */
    @Throws(Exception::class)
    fun fetchStremio(c: Context): List<MutableList<Item>> {
        val t = types(c)
        val kinds = if (t == "both") listOf("tv", "movie") else listOf(t)
        val sources: MutableList<MutableList<Item>> = ArrayList()
        for (kind in kinds) {
            val url = "https://v3-cinemeta.strem.io/catalog/${if (kind == "tv") "series" else "movie"}/top.json"
            val con = URL(url).openConnection() as HttpURLConnection
            con.connectTimeout = 8000
            con.readTimeout = 20000
            val metas: JSONArray?
            try {
                if (con.responseCode != 200) throw IllegalStateException("Cinemeta HTTP ${con.responseCode}")
                val raw = con.inputStream.use { input ->
                    String(readAll(input), StandardCharsets.UTF_8)
                }
                metas = JSONObject(raw).optJSONArray("metas")
            } finally {
                con.disconnect()
            }
            val list: MutableList<Item> = ArrayList()
            if (metas != null) {
                var i = 0
                while (i < metas.length() && list.size < POOL) {
                    val m = metas.getJSONObject(i)
                    val id = m.optString("id")
                    val backdrop = m.optString("background")
                    if (!id.startsWith("tt") || backdrop.isEmpty()) {
                        i++
                        continue
                    }
                    val releaseYear = m.optString("releaseInfo", m.optString("year"))
                    val g = m.optJSONArray("genres")
                    val names: MutableList<String> = ArrayList()
                    if (g != null) {
                        var j = 0
                        while (j < g.length() && names.size < 2) {
                            names.add(g.optString(j))
                            j++
                        }
                    }
                    val it = Item().apply {
                        this.id = id.hashCode()
                        type = kind
                        providerId = STREMIO_ID
                        title = m.optString("name")
                        overview = m.optString("description")
                        this.backdrop = backdrop
                        logo = m.optString("logo")
                        year = if (releaseYear.length >= 4) releaseYear.substring(0, 4) else ""
                        rating = m.optDouble("imdbRating", 0.0).toFloat()
                        genres = TextUtils.join(", ", names)
                        link = id
                    }
                    list.add(it)
                    i++
                }
            }
            sources.add(list)
        }
        return sources
    }

    @Throws(Exception::class)
    fun fetchTmdb(c: Context): List<MutableList<Item>> {
        val movieGenres = genres(c, "movie")
        val tvGenres = genres(c, "tv")
        val t = types(c)
        val kinds = if (t == "both") listOf("tv", "movie") else listOf(t)
        val provs = providers(c)
        val langs = languages(c)

        // One popular list per (service, kind), then interleave so every service gets a turn.
        val sources: MutableList<MutableList<Item>> = ArrayList()
        for (p in PROVIDERS) {
            if (!provs.contains(p.id.toString())) continue
            for (kind in kinds) {
                val q = StringBuilder("/discover/").append(kind)
                    .append("?watch_region=IN&with_watch_monetization_types=flatrate&sort_by=popularity.desc")
                    .append("&language=en-IN&include_adult=false&with_watch_providers=").append(p.id)
                if (langs.isNotEmpty()) {
                    q.append("&with_original_language=")
                        .append(URLEncoder.encode(TextUtils.join("|", langs), "UTF-8"))
                }
                val results = get(c, q.toString()).optJSONArray("results")
                val list: MutableList<Item> = ArrayList()
                if (results != null) {
                    var i = 0
                    while (i < results.length() && list.size < POOL) {
                        val r = results.getJSONObject(i)
                        val backdrop = r.optString("backdrop_path", "")
                        if (backdrop.isEmpty() || backdrop == "null") {
                            i++
                            continue
                        }
                        val date = r.optString(if (kind == "tv") "first_air_date" else "release_date", "")
                        val it = Item().apply {
                            id = r.getInt("id")
                            type = kind
                            providerId = p.id
                            title = r.optString(if (kind == "tv") "name" else "title")
                            overview = r.optString("overview")
                            this.backdrop = backdrop
                            year = if (date.length >= 4) date.substring(0, 4) else ""
                            rating = r.optDouble("vote_average", 0.0).toFloat()
                            genres = genreNames(
                                r.optJSONArray("genre_ids"),
                                if (kind == "tv") tvGenres else movieGenres
                            )
                        }
                        list.add(it)
                        i++
                    }
                }
                sources.add(list)
            }
        }
        return sources
    }

    /** Title-treatment logo for an item (English preferred), fetched once and cached in the list. */
    fun logoFor(c: Context, it: Item): String {
        val existingLogo = it.logo
        if (existingLogo != null) return existingLogo
        if (source(c) != SRC_TMDB) {
            it.logo = ""
            return ""
        }
        return try {
            val logos = get(c, "/${it.type}/${it.id}/images?include_image_language=en,hi,null")
                .optJSONArray("logos")
            var best = ""
            if (logos != null) {
                for (i in 0 until logos.length()) {
                    val l = logos.getJSONObject(i)
                    if (best.isEmpty() || "en" == l.optString("iso_639_1")) {
                        best = l.optString("file_path")
                        if ("en" == l.optString("iso_639_1")) break
                    }
                }
            }
            it.logo = best
            best
        } catch (_: Exception) {
            it.logo = ""
            ""
        }
    }

    fun logoFor(c: Context, item: Any?): String? {
        if (item !is Item) return null
        return logoFor(c, item)
    }

    fun genres(c: Context, kind: String): Map<Int, String> {
        val f = File(c.filesDir, "genres_$kind.json")
        return try {
            val o = if (f.exists()) {
                val raw = FileInputStream(f).use { String(readAll(it), StandardCharsets.UTF_8) }
                JSONObject(raw)
            } else {
                val fetched = get(c, "/genre/$kind/list?language=en")
                FileOutputStream(f).use { os ->
                    os.write(fetched.toString().toByteArray(StandardCharsets.UTF_8))
                }
                fetched
            }
            val m: MutableMap<Int, String> = LinkedHashMap()
            val g = o.optJSONArray("genres")
            if (g != null) {
                for (i in 0 until g.length()) {
                    val item = g.getJSONObject(i)
                    m[item.getInt("id")] = item.getString("name")
                }
            }
            m
        } catch (_: Exception) {
            LinkedHashMap()
        }
    }

    fun genreNames(ids: JSONArray?, names: Map<Int, String>): String {
        val out: MutableList<String> = ArrayList()
        if (ids != null) {
            var i = 0
            while (i < ids.length() && out.size < 2) {
                val n = names[ids.optInt(i)]
                if (n != null) {
                    out.add(
                        n.replace("Action & Adventure", "Action")
                            .replace("Sci-Fi & Fantasy", "Sci-Fi")
                    )
                }
                i++
            }
        }
        return TextUtils.join(" \u00b7 ", out)
    }

    /** TMDB GET. Accepts either a v4 read-access token (eyJ…) or a v3 API key. */
    @Throws(Exception::class)
    fun get(c: Context, path: String): JSONObject {
        val token = (prefs(c).getString(K_TOKEN, "") ?: "").trim()
        if (token.isEmpty()) throw IllegalStateException("No TMDB token")
        var url = "https://api.themoviedb.org/3$path"
        val bearer = token.startsWith("eyJ")
        if (!bearer) {
            url += (if (url.contains("?")) "&" else "?") + "api_key=" + URLEncoder.encode(token, "UTF-8")
        }
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 10000
        con.setRequestProperty("Accept", "application/json")
        if (bearer) con.setRequestProperty("Authorization", "Bearer $token")
        try {
            val code = con.responseCode
            if (code != 200) throw IllegalStateException("TMDB HTTP $code")
            val body = con.inputStream.use { input ->
                String(readAll(input), StandardCharsets.UTF_8)
            }
            return JSONObject(body)
        } finally {
            con.disconnect()
        }
    }

    private fun readAll(input: InputStream): ByteArray {
        val buffer = ByteArrayOutputStream()
        val data = ByteArray(4096)
        var count: Int
        while (input.read(data, 0, data.size).also { count = it } != -1) {
            buffer.write(data, 0, count)
        }
        return buffer.toByteArray()
    }

    // ------------------------------------------------------------------ images

    /** TMDB / TvProvider / Continue Watching image, cached on disk, decoded no larger than maxWidth. */
    fun image(c: Context, path: String?, size: String, maxWidth: Int): Bitmap? {
        if (path.isNullOrEmpty()) return null
        var resolvedPath = path
        if (resolvedPath.startsWith("file://")) {
            resolvedPath = Uri.parse(resolvedPath).path ?: ""
            if (resolvedPath.isEmpty()) return null
        }
        if (resolvedPath.startsWith("content://") || resolvedPath.startsWith("android.resource://")) {
            return try {
                val uri = Uri.parse(resolvedPath)
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                c.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, o)
                }
                o.inSampleSize = 1
                while (o.outWidth / (o.inSampleSize * 2) >= maxWidth && o.inSampleSize < 32) {
                    o.inSampleSize *= 2
                }
                o.inJustDecodeBounds = false
                c.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, o)
                }
            } catch (_: Exception) {
                null
            }
        }

        val urlString = if (resolvedPath.startsWith("/")) {
            if (File(resolvedPath).exists()) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(resolvedPath, o)
                o.inSampleSize = 1
                while (o.outWidth / (o.inSampleSize * 2) >= maxWidth && o.inSampleSize < 32) {
                    o.inSampleSize *= 2
                }
                o.inJustDecodeBounds = false
                return BitmapFactory.decodeFile(resolvedPath, o)
            } else {
                "https://image.tmdb.org/t/p/$size$resolvedPath"
            }
        } else {
            resolvedPath
        }

        if (!urlString.startsWith("http://") && !urlString.startsWith("https://")) {
            return null
        }

        val cacheName = "img_" + Math.abs(urlString.hashCode()) + ".img"
        val cacheFile = File(c.cacheDir, cacheName)
        if (cacheFile.exists() && cacheFile.length() > 0) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(cacheFile.absolutePath, o)
            o.inSampleSize = 1
            while (o.outWidth / (o.inSampleSize * 2) >= maxWidth && o.inSampleSize < 32) {
                o.inSampleSize *= 2
            }
            o.inJustDecodeBounds = false
            val bmp = BitmapFactory.decodeFile(cacheFile.absolutePath, o)
            if (bmp != null) return bmp
        }

        return try {
            val con = URL(urlString).openConnection() as HttpURLConnection
            con.connectTimeout = 8000
            con.readTimeout = 10000
            val bytes = con.inputStream.use { readAll(it) }
            con.disconnect()
            if (bytes.isNotEmpty()) {
                try {
                    FileOutputStream(cacheFile).use { os -> os.write(bytes) }
                } catch (_: Exception) {
                }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                o.inSampleSize = 1
                while (o.outWidth / (o.inSampleSize * 2) >= maxWidth && o.inSampleSize < 32) {
                    o.inSampleSize *= 2
                }
                o.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
