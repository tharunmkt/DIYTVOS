package com.example.diytvos

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import java.util.TimeZone

/**
 * Current weather and a 5-day forecast from free services that need no key: Open-Meteo,
 * MET Norway (Yr) and wttr.in. The chosen source is tried first and the others are fallbacks.
 * The location comes from the internet address (ipapi.co, ipwho.is, geojs.io) unless a city is
 * chosen in Settings. Every source is stored in one format, cached, and refreshed on a schedule
 * (every 15 minutes by default).
 */
@Suppress("unused", "UNUSED_PARAMETER")
object Weather {

    const val PREFS = "weather"
    const val K_ENABLED = "enabled"
    const val K_UNITS = "units"
    const val K_PLACE = "place"
    const val K_LAT = "lat"
    const val K_LON = "lon"
    const val K_MANUAL = "manual"
    const val K_SOURCE = "source"
    const val K_REFRESH = "refresh_min"
    const val K_CACHE = "cache2"
    const val K_CACHE_AT = "cache_at"
    const val K_CACHE_KEY = "cache_key"

    const val SRC_OPEN_METEO = "openmeteo"
    const val SRC_MET = "met"
    const val SRC_WTTR = "wttr"

    @JvmField val SOURCES = arrayOf(SRC_OPEN_METEO, SRC_MET, SRC_WTTR)
    @JvmField val REFRESH_CHOICES = intArrayOf(10, 15, 30, 60)
    const val UA = "tvOSLauncher/2.0 (Android TV launcher)"

    const val ICON_SUN = 0
    const val ICON_PARTLY = 1
    const val ICON_CLOUD = 2
    const val ICON_RAIN = 3
    const val ICON_SNOW = 4
    const val ICON_STORM = 5

    class Hour {
        @JvmField var time: Long = 0L
        @JvmField var temp: Int = 0
        @JvmField var code: Int = 0
        @JvmField var day: Boolean = true
        @JvmField var label: String = ""
    }

    class Day {
        @JvmField var date: String = ""
        @JvmField var label: String = ""
        @JvmField var code: Int = 0
        @JvmField var max: Int = 0
        @JvmField var min: Int = 0
        @JvmField var rain: Int = -1
    }

    class Data {
        @JvmField var place: String = ""
        @JvmField var source: String = SRC_OPEN_METEO
        @JvmField var windUnit: String = "km/h"
        @JvmField var fetchedAt: Long = 0L
        @JvmField var temp: Int = 0
        @JvmField var feels: Int = 0
        @JvmField var code: Int = 0
        @JvmField var humidity: Int = 0
        @JvmField var wind: Int = 0
        @JvmField var max: Int = 0
        @JvmField var min: Int = 0
        @JvmField var day: Boolean = true
        @JvmField val hours: MutableList<Hour> = ArrayList()
        @JvmField val days: MutableList<Day> = ArrayList()

        @Throws(Exception::class)
        fun toJson(): JSONObject {
            val j = JSONObject()
            j.put("place", place)
                .put("source", source)
                .put("windUnit", windUnit)
                .put("fetchedAt", fetchedAt)
                .put("temp", temp)
                .put("feels", feels)
                .put("code", code)
                .put("humidity", humidity)
                .put("wind", wind)
                .put("day", day)
            val h = JSONArray()
            for (x in hours) {
                h.put(JSONObject().put("t", x.time).put("temp", x.temp).put("code", x.code).put("day", x.day))
            }
            val d = JSONArray()
            for (x in days) {
                d.put(JSONObject().put("date", x.date).put("code", x.code).put("max", x.max).put("min", x.min).put("rain", x.rain))
            }
            return j.put("hours", h).put("days", d)
        }

