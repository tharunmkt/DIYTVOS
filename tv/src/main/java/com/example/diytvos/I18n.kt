package com.example.diytvos

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap

/**
 * Multi-language localization support for tvOS Launcher / DIYTVOS:
 * English (en), Turkish (tr), Swedish (sv), Hindi/Indian (hi), Spanish (es), French (fr),
 * German (de), Italian (it), Russian (ru), Portuguese (pt), Arabic (ar),
 * Japanese (ja), Chinese (zh), Korean (ko), Hebrew (he) and Vietnamese (vi).
 */
object I18n {
    const val LANG_EN = "en"
    const val LANG_TR = "tr"
    const val LANG_AZ = "az"
    const val LANG_SV = "sv"
    const val LANG_HI = "hi"
    const val LANG_ES = "es"
    const val LANG_FR = "fr"
    const val LANG_DE = "de"
    const val LANG_IT = "it"
    const val LANG_RU = "ru"
    const val LANG_UK = "uk"
    const val LANG_PL = "pl"
    const val LANG_PT = "pt"
    const val LANG_PT_BR = "pt-BR"
    const val LANG_AR = "ar"
    const val LANG_JA = "ja"
    const val LANG_ZH = "zh"
    const val LANG_KO = "ko"
    const val LANG_HE = "he"
    const val LANG_VI = "vi"

    // Pinned at top: English & Turkish; remaining languages sorted alphabetically.
    private val LANGUAGE_CODES = arrayOf(
        LANG_EN, LANG_TR,
        LANG_AZ, LANG_DE, LANG_ES, LANG_FR, LANG_IT, LANG_PL, LANG_PT_BR, LANG_PT,
        LANG_SV, LANG_VI, LANG_RU, LANG_UK, LANG_HE, LANG_AR, LANG_HI, LANG_ZH, LANG_JA, LANG_KO
    )

    private val SUPPORTED: Set<String> = LANGUAGE_CODES.toHashSet()

    private var cachedLang: String? = null
    private val resourceCache = WeakHashMap<Context, LocalizedResources>()

