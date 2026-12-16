package com.example.diytvos

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * News for the top shelf from Indian newsrooms' RSS feeds, which carry a large image per story
 * (free, no key): India, Local (the city from the internet address or the city chosen for
 * weather) and World stories mixed together. Each story becomes a carousel item — headline, summary, image,
 * section, source and age (no button: stories are read on the shelf).
 */
internal object News {
    const val K_SOURCES = "news_sources"
    const val INDIA = "india"
    const val LOCAL = "local"
    const val WORLD = "world"
    val SECTIONS = arrayOf(INDIA, LOCAL, WORLD)

    /** A newsroom and its feed for each section ({city} is the local city's slug; null = none). */
    internal class Source(
        val id: String,
        val name: String,
        val india: String,
        val world: String,
        val local: String?
    )

    val SOURCES: MutableList<Source> = ArrayList()

    /** Times of India city feed ids (each checked against the feed's own title). */
    val TOI_CITIES: MutableMap<String, String> = HashMap()

    const val K_REFRESH = "news_refresh_min"
    val REFRESH_CHOICES = intArrayOf(15, 30, 60)

    private val IMG_SRC_PATTERN: Pattern = Pattern.compile("<img[^>]+src=\"([^\"]+)\"")
    private val TOI_IMG_PATTERN: Pattern = Pattern.compile("toiimg\\.com/photo/msid-(\\d+)")
    private val LANDSCAPE_PATTERN: Regex = Regex("/LANDSCAPE_\\d+/")
    private val TAG_PATTERN: Regex = Regex("(?s)<[^>]*>")
    private val WHITESPACE_PATTERN: Regex = Regex("\\s+")