        companion object {
            @JvmStatic
            @Throws(Exception::class)
            fun fromJson(j: JSONObject): Data {
                val d = Data()
                d.place = j.optString("place")
                d.source = j.optString("source", SRC_OPEN_METEO)
                d.windUnit = j.optString("windUnit", "km/h")
                d.fetchedAt = j.optLong("fetchedAt")
                d.temp = j.getInt("temp")
                d.feels = j.optInt("feels", d.temp)
                d.code = j.getInt("code")
                d.humidity = j.optInt("humidity")
                d.wind = j.optInt("wind")
                d.day = j.optBoolean("day", true)
                val h = j.getJSONArray("hours")
                for (i in 0 until h.length()) {
                    val o = h.getJSONObject(i)
                    val x = Hour()
                    x.time = o.getLong("t")
                    x.temp = o.getInt("temp")
                    x.code = o.getInt("code")
                    x.day = o.optBoolean("day", true)
                    d.hours.add(x)
                }
                val a = j.getJSONArray("days")
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val x = Day()
                    x.date = o.getString("date")
                    x.code = o.getInt("code")
                    x.max = o.getInt("max")
                    x.min = o.getInt("min")
                    x.rain = o.optInt("rain", -1)
                    d.days.add(x)
                }
                return d
            }
        }
    }

    class Place {
        @JvmField var name: String = ""
        @JvmField var detail: String = ""
        @JvmField var lat: Double = 0.0
        @JvmField var lon: Double = 0.0
    }

    class WeatherIconView @JvmOverloads constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0
    ) : View(context, attrs, defStyleAttr) {
        private var type: Int = ICON_PARTLY
        private val p: Paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun setType(t: Int) {
            this.type = t
            invalidate()
        }

        override fun onDraw(cv: Canvas) {
            super.onDraw(cv)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = Math.min(w, h) * 0.28f
            p.style = Paint.Style.FILL
            if (type == ICON_SUN) {
                p.color = -0x3400
                cv.drawCircle(cx, cy, r * 1.15f, p)
            } else if (type == ICON_PARTLY) {
                p.color = -0x3400
                cv.drawCircle(cx - r * 0.35f, cy - r * 0.25f, r * 0.85f, p)
                p.color = -0x1a1815
                cv.drawRoundRect(cx - r * 0.9f, cy - r * 0.1f, cx + r * 1.1f, cy + r * 0.85f, r * 0.5f, r * 0.5f, p)
            } else {
                p.color = if (type == ICON_STORM) -0x635c54 else -0x1a1815
                cv.drawRoundRect(cx - r * 1.05f, cy - r * 0.45f, cx + r * 1.05f, cy + r * 0.45f, r * 0.5f, r * 0.5f, p)
                cv.drawCircle(cx - r * 0.3f, cy - r * 0.35f, r * 0.55f, p)
                cv.drawCircle(cx + r * 0.3f, cy - r * 0.25f, r * 0.45f, p)
                if (type == ICON_RAIN || type == ICON_STORM) {
                    p.color = if (type == ICON_STORM) -0x440dc else -0xc74208
                    p.strokeWidth = Math.max(2f, r * 0.18f)
                    cv.drawLine(cx - r * 0.4f, cy + r * 0.55f, cx - r * 0.55f, cy + r * 1.0f, p)
                    cv.drawLine(cx + r * 0.1f, cy + r * 0.55f, cx - r * 0.05f, cy + r * 1.0f, p)
                    cv.drawLine(cx + r * 0.6f, cy + r * 0.55f, cx + r * 0.45f, cy + r * 1.0f, p)
                } else if (type == ICON_SNOW) {
                    p.color = -0x1
                    cv.drawCircle(cx - r * 0.4f, cy + r * 0.78f, r * 0.15f, p)
                    cv.drawCircle(cx + r * 0.1f, cy + r * 0.82f, r * 0.15f, p)
                    cv.drawCircle(cx + r * 0.6f, cy + r * 0.78f, r * 0.15f, p)
                }
            }
        }
    }

    @JvmStatic
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @JvmStatic
    fun enabled(c: Context): Boolean = prefs(c).getBoolean(K_ENABLED, true)

    @JvmStatic
    fun units(c: Context): String {
        val u = prefs(c).getString(K_UNITS, "c")
        if (u == "c" || u == "f") return u
        val cc = Locale.getDefault().country
        return if (cc == "US" || cc == "LR" || cc == "MM") "f" else "c"
    }

    @JvmStatic
    fun manual(c: Context): Boolean = prefs(c).getBoolean(K_MANUAL, false)

    @JvmStatic
    fun place(c: Context): String = prefs(c).getString(K_PLACE, "") ?: ""

    @JvmStatic
    fun source(c: Context): String = prefs(c).getString(K_SOURCE, SRC_OPEN_METEO) ?: SRC_OPEN_METEO

    @JvmStatic
    fun sourceName(s: String): String = when (s) {
        SRC_MET -> "MET Norway"
        SRC_WTTR -> "wttr.in"
        else -> "Open-Meteo"
    }

    @JvmStatic
    fun refreshMinutes(c: Context): Int = prefs(c).getInt(K_REFRESH, 15)

    @JvmStatic
    fun changed(c: Context) {
        prefs(c).edit()
            .remove(K_CACHE_AT)
            .remove(K_CACHE)
            .remove(K_CACHE_KEY)
            .apply()
    }

    @JvmStatic
    fun cached(c: Context): Data? {
        val raw = prefs(c).getString(K_CACHE, null) ?: return null
        return try {
            present(c, Data.fromJson(JSONObject(raw)))
        } catch (_: Exception) {
            null
        }
    }

    private fun present(c: Context, src: Data): Data {
        val d = Data.fromJson(src.toJson())
        d.hours.clear()
        d.days.clear()
        val hourStart = localHourStart()
        val hourFmtPattern = if (DateFormat.is24HourFormat(c)) "HH" else "h a"
        val locale = I18n.locale(c)
        val hourFmt = SimpleDateFormat(hourFmtPattern, locale)
        for (h in src.hours) {
            if (h.time < hourStart || d.hours.size >= 6) continue
            if (d.hours.isEmpty()) {
                h.label = "Now"
                h.temp = d.temp
                h.code = d.code
                h.day = d.day
            } else {
                h.label = hourFmt.format(Date(h.time)).replace(" ", "").uppercase(locale)
            }
            d.hours.add(h)
        }
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val ymd = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayFmt = SimpleDateFormat("EEE", locale)
        for (x in src.days) {
            if (x.date < today || d.days.size >= 5) continue
            val parsedDate = ymd.parse(x.date)
            x.label = if (d.days.isEmpty()) {
                I18n.resourceString(c, R.string.text_today)
            } else if (parsedDate != null) {
                dayFmt.format(parsedDate)
            } else {
                x.date
            }
            d.days.add(x)
        }
        if (d.days.isNotEmpty()) {
            d.max = Math.max(d.days[0].max, d.temp)
            d.min = Math.min(d.days[0].min, d.temp)
        } else {
            d.max = d.temp
            d.min = d.temp
        }
        return d
    }

    @JvmStatic
    fun stale(c: Context): Boolean {
        val p = prefs(c)
        val cacheAt = p.getLong(K_CACHE_AT, 0L)
        val refreshMs = refreshMinutes(c) * 60000L
        return System.currentTimeMillis() - cacheAt > refreshMs || key(c) != p.getString(K_CACHE_KEY, "")
    }

    private fun key(c: Context): String {
        val autoOrManual = if (manual(c)) {
            "|${prefs(c).getFloat(K_LAT, 0f)},${prefs(c).getFloat(K_LON, 0f)}"
        } else {
            "|auto"
        }
        return "${units(c)}|${source(c)}$autoOrManual"
    }

    @Volatile
    private var busy: Boolean = false

    @JvmStatic
    @JvmOverloads
    fun refresh(ctx: Context, force: Boolean = false, done: Runnable? = null) {
        val c = ctx.applicationContext
        if (!enabled(c) || busy || (!force && !stale(c))) return
        busy = true
        val main = Handler(Looper.getMainLooper())
        Thread {
            try {
                val p = prefs(c)
                val lat: Double
                val lon: Double
                var place: String
                if (manual(c)) {
                    lat = p.getFloat(K_LAT, 0f).toDouble()
                    lon = p.getFloat(K_LON, 0f).toDouble()
                    place = p.getString(K_PLACE, "") ?: ""
                } else {
                    val ll = DoubleArray(2)
                    place = locate(ll)
                    lat = ll[0]
                    lon = ll[1]
                }
                val f = units(c) == "f"
                val order = mutableListOf<String>()
                order.add(source(c))
                for (s in SOURCES) {
                    if (!order.contains(s)) order.add(s)
                }
                var d: Data? = null
                for (s in order) {
                    try {
                        d = when (s) {
                            SRC_MET -> fetchMet(lat, lon, f)
                            SRC_WTTR -> fetchWttr(lat, lon, f)
                            else -> fetchOpenMeteo(lat, lon, f)
                        }
                        d.source = s
                        break
                    } catch (_: Exception) {
                    }
                }
                if (d != null) {
                    if (place.isNotEmpty() || d.place.isEmpty()) d.place = place
                    d.fetchedAt = System.currentTimeMillis()
                    p.edit()
                        .putString(K_CACHE, d.toJson().toString())
                        .putString(K_PLACE, d.place)
                        .putLong(K_CACHE_AT, d.fetchedAt)
                        .putString(K_CACHE_KEY, key(c))
                        .apply()
                }
            } catch (_: Exception) {
            }
            main.post {
                busy = false
                done?.run()
            }
        }.start()
    }

    private fun fetchOpenMeteo(lat: Double, lon: Double, f: Boolean): Data {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,weather_code,is_day,relative_humidity_2m,wind_speed_10m" +
                "&hourly=temperature_2m,weather_code,is_day" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=6&forecast_hours=24" +
                (if (f) "&temperature_unit=fahrenheit&wind_speed_unit=mph" else "")
        val j = JSONObject(get(url))
        val d = Data()
        d.windUnit = if (f) "mph" else "km/h"
        val cur = j.getJSONObject("current")
        d.temp = round(cur.getDouble("temperature_2m"))
        d.feels = round(cur.getDouble("apparent_temperature"))
        d.code = cur.getInt("weather_code")
        d.day = cur.optInt("is_day", 1) == 1
        d.humidity = cur.optInt("relative_humidity_2m")
        d.wind = round(cur.optDouble("wind_speed_10m", 0.0))

        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone(j.optString("timezone", "UTC"))
        }
        val h = j.getJSONObject("hourly")
        val ht = h.getJSONArray("time")
        for (i in 0 until ht.length()) {
            val x = Hour()
            val parsed = iso.parse(ht.getString(i))
            if (parsed != null) x.time = parsed.time
            x.temp = round(h.getJSONArray("temperature_2m").getDouble(i))
            x.code = h.getJSONArray("weather_code").getInt(i)
            x.day = h.getJSONArray("is_day").getInt(i) == 1
            d.hours.add(x)
        }
        val dl = j.getJSONObject("daily")
        val dt = dl.getJSONArray("time")
        val rain = dl.optJSONArray("precipitation_probability_max")
        for (i in 0 until dt.length()) {
            val x = Day()
            x.date = dt.getString(i)
            x.code = dl.getJSONArray("weather_code").getInt(i)
            x.max = round(dl.getJSONArray("temperature_2m_max").getDouble(i))
            x.min = round(dl.getJSONArray("temperature_2m_min").getDouble(i))
            x.rain = if (rain == null || rain.isNull(i)) -1 else rain.getInt(i)
            d.days.add(x)
        }
        return d
    }

    private fun fetchMet(lat: Double, lon: Double, f: Boolean): Data {
        val url = String.format(
            Locale.US,
            "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f",
            lat, lon
        )
        val j = JSONObject(get(url))
        val ts = j.getJSONObject("properties").getJSONArray("timeseries")
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val ymd = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val d = Data()
        d.windUnit = if (f) "mph" else "km/h"
        val now = System.currentTimeMillis()
        val days = LinkedHashMap<String, Day>()
        val noonGap = LinkedHashMap<String, Long>()
        var first = true

        for (i in 0 until ts.length()) {
            val e = ts.getJSONObject(i)
            val parsedTime = iso.parse(e.getString("time")) ?: continue
            val t = parsedTime.time
            val data = e.getJSONObject("data")
            val inst = data.getJSONObject("instant").getJSONObject("details")
            val c = inst.getDouble("air_temperature")
            var sym = symbol(data, "next_1_hours")
            if (sym == null) sym = symbol(data, "next_6_hours")
            if (first && t <= now + 3600000L) {
                val ws = inst.optDouble("wind_speed", 0.0)
                val rh = inst.optDouble("relative_humidity", 50.0)
                d.temp = temp(c, f)
                d.feels = temp(apparent(c, rh, ws), f)
                d.humidity = Math.round(rh).toInt()
                d.wind = Math.round(if (f) ws * 2.237 else ws * 3.6).toInt()
                d.code = metCode(sym)
                d.day = sym == null || !sym.contains("night")
                first = false
            }
            if (t >= now - 3600000L && t <= now + 24 * 3600000L && data.has("next_1_hours")) {
                val x = Hour()
                x.time = t
                x.temp = temp(c, f)
                x.code = metCode(sym)
                x.day = sym == null || !sym.contains("night")
                d.hours.add(x)
            }
            val date = ymd.format(Date(t))
            var day = days[date]
            if (day == null) {
                day = Day()
                day.date = date
                day.max = Int.MIN_VALUE
                day.min = Int.MAX_VALUE
                day.code = 3
                days[date] = day
            }
            day.max = Math.max(day.max, temp(c, f))
            day.min = Math.min(day.min, temp(c, f))
            val cal = Calendar.getInstance().apply { timeInMillis = t }
            val gap = Math.abs(cal.get(Calendar.HOUR_OF_DAY) - 12).toLong()
            val best = noonGap[date]
            var daySym = symbol(data, "next_6_hours")
            if (daySym == null) daySym = sym
            if (daySym != null && (best == null || gap < best)) {
                noonGap[date] = gap
                day.code = metCode(daySym)
            }
        }
        if (first) throw Exception("No current data")
        d.days.addAll(days.values)
        return d
    }

    private fun fetchWttr(lat: Double, lon: Double, f: Boolean): Data {
        val url = String.format(Locale.US, "https://wttr.in/%.4f,%.4f?format=j1", lat, lon)
        val j = JSONObject(get(url))
        val cur = j.getJSONArray("current_condition").getJSONObject(0)
        val d = Data()
        d.windUnit = if (f) "mph" else "km/h"
        d.temp = cur.getInt(if (f) "temp_F" else "temp_C")
        d.feels = cur.optInt(if (f) "FeelsLikeF" else "FeelsLikeC", d.temp)
        d.humidity = cur.optInt("humidity")
        d.wind = cur.optInt(if (f) "windspeedMiles" else "windspeedKmph")
        d.code = wwoCode(cur.optInt("weatherCode", 116))
        val hourNow = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        d.day = hourNow in 6..17
        try {
            d.place = j.getJSONArray("nearest_area").getJSONObject(0).getJSONArray("areaName").getJSONObject(0).getString("value")
        } catch (_: Exception) {
        }
        val local = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US)
        val w = j.getJSONArray("weather")
        for (i in 0 until w.length()) {
            val o = w.getJSONObject(i)
            val x = Day()
            x.date = o.getString("date")
            x.max = o.getInt(if (f) "maxtempF" else "maxtempC")
            x.min = o.getInt(if (f) "mintempF" else "mintempC")
            val hr = o.getJSONArray("hourly")
            x.code = 3
            x.rain = 0
            for (k in 0 until hr.length()) {
                val h = hr.getJSONObject(k)
                val hhmm = h.getInt("time")
                val code = wwoCode(h.optInt("weatherCode", 116))
                if (hhmm == 1200) x.code = code
                x.rain = Math.max(x.rain, h.optInt("chanceofrain", 0))
                val hour = Hour()
                val parsed = local.parse("${x.date} ${String.format(Locale.US, "%04d", hhmm)}")
                if (parsed != null) hour.time = parsed.time
                hour.temp = h.getInt(if (f) "tempF" else "tempC")
                hour.code = code
                hour.day = hhmm in 600..1799
                d.hours.add(hour)
            }
            d.days.add(x)
        }
        val now = System.currentTimeMillis()
        val keep = mutableListOf<Hour>()
        for (h in d.hours) {
            if (h.time + 3 * 3600000L > now) keep.add(h)
        }
        if (keep.isNotEmpty()) {
            keep[0].time = Math.max(keep[0].time, localHourStart())
        }
        d.hours.clear()
        d.hours.addAll(keep)
        return d
    }

    private fun symbol(data: JSONObject, period: String): String? {
        val p = data.optJSONObject(period) ?: return null
        val summary = p.optJSONObject("summary") ?: return null
        return if (summary.has("symbol_code")) summary.optString("symbol_code") else null
    }

    @JvmStatic
    fun metCode(sym: String?): Int {
        if (sym == null) return 3
        val s = sym.replace("_day", "").replace("_night", "").replace("_polartwilight", "")
        if (s.contains("thunder")) return 95
        if (s.contains("snow")) return if (s.startsWith("heavy")) 75 else if (s.startsWith("light")) 71 else 73
        if (s.contains("sleet")) return 66
        if (s.contains("rain")) {
            if (s.contains("showers")) return if (s.startsWith("heavy")) 82 else 80
            return if (s.startsWith("heavy")) 65 else if (s.startsWith("light")) 61 else 63
        }
        return when (s) {
            "clearsky" -> 0
            "fair" -> 1
            "partlycloudy" -> 2
            "fog" -> 45
            else -> 3
        }
    }

    @JvmStatic
    fun wwoCode(c: Int): Int {
        return when (c) {
            113 -> 0
            116 -> 2
            143, 248, 260 -> 45
            176, 263, 266, 293, 296, 353 -> 61
            299, 302, 356 -> 63
            305, 308, 359 -> 65
            179, 227, 323, 326, 368 -> 71
            329, 332, 335, 371 -> 73
            230, 338, 392, 395 -> 75
            182, 185, 281, 284, 311, 314, 317, 320, 350, 362, 365, 374, 377 -> 66
            200, 386, 389 -> 95
            else -> 3
        }
    }

    private fun apparent(t: Double, rh: Double, ws: Double): Double {
        val e = rh / 100.0 * 6.105 * Math.exp(17.27 * t / (237.7 + t))
        return t + 0.33 * e - 0.70 * ws - 4.00
    }

    private fun localHourStart(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun temp(celsius: Double, f: Boolean): Int {
        return round(if (f) celsius * 9.0 / 5.0 + 32.0 else celsius)
    }

    private fun round(v: Double): Int {
        return Math.round(v).toInt()
    }

    private fun locate(out: DoubleArray): String {
        val services = arrayOf("https://ipapi.co/json/", "https://ipwho.is/", "https://get.geojs.io/v1/ip/geo.json")
        var last: Exception? = null
        for (url in services) {
            try {
                val j = JSONObject(get(url))
                if (!j.has("latitude") || j.optBoolean("error") || !j.optBoolean("success", true)) continue
                out[0] = j.getString("latitude").toDouble()
                out[1] = j.getString("longitude").toDouble()
                return j.optString("city", "")
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: Exception("No location")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun search(q: String): List<Place> {
        val j = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=8&language=en&name=" + URLEncoder.encode(q.trim(), "UTF-8")))
        val out = mutableListOf<Place>()
        val a = j.optJSONArray("results") ?: return out
        for (i in 0 until a.length()) {
            val r = a.getJSONObject(i)
            val pl = Place()
            pl.name = r.optString("name")
            val d = StringBuilder()
            for (k in arrayOf("admin1", "country")) {
                val v = r.optString(k, "")
                if (v.isNotEmpty()) {
                    if (d.isNotEmpty()) d.append(", ")
                    d.append(v)
                }
            }
            pl.detail = d.toString()
            pl.lat = r.getDouble("latitude")
            pl.lon = r.getDouble("longitude")
            out.add(pl)
        }
        return out
    }

    @JvmStatic
    fun setPlace(c: Context, pl: Place?) {
        val e = prefs(c).edit()
        if (pl == null) {
            e.putBoolean(K_MANUAL, false)
        } else {
            e.putBoolean(K_MANUAL, true)
                .putString(K_PLACE, pl.name)
                .putFloat(K_LAT, pl.lat.toFloat())
                .putFloat(K_LON, pl.lon.toFloat())
        }
        e.remove(K_CACHE_AT).apply()
        if (HomeDashboard.isPrayerLocationAuto(c)) {
            HomeDashboard.invalidatePrayerCache(c)
            if (HomeDashboard.isEnabled(c) && HomeDashboard.isWidgetPrayerEnabled(c)) {
                HomeDashboard.fetchPrayerTimes(c, true, null)
            }
        }
    }

    @JvmStatic
    fun describe(c: Context, code: Int, day: Boolean): String {
        return when (code) {
            0 -> if (day) "Sunny" else "Clear"
            1 -> if (day) "Mostly Sunny" else "Mostly Clear"
            2 -> "Partly Cloudy"
            3 -> "Cloudy"
            45, 48 -> "Foggy"
            51, 53, 55, 56, 57 -> "Drizzle"
            61, 63, 80, 81 -> "Rain"
            65, 82 -> "Heavy Rain"
            66, 67 -> "Sleet"
            71, 73, 75, 77, 85, 86 -> "Snow"
            95, 96, 99 -> "Thunderstorms"
            else -> ""
        }
    }

    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 10000
        con.setRequestProperty("User-Agent", UA)
        try {
            con.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val b = ByteArray(8192)
                var n: Int
                while (input.read(b).also { n = it } > 0) {
                    out.write(b, 0, n)
                }
                return out.toString("UTF-8")
            }
        } finally {
            con.disconnect()
        }
    }

    @JvmStatic
    fun iconType(code: Int): Int {
        return when (code) {
            0, 1 -> ICON_SUN
            2 -> ICON_PARTLY
            3, 45, 48 -> ICON_CLOUD
            51, 53, 55, 56, 57, 61, 63, 65, 80, 81, 82 -> ICON_RAIN
            66, 67, 71, 73, 75, 77, 85, 86 -> ICON_SNOW
            95, 96, 99 -> ICON_STORM
            else -> ICON_PARTLY
        }
    }

    @JvmStatic
    fun formatTemp(c: Context, temp: Int): String = "$temp°"

    @JvmStatic
    fun codeText(c: Context, code: Int): String = describe(c, code, true)
}