    @JvmStatic
    fun detectSystemLang(c: Context?): String {
        var loc: Locale? = null
        try {
            val config = c?.resources?.configuration
            if (config != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val locales = config.locales
                    if (!locales.isEmpty) {
                        loc = locales[0]
                    }
                } else {
                    @Suppress("DEPRECATION")
                    loc = config.locale
                }
            }
        } catch (_: Throwable) {
        }
        if (loc == null) {
            loc = Locale.getDefault()
        }
        val raw = loc?.language
        if (raw.isNullOrEmpty()) {
            return LANG_EN
        }
        var code = raw.trim().lowercase(Locale.US)
        val sep = maxOf(code.indexOf('-'), code.indexOf('_'))
        if (sep > 0) {
            code = code.substring(0, sep)
        }
        // Older Android/Java versions report Hebrew with the legacy code "iw".
        if ("iw" == code) code = LANG_HE
        if (LANG_PT == code && loc != null && "BR".equals(loc.country, ignoreCase = true)) {
            return LANG_PT_BR
        }
        return if (SUPPORTED.contains(code)) code else LANG_EN
    }

    @JvmStatic
    fun resetCache() {
        cachedLang = null
    }

    @JvmStatic
    fun getLang(c: Context): String {
        cachedLang?.let { return it }
        val p: SharedPreferences = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        var saved = p.getString("lang", null)
        if (saved == null || !SUPPORTED.contains(saved)) {
            saved = detectSystemLang(c)
            p.edit().putString("lang", saved).apply()
            if (!p.contains("clock_24h")) {
                Scenes.setClock24h(c, isDefault24hForLang(saved))
            }
        }
        cachedLang = saved
        return saved
    }

    @JvmStatic
    fun isDefault24hForLang(lang: String?): Boolean = when (lang) {
        LANG_EN, LANG_HI, LANG_AR, null -> false
        else -> true
    }

    @JvmStatic
    fun setLang(c: Context, lang: String?) {
        val valid = if (lang != null && SUPPORTED.contains(lang)) lang else LANG_EN
        cachedLang = valid
        c.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putString("lang", valid).apply()
        Scenes.setClock24h(c, isDefault24hForLang(valid))
    }

    @JvmStatic
    fun isTr(c: Context): Boolean = LANG_TR == getLang(c)

    @JvmStatic
    fun locale(c: Context): Locale = localeForLanguage(getLang(c))

    private fun localeForLanguage(language: String): Locale = when (language) {
        LANG_TR -> Locale.forLanguageTag("tr-TR")
        LANG_AZ -> Locale.forLanguageTag("az-AZ")
        LANG_SV -> Locale.forLanguageTag("sv-SE")
        LANG_HI -> Locale.forLanguageTag("hi-IN")
        LANG_ES -> Locale.forLanguageTag("es-ES")
        LANG_FR -> Locale.forLanguageTag("fr-FR")
        LANG_DE -> Locale.forLanguageTag("de-DE")
        LANG_IT -> Locale.forLanguageTag("it-IT")
        LANG_RU -> Locale.forLanguageTag("ru-RU")
        LANG_UK -> Locale.forLanguageTag("uk-UA")
        LANG_PT -> Locale.forLanguageTag("pt-PT")
        LANG_PT_BR -> Locale.forLanguageTag("pt-BR")
        LANG_PL -> Locale.forLanguageTag("pl-PL")
        LANG_AR -> Locale.forLanguageTag("ar-SA")
        LANG_JA -> Locale.forLanguageTag("ja-JP")
        LANG_ZH -> Locale.forLanguageTag("zh-CN")
        LANG_KO -> Locale.forLanguageTag("ko-KR")
        LANG_HE -> Locale.forLanguageTag("he-IL")
        LANG_VI -> Locale.forLanguageTag("vi-VN")
        else -> Locale.US
    }

    internal class LanguageOption(
        val code: String,
        val title: String,
        val description: String
    )

    @JvmStatic
    internal fun languageOptions(c: Context): Array<LanguageOption> {
        val resources = languageResources(c)
        return Array(LANGUAGE_CODES.size) { i ->
            LanguageOption(
                LANGUAGE_CODES[i],
                resources[i].getString(R.string.language_option_title),
                resources[i].getString(R.string.language_option_description)
            )
        }
    }

    @JvmStatic
    fun languageResources(c: Context): Array<Resources> {
        val config = Configuration(c.resources.configuration)
        return Array(LANGUAGE_CODES.size) { i ->
            config.setLocale(localeForLanguage(LANGUAGE_CODES[i]))
            c.createConfigurationContext(config).resources
        }
    }

    private class LocalizedResources(
        val baseConfiguration: Configuration,
        val language: String,
        val resources: Resources
    )

    private fun localizedResources(c: Context): Resources {
        val language = getLang(c)
        val current = c.resources.configuration
        synchronized(resourceCache) {
            var cached = resourceCache[c]
            if (cached == null || cached.language != language || cached.baseConfiguration != current) {
                val base = Configuration(current)
                val localized = Configuration(base).apply {
                    setLocale(locale(c))
                }
                cached = LocalizedResources(
                    base,
                    language,
                    c.createConfigurationContext(localized).resources
                )
                resourceCache[c] = cached
            }
            return cached.resources
        }
    }

    /** Loads an Android string using the language selected in the launcher. */
    @JvmStatic
    fun resourceString(c: Context, resourceId: Int): String =
        localizedResources(c).getString(resourceId)

    @JvmStatic
    fun resourceString(c: Context, resourceId: Int, vararg args: Any?): String {
        val localized = resourceString(c, resourceId)
        if (args.isEmpty()) return localized
        return String.format(locale(c), localized, *args)
    }

    @JvmStatic
    fun resourceQuantityString(
        c: Context,
        resourceId: Int,
        quantity: Int,
        vararg args: Any?
    ): String {
        val localized = localizedResources(c).getQuantityString(resourceId, quantity)
        return String.format(locale(c), localized, *args)
    }

    /** Formats the date line above the scene clock according to the active language. */
    @JvmStatic
    fun formatSceneDate(c: Context, date: Date): String {
        val lang = getLang(c)
        val loc = locale(c)
        return when (lang) {
            LANG_VI -> SimpleDateFormat("EEEE, 'ng\u00e0y' d 'th\u00e1ng' M 'n\u0103m' yyyy", loc).format(date)
            LANG_TR, LANG_AZ -> SimpleDateFormat("d MMMM EEEE", loc).format(date)
            LANG_JA, LANG_ZH -> SimpleDateFormat("M月d日 EEEE", loc).format(date)
            LANG_KO -> SimpleDateFormat("M월 d일 EEEE", loc).format(date)
            LANG_HE -> SimpleDateFormat("EEEE, d \u05d1MMMM", loc).format(date)
            LANG_DE -> SimpleDateFormat("EEEE, d. MMMM", loc).format(date)
            LANG_PT_BR -> SimpleDateFormat("EEEE, d 'de' MMMM", loc).format(date)
            LANG_SV, LANG_ES, LANG_FR, LANG_IT, LANG_PT, LANG_PL, LANG_RU, LANG_UK, LANG_HI, LANG_AR ->
                SimpleDateFormat("EEEE d MMMM", loc).format(date)
            else -> SimpleDateFormat("EEEE d MMMM", Locale.UK).format(date)
        }
    }

    /** True when the active language is written right to left and the UI should be mirrored. */
    @JvmStatic
    fun isRtl(c: Context): Boolean {
        val lang = getLang(c)
        return LANG_HE == lang || LANG_AR == lang
    }

    /**
     * Wraps an activity's base context so its layout direction follows the in-app language
     * (not the system locale). Dialogs created from the activity inherit it.
     */
    @JvmStatic
    fun wrap(base: Context?): Context? {
        if (base == null) return null
        return try {
            val conf = Configuration(base.resources.configuration).apply {
                setLayoutDirection(if (isRtl(base)) locale(base) else Locale.US)
            }
            base.createConfigurationContext(conf)
        } catch (_: Throwable) {
            base
        }
    }

    /** Applies the in-app reading direction to a view tree (used for overlays and windows). */
    @JvmStatic
    fun applyDirection(c: Context, root: View?) {
        if (root == null) return
        val rtl = isRtl(c)
        root.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        root.textDirection = if (rtl) View.TEXT_DIRECTION_ANY_RTL else View.TEXT_DIRECTION_FIRST_STRONG
        if (rtl) {
            val observer = root.viewTreeObserver
            observer.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    alignToStart(root)
                    if (root.viewTreeObserver.isAlive) {
                        root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    }
                }
            })
        }
    }

    private fun alignToStart(v: View) {
        if (v is TextView) {
            val h = v.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
            if (v.textAlignment == View.TEXT_ALIGNMENT_GRAVITY &&
                (h == Gravity.START || h == Gravity.LEFT)
            ) {
                // Gravity (not textAlignment) so TextView rebuilds its cached layout right away.
                v.gravity = (v.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK.inv()) or Gravity.RIGHT
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                alignToStart(v.getChildAt(i))
            }
        }
    }

    /** Keeps a view tree left-to-right (Home screen layout) while Hebrew text still reads right to left. */
    @JvmStatic
    fun keepLtr(c: Context, root: View?) {
        if (root == null) return
        root.layoutDirection = View.LAYOUT_DIRECTION_LTR
        root.textDirection = if (isRtl(c)) View.TEXT_DIRECTION_ANY_RTL else View.TEXT_DIRECTION_FIRST_STRONG
    }

    /** Translates default profile names ("Person 1", "Default", "Kids") while preserving custom names. */
    @JvmStatic
    fun profileName(c: Context, name: String?): String {
        if (name == null) return ""
        val lang = getLang(c)
        if (LANG_VI == lang) {
            if (name == "Default" || name == "Varsayılan") return resourceString(c, R.string.profile_name_default)
            if (name == "Kids" || name == "Çocuklar") return resourceString(c, R.string.profile_name_kids)
            if (name.matches(Regex("(?:Person|Profile|Kişi|Profil) [1-3]"))) {
                return resourceString(c, R.string.profile_name_person, name.substring(name.lastIndexOf(' ') + 1))
            }
            return name
        }
        if (LANG_HE == lang) {
            if (name == "Default" || name == "Varsay\u0131lan") return resourceString(c, R.string.profile_name_default)
            if (name.startsWith("Person ")) return resourceString(c, R.string.profile_name_person, name.substring("Person ".length))
            if (name.startsWith("Ki\u015fi ")) return resourceString(c, R.string.profile_name_person, name.substring("Ki\u015fi ".length))
            if (name.startsWith("Profile ")) return resourceString(c, R.string.profile_name_profile, name.substring("Profile ".length))
            if (name.startsWith("Profil ")) return resourceString(c, R.string.profile_name_profile, name.substring("Profil ".length))
            if (name == "Kids" || name == "\u00c7ocuklar") return resourceString(c, R.string.profile_name_kids)
            return name
        }
        if (LANG_TR == lang) {
            if (name == "Default") return resourceString(c, R.string.profile_name_default)
            if (name.startsWith("Person ")) return resourceString(c, R.string.profile_name_person, name.substring("Person ".length))
            if (name.startsWith("Profile ")) return resourceString(c, R.string.profile_name_profile, name.substring("Profile ".length))
            if (name == "Kids") return resourceString(c, R.string.profile_name_kids)
        } else if (LANG_AZ == lang) {
            if (name == "Default" || name == "Varsayılan") return resourceString(c, R.string.profile_name_default)
            if (name.startsWith("Person ")) return resourceString(c, R.string.profile_name_person, name.substring("Person ".length))
            if (name == "Kids") return resourceString(c, R.string.profile_name_kids)
        } else if (LANG_RU == lang || LANG_UK == lang) {
            if (name == "Default" || name == "Varsayılan") return resourceString(c, R.string.profile_name_default)
            if (name == "Kids" || name == "Çocuklar") return resourceString(c, R.string.profile_name_kids)
            if (name.startsWith("Person ")) return resourceString(c, R.string.profile_name_person, name.substring("Person ".length))
            if (name.startsWith("Kişi ")) return resourceString(c, R.string.profile_name_person, name.substring("Kişi ".length))
            if (name.startsWith("Profile ")) return resourceString(c, R.string.profile_name_profile, name.substring("Profile ".length))
            if (name.startsWith("Profil ")) return resourceString(c, R.string.profile_name_profile, name.substring("Profil ".length))
        } else {
            if (name == "Varsayılan") return resourceString(c, R.string.profile_name_default)
            if (name.startsWith("Kişi ")) return resourceString(c, R.string.profile_name_person, name.substring("Kişi ".length))
            if (name.startsWith("Profil ")) return resourceString(c, R.string.profile_name_profile, name.substring("Profil ".length))
        }
        return name
    }
}