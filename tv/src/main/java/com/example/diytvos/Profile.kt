package com.example.diytvos

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Launcher profiles (like Apple TV's "Who's watching?"). Each profile keeps its own home layout
 * (order, hidden apps), background, top-shelf tab and Continue Watching list. No lock.
 * The first profile ("p1") uses the original storage, so nothing is lost when profiles are added.
 */
internal object Profiles {
    /** At most three profiles. */
    const val MAX = 3

    @JvmStatic
    fun canAdd(c: Context): Boolean = list(c).size < MAX

    @JvmStatic
    fun switchLabel(c: Context, name: String?): String {
        var label = name.toString()
        if (label.isEmpty()) return I18n.resourceString(c, R.string.profile_switch_to_empty)
        if ("Manual Setup" == label) return I18n.resourceString(c, R.string.profile_switch_to_manual_setup)
        label = I18n.profileName(c, label)
        return I18n.resourceString(c, R.string.profile_switch_to, label)
    }

    class Profile {
        lateinit var id: String
        lateinit var name: String
        var emoji: String = ""
        var color: Int = 0
    }

    /** Avatar emoji; each profile's must be unique. */
    val EMOJIS = arrayOf(
        "\uD83D\uDE00", "\uD83D\uDE0E", "\uD83E\uDD20", "\uD83E\uDD73", "\uD83E\uDD8A",
        "\uD83D\uDC3C", "\uD83D\uDC2F", "\uD83E\uDD81", "\uD83D\uDC38", "\uD83D\uDC35",
        "\uD83D\uDC28", "\uD83E\uDD84", "\uD83D\uDC36", "\uD83D\uDC31", "\uD83D\uDC3B",
        "\uD83D\uDC30", "\uD83D\uDC7B", "\uD83E\uDD16", "\uD83D\uDC7D", "\uD83C\uDF83"
    )
    val EMOJI_NAME_RESOURCES = intArrayOf(
        R.string.profile_emoji_grin, R.string.profile_emoji_cool, R.string.profile_emoji_cowboy,
        R.string.profile_emoji_party, R.string.profile_emoji_fox, R.string.profile_emoji_panda,
        R.string.profile_emoji_tiger, R.string.profile_emoji_lion, R.string.profile_emoji_frog,
        R.string.profile_emoji_monkey, R.string.profile_emoji_koala, R.string.profile_emoji_unicorn,
        R.string.profile_emoji_dog, R.string.profile_emoji_cat, R.string.profile_emoji_bear,
        R.string.profile_emoji_bunny, R.string.profile_emoji_ghost, R.string.profile_emoji_robot,
        R.string.profile_emoji_alien, R.string.profile_emoji_pumpkin
    )

    /** Emoji not used by any profile other than `exceptId`. */
    @JvmStatic
    fun freeEmojis(c: Context, exceptId: String?): List<String> {
        val used = HashSet<String>()
        for (p in list(c)) {
            if (p.id != exceptId) used.add(p.emoji)
        }
        val out = ArrayList<String>()
        for (e in EMOJIS) {
            if (!used.contains(e)) out.add(e)
        }
        return out
    }

    @JvmStatic
    fun emojiName(c: Context, e: String?): String {
        for (i in EMOJIS.indices) {
            if (EMOJIS[i] == e) return I18n.resourceString(c, EMOJI_NAME_RESOURCES[i])
        }
        return ""
    }

    /** Pastel avatar discs (Apple's profile bubbles), with darker initials. {background, text} */
    val COLORS = arrayOf(
        intArrayOf(0xFFA9D8F5.toInt(), 0xFF1F5A82.toInt()), // sky
        intArrayOf(0xFFF8B9CF.toInt(), 0xFF8A2A51.toInt()), // pink
        intArrayOf(0xFFB4E8C2.toInt(), 0xFF1E6B3A.toInt()), // mint
        intArrayOf(0xFFF6E59A.toInt(), 0xFF7A5A07.toInt()), // lemon
        intArrayOf(0xFFD3C4F7.toInt(), 0xFF4B2E99.toInt()), // lavender
        intArrayOf(0xFFFFCFA8.toInt(), 0xFF8A4512.toInt()), // peach
        intArrayOf(0xFFD9DCE3.toInt(), 0xFF3A3D45.toInt())  // silver
    )
    val COLOR_NAME_RESOURCES = intArrayOf(
        R.string.profile_color_sky, R.string.profile_color_pink, R.string.profile_color_mint,
        R.string.profile_color_lemon, R.string.profile_color_lavender, R.string.profile_color_peach,
        R.string.profile_color_silver
    )

    @JvmStatic
    fun colorNames(c: Context): Array<String> =
        Array(COLOR_NAME_RESOURCES.size) { i -> I18n.resourceString(c, COLOR_NAME_RESOURCES[i]) }

    @JvmStatic
    fun store(c: Context): SharedPreferences =
        c.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    @JvmStatic
    fun list(c: Context): MutableList<Profile> {
        val out = ArrayList<Profile>()
        try {
            val a = JSONArray(store(c).getString("list", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val p = Profile().apply {
                    id = o.getString("id")
                    name = o.getString("name")
                    color = o.optInt("color", 0)
                    emoji = o.optString("emoji", "")
                }
                out.add(p)
            }
        } catch (_: Exception) {
        }
        if (out.isEmpty()) {
            val p1 = Profile().apply {
                id = "p1"
                name = "Person 1"
                color = 0
            }
            out.add(p1)
        }
        var fixed = false
        val used = HashSet<String>()
        for (p in out) {
            if (p.emoji.isEmpty() || used.contains(p.emoji)) {
                for (e in EMOJIS) {
                    if (!used.contains(e) && !emojiTakenLater(out, p, e)) {
                        p.emoji = e
                        fixed = true
                        break
                    }
                }
            }
            used.add(p.emoji)
        }
        if (fixed || store(c).getString("list", "").isNullOrEmpty()) save(c, out)
        return out
    }

    private fun emojiTakenLater(ps: List<Profile>, self: Profile, e: String): Boolean {
        var after = false
        for (p in ps) {
            if (p === self) {
                after = true
                continue
            }
            if (after && e == p.emoji) return true
        }
        return false
    }

    @JvmStatic
    fun save(c: Context, ps: List<Profile>) {
        val a = JSONArray()
        try {
            for (p in ps) {
                a.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("color", p.color)
                        .put("emoji", p.emoji)
                )
            }
        } catch (_: Exception) {
        }
        store(c).edit().putString("list", a.toString()).apply()
    }

    @JvmStatic
    fun current(c: Context): Profile {
        val id = store(c).getString("current", "p1")
        val ps = list(c)
        for (p in ps) {
            if (p.id == id) return p
        }
        return ps[0]
    }

    @JvmStatic
    fun setCurrent(c: Context, id: String?) {
        store(c).edit().putString("current", id).apply()
    }

    @JvmStatic
    fun add(c: Context, name: String): Profile? {
        val ps = ArrayList(list(c))
        if (ps.size >= MAX) return null
        var n = 1
        for (p in ps) {
            try {
                n = n.coerceAtLeast(p.id.substring(1).toInt() + 1)
            } catch (_: NumberFormatException) {
            }
        }
        val used = HashSet<String>()
        for (x in ps) used.add(x.emoji)
        val p = Profile().apply {
            id = "p$n"
            this.name = name
            color = ps.size % COLORS.size
            for (e in EMOJIS) {
                if (!used.contains(e)) {
                    emoji = e
                    break
                }
            }
        }
        ps.add(p)
        save(c, ps)
        return p
    }

    @JvmStatic
    fun update(c: Context, changed: Profile) {
        val ps = list(c)
        for (p in ps) {
            if (p.id == changed.id) {
                p.name = changed.name
                p.color = changed.color
                p.emoji = changed.emoji
            }
        }
        save(c, ps)
    }

    /** Removes a profile and its layout and Continue Watching data (never the last profile). */
    @JvmStatic
    fun delete(c: Context, id: String?) {
        val ps = list(c)
        if (ps.size <= 1) return
        val keep = ArrayList<Profile>()
        for (p in ps) {
            if (p.id != id) keep.add(p)
        }
        save(c, keep)
        c.getSharedPreferences(prefsName(id), Context.MODE_PRIVATE).edit().clear().apply()
        File(c.filesDir, continueFile(id)).delete()
        if (current(c).id == id || store(c).getString("current", "p1") == id) {
            setCurrent(c, keep[0].id)
        }
    }

    @JvmStatic
    fun askOnWake(c: Context): Boolean =
        store(c).getBoolean("ask_on_wake", false)

    @JvmStatic
    fun setAskOnWake(c: Context, on: Boolean) {
        store(c).edit().putBoolean("ask_on_wake", on).apply()
    }

    @JvmStatic
    fun prefsName(id: String?): String =
        if ("p1" == id) "home" else "home_$id"

    @JvmStatic
    fun continueFile(id: String?): String =
        if ("p1" == id) "continue.json" else "continue_$id.json"

    /** Layout/background preferences of the current profile. */
    @JvmStatic
    fun homePrefs(c: Context): SharedPreferences =
        c.getSharedPreferences(prefsName(current(c).id), Context.MODE_PRIVATE)

    @JvmStatic
    fun initials(name: String): String {
        val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
        val sb = StringBuilder()
        for (p in parts) {
            if (sb.length < 2) {
                sb.appendCodePoint(p.codePointAt(0))
            }
        }
        return if (sb.isEmpty()) "?" else sb.toString().uppercase()
    }

    /** Profile bubble: pastel disc with the profile's emoji (initials as a fallback). */
    @JvmStatic
    fun avatar(c: Context, p: Profile, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        val g = COLORS[p.color.coerceIn(0, COLORS.size - 1)]
        paint.color = g[0]
        val r = size / 2f
        cv.drawCircle(r, r, r, paint)
        paint.color = g[1]
        paint.textAlign = Paint.Align.CENTER
        val t: String
        if (p.emoji.isNotEmpty()) {
            t = p.emoji
            paint.typeface = Typeface.DEFAULT
            paint.textSize = size * 0.56f
        } else {
            t = initials(p.name)
            paint.typeface = Ui.font(c, "semibold")
            paint.textSize = size * (if (t.length > 1) 0.38f else 0.46f)
        }
        val fm = paint.fontMetrics
        cv.drawText(t, r, r - (fm.ascent + fm.descent) / 2f, paint)
        return b
    }

    @JvmStatic
    fun hasPin(c: Context, id: String?): Boolean = false

    @JvmStatic
    fun checkPin(c: Context, id: String?, pin: String?): Boolean = true

    @JvmStatic
    fun name(c: Context, id: String?): String {
        for (p in list(c)) {
            if (p.id == id) return p.name
        }
        return "Profile"
    }
}