    private val DATE_FORMATS = arrayOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"
    )

    init {
        val ids = arrayOf(
            arrayOf("delhi", "-2128839596"),
            arrayOf("mumbai", "-2128838597"),
            arrayOf("bengaluru", "-2128833038"),
            arrayOf("chennai", "2950623"),
            arrayOf("kolkata", "-2128830821"),
            arrayOf("hyderabad", "-2128816011"),
            arrayOf("pune", "-2128821991"),
            arrayOf("ahmedabad", "-2128821153"),
            arrayOf("lucknow", "-2128819658"),
            arrayOf("chandigarh", "-2128816762"),
            arrayOf("jaipur", "3012544"),
            arrayOf("patna", "-2128817995"),
            arrayOf("noida", "8021716"),
            arrayOf("gurugram", "6547154"),
            arrayOf("nagpur", "442002"),
            arrayOf("thiruvananthapuram", "878156304")
        )
        for (e in ids) {
            TOI_CITIES[e[0]] = e[1]
        }

        SOURCES.add(
            Source(
                "toi",
                "Times of India",
                "https://timesofindia.indiatimes.com/rssfeeds/-2128936835.cms",
                "https://timesofindia.indiatimes.com/rssfeeds/296589292.cms",
                "https://timesofindia.indiatimes.com/rssfeeds/{toi}.cms"
            )
        )
        SOURCES.add(
            Source(
                "ht",
                "Hindustan Times",
                "https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml",
                "https://www.hindustantimes.com/feeds/rss/world-news/rssfeed.xml",
                "https://www.hindustantimes.com/feeds/rss/cities/{ht}-news/rssfeed.xml"
            )
        )
        SOURCES.add(
            Source(
                "ie",
                "The Indian Express",
                "https://indianexpress.com/section/india/feed/",
                "https://indianexpress.com/section/world/feed/",
                "https://indianexpress.com/section/cities/{ie}/feed/"
            )
        )
        SOURCES.add(
            Source(
                "indiatoday",
                "India Today",
                "https://www.indiatoday.in/rss/1206578",
                "https://www.indiatoday.in/rss/1206577",
                null
            )
        )
        SOURCES.add(
            Source(
                "news18",
                "News18",
                "https://www.news18.com/commonfeeds/v1/eng/rss/india.xml",
                "https://www.news18.com/commonfeeds/v1/eng/rss/world.xml",
                null
            )
        )
        SOURCES.add(
            Source(
                "ndtv",
                "NDTV",
                "https://feeds.feedburner.com/ndtvnews-india-news",
                "https://feeds.feedburner.com/ndtvnews-world-news",
                null
            )
        )
        SOURCES.add(
            Source(
                "hindu",
                "The Hindu",
                "https://www.thehindu.com/news/national/feeder/default.rss",
                "https://www.thehindu.com/news/international/feeder/default.rss",
                null
            )
        )
    }

    /** The local city for news: the weather location (from the internet address or chosen). */
    fun city(c: Context): String = Weather.place(c) ?: ""

    /** City slugs as each newsroom spells them in its URLs. */
    private fun slug(city: String, indianExpress: Boolean): String {
        var s = city.lowercase(Locale.ROOT).trim()
            .replace(Regex("[^a-z ]"), "")
            .replace(' ', '-')
        if (s == "new-delhi") s = "delhi"
        return if (indianExpress) {
            when (s) {
                "bengaluru" -> "bangalore"
                "gurugram" -> "gurgaon"
                "mysuru" -> "mysore"
                "thiruvananthapuram" -> "thiruvananthapuram"
                else -> s
            }
        } else {
            when (s) {
                "bangalore" -> "bengaluru"
                "gurgaon" -> "gurugram"
                "bombay" -> "mumbai"
                else -> s
            }
        }
    }

    /** Minutes between news updates (30 by default). */
    fun refreshMinutes(c: Context): Int = Suggestions.prefs(c).getInt(K_REFRESH, 30)

    fun sources(c: Context): MutableSet<String> {
        val def: Set<String> = HashSet(listOf("toi", "ht", "ie", "indiatoday", "news18"))
        return HashSet(Suggestions.prefs(c).getStringSet(K_SOURCES, def) ?: emptySet())
    }

    fun setSources(c: Context, ids: Set<String>) {
        val p: SharedPreferences = Suggestions.prefs(c)
        p.edit().putStringSet(K_SOURCES, ids).apply()
    }

    /** Latest stories: India, local and world mixed together, alternating between newsrooms. Blocking. */
    fun fetch(c: Context, max: Int): List<Suggestions.Item> {
        val lists: MutableList<List<Suggestions.Item>> = ArrayList()
        val chosen = sources(c)
        val city = city(c)
        for (sec in SECTIONS) {
            if (sec == LOCAL && city.isEmpty()) continue
            for (s in SOURCES) {
                if (s.id !in chosen) continue
                var url: String? = when (sec) {
                    INDIA -> s.india
                    WORLD -> s.world
                    else -> s.local
                }
                if (url == null) continue
                if ("{toi}" in url) {
                    val id = TOI_CITIES[slug(city, false)] ?: continue
                    url = url.replace("{toi}", id)
                }
                url = url.replace("{ie}", slug(city, true))
                    .replace("{ht}", slug(city, false))
                val label = when (sec) {
                    LOCAL -> city
                    WORLD -> "World"
                    else -> "India"
                }
                try {
                    val maxAge = (if (sec == LOCAL) 7 else 2) * 86_400_000L // city news moves slower
                    val l = read(url, "$label  \u00b7  ${s.name}", maxAge)
                    if (l.isNotEmpty()) lists.add(l)
                } catch (e: Exception) {
                    // skip a feed that can't be reached (or a city without its own feed)
                    Log.w("TvHome", "news feed $url: $e")
                }
            }
        }
        val out: MutableList<Suggestions.Item> = ArrayList()
        val seen: MutableSet<String> = HashSet()
        var round = 0
        while (out.size < max) {
            var any = false
            for (l in lists) {
                if (round < l.size) {
                    any = true
                    val it = l[round]
                    val title = it.title ?: ""
                    if (out.size < max && seen.add(title.lowercase(Locale.ROOT))) {
                        out.add(it)
                    }
                }
            }
            if (!any) break
            round++
        }
        return out
    }

    @Throws(Exception::class)
    private fun read(url: String, label: String, maxAge: Long): List<Suggestions.Item> {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 12000
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV) tvOSLauncher")
        val out: MutableList<Suggestions.Item> = ArrayList()
        try {
            con.inputStream.use { input ->
                val x = XmlPullParserFactory.newInstance().newPullParser()
                x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                x.setInput(input, null)
                var cur: Suggestions.Item? = null
                var tag: String? = null
                var rawDesc = ""
                var seenItems = 0
                var ev = x.eventType
                while (ev != XmlPullParser.END_DOCUMENT && out.size < 30 && seenItems < 80) {
                    when (ev) {
                        XmlPullParser.START_TAG -> {
                            tag = x.name
                            if (tag == "item") {
                                seenItems++
                                cur = Suggestions.Item().apply {
                                    type = "news"
                                    title = ""
                                    overview = ""
                                    backdrop = ""
                                    year = ""
                                    genres = label
                                }
                                rawDesc = ""
                            } else if (cur != null && (tag == "media:content" || tag == "media:thumbnail" || tag == "enclosure")) {
                                val u = x.getAttributeValue(null, "url")
                                val type = x.getAttributeValue(null, "type")
                                if (u != null && (type == null || type.startsWith("image")) && (cur.backdrop ?: "").isEmpty()) {
                                    cur.backdrop = bigger(u)
                                }
                            }
                        }

                        XmlPullParser.TEXT -> {
                            val item = cur
                            val currentTag = tag
                            if (item != null && currentTag != null) {
                                val t = x.text ?: ""
                                when (currentTag) {
                                    "title" -> item.title = (item.title ?: "") + t
                                    "link" -> item.link += t.trim()
                                    "description" -> {
                                        item.overview = (item.overview ?: "") + t
                                        rawDesc += t
                                    }
                                    "pubDate" -> item.published = parseDate(t.trim()).toString()
                                }
                            }
                        }

                        XmlPullParser.END_TAG -> {
                            if (x.name == "item" && cur != null) {
                                val item = cur
                                item.title = clean(item.title ?: "")
                                item.overview = clean(item.overview ?: "")
                                if ((item.backdrop ?: "").isEmpty()) { // some feeds (India Today) put the image in the summary
                                    val m = IMG_SRC_PATTERN.matcher(rawDesc)
                                    val imgUrl = if (m.find()) m.group(1) else null
                                    if (imgUrl != null) {
                                        item.backdrop = bigger(imgUrl.replace("&amp;", "&"))
                                    }
                                }
                                val pubTime = item.published.toLongOrNull() ?: 0L
                                val fresh = pubTime == 0L || (System.currentTimeMillis() - pubTime) < maxAge
                                if (!item.title.isNullOrEmpty() && !item.backdrop.isNullOrEmpty() && fresh) {
                                    out.add(item)
                                }
                                cur = null
                            }
                            tag = null
                        }
                    }
                    ev = x.next()
                }
            }
        } finally {
            con.disconnect()
        }
        out.sortWith { a, b -> (b.published.toLongOrNull() ?: 0L).compareTo(a.published.toLongOrNull() ?: 0L) } // newest first
        return if (out.size > 8) ArrayList(out.subList(0, 8)) else out
    }

    /** Ask for a larger rendition where the newsroom's image URLs allow it. */
    private fun bigger(u: String): String {
        val toi = TOI_IMG_PATTERN.matcher(u)
        val msid = if (toi.find()) toi.group(1) else null
        if (msid != null) {
            return "https://static.toiimg.com/thumb/msid-$msid,width-1280,height-720,resizemode-4/photo.jpg"
        }
        return LANDSCAPE_PATTERN.replace(u, "/LANDSCAPE_1200/")
    }

    /** Strip tags and entities; keep one short paragraph. */
    fun clean(s: String): String {
        val t = WHITESPACE_PATTERN.replace(
            TAG_PATTERN.replace(s, " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">"),
            " "
        ).trim()
        return if (t.length > 260) "${t.substring(0, 257).trim()}\u2026" else t
    }

    /** RSS dates: RFC 822 ("Thu, 22 Oct 2026 13:33:54 +0530") or ISO 8601 (Times of India). */
    fun parseDate(pub: String): Long {
        for (f in DATE_FORMATS) {
            try {
                val parsed: Date? = SimpleDateFormat(f, Locale.US).parse(pub)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
                // try the next format
            }
        }
        return 0L
    }

    /** "Just now", "5 min ago", "3 h ago", "Yesterday" — worked out when shown, so it never goes stale. */
    @JvmStatic
    fun age(c: Context, date: String?): String {
        val published = date?.toLongOrNull() ?: return ""
        return age(c, published)
    }

    /** "Just now", "5 min ago", "3 h ago", "Yesterday" — worked out when shown, so it never goes stale. */
    @JvmStatic
    fun age(c: Context, published: Long): String {
        if (published <= 0L) return ""
        val min = (System.currentTimeMillis() - published) / 60_000L
        if (min < 1L) return I18n.resourceString(c, R.string.news_age_now)
        if (min < 60L) return I18n.resourceString(c, R.string.news_age_minutes, min)
        if (min < 24L * 60L) return I18n.resourceString(c, R.string.news_age_hours, min / 60L)
        if (min < 48L * 60L) return I18n.resourceString(c, R.string.news_age_yesterday)
        val days = min / 1440L
        return I18n.resourceQuantityString(
            c,
            R.plurals.news_age_days,
            days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            days
        )
    }
}
